package com.unrealvision.privileged

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.system.Os
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import com.unrealvision.core.input.NodeKind
import com.unrealvision.core.power.PanelReport
import com.unrealvision.core.workspace.TaskLine
import java.io.File
import java.lang.reflect.Method
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Runs in the helper process [ServerMain] starts with shell identity and performs everything a
 * normal app is not allowed to do: creating virtual displays other apps can run on, injecting
 * input into any display, switching the phone's panel off while the device stays awake, and
 * starting activities on a chosen display.
 *
 * The process is not a regular app process: there are no hidden-API restrictions, but also no
 * usable application context of its own. Framework managers are created from [ShellContext].
 *
 * Only the app that started the helper ([appUid], [appPackage]) may call it. The helper outlives the app: when
 * the app's process dies, everything done on its behalf is undone and the helper waits for it to
 * come back.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "SoonBlockedPrivateApi", "BlockedPrivateApi")
class PrivilegedService(private val appUid: Int, private val appPackage: String) : IPrivilegedService.Stub() {

    private val context: Context = ShellContext(
        ShellContext.systemContext() ?: throw IllegalStateException("No context available in the privileged process"),
    )
    /** A display with what it takes to recognise it after the app's process was replaced. */
    private class Held(
        val display: VirtualDisplay, val name: String, var width: Int, var height: Int, var dpi: Int,
        /** What becomes of its apps when nobody says otherwise. */
        val closeApps: Boolean,
    ) {
        /** Shown somewhere, so that Android must not let it doze off. */
        var lit = false
    }

    private val displays = HashMap<Int, Held>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    // What to do when the app's process dies; see keepSession.
    @Volatile private var revive = false
    @Volatile private var keepSeconds = DEFAULT_KEEP_SECONDS
    @Volatile private var closeAppsLater = true
    private val dropKept = Runnable {
        if (synchronized(displays) { displays.values.any { it.lit } }) return@Runnable
        Log.i(TAG, "nobody came back for the kept displays")
        releaseAll(closeAppsLater)
    }

    /** Called once the app's process is gone although a session was running. */
    var onSessionLost: (() -> Unit)? = null
    private val mouseButtons = HashMap<Int, Int>()

    // The phone's screen. Dark is what the user sees, off is a panel without power.
    private val panelLock = Any()
    @Volatile private var panelDark = false
    @Volatile private var panelOff = false
    @Volatile private var keepPowered = false
    private var poweredDownByDisplayManager = false

    /** Lights the panel should this process be killed while it is off. */
    private var rescue: java.lang.Process? = null

    @Volatile private var powerKey: PowerKey? = null
    @Volatile private var keyListener: IPowerKeyListener? = null
    private val keyHost = ShellPowerHost(
        shell = { exec(it) },
        panel = { switchPanelAndTouch(it) },
        forget = { forgetPhonePanelOff() },
        inject = { inject(it, -1) },
        listener = { event, dark, text ->
            try {
                keyListener?.onPowerKey(event, dark, text)
            } catch (ignored: Throwable) {
                // The app is gone; its death is dealt with in onClientDied.
            }
        },
    )
    private var loggedInjectFailure = false
    private var loggedFocusFailure = false

    /** Held on to: a death link ends when the proxy it was made on is garbage collected. */
    @Volatile private var clientToken: IBinder? = null
    private var clientDeath: IBinder.DeathRecipient? = null

    init {
        Log.i(TAG, "started, uid=${Process.myUid()}, sdk=${Build.VERSION.SDK_INT}, serving uid $appUid")
        if (File(PowerKey.RESTORE_FILE).exists()) powerKey().undoLeftover()
    }

    /** True while an app process is attached; the helper idles otherwise. */
    val hasClient: Boolean get() = clientToken != null

