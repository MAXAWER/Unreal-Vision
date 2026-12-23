package com.unrealvision.session

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import com.unrealvision.Prefs
import com.unrealvision.core.input.PocketGate
import com.unrealvision.core.power.DarkWay
import com.unrealvision.core.power.DarkWays
import com.unrealvision.core.power.FramePace
import com.unrealvision.core.power.PanelReport
import com.unrealvision.privileged.IPowerKeyListener
import com.unrealvision.privileged.IPrivilegedService
import com.unrealvision.privileged.PowerButtonSetting
import com.unrealvision.privileged.PowerKey
import com.unrealvision.privileged.PrivilegedClient
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * The phone's own screen and power while the glasses are in use: dark or lit, what the lock button
 * does, whether touches count, and that the phone does not fall asleep.
 *
 * With the helper a short press of the lock button darkens only the phone and the next one lights
 * it; see [PowerKey]. Without it the phone can only pretend to be dark, the button is kept from
 * putting the glasses to sleep where Android has a setting for that, and in a pocket the phone's
 * proximity sensor darkens it.
 *
 * What is done here is undone by whoever is left: the helper lights the panel and gives the button
 * back when this process dies; when the helper dies, this process does it through the next one;
 * black windows and wake locks go with the process; a setting is put back from its marker. And two
 * presses of the button always bring the screen back, because Android then switches it by itself.
 *
 * Lives on the main thread. [sync] has to be called whenever anything it depends on changed: the
 * session, the glasses, the helper's state, the settings; not from the [Host]'s own methods.
 */
class PhonePanel(context: Context, private val prefs: Prefs, private val host: Host) {
    /** What the phone's screen needs to know from the session, and what it tells it. */
    interface Host {
        val sessionRunning: Boolean
        val glassesThere: Boolean

        /** Frames per second the glasses show. */
        val glassesRate: Float

        /** Dark, lit or put in a pocket: everything that shows this state is to be brought in line. */
        fun onPanelChanged()

        /** Touches on the phone must not reach the glasses while [blocked]. */
        fun onTouchesBlocked(blocked: Boolean)
        fun haptic(strong: Boolean)
        fun showMessage(text: String)
    }

    /** The phone's screen is meant to be dark. */
    var dark = false
        private set

    /** Nothing but the app's own screen is black, because neither the panel nor a black window is to be had. */
    var fakedDark = false
        private set

    /** Darkened by the lock button, which means put away: no touch counts until it is lit again. */
    var darkByButton = false
        private set

    /** The proximity sensor is covered, so touches are not meant. */
    var pocketLocked = false
        private set

    private val app = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val power = app.getSystemService(PowerManager::class.java)
    private val displays = app.getSystemService(DisplayManager::class.java)
    private val black = BlackScreen(app) { setDark(false) }
    private val pace = PaceMeter(handler)

    /** For questions that take a while, so that they do not keep the helper's other work waiting. */
    private val questions = Executors.newSingleThreadExecutor { Thread(it, "phone-panel").apply { isDaemon = true } }

    init {
        SessionLog.init(app)
    }

    // ------------------------------------------------------------ keeping everything in step

    private var following = false
    private var helperReady = false

    /** The glasses are there, or have been gone for only a moment: switching to 3D drops them. */
    private var glassesPresent = false
    private var absenceTimed = false
    private val glassesAway = Runnable {
        absenceTimed = false
        glassesPresent = host.glassesThere
        sync()
    }

    /** Whether the session is told to ignore touches, as last said. */
    private var toldBlocked = false
    private val touchesBlocked: Boolean get() = dark && (darkByButton || !prefs.touchpadWhileScreenOff)

