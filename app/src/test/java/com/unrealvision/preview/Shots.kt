package com.unrealvision.preview

import android.app.Activity
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import com.unrealvision.Scenery
import com.unrealvision.WindowMode
import com.unrealvision.core.Size
import com.unrealvision.core.desk.Desk
import com.unrealvision.core.desk.DeskPreset
import com.unrealvision.core.desk.ShellState
import com.unrealvision.core.desk.Zone
import com.unrealvision.core.workspace.WindowPhase
import com.unrealvision.scene.GlassesScene
import com.unrealvision.scene.StereoFrame
import com.unrealvision.scene.VdWindow
import com.unrealvision.scene.VdWindowView
import com.unrealvision.session.VisionSession
import com.unrealvision.shell.HomeView
import com.unrealvision.ui.AppEntry
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Fonts
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
/** The desktop on the glasses and the pages of the phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Shots : Stage() {
    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesHome() = glasses("g-home")

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesWindow() = glasses("g-window", listOf("youtube"), Scenery.DUSK)

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesControls() = glasses("g-controls", listOf("notes", "youtube", "code"), Scenery.AURORA) { VisionSession.desktop.toggleControls() }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesOverview() = glasses("g-overview", listOf("notes", "youtube", "code", "photos", "browser"), Scenery.NIGHT) { VisionSession.desktop.toggleOverview() }

    /** Glass before a white page and before a bright picture, where text has the hardest time. */
    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesGlassWhite() = glasses("g-glass-white", listOf("code", "notes", "photos"), Scenery.DUSK) { VisionSession.desktop.toggleControls() }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesGlassPhotos() = glasses("g-glass-photos", listOf("youtube", "photos", "browser"), Scenery.DUSK) { VisionSession.desktop.toggleControls() }

    /** The control centre [ms] after it was asked for: small, faint and out of focus, then there. */
    private fun arriving(ms: Long) = glasses("g-arriving-$ms", listOf("notes", "youtube", "code"), Scenery.AURORA, late = {
        VisionSession.desktop.toggleControls()
        idle(ms)
    })

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesArriving() = arriving(16)

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesArriving2() = arriving(96)

    /** The dock swells under the pointer. */
    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesWave() = glasses("g-wave", listOf("notes", "youtube", "code"), Scenery.DUSK) {
        val dock = space.rect(space.indexOf(Desk.DOCK))
        var step = 1f
        engine.placeAt(dock.centerX + 25f, dock.bottom - 50f)
        hold = {
            step = -step
            engine.moveBy(step, 0f)
        }
    }

    /** Both eyes' pictures, as the glasses get them. */
    @Test
    @Config(qualifiers = "w3840dp-h1080dp-land-mdpi")
    fun glassesStereo() {
        VisionSession.init(org.robolectric.RuntimeEnvironment.getApplication())
        VisionSession.prefs.stereoDepth = true
        glasses("g-stereo", listOf("notes", "youtube", "code"), Scenery.AURORA, wide = true) { VisionSession.desktop.toggleControls() }
        VisionSession.prefs.stereoDepth = false
    }

    /** A 3D video: each eye gets its half of the window's picture. */
    @Test
    @Config(qualifiers = "w3840dp-h1080dp-land-mdpi")
    fun glassesVideo3d() {
        VisionSession.init(org.robolectric.RuntimeEnvironment.getApplication())
        VisionSession.prefs.video3d = com.unrealvision.core.layout.Video3d.SBS_HALF
        glasses("g-video3d", listOf("notes", "youtube", "code"), Scenery.NIGHT, wide = true)
        VisionSession.prefs.video3d = com.unrealvision.core.layout.Video3d.OFF
    }

    /** What refreshing the glass costs on the main thread: Java memory, and commands recorded. */
    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesCost() = glasses("g-cost", listOf("notes", "youtube", "code"), Scenery.AURORA, late = { scene ->
        val glass = scene.backdrop!!
        // Not in Android's class library, so asked for by name.
        val bean = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null)
        val counter = Class.forName("com.sun.management.ThreadMXBean").getMethod("getThreadAllocatedBytes", Long::class.javaPrimitiveType)
        val me = Thread.currentThread().id
        fun used() = counter.invoke(bean, me) as Long
        // Only a copy of the picture is drawn in hardware here, and only that knows ground glass.
        save(scene.context as Activity, "g-cost-before")
        repeat(500) { glass.onPreDraw() }
        val before = used()
        val start = System.nanoTime()
        repeat(1000) { glass.onPreDraw() }
        val time = (System.nanoTime() - start) / 1000
        val still = (used() - before) / 1000
        val again = used()
        repeat(1000) {
            glass.look(it * 0.004, 0.0, 2595.0)
            glass.onPreDraw()
        }
        glass.look(0.0, 0.0, 2595.0)
        File(folder, "g-cost.txt").writeText(
            "per frame: $still bytes with the lamp still, ${(used() - again) / 1000} with it moving; $time ns here\n",
        )
    }) { VisionSession.desktop.toggleControls() }

    /** Glass as Android 12 can do it: blurred, without the programs. */
    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesPlain() {
        com.unrealvision.ui.Backdrop.plain = true
        glasses("g-plain", listOf("notes", "youtube", "code"), Scenery.AURORA) { VisionSession.desktop.toggleControls() }
        com.unrealvision.ui.Backdrop.plain = false
    }

    /** Glass as it is painted where nothing can be blurred. */
    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesPainted() {
        com.unrealvision.ui.Backdrop.off = true
        glasses("g-painted", listOf("notes", "youtube", "code"), Scenery.AURORA) { VisionSession.desktop.toggleControls() }
        com.unrealvision.ui.Backdrop.off = false
    }

    /** Home over surroundings, where its glass has something to show. */
    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesHomeDusk() = glasses("g-home-dusk", scenery = Scenery.DUSK) { VisionSession.openHome(HomeView.Tab.SETTINGS) }

    // ------------------------------------------------------------ the pointer at work

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesPointer() = glasses("g-pointer", listOf("notes", "youtube", "code"), Scenery.DUSK) { scene ->
        val front = VisionSession.windows.focused!!
        check(front.packageName == "demo.youtube") { "in front: ${front.packageName}" }
        check(plane() == keyOf("youtube")) { "the pointer starts on ${plane()}" }
        check(push(0f, 30f) == Desk.DOCK) { "down from a window: ${plane()}" }
        check(push(0f, -30f) == keyOf("youtube")) { "up from the dock: ${plane()}" }
        check(push(40f, 0f) == keyOf("code")) { "right: ${plane()}" }
        check(push(-40f, 0f) == keyOf("youtube")) { "back left: ${plane()}" }
        check(push(-40f, 0f) == keyOf("notes")) { "left: ${plane()}" }
        click(scene, "Домой")
        check(VisionSession.desktop.homeShown) { "Home did not open" }
        check(plane() == Desk.HOME) { "at Home: ${plane()}" }
        check(push(0f, 30f) == Desk.DOCK) { "down from Home: ${plane()}" }
        click(scene, "Домой")
        check(!VisionSession.desktop.homeShown) { "Home did not close; the pointer is on ${plane()} at ${engine.x}, ${engine.y}, dock ${space.rect(space.indexOf(2))}" }
        click(scene, "Все окна")
        check(VisionSession.desktop.overviewShown) { "the overview did not open" }
        click(scene, "Все окна")
        check(!VisionSession.desktop.overviewShown) { "the overview did not close" }
        VisionSession.desktop.activate(window("youtube"))
        idle(1500)
        push(0f, 30f)
    }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesTurned() = glasses("g-turned", listOf("notes", "youtube", "code"), Scenery.AURORA) {
        turnHead(0f, 0f, 1500)
        turnHead(40f, 0f, 256)
        turnHead(0f, 0f, 1500)
    }

    /** One screen, empty: what a new user sees behind Home. */
    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesScreen() = glasses("g-screen", scenery = Scenery.DUSK, screens = DeskPreset.ONE)

    /** Two windows sharing a screen, a third over them. */
    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesDesk() = glasses("g-desk", listOf("notes", "browser", "chat"), Scenery.DUSK, screens = DeskPreset.ONE) {
        val desktop = VisionSession.desktop
        desktop.setZone(window("notes"), Zone.LEFT)
        desktop.setZone(window("browser"), Zone.RIGHT)
        VisionSession.windows.change {
            setLoose(window("chat"), com.unrealvision.core.IRect.ofSize(420, 180, 620, 560))
            focus(window("chat"))
            layOut()
        }
        desktop.pointAtFront()
    }

    /** Three screens side by side, the middle one ahead. */
    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesScreens() = glasses("g-screens", listOf("notes", "youtube", "code"), Scenery.AURORA, screens = DeskPreset.THREE)

    /** The same seen from further away, all three at once. */
    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesScreensSmall() {
        VisionSession.init(org.robolectric.RuntimeEnvironment.getApplication())
        VisionSession.prefs.windowSize = 0.5f
        glasses("g-screens-small", listOf("notes", "youtube", "code"), Scenery.AURORA, screens = DeskPreset.SIDES)
        VisionSession.prefs.windowSize = 1f
    }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesScreenMenu() = glasses("g-screen-menu", listOf("notes", "browser"), Scenery.NIGHT, screens = DeskPreset.TWO) {
        VisionSession.desktop.openScreenMenu(VisionSession.windows.desk.screens.first().id)
    }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesDeskMenu() = glasses("g-desk-menu", listOf("browser"), Scenery.NIGHT, screens = DeskPreset.ONE) {
        VisionSession.desktop.openWindowMenu(window("browser"))
    }

    /** Pinned to the view in its corner, before the others. */
    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesPinned() = glasses("g-pinned", listOf("notes", "code", "youtube"), Scenery.DUSK) {
        VisionSession.desktop.togglePin(window("youtube"))
        VisionSession.desktop.activate(window("code"))
    }

    /** A window taken by its title bar and held at the right edge of the other screen. */
    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesSnap() = glasses("g-snap", listOf("notes", "browser"), Scenery.AURORA, screens = DeskPreset.TWO, late = {
        val desk = VisionSession.windows.desk
        val window = window("browser")
        engine.placeAt(window.bounds.centerX.toFloat(), window.bounds.top + 25f)
        idle(50)
        engine.primaryDown()
        idle(50)
        val to = desk.screens.minBy { it.yaw }.let { desk.layout.heading(desk.planeOf(it), desk.screenRect(it).right - 10f, desk.screenRect(it).centerY.toFloat()) }
        repeat(200) {
            val now = VisionSession.windows.pointer.heading
            val dx = ((to.around - now.around) * desk.layout.focal).toFloat().coerceIn(-30f, 30f)
            val dy = ((now.rise - to.rise) * desk.layout.focal).toFloat().coerceIn(-30f, 30f)
            engine.moveBy(dx, dy)
            idle(16)
        }
        idle(400)
        // Let go only after the picture was taken.
        hold = null
    })

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesMenu() = glasses("g-menu", listOf("notes", "youtube", "code"), Scenery.NIGHT) { VisionSession.desktop.openWindowMenu(window("youtube")) }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesFill() = glasses("g-fill", listOf("youtube"), Scenery.ROOM) { VisionSession.desktop.toggleFill(window("youtube")) }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesCarried() = glasses("g-carried", listOf("browser", "notes", "code"), Scenery.AURORA) {
        val window = window("notes")
        drag(window.bounds.right - 20f, window.bounds.bottom - 20f, -500f, -220f)
        drag(window.bounds.centerX.toFloat(), window.bounds.bottom - 20f, 260f, 60f)
    }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesMonitors() = glasses("g-monitors") { VisionSession.openHome(HomeView.Tab.SCREENS) }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesRunning() = glasses("g-running", listOf("notes", "youtube", "code")) { VisionSession.openHome(HomeView.Tab.RUNNING) }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesScenery() = glasses("g-scenery") { VisionSession.openHome(HomeView.Tab.SCENERY) }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesSettings() = glasses("g-settings") { VisionSession.openHome(HomeView.Tab.SETTINGS) }

    // ------------------------------------------------------------ the phone

    /** Glass floating over a page of the phone. */
    private fun phoneGlass(name: String) = phone(name, Activity::class.java) { activity ->
        val ui = com.unrealvision.ui.Ui.forPhone(activity)
        val page = ui.column()
        ui.pad(page, 16, 60)
        for (app in apps.take(9)) {
            val row = ui.row()
            row.background = ui.rounded(ui.p.CARD, 22f)
            ui.pad(row, 16, 12)
            val image = ImageView(activity)
            image.setImageBitmap(icon(app))
            row.addView(image, ui.lp(44, 44))
            row.addView(ui.label(app.name, 17f, bold = true), ui.lp(0, -2, 1f, left = 14))
            page.addView(row, ui.lp(-1, bottom = 10))
        }
        val frame = com.unrealvision.ui.GlassFrame(activity, page, ui.p === com.unrealvision.ui.Palette.day, ui.density)
        frame.setBackgroundColor(ui.p.PANEL)
        val bar = ui.row(android.view.Gravity.CENTER)
        bar.background = ui.floating(999f)
        ui.pad(bar, 10)
        for (id in listOf(com.unrealvision.R.drawable.uv_home, com.unrealvision.R.drawable.uv_scenery, com.unrealvision.R.drawable.uv_displays, com.unrealvision.R.drawable.uv_settings)) {
            bar.addView(ui.icon(id, "") {}, ui.lp(52, 52, left = 6, right = 6))
        }
        frame.float(bar, FrameLayout.LayoutParams(-2, -2, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL).also { it.bottomMargin = ui.dp(40) })
        val card = ui.column()
        card.background = ui.floating(28f)
        ui.pad(card, 20)
        card.addView(ui.label("Очки подключены", 22f, bold = true))
        card.addView(ui.label("Пространство · 120 Гц", 15f, ui.p.TEXT_DIM), ui.lp(top = 6))
        frame.float(card, FrameLayout.LayoutParams(ui.dp(330), -2, android.view.Gravity.CENTER_HORIZONTAL).also { it.topMargin = ui.dp(230) })
        activity.setContentView(frame)
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun phoneGlassDay() = phoneGlass("p-glass-day")

    @Test
    @Config(qualifiers = "w411dp-h914dp-night-xxhdpi")
    fun phoneGlassNight() = phoneGlass("p-glass-night")

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun phoneSettings() = phone("p-settings", com.unrealvision.phone.SettingsActivity::class.java)

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun phoneSettingsPage() = phone("p-settings-space", com.unrealvision.phone.SettingsActivity::class.java) {
        all(it.window.decorView).first { v -> v.contentDescription == "Пространство" }.performClick()
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun phoneMonitors() = phone("p-monitors", com.unrealvision.phone.ScreensActivity::class.java)

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun phoneAccess() = phone("p-access", com.unrealvision.phone.AccessSetupActivity::class.java)

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun phoneVr() = phone("p-vr", com.unrealvision.phone.VrPlayerActivity::class.java)

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun phoneController() {
        // Without the built-in access there is only this mode, and nothing to complain about in it.
        VisionSession.init(org.robolectric.RuntimeEnvironment.getApplication())
        VisionSession.prefs.windowMode = WindowMode.NATIVE
        phone("p-controller", com.unrealvision.phone.ControllerActivity::class.java)
    }

    @Test
    @Config(qualifiers = "w411dp-h914dp-night-xxhdpi")
    fun phoneMainNight() = phone("p-main-night", com.unrealvision.phone.MainActivity::class.java)

    @Test
    @Config(qualifiers = "w411dp-h914dp-xxhdpi")
    fun phoneMain() = phone("p-main", com.unrealvision.phone.MainActivity::class.java)
}
