package com.unrealvision.privileged

import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import com.unrealvision.core.input.Ev
import com.unrealvision.core.input.GetEventParser
import com.unrealvision.core.input.InputNode
import com.unrealvision.core.power.LockButton
import com.unrealvision.core.power.LockButton.Action
import com.unrealvision.core.power.PowerNodes
import java.io.FileDescriptor
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What [PowerKey] needs from the helper around it. */
interface PowerKeyHost {
    fun exec(command: String): String
    /** Darkens the phone's screen and takes its touches away, or gives both back; false when that failed. */
    fun panelPower(on: Boolean): Boolean
    /** The phone sleeps: panel and touches are Android's again, which lights the panel when it wakes up. */
    fun forgetPanel()
    /** False when Android refused it. */
    fun injectKey(event: KeyEvent): Boolean
    fun defaultDisplayInteractive(): Boolean
    fun externalDisplayPresent(): Boolean
    fun wakeUp()
    /** Goes to the app's journal and to logcat. */
    fun report(event: String, dark: Boolean, text: String)
}

/**
 * The phone's power button while the glasses are in use: a short press switches only the phone's
 * own panel, a long one still opens Android's menu.
 *
 * Everything lives on one thread; [post] is the only way in. The grab belongs to an open file, so
 * whatever happens to this process, the button is Android's again.
 */
class PowerKey(private val host: PowerKeyHost) {
    enum class Way {
        /** The button is taken from Android, which sees only what is handed on. */
        GRAB,

        /** Android was told to ignore a short press; the button is only read. Outlives us, so it is undone. */
        SETTING,

        /** Nothing is taken: Android goes to sleep and is woken up at once. */
        CATCH,
    }

    private class Source(val device: InputNode, val fd: FileDescriptor, val grabbed: Boolean)

    private val inbox = ConcurrentLinkedQueue<() -> Unit>()
    private val wake: Array<FileDescriptor> = Os.pipe().also { ends ->
        for (end in ends) {
            Os.fcntlInt(end, OsConstants.F_SETFL, OsConstants.O_NONBLOCK)
            Os.fcntlInt(end, OsConstants.F_SETFD, OsConstants.FD_CLOEXEC)
        }
    }
    private val panel = Executors.newSingleThreadExecutor { Thread(it, "power-panel").apply { isDaemon = true } }
    @Volatile private var panelBusySince = 0L
    @Volatile private var beat = SystemClock.uptimeMillis()
    @Volatile var way: Way? = null
        private set

    private var button = LockButton()
    @Volatile private var sources = emptyList<Source>()
    private var settingAllowed = false
    private var lastDown = 0L
    private var lastGlasses = 0L
    private var lastTry = 0L
    private var caught = 0
    private var darkAfterWake = false
    private var presses = 0
    private var proven = false
    @Volatile private var watches = 0
    private val buffer = Evdev.buffer()

    /** What the button reported in this turn: 1 pressed, 0 let go. */
    private val values = ArrayList<Int>()

    /** When the press that is being handed on to Android began. */
    private var injectedAt = 0L

    /** Nodes and refusals that are in the journal already. */
    private val reported = HashSet<String>()

    init {
        thread(name = "power-key", isDaemon = true) { loop() }
    }

    /**
     * [listen] runs just before, when everything about an earlier start has been reported.
     * [panelOff] is only asked then as well: the last end may still be lighting the panel.
     */
    fun start(settingAllowed: Boolean, panelOff: () -> Boolean, listen: () -> Unit) = post {
        awaitPanel()
        listen()
        begin(settingAllowed, panelOff())
    }

    fun stop(reason: String) = post { end(reason) }

    /** The panel was switched by the app's own button. */
    fun panelSwitched(off: Boolean) = post { button.panelChanged(off) }

    /** Puts back what a helper that was killed left behind in the settings. */
    fun undoLeftover() = post { if (way == null) restoreSetting() }

