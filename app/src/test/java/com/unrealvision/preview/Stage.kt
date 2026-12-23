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
import com.unrealvision.core.Size
import com.unrealvision.core.desk.Desk
import com.unrealvision.core.desk.DeskPreset
import com.unrealvision.core.desk.ShellState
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
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.Duration
/**
 * Sets the app's real screens up without a phone and draws them to PNG files in `build/ui-shots`.
 * The classes built on it are not checks but looks; run one with
 * `./gradlew testDebugUnitTest -PuiShots -ProbolectricJars=… --tests '*Shots.glassesHome'`.
 */
abstract class Stage {
    protected val folder = File(System.getProperty("uiShots.dir") ?: "build/ui-shots").also { it.mkdirs() }
    protected val only = System.getProperty("uiShots.only").orEmpty().split(',').filter { it.isNotEmpty() }

    /** Frames come with the clock, sixty a second, instead of all at once. */
    @org.junit.Before
    fun steadyFrames() {
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        // What still moved when the last picture was taken waits for a frame that will never come.
        val motion = com.unrealvision.ui.Motion::class.java
        (motion.getDeclaredField("moving").also { it.isAccessible = true }.get(com.unrealvision.ui.Motion) as MutableList<*>).clear()
        motion.getDeclaredField("running").also { it.isAccessible = true }.set(com.unrealvision.ui.Motion, false)
        // The typeface comes from the app's files, and those of the last picture's app are closed.
        (Fonts::class.java.getDeclaredField("cache").also { it.isAccessible = true }.get(Fonts) as MutableMap<*, *>).clear()
        Fonts::class.java.getDeclaredField("context").also { it.isAccessible = true }.set(Fonts, null)
        Fonts.init(org.robolectric.RuntimeEnvironment.getApplication())
    }

    /** Lets [ms] go by frame by frame: in one leap only the last of the frames would be drawn. */
    protected fun idle(ms: Long = 1200) {
        val looper = shadowOf(Looper.getMainLooper())
        for (i in 0 until (ms / 16).coerceAtLeast(1)) {
            head?.let { feedHead(it.first, it.second) }
            hold?.invoke()
            looper.idleFor(Duration.ofMillis(16))
        }
    }

    /** How fast the head turns, right and up in degrees a second; null while no sensor is there. */
    protected var head: Pair<Float, Float>? = null

    /** Done before every frame: keeps the pointer somewhere, where it would hide after a while. */
    protected var hold: (() -> Unit)? = null

    protected fun save(activity: Activity, name: String) {
        val decor = activity.window.decorView
        val bitmap = Bitmap.createBitmap(decor.width, decor.height, Bitmap.Config.ARGB_8888)
        var result = -1
        PixelCopy.request(activity.window, bitmap, { result = it }, Handler(Looper.getMainLooper()))
        idle(50)
        check(result == PixelCopy.SUCCESS) { "copy failed: $result" }
        File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // ------------------------------------------------------------ made-up apps and pictures

    protected class App(val name: String, val id: String, val from: Int, val to: Int, val mark: String)

    protected val apps = listOf(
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

    protected fun icon(app: App): Bitmap {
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

    protected fun entries() = apps.map { app -> AppEntry(app.name, ComponentName("demo.${app.id}", "Main")).also { it.icon = icon(app) } }

    protected fun picture(id: String, w: Int, h: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        DemoContent.draw(id, Canvas(bitmap), w, h)
        return bitmap
    }

    protected fun set(name: String, value: Any?) {
        val field = VisionSession::class.java.getDeclaredField(name)
        field.isAccessible = true
        field.set(VisionSession, value)
    }

    // ------------------------------------------------------------ the glasses

    /** The real scene on a display like the glasses', with [open] apps in windows and [screens] to stand on. */
    protected fun glasses(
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
    protected fun fill(scene: GlassesScene, activity: Activity) {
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

    protected fun all(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { all(root.getChildAt(it)) } else emptyList()

    // ------------------------------------------------------------ the pointer, the head, a page of the phone

    protected fun plane() = space.planes.getOrNull(space.screenAt(engine.x, engine.y))?.key ?: -1

    protected fun window(id: String) = VisionSession.windows.windows.first { it.packageName == "demo.$id" }

    protected fun keyOf(id: String) = Desk.WINDOWS + window(id).key

    /** Pushes the pointer until it is on another plane. */
    protected fun push(dx: Float, dy: Float): Int {
        val from = plane()
        repeat(200) {
            engine.moveBy(dx, dy)
            idle(16)
            if (plane() != from) return plane()
        }
        return plane()
    }

    /** Clicks the control of the shell called [title], and lets [ms] go by. */
    protected fun click(scene: GlassesScene, title: String, ms: Long = 900) {
        val view = all(scene).first { it.isShown && it.isClickable && (it.contentDescription?.toString() == title || (it as? android.widget.TextView)?.text?.toString() == title) }
        val at = IntArray(2)
        view.getLocationInWindow(at)
        val origin = IntArray(2)
        scene.getLocationInWindow(origin)
        engine.placeAt(at[0] - origin[0] + view.width / 2f, at[1] - origin[1] + view.height / 2f)
        idle(50)
        engine.click()
        idle(ms)
    }

    /** The head turns at [yaw] and [pitch] degrees a second for [ms]: right and up are positive. */
    protected fun turnHead(yaw: Float, pitch: Float, ms: Long) {
        head = yaw to pitch
        idle(ms)
        head = 0f to 0f
    }

    /** What the glasses' own sensors say, a thousand times a second. */
    protected fun feedHead(yaw: Float, pitch: Float) {
        val space = VisionSession::class.java.getDeclaredField("space").also { it.isAccessible = true }.get(VisionSession) as com.unrealvision.session.SpaceController
        repeat(16) {
            space.onImuSample(
                com.unrealvision.core.glasses.ImuSample(0L, -pitch, 0f, -yaw, 0f, 0f, 1f), 0.001f,
                System.nanoTime(),
            )
        }
    }

    /** Takes what is at ([x], [y]) of the canvas and pulls it by ([dx], [dy]) pixels. */
    protected fun drag(x: Float, y: Float, dx: Float, dy: Float) {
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

    protected val engine get() = VisionSession.engine

    protected val space get() = VisionSession.windows.space

    protected fun phone(name: String, type: Class<out Activity>, setup: (Activity) -> Unit = {}) {
        if (only.isNotEmpty() && name !in only) return
        val controller = Robolectric.buildActivity(type).setup()
        idle()
        setup(controller.get())
        idle(1000)
        save(controller.get(), name)
    }
}