    fun sync() {
        val running = host.sessionRunning
        if (running != following) follow(running)
        if (PrivilegedClient.isReady != helperReady) onHelperChanged(!helperReady)

        if (host.glassesThere) {
            if (!glassesPresent) buttonGivenBack = false
            glassesPresent = true
            absenceTimed = false
            handler.removeCallbacks(glassesAway)
        } else if (glassesPresent && !absenceTimed) {
            absenceTimed = true
            handler.postDelayed(glassesAway, GLASSES_AWAY_MS)
        }

        val live = running && glassesPresent
        if (dark && !live) setDark(false)
        hold(awakeLock, live)
        hold(pocketDarkness, live && prefs.pocketLock && !helperReady)
        watchPocket(live && prefs.pocketLock)
        syncButton(live)
        syncWay()
        // On the way to 3D and back the glasses change their rate, and the phone has to go along.
        if (black.shown) black.show(takeTouches = touchesBlocked, rate = host.glassesRate)
        tellBlocked()
        if (live && !litPaceAsked) {
            litPaceAsked = true
            handler.postDelayed(litPaceCheck, LIT_PACE_DELAY_MS)
        }
    }

    private fun follow(running: Boolean) {
        following = running
        if (running) {
            slept = false
            buttonGivenBack = false
            refused = false
            litPace = null
            litPaceAsked = false
            weighedRate = 0
            SessionLog.begin(app)
            displays.registerDisplayListener(phoneDisplay, handler)
            val filter = IntentFilter(Intent.ACTION_SCREEN_OFF)
            if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(screenOff, filter, Context.RECEIVER_NOT_EXPORTED)
            else app.registerReceiver(screenOff, filter)
        } else {
            displays.unregisterDisplayListener(phoneDisplay)
            app.unregisterReceiver(screenOff)
            handler.removeCallbacks(litPaceCheck)
            handler.removeCallbacks(stateCheck)
            stateCheckDue = false
            pace.cancel()
            SessionLog.end(app)
        }
    }

    private fun tellBlocked() {
        val blocked = touchesBlocked
        if (blocked == toldBlocked) return
        toldBlocked = blocked
        if (black.shown) black.show(takeTouches = blocked, rate = host.glassesRate)
        // The rule for touches was changed in the settings while the phone is dark.
        if (dark && !darkByButton && buttonArmed) PrivilegedClient.async(Unit, { it.lockTouch(blocked) })
        host.onTouchesBlocked(blocked)
    }

    private fun changed() {
        tellBlocked()
        host.onPanelChanged()
    }

    // ------------------------------------------------------------ dark and lit

    private var lastSwitch = 0L

    fun toggle() = setDark(!dark)

    /** Darkens the phone, or lights it, for a button on a screen or a gesture. */
    fun setDark(on: Boolean) {
        if (on == dark) return
        if (on && !(host.sessionRunning && host.glassesThere)) {
            host.showMessage("Сначала подключите очки.")
            return
        }
        lastSwitch = SystemClock.uptimeMillis()
        if (on) darken() else light()
    }

    private fun darken() {
        slept = false
        pace.cancel()
        dark = true
        darkByButton = false
        fakedDark = !helperReady
        if (helperReady) {
            if (wayNow == DarkWay.BLACK) showBlack()
            syncWay()
            // Only with the button in our hands: it is the one way to light a phone that feels nothing.
            val deaf = touchesBlocked && buttonArmed
            PrivilegedClient.async(false, {
                it.setPhonePanelPower(false).also { ok -> if (ok && deaf) it.lockTouch(true) }
            }) { ok ->
                if (dark && helperReady) if (ok) afterDark() else onPanelRefused()
            }
        }
        changed()
    }

    private fun light() {
        forgetDark()
        PrivilegedClient.async(false, { it.setPhonePanelPower(true) }) { ok ->
            if (!ok && helperReady) {
                SessionLog.add("панель не включается")
                host.showMessage(LIGHT_BY_BUTTON)
            }
        }
        changed()
    }

    private fun forgetDark() {
        dark = false
        darkByButton = false
        fakedDark = false
        trial = false
        black.hide()
        pace.cancel()
        handler.removeCallbacks(darkCheck)
        handler.removeCallbacks(blackPaceCheck)
        syncWay()
    }

    private fun showBlack() {
        fakedDark = !black.show(takeTouches = touchesBlocked, rate = host.glassesRate)
    }

