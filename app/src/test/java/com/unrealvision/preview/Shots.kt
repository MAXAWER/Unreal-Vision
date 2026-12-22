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
            hold?.invoke()
            looper.idleFor(Duration.ofMillis(16))
        }
    }

    /** How fast the head turns, right and up in degrees a second; null while no sensor is there. */
    private var head: Pair<Float, Float>? = null

    /** Done before every frame: keeps the pointer somewhere, where it would hide after a while. */
    private var hold: (() -> Unit)? = null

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

    /** The real scene on a display like the glasses', with [open] apps in windows and [screens] to stand on. */
    private fun glasses(
        name: String, open: List<String> = emptyList(), scenery: Scenery = Scenery.ROOM, screens: DeskPreset = DeskPreset.FREE,
        wide: Boolean = false, late: (GlassesScene) -> Unit = {}, setup: (GlassesScene) -> Unit = {},
    ) {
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
        set("displaySize", Size(if (wide) 3840 else 1920, 1080))
        set("displayRefreshRate", 60f)
        val windows = VisionSession.windows
        windows.setDisplaySize(Size(1920, 1080))
        windows.uiDensity = 1.8f
        set("appliedUiDensity", 1.8f)
        windows.change {
            clear()
            setUp(emptyList())
            frontYaw = 0.0
            shell = ShellState()
        }
        windows.relayout()
        HomeView.openNext(HomeView.Tab.APPS)
        val scene = GlassesScene(activity)
        activity.setContentView(StereoFrame(activity, scene).also { it.stereo = wide })
        set("scene", scene)
        set("sceneFront", true)
        VisionSession.desktop.onWindowsChanged()
        idle(100)
        if (screens != DeskPreset.FREE) windows.change { apply(screens) }
        // Later ones where there is room for them: on the next screen, or to the sides.
        open.forEachIndexed { index, id ->
            val window = VdWindow(windows.windows.size + 1)
            window.title = apps.first { it.id == id }.name
            window.packageName = "demo.$id"
            window.phase = WindowPhase.LIVE
            windows.change { open(window, this.screens.sortedBy { it.yaw }.getOrNull(index)?.yaw ?: 0.0) }
        }
        if (open.isNotEmpty()) {
            if (screens == DeskPreset.FREE) {
                // In the order they were named, from left to right.
                windows.change {
                    val places = this.windows.map { it.yaw }.sorted()
                    this.windows.forEachIndexed { index, window -> window.yaw = places[index] }
                    layOut()
                }
            }
            VisionSession.desktop.activate(windows.windows[(open.size - 1) / 2])
        } else if (screens != DeskPreset.FREE) {
            VisionSession.desktop.showHome(false)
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
        fill(scene, activity)
        idle(300)
        late(scene)
        save(activity, name)
        hold = null
        windows.change { clear() }
    }

    /** Virtual displays do not exist here: a picture stands in for each. */
    private fun fill(scene: GlassesScene, activity: Activity) {
        for (view in all(scene)) if (view is VdWindowView) {
            val content = all(view).first { it is android.view.TextureView }
            content.visibility = View.INVISIBLE
            val body = content.parent as FrameLayout
            val image = ImageView(activity)
            image.scaleType = ImageView.ScaleType.FIT_XY
            image.setImageBitmap(picture(view.window.packageName!!.removePrefix("demo."), view.window.contentWidth, view.window.contentHeight))
            body.addView(image, 1, FrameLayout.LayoutParams(content.layoutParams as FrameLayout.LayoutParams))
        }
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

    private val engine get() = VisionSession.engine
    private val space get() = VisionSession.windows.space
    private fun plane() = space.planes.getOrNull(space.screenAt(engine.x, engine.y))?.key ?: -1
    private fun window(id: String) = VisionSession.windows.windows.first { it.packageName == "demo.$id" }
    private fun keyOf(id: String) = Desk.WINDOWS + window(id).key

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

    /** Takes what is at ([x], [y]) of the canvas and pulls it by ([dx], [dy]) pixels. */
    private fun drag(x: Float, y: Float, dx: Float, dy: Float) {
        engine.placeAt(x, y)
        idle(50)
        engine.primaryDown()
        repeat(20) {
            engine.moveBy(dx / 20, dy / 20)
            idle(16)
        }
        idle(100)
        engine.primaryUp()
        idle(800)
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