    // ---------------------------------------------------------------- lifecycle

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        val caller = Binder.getCallingUid()
        if (caller != appUid && caller != Process.myUid() && caller != 0) {
            throw SecurityException("uid $caller may not use this service")
        }
        return super.onTransact(code, data, reply, flags)
    }

    override fun destroy() {
        shutdown(closeAppsLater)
    }

    /**
     * Undoes everything and ends the process. A newer helper that takes over finds the apps on
     * the phone's screen and brings them back, unless they were closed here ([closeApps]).
     */
    fun shutdown(closeApps: Boolean = false) {
        restorePanel()
        powerKey?.stopNow()
        releaseAll(closeApps)
        exitProcess(0)
    }

    override fun getVersion(): Int = VERSION

    override fun getUid(): Int = Process.myUid()

    @Synchronized
    override fun attachClient(token: IBinder?) {
        token ?: return
        val previous = clientToken
        val previousDeath = clientDeath
        if (previous != null && previousDeath != null) {
            try {
                previous.unlinkToDeath(previousDeath, 0)
            } catch (ignored: Throwable) {
            }
            // The app came back before the end of its last process was noticed.
            if (previous !== token) {
                takePhoneBack("the app was started anew")
                parkVirtualDisplays()
            }
        }
        val death = IBinder.DeathRecipient { onClientDied(token) }
        clientToken = token
        clientDeath = death
        try {
            token.linkToDeath(death, 0)
        } catch (t: Throwable) {
            Log.w(TAG, "client already gone", t)
            onClientDied(token)
        }
    }

    @Synchronized
    private fun onClientDied(token: IBinder) {
        if (clientToken !== token) return
        val held = synchronized(displays) { displays.size }
        Log.w(TAG, "client died; keeping $held displays for $keepSeconds s, revive=$revive")
        clientToken = null
        clientDeath = null
        taskWatcher = null
        // Mice and gamepads are Android's again.
        readInput(null, 0)
        takePhoneBack("the app is gone")
        // The surfaces lived in the app and died with it.
        parkVirtualDisplays()
        if (revive) onSessionLost?.invoke()
    }

    override fun keepSession(revive: Boolean, keepSeconds: Int, closeApps: Boolean) {
        this.revive = revive
        this.keepSeconds = keepSeconds.coerceIn(0, MAX_KEEP_SECONDS)
        closeAppsLater = closeApps
        if (revive) main.removeCallbacks(dropKept)
    }

    /** Button, screen and touches are the phone's own again. */
    private fun takePhoneBack(reason: String) {
        powerKey?.stop(reason)
        restorePanel()
    }

    private fun restorePanel() {
        try {
            // Under the lock: the panel may be on its way to being dark at this very moment.
            synchronized(panelLock) {
                keepPowered = false
                if (panelDark || panelOff) setPhonePanelPower(true) else keyHost.lockTouch(false)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "could not restore panel power", t)
        }
    }

    // ---------------------------------------------------------------- virtual displays

    private val displayManager: DisplayManager by lazy {
        // The public way (getSystemService) would hand out a manager bound to our own package
        // name, which the system rejects for uid 2000. Build one around the shell context instead.
        val constructor = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
        constructor.isAccessible = true
        constructor.newInstance(context)
    }

    override fun createVirtualDisplay(
        name: String,
        width: Int,
        height: Int,
        dpi: Int,
        surface: Surface?,
        refreshRate: Float,
        destroyContentOnRemoval: Boolean,
    ): Int {
        val base = FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH

        // Newer releases let shell create trusted displays with their own focus, which behave
        // much better (keyboard focus, no lock screen). Fall back step by step if one is refused.
        val candidates = ArrayList<Int>()
        if (Build.VERSION.SDK_INT >= 34) {
            candidates += base or FLAGS_ANDROID_13 or FLAG_OWN_FOCUS or FLAG_DEVICE_DISPLAY_GROUP
        }
        if (Build.VERSION.SDK_INT >= 33) candidates += base or FLAGS_ANDROID_13
        candidates += base

        var lastError: Throwable? = null
        for (flags in candidates) {
            try {
                val display = create(name, width, height, dpi, surface, flags, refreshRate) ?: continue
                val id = display.display.displayId
                hold(id, Held(display, name, width, height, dpi, destroyContentOnRemoval), surface)
                Log.i(TAG, "virtual display $id: ${width}x$height/$dpi flags=0x${flags.toString(16)}")
                return id
            } catch (t: Throwable) {
                lastError = t
                Log.w(TAG, "createVirtualDisplay failed with flags 0x${flags.toString(16)}: $t")
            }
        }
        Log.e(TAG, "could not create a virtual display", lastError)
        return -1
    }

    private fun create(
        name: String, width: Int, height: Int, dpi: Int, surface: Surface?, flags: Int, refreshRate: Float,
    ): VirtualDisplay? {
        if (Build.VERSION.SDK_INT >= 34) {
            val builder = VirtualDisplayConfig.Builder(name, width, height, dpi).setFlags(flags)
            if (surface != null) builder.setSurface(surface)
            if (refreshRate > 0f) builder.setRequestedRefreshRate(refreshRate)
            builder.letAppsFill()
            return displayManager.createVirtualDisplay(builder.build())
        }
        return displayManager.createVirtualDisplay(name, width, height, dpi, surface, flags)
    }

    // ---------------------------------------------------------------- head sensors for apps

    private val headSensors by lazy { HeadSensors(context) { command -> exec(command) } }
    private val sensorDisplays = HashSet<Int>()

    override fun createSensorDisplay(
        name: String,
        width: Int,
        height: Int,
        dpi: Int,
        surface: Surface?,
        refreshRate: Float,
        destroyContentOnRemoval: Boolean,
    ): Int {
        val base = FLAG_PUBLIC or FLAG_OWN_CONTENT_ONLY or FLAG_SUPPORTS_TOUCH
        val candidates = ArrayList<Int>()
        if (Build.VERSION.SDK_INT >= 34) candidates += base or FLAGS_ANDROID_13 or FLAG_OWN_FOCUS
        if (Build.VERSION.SDK_INT >= 33) candidates += base or FLAGS_ANDROID_13
        candidates += base
        val display = headSensors.createDisplay(name, width, height, dpi, surface, refreshRate, candidates.toIntArray()) ?: return -1
        val id = display.display.displayId
        hold(id, Held(display, name, width, height, dpi, destroyContentOnRemoval), surface)
        synchronized(displays) { sensorDisplays += id }
        Log.i(TAG, "sensor display $id: ${width}x$height/$dpi")
        return id
    }

    override fun sendHeadSample(
        qx: Float, qy: Float, qz: Float, qw: Float, gx: Float, gy: Float, gz: Float,
        ax: Float, ay: Float, az: Float, timestampNanos: Long,
    ) {
        if (headSensors.ready) headSensors.send(qx, qy, qz, qw, gx, gy, gz, ax, ay, az, timestampNanos)
    }

    override fun sensorStatus(): String = headSensors.status

    /** The last display of the sensor device went away: close the device too. */
    private fun forgetSensorDisplay(displayId: Int) {
        val last = synchronized(displays) { sensorDisplays.remove(displayId) && sensorDisplays.isEmpty() }
        if (last) headSensors.close()
    }

    override fun setVirtualDisplaySurface(displayId: Int, surface: Surface?) {
        val held = synchronized(displays) { displays[displayId] } ?: return
        try {
            held.display.surface = surface
            light(displayId, held, surface != null)
        } catch (t: Throwable) {
            Log.w(TAG, "setSurface($displayId) failed", t)
        }
    }

    override fun parkVirtualDisplays() {
        val all = synchronized(displays) { displays.toMap() }
        for (id in all.keys) setVirtualDisplaySurface(id, null)
        main.removeCallbacks(dropKept)
        main.postDelayed(dropKept, keepSeconds * 1000L)
    }

    override fun listVirtualDisplays(): List<String> = synchronized(displays) {
        displays.map { (id, held) -> "$id\t${held.name}\t${held.width}\t${held.height}\t${held.dpi}" }
    }

    // ---------------------------------------------------------------- staying awake

    /**
     * The displays are in a power group apart from the glasses', and Android turns that group off
     * after the phone's screen timeout without input, however busy the glasses are. So the ones
     * that are being looked at are touched up now and then.
     */
    private val keepAwake = object : Runnable {
        override fun run() {
            val lit = synchronized(displays) { displays.filterValues { it.lit }.keys.toList() }
            for (id in lit) {
                if (!awake(id)) power("wakeUpWithDisplayId", id)
                power("userActivity", id)
            }
            if (lit.isNotEmpty()) main.postDelayed(this, AWAKE_INTERVAL_MS)
        }
    }

    private fun hold(id: Int, held: Held, surface: Surface?) {
        synchronized(displays) { displays[id] = held }
        keepUpright(id)
        light(id, held, surface != null)
    }

    private fun light(id: Int, held: Held, on: Boolean) {
        if (held.lit == on) return
        held.lit = on
        if (!on) return
        main.removeCallbacks(dropKept)
        // It may have dozed off while it was dark.
        power("wakeUpWithDisplayId", id)
        main.removeCallbacks(keepAwake)
        main.post(keepAwake)
    }

    private val powerManager: Any? by lazy { service("power", "android.os.IPowerManager") }
    private var loggedPowerFailure = false

    private fun awake(displayId: Int): Boolean = try {
        val manager = powerManager
        manager == null || manager.javaClass.getMethod("isDisplayInteractive", INT).invoke(manager, displayId) as Boolean
    } catch (t: Throwable) {
        true
    }

    private fun power(what: String, displayId: Int) {
        try {
            val manager = powerManager ?: return
            val now = android.os.SystemClock.uptimeMillis()
            val method = manager.javaClass.methods.first { it.name == what }
            if (what == "userActivity") {
                // (displayId, time, event, flags); Android 11 had no display there.
                if (method.parameterTypes.size == 4) method.invoke(manager, displayId, now, 0, 0) else method.invoke(manager, now, 0, 0)
            } else {
                // (time, reason, details, package, displayId), Android 15 and later.
                method.invoke(manager, now, WAKE_REASON_APPLICATION, TAG, ShellContext.PACKAGE_NAME, displayId)
            }
        } catch (t: Throwable) {
            if (!loggedPowerFailure) Log.w(TAG, "$what is not available: ${t.cause ?: t}")
            loggedPowerFailure = true
        }
    }

    /** The system service [name] as its AIDL interface. */
    private fun service(name: String, type: String): Any? {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java).invoke(null, name) as IBinder?
        return binder?.let { Class.forName("$type\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, it) }
    }

    override fun resizeVirtualDisplay(displayId: Int, width: Int, height: Int, dpi: Int) {
        val held = synchronized(displays) { displays[displayId] } ?: return
        try {
            held.display.resize(width, height, dpi)
            held.width = width
            held.height = height
            held.dpi = dpi
        } catch (t: Throwable) {
            Log.w(TAG, "resize($displayId) failed", t)
        }
    }

    override fun releaseVirtualDisplay(displayId: Int) {
        val closeApps = synchronized(displays) { displays[displayId] }?.closeApps ?: return
        closeVirtualDisplay(displayId, closeApps)
    }

    override fun closeVirtualDisplay(displayId: Int, closeApps: Boolean) {
        val held = synchronized(displays) { displays.remove(displayId) } ?: return
        mouseButtons.remove(displayId)
        try {
            setContentGoesWith(displayId, closeApps)
            held.display.release()
        } catch (t: Throwable) {
            Log.w(TAG, "release($displayId) failed", t)
        }
        forgetSensorDisplay(displayId)
    }

    override fun releaseAllVirtualDisplays() {
        for (id in synchronized(displays) { displays.keys.toList() }) releaseVirtualDisplay(id)
    }

    private fun releaseAll(closeApps: Boolean) {
        val all = synchronized(displays) { displays.keys.toList() }
        for (id in all) closeVirtualDisplay(id, closeApps)
        synchronized(displays) { sensorDisplays.clear() }
        if (all.isNotEmpty()) headSensors.close()
    }

    /** No app turns its window on its side: touches would then arrive in the wrong places. */
    private fun keepUpright(displayId: Int) {
        if (Build.VERSION.SDK_INT < 31) return
        try {
            val windowManager = service("window", "android.view.IWindowManager") ?: return
            windowManager.javaClass.getMethod("setIgnoreOrientationRequest", INT, Boolean::class.javaPrimitiveType).invoke(windowManager, displayId, true)
        } catch (t: Throwable) {
            Log.w(TAG, "setIgnoreOrientationRequest($displayId) failed: ${t.cause ?: t}")
        }
    }

    /**
     * What becomes of the tasks on a display that goes away: finished with it, or moved to the
     * phone's screen. Set just before, instead of by a flag at creation, so that they outlive a
     * helper that dies.
     */
    private fun setContentGoesWith(displayId: Int, closeApps: Boolean) {
        try {
            val windowManager = service("window", "android.view.IWindowManager") ?: return
            windowManager.javaClass.getMethod("setRemoveContentMode", INT, INT)
                .invoke(windowManager, displayId, if (closeApps) REMOVE_CONTENT_DESTROY else REMOVE_CONTENT_MOVE)
        } catch (t: Throwable) {
            Log.w(TAG, "setRemoveContentMode($displayId) failed: ${t.cause ?: t}")
        }
    }

    override fun setDisplayImePolicy(displayId: Int, policy: Int) {
        try {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java).invoke(null, "window") as IBinder
            val windowManager = Class.forName("android.view.IWindowManager\$Stub")
                .getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
            if (Build.VERSION.SDK_INT >= 31) {
                windowManager.javaClass.getMethod("setDisplayImePolicy", INT, INT)
                    .invoke(windowManager, displayId, policy)
            } else {
                windowManager.javaClass.getMethod("setShouldShowIme", INT, Boolean::class.javaPrimitiveType)
                    .invoke(windowManager, displayId, policy == IME_POLICY_LOCAL)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "setDisplayImePolicy($displayId, $policy) failed", t)
        }
    }

    // ---------------------------------------------------------------- input

    private val inputManager: Any by lazy {
        context.getSystemService(Context.INPUT_SERVICE)
            ?: Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)!!
    }

    private val injectInputEvent: Method by lazy {
        inputManager.javaClass.getMethod("injectInputEvent", InputEvent::class.java, INT)
    }

    private val setDisplayId: Method by lazy { InputEvent::class.java.getMethod("setDisplayId", INT) }

    private val setActionButton: Method by lazy { MotionEvent::class.java.getMethod("setActionButton", INT) }

    override fun injectMotion(event: MotionEvent?, displayId: Int) {
        event ?: return
        try {
            if (event.isFromSource(InputDevice.SOURCE_MOUSE)) fillActionButton(event, displayId)
            inject(event, displayId)
        } finally {
            event.recycle()
        }
    }

    /**
     * A mouse button transition must name the button that changed. The app cannot set that field
     * (it is hidden API there), so it is derived here from the previous button state.
     */
    private fun fillActionButton(event: MotionEvent, displayId: Int) {
        val buttons = event.buttonState
        val previous = mouseButtons[displayId] ?: 0
        when (event.actionMasked) {
            MotionEvent.ACTION_BUTTON_PRESS -> {
                val pressed = buttons and previous.inv()
                if (pressed != 0) setActionButton.invoke(event, pressed)
                mouseButtons[displayId] = buttons
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                val released = previous and buttons.inv()
                if (released != 0) setActionButton.invoke(event, released)
                mouseButtons[displayId] = buttons
            }
        }
    }

    override fun injectKey(event: KeyEvent?, displayId: Int) {
        event ?: return
        inject(event, displayId)
    }

    /**
     * Android gives key focus to a single display at a time (unless a display was created with a
     * focus of its own). Keys sent to any other display wait for a focused window that never
     * comes, so the target display is focused first. What is typed on a keyboard goes there, too.
     */
    override fun focusDisplay(displayId: Int): Boolean = try {
        if (Build.VERSION.SDK_INT >= 34) {
            taskManager.javaClass.getMethod("focusTopTask", INT).invoke(taskManager, displayId)
            true
        } else {
            // Older versions know this for tasks only: the one in front there.
            val task = runningTasks().firstOrNull { displayOf(it) == displayId }
            if (task != null) taskManager.javaClass.getMethod("setFocusedTask", INT).invoke(taskManager, task.taskId)
            task != null
        }
    } catch (t: Throwable) {
        if (!loggedFocusFailure) {
            loggedFocusFailure = true
            Log.w(TAG, "a display cannot be given the focus: ${t.cause ?: t}")
        }
        false
    }

    /** Returns false when Android turned the event down. */
    private fun inject(event: InputEvent, displayId: Int): Boolean = try {
        if (displayId >= 0) setDisplayId.invoke(event, displayId)
        injectInputEvent.invoke(inputManager, event, INJECT_MODE_ASYNC) as Boolean
    } catch (t: Throwable) {
        if (!loggedInjectFailure) {
            loggedInjectFailure = true
            Log.e(TAG, "input injection failed", t)
        }
        false
    }

    // ---------------------------------------------------------------- mice and gamepads

    private var inputHub: EvdevHub? = null

    @Synchronized
    override fun readInput(sink: IInputSink?, kinds: Int) {
        // A new listener gets a hub of its own: the old one's numbers mean nothing to it.
        inputHub?.let {
            it.stop()
            it.awaitEnd()
        }
        inputHub = null
        val wanted = buildSet {
            if (kinds and INPUT_MICE != 0) add(NodeKind.MOUSE)
            if (kinds and INPUT_GAMEPADS != 0) add(NodeKind.GAMEPAD)
        }
        if (sink == null || wanted.isEmpty()) return
        val hub = EvdevHub({ command -> exec(command) }, object : EvdevHub.Out {
            override fun attached(node: Int, getevent: String, grabbed: Boolean) = sink.attached(node, getevent, grabbed)

            override fun detached(node: Int) = sink.detached(node)

            override fun frame(node: Int, timeNanos: Long, idsAndValues: IntArray) = sink.frame(node, timeNanos, idsAndValues)

            override fun dropped(node: Int) = sink.dropped(node)

            override fun journal(line: String) = sink.journal(line)
        })
        inputHub = hub
        hub.start(wanted)
    }

    @Synchronized
    override fun setNodeGrabbed(node: Int, grabbed: Boolean) {
        inputHub?.setGrabbed(node, grabbed)
    }

    @Synchronized
    override fun rescanInput() {
        inputHub?.rescan()
    }

    // ---------------------------------------------------------------- phone panel power

    override fun isPhonePanelOff(): Boolean = panelOff

    override fun forgetPhonePanelOff(): Unit = synchronized(panelLock) {
        panelOff = false
        panelDark = false
        poweredDownByDisplayManager = false
        endRescue()
        keyHost.lockTouch(false)
    }

    override fun setPhonePanelPower(on: Boolean): Boolean {
        val ok = synchronized(panelLock) {
            // A call of the app can still be carried out when the app itself is dead already:
            // nobody would be left to light the phone.
            if (!on && clientToken == null) return false
            switchPanel(on).also { if (on) keyHost.lockTouch(false) }
        }
        // Told to the button only from here: an echo of its own switching could arrive after the
        // next press and turn its state around.
        if (ok) powerKey?.panelSwitched(!on)
        // Asleep and awake again lights it for certain, so Android needs its button back.
        if (on && !ok) powerKey?.stop("the app could not light the panel")
        return ok
    }

    override fun keepPanelPowered(on: Boolean) {
        synchronized(panelLock) {
            keepPowered = on
            if (on && panelOff) powerPanel(true)
        }
    }

    /**
     * For the lock button, which puts the phone away. Both in one go: a phone lit by the app at
     * the same time must not be left with a touchscreen that feels nothing.
     */
    private fun switchPanelAndTouch(on: Boolean): Boolean = synchronized(panelLock) {
        switchPanel(on).also { ok -> keyHost.lockTouch(ok && !on) }
    }

    private fun switchPanel(on: Boolean): Boolean = synchronized(panelLock) {
        if (on && !keyHost.defaultDisplayInteractive()) {
            // A sleeping phone gets its panel back from Android when it wakes up; lit now, it
            // would shine in a pocket.
            forgetPhonePanelOff()
            return true
        }
        // Lit without asking whether it is dark: it may have been darkened by a helper before this one.
        val ok = if (!on && keepPowered) true else powerPanel(on)
        if (ok) panelDark = !on
        ok
    }

    /**
     * Powers the phone's built-in panel down (or back up) at the display-driver level. Android
     * still considers the device awake, so external displays keep showing and audio keeps
     * playing. Only built-in panels are touched: switching every physical display off, as screen
     * mirroring tools do, would blank the glasses too.
     */
    private fun powerPanel(on: Boolean): Boolean {
        if (on && poweredDownByDisplayManager && requestDisplayPower(true)) {
            poweredDownByDisplayManager = false
            panelOff = false
            endRescue()
            return true
        }
        if (!on) startRescue()
        if (setPanelPowerMode(on)) {
            panelOff = !on
            if (on) endRescue()
            return true
        }
        // Where the display tokens cannot be had any more, Android 15 has a request of its own.
        if (!on && requestDisplayPower(false)) {
            poweredDownByDisplayManager = true
            panelOff = true
            return true
        }
        if (on && requestDisplayPower(false) && requestDisplayPower(true)) {
            panelOff = false
            endRescue()
            return true
        }
        if (!on) endRescue()
        return false
    }

    /**
     * A helper that is killed leaves the panel off, and Android, which believes that it is lit,
     * would do nothing about it. So a small shell waits for that, and has Android switch the panel
     * off and on again (off first: only a change reaches the driver). It cannot help where the
     * control group is killed as a whole; the app then lights the panel through the next helper.
     */
    private fun startRescue() {
        if (Build.VERSION.SDK_INT < 35 || rescue != null) return
        rescue = try {
            ProcessBuilder(
                "sh", "-c",
                "trap '' HUP; while kill -0 ${Process.myPid()} 2>/dev/null; do sleep 2; done; " +
                    "cmd display power-off 0; cmd display power-reset 0; cmd display power-on 0",
            ).redirectErrorStream(true).redirectOutput(File("/dev/null")).start()
        } catch (t: Throwable) {
            Log.w(TAG, "no rescue for the panel: $t")
            null
        }
    }

    private fun endRescue() {
        rescue?.destroy()
        rescue = null
    }

    override fun panelReport(): String = PanelReport.AWAKE + keyHost.defaultDisplayInteractive() + "\n" +
        exec("dumpsys SurfaceFlinger --displays | grep -E '${PanelReport.LINES}'")

    private fun setPanelPowerMode(on: Boolean): Boolean {
        val mode = if (on) POWER_MODE_NORMAL else POWER_MODE_OFF
        return try {
            val tokens = internalPanelTokens()
            if (tokens.isEmpty()) {
                Log.e(TAG, "no built-in panel token found")
                return false
            }
            val setPowerMode = surfaceControl.getMethod("setDisplayPowerMode", IBinder::class.java, INT)
            for (token in tokens) setPowerMode.invoke(null, token, mode)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "setDisplayPowerMode($on) failed", t)
            false
        }
    }

    /** Android 15+: powers one display down or up while the device stays awake. */
    private fun requestDisplayPower(on: Boolean): Boolean {
        if (Build.VERSION.SDK_INT < 35) return false
        return try {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java).invoke(null, "display") as IBinder
            val manager = Class.forName("android.hardware.display.IDisplayManager\$Stub")
                .getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
            val method = manager.javaClass.methods.firstOrNull {
                it.name == "requestDisplayPower" && it.parameterTypes.size == 2
            } ?: return false
            // The second argument was a boolean at first and became a display state later.
            val wanted: Any = when {
                method.parameterTypes[1] == Boolean::class.javaPrimitiveType -> on
                // Since Android 16 "unknown" stands for "as Android itself would have it".
                on -> if (Build.VERSION.SDK_INT >= 36) DISPLAY_STATE_UNKNOWN else DISPLAY_STATE_ON
                else -> DISPLAY_STATE_OFF
            }
            method.invoke(manager, DEFAULT_DISPLAY, wanted) != false
        } catch (t: Throwable) {
            Log.w(TAG, "requestDisplayPower($on) failed: $t")
            false
        }
    }

    private val surfaceControl: Class<*> by lazy { Class.forName("android.view.SurfaceControl") }

    /** Android 14 moved the physical display lookups into system_server's DisplayControl. */
    private val displayControl: Class<*>? by lazy {
        try {
            val factory = Class.forName("com.android.internal.os.ClassLoaderFactory")
            val createClassLoader = factory.getDeclaredMethod(
                "createClassLoader", String::class.java, String::class.java, String::class.java,
                ClassLoader::class.java, INT, Boolean::class.javaPrimitiveType, String::class.java,
            )
            val classLoader = createClassLoader.invoke(
                null, Os.getenv("SYSTEMSERVERCLASSPATH"), null, null,
                ClassLoader.getSystemClassLoader(), 0, true, null,
            ) as ClassLoader
            val clazz = classLoader.loadClass("com.android.server.display.DisplayControl")
            val loadLibrary = Runtime::class.java.getDeclaredMethod("loadLibrary0", Class::class.java, String::class.java)
            loadLibrary.isAccessible = true
            loadLibrary.invoke(Runtime.getRuntime(), clazz, "android_servers")
            clazz
        } catch (t: Throwable) {
            Log.e(TAG, "DisplayControl is not available", t)
            null
        }
    }

    private fun internalPanelTokens(): List<IBinder> {
        val tokens = ArrayList<IBinder>()
        for (physicalId in internalPhysicalDisplayIds()) {
            physicalDisplayToken(physicalId)?.let { tokens += it }
        }
        if (tokens.isEmpty() && Build.VERSION.SDK_INT < 34) {
            try {
                (surfaceControl.getMethod("getInternalDisplayToken").invoke(null) as IBinder?)?.let { tokens += it }
            } catch (t: Throwable) {
                Log.w(TAG, "getInternalDisplayToken failed: $t")
            }
        }
        return tokens
    }

    /** Physical ids of the displays Android itself classifies as built-in. */
    private fun internalPhysicalDisplayIds(): List<Long> {
        val result = ArrayList<Long>()
        try {
            val global = Class.forName("android.hardware.display.DisplayManagerGlobal")
                .getMethod("getInstance").invoke(null)!!
            val displayIds = global.javaClass.getMethod("getDisplayIds").invoke(global) as IntArray
            val getDisplayInfo = global.javaClass.getMethod("getDisplayInfo", INT)
            for (displayId in displayIds) {
                val info = getDisplayInfo.invoke(global, displayId) ?: continue
                if (info.javaClass.getField("type").getInt(info) != DISPLAY_TYPE_INTERNAL) continue
                val address = info.javaClass.getField("address").get(info) ?: continue
                val getPhysicalId = try {
                    address.javaClass.getMethod("getPhysicalDisplayId")
                } catch (e: NoSuchMethodException) {
                    continue
                }
                result += getPhysicalId.invoke(address) as Long
            }
        } catch (t: Throwable) {
            Log.w(TAG, "could not enumerate built-in displays: $t")
        }
        return result
    }

    private fun physicalDisplayToken(physicalId: Long): IBinder? {
        val long = Long::class.javaPrimitiveType
        try {
            return surfaceControl.getMethod("getPhysicalDisplayToken", long).invoke(null, physicalId) as IBinder?
        } catch (e: NoSuchMethodException) {
            // Android 14+: fall through to DisplayControl.
        } catch (t: Throwable) {
            Log.w(TAG, "SurfaceControl.getPhysicalDisplayToken failed: $t")
        }
        return try {
            displayControl?.getMethod("getPhysicalDisplayToken", long)?.invoke(null, physicalId) as IBinder?
        } catch (t: Throwable) {
            Log.w(TAG, "DisplayControl.getPhysicalDisplayToken failed: $t")
            null
        }
    }

    // ---------------------------------------------------------------- the phone's power button

    @Synchronized
    private fun powerKey(): PowerKey = powerKey ?: PowerKey(keyHost).also { powerKey = it }

    /** Not for an app that died while it was asking: the button would never be given back. */
    @Synchronized
    override fun startPowerKey(listener: IPowerKeyListener?, settingAllowed: Boolean) {
        if (clientToken == null) return
        powerKey().start(settingAllowed, panelOff = { panelDark }, listen = { keyListener = listener })
    }

    override fun stopPowerKey(reason: String?) {
        powerKey?.stop(reason ?: "the app")
    }

    override fun lockTouch(on: Boolean) = synchronized(panelLock) { keyHost.lockTouch(on && panelDark) }

    // ---------------------------------------------------------------- activities

    override fun startActivityOnDisplay(intent: Intent?, displayId: Int): Boolean {
        intent ?: return false
        val packageName = intent.component?.packageName ?: intent.`package`
        // This app's own screens are not open to the shell; trying would only move the task of
        // its remote control to the glasses.
        if (packageName == appPackage) return false
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // An app that already runs elsewhere (on the phone, on another window) would only be
        // brought forward there, leaving this display black: its task is moved here first.
        if (packageName != null) moveTasksToDisplay(packageName, displayId)
        val options: Bundle = ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()
        try {
            val activityManager = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)!!
            val start = activityManager.javaClass.getMethod(
                "startActivityAsUser",
                Class.forName("android.app.IApplicationThread"), String::class.java, Intent::class.java,
                String::class.java, IBinder::class.java, String::class.java, INT, INT,
                Class.forName("android.app.ProfilerInfo"), Bundle::class.java, INT,
            )
            val result = start.invoke(
                activityManager, null, ShellContext.PACKAGE_NAME, intent, null, null, null, 0, 0, null,
                options, USER_CURRENT,
            ) as Int
            if (result >= 0) return true
            Log.w(TAG, "startActivityAsUser returned $result for $intent")
        } catch (t: Throwable) {
            Log.w(TAG, "startActivityAsUser failed, trying the am command: $t")
        }
        // Same request through the command line tool, which keeps working when signatures change.
        val component = intent.component?.flattenToShortString() ?: return false
        if (component.contains('\'')) return false
        val output = exec("am start --display $displayId -n '$component'")
        return !output.contains("Error", ignoreCase = true) && !output.contains("Exception")
    }

    /** Moves the running tasks of [packageName] that are on other displays to [displayId]. */
    private fun moveTasksToDisplay(packageName: String, displayId: Int) {
        try {
            val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null) ?: return
            val getTasks = atm.javaClass.methods.filter { it.name == "getTasks" }.maxByOrNull { it.parameterTypes.size } ?: return
            val args = getTasks.parameterTypes.mapIndexed { index, type ->
                when {
                    index == 0 -> 64
                    type == java.lang.Boolean.TYPE -> false
                    type == Integer.TYPE -> -1
                    else -> null
                }
            }.toTypedArray()
            val tasks = getTasks.invoke(atm, *args) as? List<*> ?: return
            for (task in tasks) {
                if (task !is android.app.ActivityManager.RunningTaskInfo) continue
                val base = task.baseActivity ?: task.topActivity
                if (base?.packageName != packageName) continue
                val taskDisplay = try {
                    task.javaClass.getField("displayId").getInt(task)
                } catch (t: Throwable) {
                    -1
                }
                if (taskDisplay == displayId) continue
                val taskId = task.taskId
                val moved = invokeFirst(atm, "moveRootTaskToDisplay", taskId, displayId) ||
                    invokeFirst(atm, "moveStackToDisplay", taskId, displayId)
                Log.i(TAG, "task $taskId of $packageName on display $taskDisplay -> $displayId: ${if (moved) "moved" else "not moved"}")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "could not move the tasks of $packageName: $t")
        }
    }

    private val taskManager: Any by lazy {
        Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
    }

    /** The one used last comes first. */
    private fun runningTasks(): List<android.app.TaskInfo> {
        val method = taskManager.javaClass.methods.filter { it.name == "getTasks" }.maxBy { it.parameterTypes.size }
        val args = method.parameterTypes.mapIndexed { index, type ->
            if (index == 0) MAX_TASKS else if (type == java.lang.Boolean.TYPE) false else -1
        }.toTypedArray<Any>()
        return (method.invoke(taskManager, *args) as List<*>).filterIsInstance<android.app.TaskInfo>()
    }

    private fun displayOf(task: android.app.TaskInfo): Int = task.javaClass.getField("displayId").getInt(task)

    override fun listTasks(): List<String> {
        val lines = LinkedHashMap<Int, TaskLine>()
        fun add(task: Any?, live: Boolean) {
            val info = task as? android.app.TaskInfo ?: return
            val type = info.javaClass
            val pkg = (info.baseIntent.component ?: info.baseActivity ?: info.topActivity)?.packageName ?: return
            if (info.taskId in lines) return
            val display = if (live) displayOf(info) else -1
            val visible = live && Build.VERSION.SDK_INT >= 30 && type.getField("isVisible").getBoolean(info)
            lines[info.taskId] = TaskLine(info.taskId, display, pkg, visible, live)
        }
        try {
            for (task in runningTasks()) add(task, live = true)
        } catch (t: Throwable) {
            Log.w(TAG, "getTasks failed: ${t.cause ?: t}")
        }
        try {
            val slice = taskManager.javaClass.getMethod("getRecentTasks", INT, INT, INT)
                .invoke(taskManager, MAX_TASKS, RECENT_IGNORE_UNAVAILABLE, appUid / 100_000)!!
            for (task in slice.javaClass.getMethod("getList").invoke(slice) as List<*>) add(task, live = false)
        } catch (t: Throwable) {
            Log.w(TAG, "getRecentTasks failed: ${t.cause ?: t}")
        }
        return lines.values.map { it.encode() }
    }

    @Volatile private var taskWatcher: ITaskWatcher? = null
    private var listeningToTasks = false
    private val tellOfTasks = Runnable {
        try {
            taskWatcher?.onTasksChanged()
        } catch (ignored: Throwable) {
            // The app is gone.
            taskWatcher = null
        }
    }

    /**
     * Android's listener for tasks has a method for every kind of change, and other ones in every
     * version. Any of them means the same here, so none is told from the others.
     */
    private val taskListener = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            // Changes come in bursts; a call that is waiting already covers them.
            if (taskWatcher != null && !main.hasCallbacks(tellOfTasks)) main.postDelayed(tellOfTasks, TASKS_SETTLE_MS)
            return true
        }
    }

    override fun watchTasks(watcher: ITaskWatcher?) {
        taskWatcher = watcher
        if (watcher == null || listeningToTasks) return
        try {
            val type = Class.forName("android.app.ITaskStackListener")
            val listener = Class.forName("android.app.ITaskStackListener\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, taskListener)
            taskManager.javaClass.getMethod("registerTaskStackListener", type).invoke(taskManager, listener)
            listeningToTasks = true
        } catch (t: Throwable) {
            // The app looks for itself every few seconds as well.
            Log.w(TAG, "cannot listen to tasks: ${t.cause ?: t}")
        }
    }

    override fun bringTask(taskId: Int, displayId: Int): Boolean = try {
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()
        val result = taskManager.javaClass.getMethod("startActivityFromRecents", INT, Bundle::class.java)
            .invoke(taskManager, taskId, options) as Int
        Log.i(TAG, "task $taskId -> display $displayId: $result")
        result >= 0
    } catch (t: Throwable) {
        Log.w(TAG, "task $taskId could not be brought to $displayId: ${t.cause ?: t}")
        false
    }

    override fun allowUsb(device: android.hardware.usb.UsbDevice?): Boolean {
        device ?: return false
        return try {
            val manager = service("usb", "android.hardware.usb.IUsbManager")!!
            manager.javaClass.getMethod("grantDevicePermission", android.hardware.usb.UsbDevice::class.java, INT)
                .invoke(manager, device, appUid)
            // Remembered, so that the next time needs neither a question nor this helper.
            manager.javaClass.methods.firstOrNull { it.name == "setDevicePersistentPermission" }
                ?.invoke(manager, device, appUid, android.os.UserHandle.getUserHandleForUid(appUid), true)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "USB permission was not granted: ${t.cause ?: t}")
            false
        }
    }

    private fun invokeFirst(target: Any, name: String, first: Int, second: Int): Boolean {
        val method = target.javaClass.methods.firstOrNull {
            it.name == name && it.parameterTypes.size == 2 && it.parameterTypes.all { type -> type == Integer.TYPE }
        } ?: return false
        return try {
            method.invoke(target, first, second)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "$name($first, $second) failed: ${t.cause ?: t}")
            false
        }
    }

    override fun forceStopPackage(packageName: String?) {
        packageName ?: return
        if (!PACKAGE_NAME_PATTERN.matches(packageName)) return
        exec("am force-stop $packageName")
    }

    // ---------------------------------------------------------------- shell

    override fun exec(command: String?): String {
        command ?: return ""
        return try {
            val process = ProcessBuilder("sh", "-c", command).redirectErrorStream(true).start()
            val output = StringBuffer()
            // Drain on a separate thread so a command that never closes its output cannot hang us.
            val reader = Thread {
                try {
                    val buffer = CharArray(4096)
                    process.inputStream.reader().use { stream ->
                        while (output.length < MAX_EXEC_OUTPUT) {
                            val read = stream.read(buffer)
                            if (read < 0) break
                            output.append(buffer, 0, read)
                        }
                    }
                } catch (ignored: Throwable) {
                }
            }
            reader.isDaemon = true
            reader.start()
            if (!process.waitFor(EXEC_TIMEOUT_SECONDS, TimeUnit.SECONDS)) process.destroyForcibly()
            reader.join(1000)
            output.toString()
        } catch (t: Throwable) {
            "Error: $t"
        }
    }

    companion object {
        const val VERSION = 6
        private const val TAG = "UnrealVisionPriv"

        /** What [readInput] can be asked for. */
        const val INPUT_MICE = 1
        const val INPUT_GAMEPADS = 2

        const val IME_POLICY_LOCAL = 0
        const val IME_POLICY_FALLBACK_DISPLAY = 1

        private val INT = Int::class.javaPrimitiveType
        private val PACKAGE_NAME_PATTERN = Regex("[A-Za-z0-9_.]+")

        private const val USER_CURRENT = -2
        private const val INJECT_MODE_ASYNC = 0
        private const val POWER_MODE_OFF = 0
        private const val POWER_MODE_NORMAL = 2
        private const val DISPLAY_TYPE_INTERNAL = 1
        private const val DEFAULT_DISPLAY = 0
        private const val DISPLAY_STATE_UNKNOWN = 0
        private const val DISPLAY_STATE_OFF = 1
        private const val DISPLAY_STATE_ON = 2
        private const val DEFAULT_KEEP_SECONDS = 30 * 60
        private const val MAX_KEEP_SECONDS = 24 * 60 * 60
        private const val AWAKE_INTERVAL_MS = 4_000L
        private const val TASKS_SETTLE_MS = 200L
        private const val WAKE_REASON_APPLICATION = 2
        private const val REMOVE_CONTENT_MOVE = 1
        private const val REMOVE_CONTENT_DESTROY = 2
        private const val MAX_TASKS = 100
        private const val RECENT_IGNORE_UNAVAILABLE = 2
        private const val MAX_EXEC_OUTPUT = 64 * 1024
        private const val EXEC_TIMEOUT_SECONDS = 10L

        private const val FLAG_PUBLIC = DisplayManager.VIRTUAL_DISPLAY_FLAG_PUBLIC
        private const val FLAG_OWN_CONTENT_ONLY = DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY
        private const val FLAG_SUPPORTS_TOUCH = 1 shl 6
        private const val FLAG_TRUSTED = 1 shl 10
        private const val FLAG_OWN_DISPLAY_GROUP = 1 shl 11
        private const val FLAG_ALWAYS_UNLOCKED = 1 shl 12
        private const val FLAG_TOUCH_FEEDBACK_DISABLED = 1 shl 13
        private const val FLAG_OWN_FOCUS = 1 shl 14
        private const val FLAG_DEVICE_DISPLAY_GROUP = 1 shl 15
        private const val FLAGS_ANDROID_13 =
            FLAG_TRUSTED or FLAG_OWN_DISPLAY_GROUP or FLAG_ALWAYS_UNLOCKED or FLAG_TOUCH_FEEDBACK_DISABLED
    }
}