    /** The panel cannot be powered down on this phone after all: black has to do. */
    private fun onPanelRefused() {
        if (!refused) SessionLog.add("панель не выключается: остаётся чёрный экран")
        refused = true
        showBlack()
        syncWay()
        PrivilegedClient.async(false, { it.setPhonePanelPower(false) })
        changed()
    }

    // ------------------------------------------------------------ which way of being dark

    /** The panel did not switch off, or took the glasses along. */
    private var refused = false

    /** Black is being tried out against the panel without power. */
    private var trial = false
    private var toldPowered = false
    private var litPace: FramePace? = null
    private var litPaceAsked = false

    /** The rate for which the panel without power was measured in this session. */
    private var weighedRate = 0

    private val rate: Int get() = host.glassesRate.roundToInt()
    private val rememberedWay: DarkWay? get() = DarkWays(prefs.darkWays).get(Build.DISPLAY, rate)
    private val wayNow: DarkWay
        get() = if (refused || trial || (rememberedWay == DarkWay.BLACK && black.possible)) DarkWay.BLACK else DarkWay.OFF

    /** The helper answers the button by itself, so it has to know the way beforehand. */
    private fun syncWay() {
        val powered = wayNow == DarkWay.BLACK
        if (!helperReady || powered == toldPowered) return
        toldPowered = powered
        // The panel is about to get its power back: something has to be in front of it.
        if (powered && dark && !black.shown) showBlack()
        PrivilegedClient.async(Unit, { it.keepPanelPowered(powered) })
    }

    private fun remember(way: DarkWay) {
        prefs.darkWays = DarkWays(prefs.darkWays).with(Build.DISPLAY, rate, way).text
        SessionLog.add("решено для $rate Гц: ${if (way == DarkWay.OFF) "панель выключается" else "чёрный экран, панель под питанием"}")
    }

    private val litPaceCheck = Runnable {
        if (dark || !host.sessionRunning || !host.glassesThere) return@Runnable
        pace.start { measured ->
            litPace = measured
            SessionLog.add("такт, телефон светится: ${measured?.line ?: "кадров почти нет"}; очки $rate Гц")
        }
    }

    private fun afterDark() {
        handler.removeCallbacks(darkCheck)
        handler.postDelayed(darkCheck, DARK_CHECK_DELAY_MS)
    }

    private val darkCheck = Runnable {
        ask({ it.panelReport() }) { text ->
            val report = PanelReport.parse(text)
            SessionLog.add("панели: ${report.line}")
            SessionLog.notePaceInTheDark()
            when {
                !dark || !report.awake -> {}
                report.glassesDark && wayNow == DarkWay.OFF -> {
                    SessionLog.add("вместе с телефоном погасли очки: панель больше не выключается")
                    remember(DarkWay.BLACK)
                    refused = true
                    showBlack()
                    syncWay()
                    changed()
                }
                wayNow == DarkWay.OFF && rememberedWay == null && weighedRate != rate -> weighOff()
            }
        }
    }

    private fun weighOff() = pace.start { off ->
        SessionLog.add("такт, панель выключена: ${off?.line ?: "кадров почти нет"}")
        if (off == null) return@start
        ask({ it.exec("dumpsys SurfaceFlinger --events | grep -c ', synthetic'") }) { count ->
            if (!dark || wayNow != DarkWay.OFF) return@ask
            weighedRate = rate
            val synthetic = (count.trim().toIntOrNull() ?: 0) > 0
            val slow = DarkWays.tooSlow(synthetic, off, litPace, frameMs = 1000.0 / rate.coerceAtLeast(1))
            SessionLog.add("такт задаёт ${if (synthetic) "таймер Android" else "экран"}; для очков ${if (slow) "слишком редко" else "хватает"}")
            when {
                !slow -> remember(DarkWay.OFF)
                black.show(takeTouches = touchesBlocked, rate = host.glassesRate) -> {
                    // Black is up before the panel is: nobody sees the change.
                    trial = true
                    offPace = off
                    syncWay()
                    handler.postDelayed(blackPaceCheck, BLACK_SETTLE_MS)
                }
                else -> SessionLog.add("чёрный экран показать нельзя: нет права рисовать поверх других приложений")
            }
        }
    }

