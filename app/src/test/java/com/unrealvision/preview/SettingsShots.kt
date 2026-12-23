package com.unrealvision.preview

import android.hardware.display.DisplayManager
import android.view.Display
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.ScrollView
import com.unrealvision.Scenery
import com.unrealvision.core.input.ConnectedDevice
import com.unrealvision.core.input.NodeKind
import com.unrealvision.core.input.PointerArbiter
import com.unrealvision.phone.SettingsActivity
import com.unrealvision.session.InputDevices
import com.unrealvision.session.VisionSession
import com.unrealvision.shell.HomeView
import com.unrealvision.ui.PhonePage
import com.unrealvision.ui.SettingsPanel
import com.unrealvision.ui.Slider
import com.unrealvision.ui.settings.SettingsPage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The settings on the phone and on the glasses, page by page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class SettingsShots : Stage() {
    /** [page] of the phone's settings, [down] dp further down, after [act]. */
    private fun page(name: String, page: SettingsPage?, down: Int = 0, scale: Float = 1f, act: (SettingsActivity) -> Unit = {}) {
        RuntimeEnvironment.setFontScale(scale)
        phone(name, SettingsActivity::class.java) { activity ->
            activity as SettingsActivity
            if (page != null) activity.open(page)
            idle(1200)
            // The surroundings are painted on a thread of their own, in real time.
            Thread.sleep(if (page == SettingsPage.VIEW) 1500 else 0)
            act(activity)
            if (down != 0) all(front(activity)).first { it is ScrollView }.scrollTo(0, (down * activity.resources.displayMetrics.density).toInt())
        }
    }

    private fun front(activity: SettingsActivity): View = all(activity.window.decorView).last { it is PhonePage && !it.leaving }

    private fun type(root: View, text: String) = (all(root).first { it is EditText && it.isShown } as EditText).setText(text)

    @Test fun list() = page("s-list", null)

    @Test @Config(qualifiers = "w411dp-h914dp-night-xxhdpi") fun listNight() = page("s-list-night", null)

    @Test fun search() = page("s-search", null) { type(front(it), "мелко") }

    @Test fun searchNothing() = page("s-search-nothing", null) { type(front(it), "ъъъ") }

    @Test fun view() = page("s-view", SettingsPage.VIEW)

    @Test fun viewDown() = page("s-view-down", SettingsPage.VIEW, down = 900)

    @Test @Config(qualifiers = "w411dp-h914dp-night-xxhdpi") fun viewNight() = page("s-view-night", SettingsPage.VIEW)

    @Test fun desk() = page("s-desk", SettingsPage.DESK)

    @Test fun control() = page("s-control", SettingsPage.CONTROL)

    @Test @Config(qualifiers = "w411dp-h914dp-night-xxhdpi") fun controlNight() = page("s-control-night", SettingsPage.CONTROL)

    @Test fun touchpad() = page("s-touchpad", SettingsPage.TOUCHPAD)

    @Test fun mouse() = page("s-mouse", SettingsPage.MOUSE)

    @Test fun shortcuts() = page("s-shortcuts", SettingsPage.SHORTCUTS)

    @Test fun pad() = page("s-pad", SettingsPage.GAMEPAD)

    @Test fun head() = page("s-head", SettingsPage.HEAD)

    @Test fun buttons() = page("s-buttons", SettingsPage.BUTTONS)

    @Test fun voice() = page("s-voice", SettingsPage.VOICE)

    @Test fun phonePage() = page("s-phone", SettingsPage.PHONE)

    @Test fun system() = page("s-system", SettingsPage.SYSTEM) { all(front(it)).first { v -> v.contentDescription == "Вернуть обычные настройки" }.performClick() }

    @Test fun glassesPage() = page("s-glasses", SettingsPage.GLASSES)

    @Test fun trouble() = page("s-trouble", SettingsPage.TROUBLE)

    @Test fun about() = page("s-about", SettingsPage.ABOUT)

    @Test fun more() = page("s-more", SettingsPage.MORE)

    @Test fun moreDown() = page("s-more-down", SettingsPage.MORE, down = 800)

    @Test fun moreEnd() = page("s-more-end", SettingsPage.MORE, down = 9000)

    @Test fun pointer() = page("s-pointer", SettingsPage.POINTER)

    @Test fun direct() {
        VisionSession.init(RuntimeEnvironment.getApplication())
        VisionSession.prefs.directApps = setOf("com.netflix.mediaclient", "ru.bank")
        page("s-direct", SettingsPage.DIRECT)
        VisionSession.prefs.directApps = emptySet()
    }

    // ---- in use

    private val connected = listOf(
        ConnectedDevice(NodeKind.MOUSE, "MX Master 3", taken = true), ConnectedDevice(NodeKind.KEYBOARD, "Keychron K3", taken = false),
        ConnectedDevice(NodeKind.GAMEPAD, "Xbox Wireless Controller", taken = true),
    )

    private fun connect(devices: List<ConnectedDevice>) {
        VisionSession.init(RuntimeEnvironment.getApplication())
        InputDevices::class.java.getDeclaredField("devices").also { it.isAccessible = true }.set(VisionSession.devices, devices)
    }

    @Test fun connected() {
        connect(connected)
        set("active", true)
        set("glassesDisplay", RuntimeEnvironment.getApplication().getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
        val arbiter = VisionSession::class.java.getDeclaredField("arbiter").also { it.isAccessible = true }.get(VisionSession) as PointerArbiter
        arbiter.moved(PointerArbiter.Source.MOUSE, 1)
        InputDevices::class.java.getDeclaredField("live").also { it.isAccessible = true }.set(VisionSession.devices, true)
        page("s-connected", SettingsPage.CONTROL)
        InputDevices::class.java.getDeclaredField("live").also { it.isAccessible = true }.set(VisionSession.devices, false)
        set("active", false)
        set("glassesDisplay", null)
        connect(emptyList())
    }

    private fun touch(view: View, action: Int, x: Float, y: Float, at: Long) {
        val event = MotionEvent.obtain(0, at, action, x, y, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    /** Held by a finger: a slider with the value over its knob. */
    @Test fun held() = page("s-held", SettingsPage.MORE, down = 500) { activity ->
        activity.window.decorView.postDelayed({
            val slider = all(front(activity)).first { it is Slider && it.contentDescription == "Поле зрения очков" }
            touch(slider, MotionEvent.ACTION_DOWN, slider.width * 0.4f, slider.height / 2f, 0)
            for (i in 1..10) touch(slider, MotionEvent.ACTION_MOVE, slider.width * (0.4f + 0.03f * i), slider.height / 2f, i * 16L)
        }, 300)
    }

    /** A list that opened out of its row, where the choices do not fit side by side. */
    @Test @Config(qualifiers = "w360dp-h740dp-xxhdpi") fun opened() = page("s-opened", SettingsPage.MORE, scale = 1.3f) { activity ->
        all(front(activity)).first { it.contentDescription == "Частота" }.performClick()
    }

    @Test fun choosing() {
        for (ms in listOf(60L, 140L, 260L)) flying(ms)
    }

    /** The ring on its way from one card to another, [ms] after the click. */
    private fun flying(ms: Long) {
        page("s-flying-$ms", SettingsPage.VIEW) { activity ->
            activity.window.decorView.postDelayed({ all(front(activity)).first { it.contentDescription == "Кинозал" }.performClick() }, 1000 - ms)
        }
        VisionSession.prefs.windowSize = 1f
    }

    // ---- narrow, large type, lying on its side

    @Test @Config(qualifiers = "w360dp-h740dp-xxhdpi") fun smallList() = page("s-small-list", null, scale = 1.3f)

    @Test @Config(qualifiers = "w360dp-h740dp-xxhdpi") fun smallView() = page("s-small-view", SettingsPage.VIEW, scale = 1.3f)

    @Test @Config(qualifiers = "w360dp-h740dp-xxhdpi") fun smallViewDown() = page("s-small-view-down", SettingsPage.VIEW, down = 900, scale = 1.3f)

    @Test @Config(qualifiers = "w360dp-h740dp-xxhdpi") fun smallControl() = page("s-small-control", SettingsPage.CONTROL, scale = 1.3f)

    @Test @Config(qualifiers = "w360dp-h740dp-xxhdpi") fun smallMore() = page("s-small-more", SettingsPage.MORE, scale = 1.3f)

    @Test @Config(qualifiers = "w360dp-h740dp-xxhdpi") fun smallShortcuts() = page("s-small-shortcuts", SettingsPage.SHORTCUTS, scale = 1.3f)

    @Test @Config(qualifiers = "w914dp-h411dp-land-xxhdpi") fun wideView() = page("s-wide-view", SettingsPage.VIEW)

    @Test @Config(qualifiers = "w914dp-h411dp-land-xxhdpi") fun wideControl() = page("s-wide-control", SettingsPage.CONTROL)

    // ---- the glasses

    private fun panel(
        name: String, page: SettingsPage, scenery: Scenery = Scenery.ROOM, open: List<String> = emptyList(), act: (SettingsPanel) -> Unit = {},
    ) = glasses(name, open, scenery) { scene ->
        VisionSession.openHome(HomeView.Tab.SETTINGS)
        idle(600)
        val panel = all(scene).first { it is SettingsPanel } as SettingsPanel
        val topic = generateSequence(page) { it.parent }.toList().reversed()
        all(panel).first { it.isClickable && it.contentDescription == topic[0].title }.performClick()
        for (next in topic.drop(1)) panel.open(next)
        act(panel)
        idle(1200)
    }

    @Test @Config(qualifiers = "w1920dp-h1080dp-land-mdpi") fun glassView() = panel("set-view", SettingsPage.VIEW)

    @Test @Config(qualifiers = "w1920dp-h1080dp-land-mdpi") fun glassViewDusk() = panel("set-view-dusk", SettingsPage.VIEW, Scenery.DUSK)

    /** Before a white page and in bright surroundings, where the least is to be read. */
    @Test @Config(qualifiers = "w1920dp-h1080dp-land-mdpi") fun glassWhite() = panel("set-white", SettingsPage.VIEW, Scenery.STUDIO, listOf("notes", "browser", "mail"))

    @Test @Config(qualifiers = "w1920dp-h1080dp-land-mdpi") fun glassWhiteRows() =
        panel("set-white-rows", SettingsPage.MORE, Scenery.STUDIO, listOf("notes", "browser", "mail"))

    @Test @Config(qualifiers = "w1920dp-h1080dp-land-mdpi") fun glassDesk() = panel("set-desk", SettingsPage.DESK)

    @Test @Config(qualifiers = "w1920dp-h1080dp-land-mdpi") fun glassScreens() = panel("set-screens", SettingsPage.SCREENS)

    @Test @Config(qualifiers = "w1920dp-h1080dp-land-mdpi") fun glassControl() = panel("set-control", SettingsPage.CONTROL)

    @Test @Config(qualifiers = "w1920dp-h1080dp-land-mdpi") fun glassTouchpad() = panel("set-touchpad", SettingsPage.TOUCHPAD)

    @Test @Config(qualifiers = "w1920dp-h1080dp-land-mdpi") fun glassPad() = panel("set-pad", SettingsPage.GAMEPAD)

    @Test @Config(qualifiers = "w1920dp-h1080dp-land-mdpi") fun glassHead() = panel("set-head", SettingsPage.HEAD)

    @Test @Config(qualifiers = "w1920dp-h1080dp-land-mdpi") fun glassTrouble() = panel("set-trouble", SettingsPage.TROUBLE)

    @Test @Config(qualifiers = "w1920dp-h1080dp-land-mdpi") fun glassMore() = panel("set-more", SettingsPage.MORE)

    @Test @Config(qualifiers = "w1920dp-h1080dp-land-mdpi") fun glassSearch() = panel("set-search", SettingsPage.VIEW) { type(it, "дёргается") }
}