    /** For the end of the process: the setting must not outlive it. The grab cannot. */
    fun stopNow() {
        if (way == Way.SETTING) restoreSetting()
    }

    private fun post(block: () -> Unit) {
        inbox += block
        try {
            Os.write(wake[1], byteArrayOf(1), 0, 1)
        } catch (ignored: Throwable) {
            // Full: the thread has yet to wake up and will find this as well.
        }
    }

    // ------------------------------------------------------------ thread

    private fun loop() {
        var failures = 0
        while (true) {
            try {
                turn()
                failures = 0
            } catch (t: Throwable) {
                if (failures++ == 0) say("error", "the button's thread failed, letting go of it: $t")
                closeSources()
                if (failures == MAX_FAILURES) post { end("the button's thread keeps failing") }
                SystemClock.sleep(500)
            }
        }
    }

    private fun turn() {
        beat = SystemClock.uptimeMillis()
        values.clear()
        while (true) (inbox.poll() ?: break)()

        val files = ArrayList(sources)
        val polled = Array(files.size + 1) { i -> Evdev.pollIn(if (i == 0) wake[0] else files[i - 1].fd) }
        val now = SystemClock.uptimeMillis()
        val due = button.deadline
        val idle = when {
            way == null -> -1L // Until [post] wakes it.
            way != Way.GRAB && now - lastDown < 1500 -> 100L // Android may be about to sleep.
            else -> 1000L
        }
        Os.poll(polled, (if (due >= 0 && idle > 0) (due - now).coerceIn(0, idle) else idle).toInt())

        if (polled[0].revents.toInt() != 0) Os.read(wake[0], ByteArray(64), 0, 64)
        for ((i, source) in files.withIndex()) {
            val got = polled[i + 1].revents.toInt()
            if (got and OsConstants.POLLIN != 0) {
                // First read everything, then act: a press may close this very file (five presses,
                // a sleeping phone), and reading on would fail with EBADF.
                Evdev.drain(source.fd, buffer) { type, code, value ->
                    if (type == Evdev.EV_KEY && code == Ev.KEY_POWER) values += value
                }
            } else if (got != 0) {
                say("lost", "${source.device.path} went away (revents=$got)")
                closeSources()
                // A device that fails again at once is left to [guard], which takes its time.
                if (now - lastTry > RETRY_MS) openSources(grab = way == Way.GRAB)
                return
            }
        }
        for (value in values) onKey(value)
        val after = SystemClock.uptimeMillis()
        run(button.tick(after))
        if (way != null) guard(after)
    }

    private fun onKey(value: Int) {
        val now = SystemClock.uptimeMillis()
        when (value) {
            1 -> {
                lastDown = now
                presses++
                // Android went to sleep and the poll below has not noticed yet: this press is meant
                // to wake the phone, and Android cannot see it.
                if (way == Way.GRAB && !host.defaultDisplayInteractive()) {
                    say(ASLEEP, "press $presses on a sleeping phone, handed on as a wake-up")
                    host.forgetPanel()
                    run(button.interactive(false))
                    host.wakeUp()
                    return
                }
                val before = button.state
                val actions = button.down(now)
                say("down", "press $presses in $before -> ${button.state} $actions")
                run(actions)
            }
            0 -> {
                val before = button.state
                val actions = button.up()
                say("up", "after ${now - lastDown} ms in $before -> ${button.state} $actions")
                run(actions)
            }
        }
    }

