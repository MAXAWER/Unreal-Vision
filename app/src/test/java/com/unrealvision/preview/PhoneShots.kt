package com.unrealvision.preview

import android.app.Activity
import android.content.Context
import android.os.Binder
import android.view.Display
import android.view.View
import com.unrealvision.Scenery
import com.unrealvision.adb.AccessLog
import com.unrealvision.adb.Pairing
import com.unrealvision.core.desk.DeskPreset
import com.unrealvision.core.desk.SavedWindow
import com.unrealvision.core.desk.Workspace
import com.unrealvision.core.start.Grant
import com.unrealvision.phone.AccessSetupActivity
import com.unrealvision.phone.ControllerActivity
import com.unrealvision.phone.DeskPicture
import com.unrealvision.phone.MainActivity
import com.unrealvision.phone.PcActivity
import com.unrealvision.phone.SavedDesk
import com.unrealvision.phone.ScreensActivity
import com.unrealvision.phone.SetupActivity
import com.unrealvision.phone.TouchpadView
import com.unrealvision.phone.VrPlayerActivity
import com.unrealvision.privileged.IPrivilegedService
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.scene.VdWindow
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppRepository
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.lang.reflect.Proxy

/** The phone outside of the settings, in the states it can be in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhoneShots : Stage() {
    private val app: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun begin() {
        // What moved when the last picture was taken moves no more, and its clock is gone.
        val motion = com.unrealvision.ui.Motion
        (motion::class.java.getDeclaredField("moving").also { it.isAccessible = true }.get(motion) as ArrayList<*>).clear()
        motion::class.java.getDeclaredField("running").also { it.isAccessible = true }.set(motion, false)
        VisionSession.init(app)
        VisionSession.prefs.grantsGiven = Grant.remember("", Grant.entries)
        access(PrivilegedClient.State.UNPAIRED)
        glasses(false)
    }

    @After
    fun end() {
        set("active", false)
        glasses(false)
        // Lets go of this test's phone, while there is one.
        VisionSession::class.java.getDeclaredMethod("syncHelpers").also { it.isAccessible = true }.invoke(VisionSession)
        VisionSession.windows.change { clear() }
        VisionSession.prefs.scenery = Scenery.ROOM
    }

    // ------------------------------------------------------------ how things stand

    private fun client(name: String, value: Any?) =
        PrivilegedClient::class.java.getDeclaredField(name).also { it.isAccessible = true }.set(PrivilegedClient, value)

    private fun access(state: PrivilegedClient.State, error: String? = null) {
        app.getSharedPreferences("privileged", Context.MODE_PRIVATE).edit().putBoolean("paired", state != PrivilegedClient.State.UNPAIRED).commit()
        client("appContext", app)
        val binder = Binder()
        val helper = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(IPrivilegedService::class.java)) { _, method, _ ->
            when (method.returnType) {
                java.lang.Boolean.TYPE -> false
                Integer.TYPE -> 0
                String::class.java -> ""
                List::class.java -> emptyList<String>()
                else -> if (method.name == "asBinder") binder else null
            }
        }
        client("service", if (state == PrivilegedClient.State.READY) helper else null)
        client("state", state)
        client("lastError", error)
        // Nothing is to be looked for while the picture is taken.
        client("starting", true)
    }

    private fun glasses(there: Boolean) = set(
        "glassesDisplay",
        if (there) app.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) else null,
    )

    private fun saved(preset: DeskPreset, vararg names: String) = SavedDesk.file(app).write(
        Workspace(DeskPicture.screensOf(preset), names.mapIndexed { index, it -> SavedWindow("demo.app$index/Main", title = it, width = 1392, height = 784) }, focused = names.size - 1).format(),
    )

    private fun open(vararg names: String) {
        val windows = VisionSession.windows
        windows.setDisplaySize(com.unrealvision.core.Size(1920, 1080))
        for (name in names) {
            val window = VdWindow(windows.windows.size + 1)
            window.title = name
            windows.change { open(window, 0.0) }
        }
    }

    private fun tap(activity: Activity, title: String) {
        val view = all(activity.window.decorView).first {
            it.isShown && it.isClickable && (it.contentDescription?.toString() == title || (it as? android.widget.TextView)?.text?.toString() == title)
        }
        view.performClick()
    }

    // ------------------------------------------------------------ the first page

    private fun main(name: String, setup: (Activity) -> Unit = {}) = phone(name, MainActivity::class.java, setup)

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun mainNew() = main("m-new")

    @Test
    @Config(qualifiers = "w411dp-h914dp-night-xxhdpi")
    fun mainPlugIn() {
        access(PrivilegedClient.State.READY)
        VisionSession.prefs.scenery = Scenery.AURORA
        main("m-plug-in")
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun mainResume() {
        access(PrivilegedClient.State.READY)
        saved(DeskPreset.THREE, "Почта", "Код", "Заметки", "YouTube")
        VisionSession.prefs.scenery = Scenery.DUSK
        glasses(true)
        main("m-resume")
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-night-xxhdpi")
    fun mainRunning() {
        access(PrivilegedClient.State.READY)
        VisionSession.prefs.scenery = Scenery.NIGHT
        VisionSession.prefs.grantsGiven = ""
        glasses(true)
        set("active", true)
        open("Заметки", "Код", "YouTube")
        main("m-running")
    }

    /** The glasses are plugged in: the windows light up and come nearer, the words change, the button rises. */
    @Test
    @Config(qualifiers = "w411dp-h914dp-night-xxhdpi")
    fun mainPlugged() {
        access(PrivilegedClient.State.READY)
        VisionSession.prefs.scenery = Scenery.AURORA
        saved(DeskPreset.TWO, "Код", "YouTube")
        main("m-plugged-end") {
            glasses(true)
            notifySession()
            for (ms in listOf(96L, 96L, 160L)) {
                idle(ms)
                moment += 1
                save(it, "m-plugged-$moment")
            }
        }
    }

    private var moment = 0

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun mainStarting() {
        access(PrivilegedClient.State.STARTING)
        VisionSession.prefs.scenery = Scenery.STUDIO
        main("m-starting")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun mainSmall() {
        access(PrivilegedClient.State.STOPPED, "Телефон не ответил.")
        client("localPortSeen", true)
        main("m-small")
        client("localPortSeen", false)
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp-land-xxhdpi")
    fun mainLandscape() {
        access(PrivilegedClient.State.READY)
        saved(DeskPreset.FOUR, "Код", "YouTube")
        glasses(true)
        main("m-landscape")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-night-xhdpi", fontScale = 1.3f)
    fun mainNoWifi() {
        access(PrivilegedClient.State.STOPPED, "Нужен Wi‑Fi на минуту. Подойдёт любая сеть, даже раздача с другого телефона.")
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.net.ConnectivityManager::class.java)).clearAllNetworks()
        main("m-no-wifi")
    }

    /** The session has just been ended, and its windows would come back. */
    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun mainEnded() {
        access(PrivilegedClient.State.READY)
        saved(DeskPreset.ONE, "Код", "YouTube")
        glasses(true)
        set("active", true)
        open("Код", "YouTube")
        main("m-ended") {
            set("active", false)
            notifySession()
        }
    }

    // ------------------------------------------------------------ the remote

    /** The remote with a session running, and [act] done on it. */
    private fun remote(name: String, vararg windows: String, visits: Int = 1, act: (Activity) -> Unit = {}) {
        access(PrivilegedClient.State.READY)
        AppRepository::class.java.getDeclaredField("apps").also { it.isAccessible = true }.set(AppRepository, entries())
        VisionSession.prefs.remoteVisits = visits
        VisionSession.prefs.lockButtonTold = true
        set("active", true)
        phone(name, ControllerActivity::class.java) {
            // There is no second display here to be found.
            glasses(true)
            open(*windows)
            VisionSession.desktop.showHome(false)
            notifySession()
            idle(400)
            act(it)
        }
    }

    private fun notifySession() = VisionSession::class.java.getDeclaredMethod("notifyChanged").also { it.isAccessible = true }.invoke(VisionSession)

    /** Lays a finger on the pad and leaves it there. */
    private fun touch(activity: Activity, x: Float, y: Float) {
        val pad = all(activity.window.decorView).first { it is TouchpadView }
        val now = android.os.SystemClock.uptimeMillis()
        pad.dispatchTouchEvent(android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, pad.width * x, pad.height * y, 0))
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun remoteFirst() = remote("r-first", "Заметки", "YouTube")

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun remoteTouched() = remote("r-touched", "Заметки", "YouTube", visits = 9) { touch(it, 0.62f, 0.4f) }

    /** However long a finger stays, the light does too. */
    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun remoteHeld() = remote("r-held", "Заметки", "YouTube") {
        val now = android.os.SystemClock.uptimeMillis()
        it.dispatchTouchEvent(android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, 500f, 1200f, 0))
        idle(11_000)
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun remoteResting() = remote("r-resting", "YouTube") { idle(11_000) }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun remoteTip() = remote("r-tip", "YouTube", visits = 9) {
        val card = it::class.java.getDeclaredField("tipShown").also { f -> f.isAccessible = true }.get(it) as com.unrealvision.ui.Appear
        card.on(true)
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun remoteMore() = remote("r-more", "YouTube", visits = 9) { tap(it, "Ещё") }

    /** The sheet on its way up. */
    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun remoteMoreComing() = remote("r-more-end", "YouTube", visits = 9) {
        tap(it, "Ещё")
        idle(112)
        save(it, "r-more-coming")
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun remoteApps() = remote("r-apps", "YouTube", visits = 9) {
        tap(it, "Ещё")
        idle(800)
        tap(it, "Приложения")
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun remoteControls() = remote("r-controls", "YouTube", visits = 9) {
        tap(it, "Ещё")
        idle(800)
        tap(it, "Чем управлять. Тачпад")
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun remoteTyping() = remote("r-typing", "Заметки", visits = 9) {
        tap(it, "Ещё")
        idle(800)
        tap(it, "Клавиатура")
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun remoteDarken() = remote("r-darken", "Заметки", visits = 9) {
        tap(it, "Ещё")
        idle(800)
        tap(it, "Погасить телефон")
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp-land-xxhdpi")
    fun remoteLandscape() = remote("r-landscape", "YouTube")

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun remoteSmall() = remote("r-small", "YouTube") { tap(it, "Ещё") }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun remoteControlsSmall() = remote("r-controls-small", "YouTube", visits = 9) {
        tap(it, "Ещё")
        idle(800)
        tap(it, "Чем управлять. Тачпад")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun remoteTypingSmall() = remote("r-typing-small", "Заметки", visits = 9) {
        tap(it, "Ещё")
        idle(800)
        tap(it, "Клавиатура")
    }

    @Test
    @Config(qualifiers = "w914dp-h411dp-land-xxhdpi")
    fun remoteMoreLandscape() = remote("r-more-landscape", "YouTube", visits = 9) { tap(it, "Ещё") }

    // ------------------------------------------------------------ the set-up

    private fun setup(name: String, developer: Boolean = false, wireless: Boolean = false, act: (Activity) -> Unit = {}) {
        val resolver = app.contentResolver
        android.provider.Settings.Global.putInt(resolver, android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, if (developer) 1 else 0)
        android.provider.Settings.Global.putInt(resolver, "adb_wifi_enabled", if (wireless) 1 else 0)
        phone(name, SetupActivity::class.java, act)
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun setupOne() = setup("s-1")

    @Test
    @Config(qualifiers = "w411dp-h914dp-night-xxhdpi")
    fun setupTwo() = setup("s-2", developer = true)

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun setupThree() = setup("s-3", developer = true, wireless = true) {
        idle(1600)
        tap(it, "Ввести код здесь")
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-night-xxhdpi")
    fun setupFour() {
        access(PrivilegedClient.State.READY)
        VisionSession.prefs.grantsGiven = ""
        setup("s-4", developer = true, wireless = true) { tap(it, "Выбрать самому") }
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun setupWhy() = setup("s-why") { tap(it, "Зачем это?") }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun setupSmall() = setup("s-small")

    @Test
    @Config(qualifiers = "w914dp-h411dp-land-xxhdpi")
    fun setupLandscape() = setup("s-landscape", developer = true)

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun setupCode() = setup("s-code", developer = true, wireless = true)

    @Test
    @Config(qualifiers = "w360dp-h640dp-night-xhdpi", fontScale = 1.3f)
    fun setupCodeSmall() = setup("s-code-small", developer = true, wireless = true) {
        idle(1600)
        tap(it, "Ввести код здесь")
    }

    /** The screen is shared with the settings while the code is being typed: the page is made anew, the digits stay. */
    @Test
    @Config(qualifiers = "w411dp-h440dp-xxhdpi")
    fun setupShared() {
        val resolver = app.contentResolver
        android.provider.Settings.Global.putInt(resolver, android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 1)
        android.provider.Settings.Global.putInt(resolver, "adb_wifi_enabled", 1)
        val before = org.robolectric.Robolectric.buildActivity(SetupActivity::class.java).setup()
        idle()
        tap(before.get(), "Ввести код здесь")
        idle()
        all(before.get().window.decorView).filterIsInstance<android.widget.EditText>().first().setText("482")
        val kept = android.os.Bundle()
        before.saveInstanceState(kept).pause().stop()
        val after = org.robolectric.Robolectric.buildActivity(SetupActivity::class.java).setup(kept)
        idle()
        all(after.get().window.decorView).first { it is android.widget.ScrollView && it.isShown }.scrollTo(0, 100_000)
        save(after.get(), "s-code-shared")
    }

    /** The code was right, and yet the access did not come up. */
    @Test
    @Config(qualifiers = "w411dp-h914dp-night-xxhdpi")
    fun setupFailed() {
        access(PrivilegedClient.State.STOPPED, "Телефон не ответил. Попробуйте ещё раз.")
        val step = Pairing::class.java.getDeclaredField("step").also { it.isAccessible = true }
        step.set(Pairing, Pairing.Step.FAILED)
        setup("s-failed", developer = true, wireless = true)
        step.set(Pairing, Pairing.Step.IDLE)
    }

    // ------------------------------------------------------------ the access

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun accessSmall() {
        access(PrivilegedClient.State.READY)
        phone("a-small", AccessSetupActivity::class.java) { tap(it, "Запуск без Wi‑Fi") }
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun accessWorks() {
        access(PrivilegedClient.State.READY)
        phone("a-works", AccessSetupActivity::class.java)
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-night-xxhdpi")
    fun accessOpen() {
        access(PrivilegedClient.State.STOPPED, "Доступ не включился. Попробуйте ещё раз.")
        AccessLog.add("состояние: отладка по USB вкл, по Wi‑Fi выкл")
        phone("a-open", AccessSetupActivity::class.java) {
            tap(it, "Запуск без Wi‑Fi")
            tap(it, "Журнал")
        }
    }

    // ------------------------------------------------------------ the cinema, the computer, the screens

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun cinema() = phone("c-cinema", VrPlayerActivity::class.java)

    @Test
    @Config(qualifiers = "w411dp-h914dp-night-xxhdpi")
    fun cinemaPlaying() {
        glasses(true)
        playing("c-playing")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun cinemaSmall() = playing("c-playing-small")

    @Test
    @Config(qualifiers = "w914dp-h411dp-land-xxhdpi")
    fun cinemaLandscape() = playing("c-playing-landscape")

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun cinemaFormat() = playing("c-format") { tap(it, "Вид картинки. Само: обычное") }

    private fun playing(name: String, act: (Activity) -> Unit = {}) {
        val playback = com.unrealvision.vr.VrPlayback
        fun put(field: String, value: Any?) = playback::class.java.getDeclaredField(field).also { it.isAccessible = true }.set(playback, value)
        val player = androidx.media3.exoplayer.ExoPlayer::class.java
        put("player", Proxy.newProxyInstance(player.classLoader, arrayOf(player)) { _, method, _ ->
            when (method.name) {
                "getDuration" -> 6_420_000L
                "getCurrentPosition" -> 2_520_000L
                "isPlaying" -> true
                else -> null
            }
        })
        put("title", "Рассвет над перевалом.mkv")
        phone(name, VrPlayerActivity::class.java, act)
        playback.close()
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun computer() = phone("c-computer", PcActivity::class.java) { found(it) }

    @Test
    @Config(qualifiers = "w411dp-h914dp-night-xxhdpi")
    fun computerHelp() = phone("c-computer-help", PcActivity::class.java) {
        found(it)
        tap(it, "Как подключить")
    }

    @Test
    @Config(qualifiers = "w360dp-h640dp-xhdpi", fontScale = 1.3f)
    fun computerAddress() = phone("c-computer-address", PcActivity::class.java) { tap(it, "Ввести адрес") }

    @Test
    @Config(qualifiers = "w360dp-h640dp-night-xhdpi", fontScale = 1.3f)
    fun computerSmall() = phone("c-computer-small", PcActivity::class.java) {
        found(it)
        all(it.window.decorView).first { view -> view is android.widget.ScrollView }.scrollTo(0, 100_000)
    }

    /** The first code was wrong. */
    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun computerCode() {
        val link = com.unrealvision.session.PcLink
        link.onState(com.unrealvision.stream.UvLinkClient.State.PAIRING_WAIT_PIN, com.unrealvision.stream.UvMessages.WRONG_PIN)
        phone("c-computer-code", PcActivity::class.java)
        link.onState(com.unrealvision.stream.UvLinkClient.State.IDLE, null)
    }

    @Suppress("UNCHECKED_CAST")
    private fun found(activity: Activity) {
        val list = PcActivity::class.java.getDeclaredField("found").also { it.isAccessible = true }.get(activity) as MutableMap<String, com.unrealvision.stream.HostInfo>
        list["01"] = com.unrealvision.stream.HostInfo("01", "Домашний ПК", "192.168.1.10")
        list["02"] = com.unrealvision.stream.HostInfo("02", "Ноутбук", "192.168.1.12")
        PcActivity::class.java.getDeclaredMethod("refresh").also { it.isAccessible = true }.invoke(activity)
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun screens() = phone("c-screens", ScreensActivity::class.java)

    /** Chosen before a session, they are kept for it, and the windows that will come back with them. */
    @Test
    @Config(qualifiers = "w411dp-h914dp-night-xxhdpi")
    fun screensBefore() {
        saved(DeskPreset.TWO, "Код", "YouTube")
        phone("c-screens-before", ScreensActivity::class.java) {
            tap(it, "Три")
            tap(it, "Ещё один")
            idle(600)
        }
        val desk = SavedDesk.load(app)!!
        org.junit.Assert.assertEquals(4, desk.screens.size)
        org.junit.Assert.assertEquals(listOf("Код", "YouTube"), desk.windows.map { it.title })
    }
}