    private var offPace: FramePace? = null
    private val blackPaceCheck = Runnable {
        pace.start { measured ->
            SessionLog.add("такт, чёрный экран: ${measured?.line ?: "кадров почти нет"}")
            val off = offPace
            val better = measured != null && off != null && DarkWays.better(measured, off)
            trial = false
            remember(if (better) DarkWay.BLACK else DarkWay.OFF)
            if (!better) {
                syncWay()
                PrivilegedClient.async(false, { it.setPhonePanelPower(false) }) { if (dark && wayNow == DarkWay.OFF) black.hide() }
            }
        }
    }

    private fun ask(question: (IPrivilegedService) -> String, answer: (String) -> Unit) {
        questions.execute {
            val text = PrivilegedClient.call("", question)
            handler.post { answer(text) }
        }
    }

    // ------------------------------------------------------------ the lock button

    /** A press of the lock button darkens the phone and lights it again, and can be counted on. */
    val buttonWorks: Boolean get() = buttonArmed && !buttonOnlyCaught
    private var buttonArmed = false

    /** Android still sleeps on every press and is woken up again, which is only done a few times. */
    private var buttonOnlyCaught = false
    private var keyEvents: KeyEvents? = null

    /**
     * The helper let go of the button by itself: five quick presses, a panel that would not light.
     * It stays Android's until the phone has slept, or the glasses are plugged in anew.
     */
    private var buttonGivenBack = false

    private fun syncButton(live: Boolean) {
        val want = live && prefs.lockButton && helperReady && !buttonGivenBack
        if (want && !buttonArmed) {
            buttonArmed = true
            // The app's own replacement of the setting ends where the helper takes over.
            PowerButtonSetting.restore(app, prefs)
            val settingAllowed = PowerButtonSetting.usable(app)
            if (settingAllowed) PowerButtonSetting.expect(app, prefs)
            val events = KeyEvents()
            keyEvents = events
            PrivilegedClient.async(Unit, { it.startPowerKey(events, settingAllowed) })
        } else if (!want && buttonArmed) {
            buttonArmed = false
            PrivilegedClient.async(Unit, { it.stopPowerKey(if (live) "switched off" else "no session or no glasses") })
        }
        if (helperReady) return
        // While the helper is only being started again it will see to the button in a moment.
        if (!live || !prefs.lockButton) PowerButtonSetting.restore(app, prefs)
        else if (PrivilegedClient.state != PrivilegedClient.State.STARTING) PowerButtonSetting.setAside(app, prefs)
    }

    private inner class KeyEvents : IPowerKeyListener.Stub() {
        override fun onPowerKey(event: String, dark: Boolean, text: String) {
            handler.post { onKey(this, event, dark, text) }
        }
    }

    private fun onKey(source: KeyEvents, event: String, nowDark: Boolean, text: String) {
        SessionLog.add("кнопка, $event: $text")
        if (source !== keyEvents) return
        when (event) {
            PowerKey.PANEL -> onPanelByButton(nowDark)
            PowerKey.PANEL_FAILED -> if (following) {
                dark = true
                darkByButton = true
                onPanelRefused()
            }
            PowerKey.ASLEEP -> onAsleep()
            PowerKey.AWAKE -> onAwake()
            PowerKey.ARMED -> {
                buttonOnlyCaught = text.startsWith("way=${PowerKey.Way.CATCH}")
                // Only this way leaves something behind that would have to be put back.
                if (!text.startsWith("way=${PowerKey.Way.SETTING}")) PowerButtonSetting.forget(app, prefs)
            }
            PowerKey.LEAK -> if (PowerButtonSetting.usable(app)) PowerButtonSetting.expect(app, prefs)
            PowerKey.RELEASED -> {
                PowerButtonSetting.forget(app, prefs)
                if (buttonArmed) {
                    buttonGivenBack = true
                    // Dark without its button, and maybe deaf: nothing at hand would light it.
                    if (dark) setDark(false)
                }
                buttonArmed = false
                if (text.startsWith(PowerKey.STAYED_DARK)) host.showMessage(LIGHT_BY_BUTTON)
            }
        }
    }