    private fun run(actions: List<Action>) {
        for (action in actions) when (action) {
            Action.GRAB -> openSources(grab = way == Way.GRAB)
            Action.RELEASE -> closeSources()
            Action.PANEL_OFF -> switchPanel(false)
            Action.PANEL_ON -> switchPanel(true)
            Action.MENU_DOWN -> {
                say("menu", "long press handed to Android")
                key(KeyEvent.ACTION_DOWN, 0, 0)
                key(KeyEvent.ACTION_DOWN, 1, KeyEvent.FLAG_LONG_PRESS)
            }
            Action.MENU_UP, Action.STRAY_UP -> key(KeyEvent.ACTION_UP, 0, 0)
            Action.SOS -> {
                say(SOS, "five quick presses: the button is Android's again")
                // Downs only: a release in between would count as a short press and put the
                // device to sleep before the fifth one is seen.
                if (way == Way.GRAB) {
                    for (at in button.taps) key(KeyEvent.ACTION_DOWN, 0, 0, at)
                    key(KeyEvent.ACTION_UP, 0, 0)
                }
                end("five quick presses")
            }
        }
    }

    private fun key(action: Int, repeat: Int, flags: Int, at: Long = SystemClock.uptimeMillis()) {
        if (action == KeyEvent.ACTION_DOWN && repeat == 0) injectedAt = at
        val event = KeyEvent(
            injectedAt, at, action, KeyEvent.KEYCODE_POWER, repeat, 0, -1, Ev.KEY_POWER,
            flags or KeyEvent.FLAG_FROM_SYSTEM, InputDevice.SOURCE_KEYBOARD,
        )
        if (!host.injectKey(event)) say("refused", "Android did not take the injected key, action=$action repeat=$repeat")
    }

    // ------------------------------------------------------------ taking and giving back

    private fun begin(settingAllowed: Boolean, panelOff: Boolean) {
        if (way != null) {
            // Another connection of the same app, which has yet to hear how things are.
            say(ARMED, "way=$way as before")
            return
        }
        lastGlasses = SystemClock.uptimeMillis()
        this.settingAllowed = settingAllowed
        caught = 0
        presses = 0
        proven = false
        darkAfterWake = false
        restoreSetting()
        take(panelOff)
        // Started on a sleeping phone: Android needs the button to wake it.
        if (!host.defaultDisplayInteractive()) run(button.interactive(false))
        thread(name = "power-watch", isDaemon = true) { watch() }
    }

    private fun take(panelOff: Boolean) {
        val found = scan()
        if (found.canGrab) {
            way = Way.GRAB
            button = LockButton()
            run(button.arm(panelOff))
            if (sources.any { it.grabbed && !it.device.external }) {
                say(ARMED, "way=GRAB ${sources.joinToString { it.device.path }}")
                return
            }
            button.disarm()
            closeSources()
        }
        way = if (settingAllowed && writeSetting()) Way.SETTING else Way.CATCH
        button = LockButton(passive = true)
        run(button.arm(panelOff))
        say(ARMED, "way=$way reading=${sources.joinToString { it.device.path }}")
    }

    private fun end(reason: String) {
        if (way == null) return
        val actions = button.disarm()
        run(actions)
        closeSources()
        if (way == Way.SETTING) restoreSetting()
        way = null
        say(RELEASED, "$reason; $presses presses seen")
    }

    private fun scan(): PowerNodes {
        val found = PowerNodes.of(GetEventParser.parse(host.exec("getevent -i 2>/dev/null")))
        for (n in found.grab + found.read + found.ignored) if (n.path !in reported) {
            reported += n.path
            say("device", "${n.path} \"${n.name}\" bus=${n.bus} external=${n.external} keys=${n.keys.sorted().take(12)}(${n.keys.size}) " +
                if (n in found.grab) "power only" else if (n in found.read) "read only" else "ignored")
        }
        if (found.grab.isEmpty() && found.read.isEmpty() && reported.add("")) {
            say("device", "no device with a power key could be read")
        }
        return found
    }

