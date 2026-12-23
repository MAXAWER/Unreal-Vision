package com.unrealvision.preview

import android.view.KeyEvent
import com.unrealvision.Scenery
import com.unrealvision.core.desk.DeskPreset
import com.unrealvision.core.desk.Zone
import com.unrealvision.core.workspace.WindowPhase
import com.unrealvision.scene.CursorView
import com.unrealvision.scene.GlassesScene
import com.unrealvision.scene.WindowCover
import com.unrealvision.session.VisionSession
import com.unrealvision.shell.HomeView
import com.unrealvision.shell.LevelSlider
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The shell on the glasses: its panels, menus and messages, the pointer, and what stands in for an app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1920dp-h1080dp-land-mdpi")
class ShellShots : Stage() {
    @Test
    fun controls() = glasses("s-controls", listOf("notes", "youtube", "code"), Scenery.AURORA) { VisionSession.desktop.toggleControls() }

    /** Before a white page, with things switched on and the end asked for. */
    @Test
    fun controlsWhite() {
        VisionSession.init(org.robolectric.RuntimeEnvironment.getApplication())
        VisionSession.prefs.stereoDepth = true
        VisionSession.prefs.windowSize = 1.25f
        glasses("s-controls-white", listOf("notes", "youtube"), Scenery.DUSK, DeskPreset.TWO, late = { click(it, "Закончить") }) {
            VisionSession.desktop.toggleControls()
        }
        VisionSession.prefs.stereoDepth = false
        VisionSession.prefs.windowSize = 1f
    }

    /** A window that stands free. */
    @Test
    fun menuFree() = glasses("s-menu-free", listOf("notes", "youtube", "code"), Scenery.NIGHT) { VisionSession.desktop.openWindowMenu(window("youtube")) }

    /** One of two on a screen, with another screen beside it. */
    @Test
    fun menuScreen() = glasses("s-menu-screen", listOf("notes", "browser"), Scenery.NIGHT, DeskPreset.TWO) {
        VisionSession.desktop.setZone(window("browser"), Zone.LEFT)
        VisionSession.desktop.keepInDock("demo.browser", true)
        VisionSession.desktop.openWindowMenu(window("browser"))
    }

    /** The middle one of a row of three, the pointer on what makes it larger. */
    @Test
    fun menuOfScreenThree() = glasses("s-menu-of-three", listOf("notes", "browser", "photos"), Scenery.DUSK, DeskPreset.THREE, late = {
        val before = VisionSession.windows.desk.screens.sortedBy { it.yaw }
        click(it, "Больше")
        val after = VisionSession.windows.desk.screens.sortedBy { it.yaw }
        check(after[1].zoom > 1.1 && after[1].yaw == before[1].yaw && after[2].yaw > before[2].yaw && after[0].yaw < before[0].yaw) { "$after" }
    }) {
        VisionSession.desktop.openScreenMenu(VisionSession.windows.desk.screens.sortedBy { it.yaw }[1].id)
    }

    /** «Очень крупные» buttons, and more windows than the dock has room for. */
    private fun large(name: String, open: List<String>, setup: () -> Unit) {
        glasses(name, open, Scenery.DUSK) {
            VisionSession.prefs.uiScale = 1.4f
            setup()
        }
        VisionSession.prefs.uiScale = 1f
    }

    @Test
    fun largeControls() = large("s-large-controls", listOf("notes", "youtube")) { VisionSession.desktop.toggleControls() }

    @Test
    fun largeMenu() = large("s-large-menu", listOf("notes", "youtube")) { VisionSession.desktop.openWindowMenu(window("notes")) }

    @Test
    fun largeHome() = large("s-large-home", listOf("notes", "youtube")) { VisionSession.desktop.showHome(true) }

    @Test
    fun crowd() = glasses("s-crowd", apps.filter { it.id != "calendar" }.take(20).map { it.id }, Scenery.NIGHT) { VisionSession.desktop.showHome(true) }