    private fun onPanelByButton(nowDark: Boolean) {
        lastSwitch = SystemClock.uptimeMillis()
        if (nowDark) {
            // The session ended in the same moment: the helper is lighting the panel already.
            if (!following) return
            slept = false
            pace.cancel()
            dark = true
            darkByButton = true
            if (wayNow == DarkWay.BLACK) {
                showBlack()
            } else if (toldPowered) {
                // Black was to be had when the helper was told to leave the panel its power.
                syncWay()
                PrivilegedClient.async(false, { it.setPhonePanelPower(false) })
            }
            afterDark()
            changed()
        } else if (dark) {
            forgetDark()
            changed()
        }
    }

    // ------------------------------------------------------------ the phone falls asleep

    private var slept = false
    private var stateCheckDue = false

    /** Android switched the screen off for good, and will light it by itself when it wakes up. */
    private fun onAsleep() {
        if (slept) return
        slept = true
        SessionLog.add("телефон уснул")
        // The helper's button sees to that by itself, and may be about to darken the panel anew.
        if (!buttonArmed) PrivilegedClient.async(Unit, { it.forgetPhonePanelOff() })
        if (!dark) return
        forgetDark()
        changed()
    }

    private fun onAwake() {
        if (!slept) return
        slept = false
        buttonGivenBack = false
        SessionLog.add("телефон проснулся")
        sync()
    }