    private fun openSources(grab: Boolean) {
        closeSources()
        lastTry = SystemClock.uptimeMillis()
        // Taken while it is down, the button would stay down for Android: wait for the release.
        var found = scan()
        for (attempt in 0 until 20) {
            if (!grab || found.grab.none { Ev.KEY_POWER in it.held }) break
            SystemClock.sleep(150)
            beat = SystemClock.uptimeMillis()
            found = scan()
        }
        sources = (if (grab) found.grab else found.read).mapNotNull { device ->
            try {
                val fd = Evdev.open(device.path)
                try {
                    if (grab) Evdev.grab(fd)
                    Source(device, fd, grab)
                } catch (t: Throwable) {
                    Os.close(fd)
                    throw t
                }
            } catch (t: Throwable) {
                // EBUSY: another program holds the grab. EACCES: SELinux or permissions.
                if (reported.add("${device.path} $grab $t")) say("refused", "${device.path} grab=$grab: $t")
                null
            }
        }
        for (s in sources) say(if (s.grabbed) "grabbed" else "reading", "${s.device.path} \"${s.device.name}\"")
    }

    private fun closeSources() {
        val old = sources
        sources = emptyList()
        for (s in old) try {
            Os.close(s.fd)
        } catch (t: Throwable) {
            Log.w(TAG, "close ${s.device.path}: $t")
        }
    }

    // ------------------------------------------------------------ panel

    private fun switchPanel(on: Boolean) {
        panelBusySince = SystemClock.uptimeMillis()
        panel.execute {
            val began = SystemClock.uptimeMillis()
            val ok = host.panelPower(on)
            panelBusySince = 0L
            val text = "${if (on) "on" else "off"} ok=$ok in ${SystemClock.uptimeMillis() - began} ms"
            if (on || ok) {
                say(PANEL, text, dark = !on)
                // The button in Android's hands is what lights it then: asleep and awake again.
                if (!ok) post { end(STAYED_DARK) }
            } else {
                post { button.panelChanged(false) }
                say(PANEL_FAILED, text, dark = false)
            }
        }
    }