    /** What 3D leads to, halfway there and then there. */
    private fun video(ms: Long) = glasses("s-menu-3d-$ms", listOf("notes", "youtube", "code"), Scenery.DUSK, late = {
        click(it, "3D", ms)
    }) { VisionSession.desktop.openWindowMenu(window("youtube")) }

    @Test
    fun menuVideoTurning() = video(80)

    @Test
    fun menuVideo() = video(900)

    @Test
    fun menuOfScreen() = glasses("s-menu-of-screen", listOf("notes", "browser"), Scenery.NIGHT, DeskPreset.TWO) {
        VisionSession.desktop.openScreenMenu(VisionSession.windows.desk.screens.first().id)
    }

    @Test
    fun home() = glasses("s-home", scenery = Scenery.DUSK)

    /** Over the brightest there is behind the letters. */
    @Test
    fun homeTabs() = glasses("s-home-tabs", scenery = Scenery.DUSK) { scene -> pointAt(scene, "Экраны") }

    /** What is typed finds apps, also in the wrong layout. */
    private fun search(name: String, query: String) = glasses(name, scenery = Scenery.AURORA) { scene ->
        (all(scene).first { it is android.widget.EditText && it.isShown } as android.widget.EditText).setText(query)
    }

    @Test
    fun homeSearch() = search("s-home-search", "rfkt")

    @Test
    fun homeSearchNothing() = search("s-home-nothing", "йцукен")

    /** Typed on a keyboard without going to the field first; Enter opens the first one found. */
    @Test
    fun homeTyped() = glasses("s-home-typed", scenery = Scenery.NIGHT, late = { scene ->
        val activity = scene.context as android.app.Activity
        fun key(code: Int) {
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
        }
        key(KeyEvent.KEYCODE_R)
        key(KeyEvent.KEYCODE_F)
        idle(300)
        save(activity, "s-home-typed-there")
        VisionSession.prefs.recentApps = emptyList()
        key(KeyEvent.KEYCODE_ENTER)
        idle(300)
        check(VisionSession.prefs.recentApps.firstOrNull() == "demo.maps") { "opened: ${VisionSession.prefs.recentApps}" }
    })

    /** The size pulled near to a name takes it; the light cannot be reached and does not move. */
    @Test
    fun controlsPulled() = glasses("s-controls-pulled", listOf("photos"), Scenery.DUSK, late = { scene ->
        val slider = all(scene).first { it is LevelSlider && it.contentDescription.toString().startsWith("Размер") }
        val at = IntArray(2)
        slider.getLocationInWindow(at)
        val origin = IntArray(2)
        scene.getLocationInWindow(origin)
        val left = at[0] - origin[0].toFloat()
        val room = slider.width - slider.height
        val from = left + slider.height / 2f + room * 0.5f
        drag(from, at[1] - origin[1] + slider.height / 2f, room * (0.84f - 0.5f) - 4f, 0f)
        check(VisionSession.prefs.windowSize == 1.6f) { "size ${VisionSession.prefs.windowSize}" }
        idle(600)
        save(scene.context as android.app.Activity, "s-controls-pulled-there")
        VisionSession.prefs.windowSize = 1f
    }) { VisionSession.desktop.toggleControls() }

    @Test
    fun running() = glasses("s-running", listOf("notes", "youtube", "code"), Scenery.DUSK) {
        VisionSession.desktop.minimize(window("notes"))
        VisionSession.openHome(HomeView.Tab.RUNNING)
    }

    @Test
    fun runningNothing() {
        glasses("s-running-nothing") {
            VisionSession.prefs.recentApps = emptyList()
            VisionSession.openHome(HomeView.Tab.RUNNING)
        }
    }

    @Test
    fun scenery() = glasses("s-scenery", scenery = Scenery.STUDIO) { VisionSession.openHome(HomeView.Tab.SCENERY) }

    /** Somebody has written. */
    @Test
    fun notice() = glasses("s-notice", listOf("notes", "browser"), Scenery.DUSK, late = {
        it.showNotice(icon(apps.first { app -> app.id == "chat" }), "Анна", "Буду в шесть, захвати, пожалуйста, карту и термос", "Открыть") {}
        idle(700)
    })