    /**
     * ACTION_SCREEN_OFF is only sent when everything sleeps, and windows on the glasses are kept
     * awake on their own. So the phone's display itself is watched; the broadcast is a second source.
     */
    private val phoneDisplay = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}

        override fun onDisplayRemoved(displayId: Int) {}

        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) checkSoon()
        }
    }

    private fun checkSoon(delay: Long = STATE_DELAY_MS) {
        if (stateCheckDue) return
        stateCheckDue = true
        // Our own switching may show up here as well: wait until it is over.
        val settled = lastSwitch + OWN_SWITCH_MS - SystemClock.uptimeMillis()
        handler.postDelayed(stateCheck, settled.coerceIn(delay, OWN_SWITCH_MS))
    }

    private val screenOff = object : BroadcastReceiver() {
        // It can come late, when the phone has been woken up again already.
        override fun onReceive(context: Context, intent: Intent) = if (phoneLit) checkSoon(OWN_SWITCH_MS) else onAsleep()
    }

    private val stateCheck = Runnable {
        stateCheckDue = false
        when {
            phoneLit -> onAwake()
            slept -> {}
            // Dark because it is in a pocket, not because it sleeps.
            pocketDarkness?.isHeld == true && power.isInteractive -> {}
            // Some phones only offer a way to power the panel down that Android itself knows of.
            helperReady && dark -> ask({ it.panelReport() }) { text ->
                if (!phoneLit && !PanelReport.parse(text).awake) onAsleep()
            }
            else -> onAsleep()
        }
    }

    private val phoneLit: Boolean get() = displays.getDisplay(Display.DEFAULT_DISPLAY)?.state == Display.STATE_ON

    // ------------------------------------------------------------ the helper comes and goes

    /** The helper died with the panel dark, and Android does not know about it. */
    private var lightWhenBack = false
    private val stillDark = Runnable {
        if (lightWhenBack) host.showMessage(ACCESS_GONE)
    }

    private fun onHelperChanged(ready: Boolean) {
        helperReady = ready
        if (ready) {
            handler.removeCallbacks(stillDark)
            toldPowered = false
            if (lightWhenBack) {
                lightWhenBack = false
                SessionLog.add("служебный процесс вернулся: экран телефона включён")
                PrivilegedClient.async(false, { it.setPhonePanelPower(true) })
            }
            // Dark without the helper means a black app only; now the panel can follow.
            if (dark) darken()
            return
        }
        // Its hold on the button and on the touchscreen went with it.
        buttonArmed = false
        keyEvents = null
        buttonGivenBack = false
        PowerButtonSetting.restore(app, prefs)
        if (!dark || fakedDark) return
        lightWhenBack = wayNow == DarkWay.OFF
        SessionLog.add("служебный процесс остановился при тёмном экране")
        forgetDark()
        if (lightWhenBack) {
            PrivilegedClient.ensureStarted(force = true)
            handler.postDelayed(stillDark, STILL_DARK_MS)
        }
        changed()
    }

    // ------------------------------------------------------------ staying awake

    /** Keeps the phone and the glasses, which Android puts to sleep together, from timing out. */
    @Suppress("DEPRECATION")
    private val awakeLock: PowerManager.WakeLock? =
        power.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "unrealvision:glasses").apply { setReferenceCounted(false) }

    /**
     * For phones without the helper: held to something, or in a pocket, only the phone's own panel
     * goes dark, and pressing the button there lights it instead of putting everything to sleep.
     */
    private val pocketDarkness: PowerManager.WakeLock? =
        if (!power.isWakeLockLevelSupported(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK)) null
        else power.newWakeLock(PowerManager.PROXIMITY_SCREEN_OFF_WAKE_LOCK, "unrealvision:pocket").apply { setReferenceCounted(false) }

    /** Held for as long as the session lasts, however long that is; the process takes it along. */
    @SuppressLint("WakelockTimeout", "Wakelock")
    private fun hold(lock: PowerManager.WakeLock?, on: Boolean) {
        if (lock == null || lock.isHeld == on) return
        try {
            if (on) lock.acquire()
            // Still in the pocket: stays dark until it is taken out.
            else lock.release(if (lock === pocketDarkness) PowerManager.RELEASE_FLAG_WAIT_FOR_NO_PROXIMITY else 0)
        } catch (t: Throwable) {
            SessionLog.fail("удержание экрана", t)
        }
    }

    // ------------------------------------------------------------ the pocket

    private val sensors = app.getSystemService(SensorManager::class.java)
    private var watchingPocket = false
    private val pocketGate = PocketGate()
    private val pocketEngage = Runnable { if (watchingPocket) setPocketLocked(pocketGate.covered) }
    private val proximity = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val near = event.values[0] < minOf(event.sensor.maximumRange, NEAR_CM)
            if (!watchingPocket) return
            val delay = pocketGate.sample(near) ?: return
            handler.removeCallbacks(pocketEngage)
            if (near != pocketLocked) handler.postDelayed(pocketEngage, delay)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private fun watchPocket(want: Boolean) {
        if (want == watchingPocket) return
        if (want) {
            val sensor = sensors?.getDefaultSensor(Sensor.TYPE_PROXIMITY) ?: return
            watchingPocket = sensors.registerListener(proximity, sensor, SensorManager.SENSOR_DELAY_NORMAL, handler)
        } else {
            watchingPocket = false
            sensors?.unregisterListener(proximity)
            pocketGate.reset()
            handler.removeCallbacks(pocketEngage)
            setPocketLocked(false)
        }
    }

    private fun setPocketLocked(locked: Boolean) {
        if (pocketLocked == locked) return
        pocketLocked = locked
        if (watchingPocket) host.haptic(locked)
        host.onPanelChanged()
    }

    private companion object {
        const val LIGHT_BY_BUTTON = "Экран телефона включается кнопкой блокировки. Иногда не сразу."
        const val ACCESS_GONE = "Доступ прервался, возобновляю. Экран телефона включается кнопкой блокировки."
        const val GLASSES_AWAY_MS = 6_000L
        const val LIT_PACE_DELAY_MS = 6_000L
        const val DARK_CHECK_DELAY_MS = 900L
        const val BLACK_SETTLE_MS = 1_200L
        const val OWN_SWITCH_MS = 1_000L
        const val STATE_DELAY_MS = 100L
        const val STILL_DARK_MS = 8_000L
        const val NEAR_CM = 5f
    }
}