    /** Until what was asked of the panel so far is done, but not for ever. */
    private fun awaitPanel() {
        try {
            panel.submit {}.get(PANEL_WAIT_MS, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            Log.w(TAG, "the panel is still busy: $t")
        }
    }

    // ------------------------------------------------------------ guards

    private fun guard(now: Long) {
        val interactive = host.defaultDisplayInteractive()
        val before = button.state
        val actions = button.interactive(interactive)
        if (button.state != before) {
            if (!interactive) host.forgetPanel()
            say(
                if (interactive) AWAKE else ASLEEP,
                "${if (lastDown == 0L) "no press yet" else "${now - lastDown} ms after the last press"}; $before -> ${button.state}",
            )
            run(actions)
            if (interactive && darkAfterWake) {
                button.panelChanged(true)
                switchPanel(false)
            }
            darkAfterWake = false
            // The kernel gives a grabbed press to us alone. If Android still says that it slept
            // because of the button, the button is not (only) where we hold it.
            val byButton = !interactive && way == Way.GRAB && sleptByButton()
            if (byButton) {
                say(LEAK, "Android slept by the button in spite of the grab, $presses presses seen")
                way = if (settingAllowed && writeSetting()) Way.SETTING else Way.CATCH
                button = LockButton(passive = true)
                button.arm(false)
                button.interactive(false)
                say(ARMED, "way=$way from now on")
            }
            val pressed = !interactive && lastDown != 0L && now - lastDown < 2500
            if (pressed && way == Way.SETTING && !byButton) {
                say("setting", "Android sleeps on a short press all the same")
                restoreSetting()
                way = Way.CATCH
                say(ARMED, "way=$way from now on")
            }
            if (byButton || pressed) {
                if (caught++ < MAX_CATCHES) {
                    darkAfterWake = before == LockButton.State.DARK
                    host.wakeUp()
                }
            }
        } else if (sources.isEmpty() && interactive && now - lastTry > RETRY_MS) {
            openSources(grab = way == Way.GRAB)
        } else if (!proven && way == Way.GRAB && presses > 0 && interactive && now - lastDown in 1000..5000) {
            proven = true
            say("proven", "a press was seen here and Android stayed awake")
        }
        if (host.externalDisplayPresent()) lastGlasses = now
        else if (now - lastGlasses > GLASSES_GONE_MS) end("no external display for ${GLASSES_GONE_MS / 1000} s")
    }

    /**
     * PowerGroup logs "Powering off display group due to power_button (groupId= 0, ..." every time.
     * Where that cannot be read, a phone that slept without a press seen here is suspicious enough.
     */
    private fun sleptByButton(): Boolean {
        val since = System.currentTimeMillis() - 4000
        val line = host.exec(
            "logcat -d -b system -T ${since / 1000}.000 -s PowerGroup:I | grep 'groupId= *0,' | tail -n 1",
        ).trim()
        say("why", "Android says: ${line.ifEmpty { "nothing" }}")
        return line.contains("power_button") || (line.isEmpty() && presses == 0)
    }

    /** A thread that hangs with the grab in its hand would leave the phone without its button. */
    private fun watch() {
        val watch = ++watches
        while (way != null && watch == watches) {
            SystemClock.sleep(2000)
            val now = SystemClock.uptimeMillis()
            val stuck = panelBusySince
            if (stuck != 0L && now - stuck > 4000) {
                panelBusySince = 0L
                stop("the panel switch hangs")
            }
            if (sources.any { it.grabbed } && now - beat > 15_000) {
                // Nobody blocks in read() here, at most in poll() for some seconds, so closing the
                // files does free the button. Ending the process would take every window with it.
                Log.e(TAG, "power key thread hangs, letting go of the button")
                closeSources()
            }
        }
    }

    // ------------------------------------------------------------ the setting

    private fun writeSetting(): Boolean {
        val old = host.exec("settings get global $SETTING").trim()
        host.exec("echo '${old.toIntOrNull() ?: "null"}' > $RESTORE_FILE")
        host.exec("settings put global $SETTING 0")
        val now = host.exec("settings get global $SETTING").trim()
        val seen = host.exec("dumpsys window policy 2>/dev/null | grep -m1 mShortPressOnPowerBehavior").trim()
        say("setting", "$SETTING: $old -> $now; policy says: $seen")
        val works = now == "0" && seen.contains("NOTHING")
        if (!works) restoreSetting()
        return works
    }

    private fun restoreSetting() {
        val old = host.exec("cat $RESTORE_FILE 2>/dev/null").trim()
        if (old.isEmpty()) return
        if (old.toIntOrNull() == null) host.exec("settings delete global $SETTING")
        else host.exec("settings put global $SETTING $old")
        host.exec("rm -f $RESTORE_FILE")
        say("setting", "$SETTING restored to $old")
    }

    private fun say(event: String, text: String, dark: Boolean = button.dark) {
        Log.i(TAG, "powerkey $event: $text")
        host.report(event, dark, text)
    }

    companion object {
        private const val TAG = "UnrealVisionPriv"
        const val SETTING = "power_button_short_press"

        /** The setting's own value, for as long as it is replaced. */
        const val RESTORE_FILE = "/data/local/tmp/unrealvision_powerkey"

        // Events the app acts on; all others are for the journal alone.
        const val ARMED = "armed"
        const val RELEASED = "released"
        const val PANEL = "panel"
        const val PANEL_FAILED = "panel-failed"
        const val ASLEEP = "asleep"
        const val AWAKE = "awake"
        const val LEAK = "leak"
        const val SOS = "sos"

        /** Why the button was let go of when it could not light the panel. */
        const val STAYED_DARK = "the panel did not light up"

        private const val RETRY_MS = 5_000L
        private const val PANEL_WAIT_MS = 2_000L
        private const val MAX_FAILURES = 5
        private const val MAX_CATCHES = 3
        private const val GLASSES_GONE_MS = 20_000L
    }
}