    @Test
    fun message() = glasses("s-message", listOf("notes", "browser"), Scenery.DUSK, late = {
        it.showMessage("«Музыка» не открылась.", "Ещё раз")
        idle(700)
    })

    @Test
    fun messagePlain() = glasses("s-message-plain", listOf("photos", "youtube"), Scenery.DUSK, late = {
        it.showMessage("«Кино» защищает картинку, поэтому открыто на весь экран очков. Это всё, что можно с этим сделать.")
        idle(700)
    })

    /** With the pointer where it would hang, a message comes lower; its button can be pressed. */
    @Test
    fun messageLow() = glasses("s-message-low", listOf("notes", "youtube"), Scenery.AURORA, late = {
        val window = VisionSession.windows.focused!!
        engine.placeAt(window.bounds.centerX.toFloat(), window.bounds.top + 40f)
        var pressed = false
        it.showMessage("«Музыка» не открылась.", "Ещё раз") { pressed = true }
        idle(700)
        save(it.context as android.app.Activity, "s-message-low-there")
        click(it, "Ещё раз")
        check(pressed) { "the button did nothing, the pointer is on ${plane()}" }
        check(!VisionSession.windows.shell.toast) { "it stayed after the click" }
        check(!it.showMessage("«Музыка» не открылась.")) { "the same was said again" }
    })

    /** What stands in for apps that do not draw. */
    @Test
    fun covers() = glasses("s-covers", listOf("notes", "youtube", "code"), Scenery.NIGHT, late = {
        val windows = VisionSession.windows
        windows.settle(window("notes"), WindowPhase.ELSEWHERE)
        windows.settle(window("youtube"), WindowPhase.FAILED)
        windows.settle(window("code"), WindowPhase.STARTING)
        for (view in all(it)) if (view is WindowCover) {
            (view.parent as android.view.ViewGroup).bringChildToFront(view)
            (view.getChildAt(0) as android.widget.ImageView).setImageBitmap(picture("photos", 1392, 784))
        }
        VisionSession.prefs.windowSize = 0.6f
        idle(1200)
        VisionSession.prefs.windowSize = 1f
    })

    /** The dot and the arrow on white and on black: at rest, over something, pressed, about to click. */
    @Test
    fun cursors() {
        val activity = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        VisionSession.init(activity)
        val rows = android.widget.LinearLayout(activity)
        rows.orientation = android.widget.LinearLayout.VERTICAL
        for (ground in intArrayOf(-1, 0xFF000000.toInt(), 0xFF8A8D96.toInt())) {
            val row = android.widget.LinearLayout(activity)
            row.setBackgroundColor(ground)
            for (arrow in booleanArrayOf(false, true)) for (state in 0..3) {
                val cursor = CursorView(activity)
                cursor.setSize(130)
                cursor.arrowShape = arrow
                cursor.setOver(state == 1)
                cursor.setPressed(state == 2, redraw = true)
                cursor.setProgress(if (state == 3) 0.65f else 0f)
                row.addView(cursor, android.widget.LinearLayout.LayoutParams(230, 230).also { it.leftMargin = 4 })
            }
            rows.addView(row, -1, 300)
        }
        activity.setContentView(rows)
        idle(800)
        save(activity, "s-cursors")
    }

    /** Puts the pointer onto the control called [title] and keeps it there. */
    private fun pointAt(scene: GlassesScene, title: String) {
        val view = all(scene).first { it.isShown && it.isClickable && it.contentDescription?.toString() == title }
        val at = IntArray(2)
        view.getLocationInWindow(at)
        val origin = IntArray(2)
        scene.getLocationInWindow(origin)
        engine.placeAt(at[0] - origin[0] + 45f, at[1] - origin[1] + view.height / 2f)
        var step = 0.4f
        hold = {
            step = -step
            engine.moveBy(step, 0f)
        }
    }
}
