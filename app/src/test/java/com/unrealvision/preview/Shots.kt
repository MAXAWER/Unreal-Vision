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

/** Draws the app's real screens to PNG files in `build/ui-shots`. Not a check, a look. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Shots {
    private val folder = File(System.getProperty("uiShots.dir") ?: "build/ui-shots").also { it.mkdirs() }
    private val only = System.getProperty("uiShots.only").orEmpty().split(',').filter { it.isNotEmpty() }

    /** Frames come with the clock, sixty a second, instead of all at once. */
    @org.junit.Before
    fun steadyFrames() {
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    /** Lets [ms] go by frame by frame: in one leap only the last of the frames would be drawn. */
    private fun idle(ms: Long = 1200) {
        val looper = shadowOf(Looper.getMainLooper())
        for (i in 0 until (ms / 16).coerceAtLeast(1)) {
            head?.let { feedHead(it.first, it.second) }
            looper.idleFor(Duration.ofMillis(16))
        }
    }

    /** How fast the head turns, right and up in degrees a second; null while no sensor is there. */
    private var head: Pair<Float, Float>? = null

    private fun save(activity: Activity, name: String) {
        val decor = activity.window.decorView
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        var result = -1
        PixelCopy.request(activity.window, bitmap, { result = it }, Handler(Looper.getMainLooper()))
        idle(50)
        check(result == PixelCopy.SUCCESS) { "copy failed: $result" }
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ------------------------------------------------------------ made-up apps and pictures

    private class App(val name: String, val id: String, val from: Int, val to: Int, val mark: String)

    private val apps = listOf(
        App("YouTube", "youtube", 0xFFFF4B4B.toInt(), 0xFFD81F1F.toInt(), "▶"), App("Браузер", "browser", 0xFF5AB0FF.toInt(), 0xFF1D6FE0.toInt(), "◎"),
        App("Заметки", "notes", 0xFFFFD861.toInt(), 0xFFF2A900.toInt(), "≡"), App("Музыка", "music", 0xFFFF6FA3.toInt(), 0xFFE0245E.toInt(), "♪"),
        App("Почта", "mail", 0xFF6FD0FF.toInt(), 0xFF1F86E8.toInt(), "✉"), App("Карты", "maps", 0xFF7BE495.toInt(), 0xFF22A35A.toInt(), "◆"),
        App("Фото", "photos", 0xFFFFB37A.toInt(), 0xFFE8590C.toInt(), "✿"), App("Календарь", "calendar", 0xFFFFFFFF.toInt(), 0xFFE6E7EC.toInt(), "22"),
        App("Файлы", "files", 0xFF9FB4FF.toInt(), 0xFF4C63D9.toInt(), "▤"), App("Код", "code", 0xFF3D4457.toInt(), 0xFF1C2030.toInt(), "{ }"),
        App("Чат", "chat", 0xFF7FE07F.toInt(), 0xFF2FAF3A.toInt(), "●"), App("Погода", "weather", 0xFF74C7FF.toInt(), 0xFF2B6CD4.toInt(), "☀"),
        App("Книги", "books", 0xFFFFA25E.toInt(), 0xFFD9571B.toInt(), "❡"), App("Терминал", "terminal", 0xFF4A4E58.toInt(), 0xFF15171C.toInt(), ">_"),
        App("Таблицы", "sheets", 0xFF63D69A.toInt(), 0xFF168A53.toInt(), "▦"), App("Камера", "camera", 0xFFB9BDC9.toInt(), 0xFF717684.toInt(), "◉"),
        App("Кино", "cinema", 0xFF9B7BFF.toInt(), 0xFF5A32D6.toInt(), "✦"), App("Часы", "clock", 0xFF30333B.toInt(), 0xFF101216.toInt(), "◷"),
        App("Здоровье", "health", 0xFFFF8FA8.toInt(), 0xFFE5365B.toInt(), "♥"), App("Перевод", "translate", 0xFF79A8FF.toInt(), 0xFF2F5FD0.toInt(), "文"),
        App("Рисунок", "draw", 0xFFFFC46B.toInt(), 0xFFEB7A12.toInt(), "✎"), App("Диктофон", "voice", 0xFFFF7A6E.toInt(), 0xFFC9281B.toInt(), "≋"),
    )

    private fun icon(app: App): Bitmap {
        val bitmap = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, 192f, app.from, app.to, Shader.TileMode.CLAMP)
        canvas.drawCircle(96f, 96f, 96f, paint)
        paint.shader = null
        paint.color = if (app.id == "calendar") 0xFFE0342B.toInt() else Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Fonts.get(700, 40f)
        paint.textSize = if (app.mark.length > 1) 76f else 92f
        canvas.drawText(app.mark, 96f, 96f - (paint.ascent() + paint.descent()) / 2, paint)
        return bitmap
    }

    private fun entries() = apps.map { app -> AppEntry(app.name, ComponentName("demo.${app.id}", "Main")).also { it.icon = icon(app) } }

    private fun picture(id: String, w: Int, h: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        DemoContent.draw(id, Canvas(bitmap), w, h)
        return bitmap
    }

    private fun set(name: String, value: Any?) {
        val field = VisionSession::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.set(VisionSession, value)
    }

    // ------------------------------------------------------------ the glasses

    /** The real scene on a display like the glasses', with [open] apps in windows. */
    private fun glasses(name: String, open: List<String> = emptyList(), scenery: Scenery = Scenery.ROOM, mode: WindowMode = WindowMode.SPACE, setup: (GlassesScene) -> Unit = {}) {
        if (only.isNotEmpty() && name !in only) return
        val controller = Robolectric.buildActivity(Activity::class.java)
        val activity = controller.get()
        activity.setTheme(com.unrealvision.R.style.Theme_UnrealVision_Glasses)
        controller.setup()
        VisionSession.init(activity)
        AppRepository::class.java.getDeclaredField("apps").also { it.isAccessible = true }.set(AppRepository, entries())
        VisionSession.prefs.scenery = scenery
        set("ticking", false)
        VisionSession.prefs.recentApps = listOf("demo.youtube", "demo.notes", "demo.music", "demo.browser")
        set("active", true)
        set("glassesDisplay", activity.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY))
        set("displaySize", Size(1920, 1080))
        set("displayRefreshRate", 60f)
        val windows = VisionSession.windows
        windows.setDisplaySize(Size(1920, 1080))
        windows.uiDensity = 1.8f
        set("appliedUiDensity", 1.8f)
        windows.windows.clear()
        windows.setMode(WindowMode.NATIVE)
        windows.setMode(mode)
        windows.homeShown = true
        windows.overview = false
        windows.panelShown = false
        for (flag in listOf("overviewShown", "panelShown")) set(flag, false)
        set("menuWindow", null)
        set("launcherVisible", true)
        HomeView.openNext(HomeView.Tab.APPS)
        val scene = GlassesScene(activity)
        activity.setContentView(StereoFrame(activity, scene))
        set("scene", scene)
        set("sceneFront", true)
        idle(100)
        for (id in open) {
            val window = VdWindow(windows.windows.size + 1)
            val app = apps.first { it.id == id }
            window.title = app.name
            window.packageName = "demo.$id"
            window.spaceOrder = windows.windows.size + 1
            windows.windows += window
        }
        if (open.isNotEmpty()) {
            windows.relayout()
            VisionSession.activateWindow(windows.windows[(open.size - 1) / 2])
            // Virtual displays do not exist here: a picture stands in for each one below.
            for (view in all(scene)) if (view is android.view.TextureView) view.visibility = View.INVISIBLE
        }
        VisionSession::class.java.getDeclaredMethod("syncHelpers").also { it.isAccessible = true }.invoke(VisionSession)
        idle(1500)
        setup(scene)
        // The surroundings are painted on a thread of their own, in real time.
        repeat(if (scenery == Scenery.ROOM) 1 else 12) {
            Thread.sleep(150)
            idle(300)
        }
        idle(1500)
        for (view in all(scene)) if (view is VdWindowView) {
            val content = view.getChildAt(0)
            val image = ImageView(activity)
            image.setImageBitmap(picture(view.window.packageName!!.removePrefix("demo."), view.window.contentWidth, view.window.contentHeight))
            image.clipToOutline = true
            image.outlineProvider = content.outlineProvider
            view.addView(image, 1, FrameLayout.LayoutParams(content.layoutParams as FrameLayout.LayoutParams))
        }
        idle(300)
        save(activity, name)
        windows.windows.clear()
    }

    private fun all(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { all(root.getChildAt(it)) } else emptyList()

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesHome() = glasses("g-home")

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesWindow() = glasses("g-window", listOf("youtube"), Scenery.DUSK)

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesControls() = glasses("g-controls", listOf("notes", "youtube", "code"), Scenery.AURORA) { VisionSession.toggleControls() }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesOverview() = glasses("g-overview", listOf("notes", "youtube", "code", "photos", "browser"), Scenery.NIGHT) { VisionSession.toggleOverview() }

    // ------------------------------------------------------------ the pointer at work

    private val engine get() = VisionSession.engine
    private val space get() = VisionSession.windows.space
    private fun plane() = space.planes.getOrNull(space.screenAt(engine.x, engine.y))?.key ?: -1
    private fun window(id: String) = VisionSession.windows.windows.first { it.packageName == "demo.$id" }
    private fun keyOf(id: String) = com.unrealvision.scene.WindowController.WINDOWS + window(id).key

    /** Pushes the pointer until it is on another plane. */
    private fun push(dx: Float, dy: Float): Int {
        val from = plane()
        repeat(200) {
            engine.moveBy(dx, dy)
            idle(16)
            if (plane() != from) return plane()
        }
        return plane()
    }

    /** Clicks the control of the shell called [title]. */
    private fun click(scene: GlassesScene, title: String) {
        val view = all(scene).first { it.isShown && it.isClickable && (it.contentDescription?.toString() == title || (it as? android.widget.TextView)?.text?.toString() == title) }
        val at = IntArray(2)
        view.getLocationInWindow(at)
        val origin = IntArray(2)
        scene.getLocationInWindow(origin)
        engine.placeAt(at[0] - origin[0] + view.width / 2f, at[1] - origin[1] + view.height / 2f)
        idle(50)
        engine.click()
        idle(900)
    }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesPointer() = glasses("g-pointer", listOf("notes", "youtube", "code"), Scenery.DUSK) { scene ->
        val front = VisionSession.windows.focused!!
        check(front.packageName == "demo.youtube") { "in front: ${front.packageName}" }
        check(plane() == keyOf("youtube")) { "the pointer starts on ${plane()}" }
        check(push(0f, 30f) == com.unrealvision.scene.WindowController.DOCK) { "down from a window: ${plane()}" }
        check(push(0f, -30f) == keyOf("youtube")) { "up from the dock: ${plane()}" }
        check(push(40f, 0f) == keyOf("code")) { "right: ${plane()}" }
        check(push(-40f, 0f) == keyOf("youtube")) { "back left: ${plane()}" }
        check(push(-40f, 0f) == keyOf("notes")) { "left: ${plane()}" }
        click(scene, "Домой")
        check(VisionSession.launcherVisible) { "Home did not open" }
        check(plane() == com.unrealvision.scene.WindowController.HOME) { "at Home: ${plane()}" }
        check(push(0f, 30f) == com.unrealvision.scene.WindowController.DOCK) { "down from Home: ${plane()}" }
        click(scene, "Домой")
        check(!VisionSession.launcherVisible) { "Home did not close; the pointer is on ${plane()} at ${engine.x}, ${engine.y}, dock ${space.rect(space.indexOf(2))}" }
        click(scene, "Все окна")
        check(VisionSession.overviewShown) { "the overview did not open" }
        click(scene, "Все окна")
        check(!VisionSession.overviewShown) { "the overview did not close" }
        VisionSession.activateWindow(window("youtube"))
        idle(1500)
        push(0f, 30f)
    }

    /** The head turns at [yaw] and [pitch] degrees a second for [ms]: right and up are positive. */
    private fun turnHead(yaw: Float, pitch: Float, ms: Long) {
        head = yaw to pitch
        idle(ms)
        head = 0f to 0f
    }

    /** What the glasses' own sensors say, a thousand times a second. */
    private fun feedHead(yaw: Float, pitch: Float) {
        val space = VisionSession::class.java.getDeclaredField("space").also { it.isAccessible = true }.get(VisionSession) as com.unrealvision.session.SpaceController
        repeat(16) {
            space.onImuSample(
                com.unrealvision.core.glasses.ImuSample(0L, -pitch, 0f, -yaw, 0f, 0f, 1f), 0.001f,
                System.nanoTime(),
            )
        }
    }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesTurned() = glasses("g-turned", listOf("notes", "youtube", "code"), Scenery.AURORA) {
        turnHead(0f, 0f, 1500)
        turnHead(40f, 0f, 256)
        turnHead(0f, 0f, 1500)
    }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesDesktops() = glasses("g-desktops", listOf("notes", "youtube", "code"), mode = WindowMode.DESKTOPS)

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesDesktopsHome() = glasses("g-desktops-home", listOf("notes"), mode = WindowMode.DESKTOPS) { VisionSession.goHome() }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesSingle() = glasses("g-single", listOf("youtube"), mode = WindowMode.VIRTUAL)

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesSplit() = glasses("g-split", listOf("notes", "browser"), mode = WindowMode.SPLIT)

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesMenu() = glasses("g-menu", listOf("notes", "youtube", "code"), Scenery.NIGHT) { VisionSession.openWindowMenu(window("youtube")) }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesFill() = glasses("g-fill", listOf("youtube"), Scenery.ROOM) { VisionSession.toggleFill(window("youtube")) }

    @Test
    @Config(qualifiers = "w1920dp-h1080dp-land-mdpi")
    fun glassesCarried() = glasses("g-carried", listOf("browser", "notes", "code"), Scenery.AURORA) {
        val window = window("notes")
        VisionSession.windows.resizeInSpace(window, -500f, -220f)
        VisionSession.windows.moveInSpace(window, 260f, 60f)
        VisionSession.windows.relayout()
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

    private fun phone(name: String, type: Class<out Activity>, setup: (Activity) -> Unit = {}) {
        if (only.isNotEmpty() && name !in only) return
        val controller = Robolectric.buildActivity(type).setup()
        idle()
        setup(controller.get())
        idle(1000)
        save(controller.get(), name)
    }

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
    fun phoneMonitors() = phone("p-monitors", com.unrealvision.phone.MultiDisplayActivity::class.java)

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
