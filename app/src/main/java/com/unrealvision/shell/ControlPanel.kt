package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioManager
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.R
import com.unrealvision.Stabilization
import com.unrealvision.core.layout.Video3d
import com.unrealvision.scene.VdWindow
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Segments
import com.unrealvision.ui.Slider
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/** A round button with a symbol and its name below; lit while what it stands for is on. */
@SuppressLint("ViewConstructor")
class RoundSwitch(context: Context, private val ui: Ui, private val icon: Int, title: String, click: () -> Unit) : LinearLayout(context) {
    private val disc = ImageView(context)
    val label: TextView = ui.label(title, D.MICRO, ui.p.TEXT_DIM)
    private var on: Boolean? = null

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        disc.scaleType = ImageView.ScaleType.CENTER
        addView(disc, ui.lp(54, 54))
        label.gravity = Gravity.CENTER
        label.maxLines = 2
        label.setLineSpacing(0f, 1.05f)
        addView(label, ui.lp(Ui.MATCH, top = D.DENSE))
        contentDescription = title
        ui.action(this, click)
        Touch.lively(this, hover = 1.05f)
        set(false)
    }

    fun set(state: Boolean) {
        if (on == state) return
        on = state
        isSelected = state
        disc.background = if (state) ui.pressable(0xFFFFFFFF.toInt(), 0xE6FFFFFF.toInt(), D.CAPSULE) else ui.pressable(ui.p.FILL, ui.p.FILL_PRESSED, D.CAPSULE)
        disc.setImageDrawable(ui.glyph(icon, if (state) 0xFF1B1C20.toInt() else ui.p.TEXT, 24))
    }
}

/**
 * The control centre: how the space behaves, how large the windows are, light and sound, and the
 * things one reaches for in the middle of something. Opens above the dock.
 */
@SuppressLint("ViewConstructor")
class ControlPanel(context: Context, private val ui: Ui) : FrameLayout(context) {
    private val prefs = VisionSession.prefs
    private val audio = context.getSystemService(AudioManager::class.java)
    private val column = ui.column()
    private val follow = Segments(ui, listOf("Следует", "Закреплено", "Как монитор")) {
        prefs.stabilization = arrayOf(Stabilization.FOLLOW, Stabilization.FIXED, Stabilization.OFF)[it]
    }
    private val followHint = ui.label("", D.MICRO, ui.p.TEXT_DIM)
    private val size = Slider(ui, R.drawable.uv_corners, THICK) { value, done -> setSize(value, done) }
    private val sizeValue = ui.label("", D.CAPTION, ui.p.TEXT_DIM)
    private val light = Slider(ui, R.drawable.uv_sun, THICK) { value, _ -> VisionSession.setGlassesBrightness(value) }
    private val sound = Slider(ui, R.drawable.uv_sound, THICK) { value, _ -> setVolume(value) }
    private val depth = RoundSwitch(context, ui, R.drawable.uv_cube, "Объём") { prefs.stereoDepth = !prefs.stereoDepth }
    private val video = RoundSwitch(context, ui, R.drawable.uv_film, "3D-видео") { VisionSession.toggleVideo3d() }
    private val phone = RoundSwitch(context, ui, R.drawable.uv_phone_off, "Погасить\nтелефон") { VisionSession.toggleScreenOff() }
    private val centre = RoundSwitch(context, ui, R.drawable.uv_focus, "По центру") {
        VisionSession.recenterView()
        VisionSession.hidePanel()
    }
    private val tidy = RoundSwitch(context, ui, R.drawable.uv_split, "Окна в ряд") {
        VisionSession.tidyWindows()
        VisionSession.hidePanel()
    }
    private val scenery = RoundSwitch(context, ui, R.drawable.uv_scenery, "Окружение") { VisionSession.openHome(HomeView.Tab.SCENERY) }
    private val settings = RoundSwitch(context, ui, R.drawable.uv_settings, "Настройки") { VisionSession.openHome(HomeView.Tab.SETTINGS) }
    private val stop = RoundSwitch(context, ui, R.drawable.uv_stop, "Выключить") { VisionSession.stop() }

    init {
        background = ui.glass(D.WINDOW)
        isClickable = true
        ui.pad(column, D.GUTTER)

        column.addView(title("Пространство"), ui.lp(Ui.MATCH, bottom = D.GAP))
        column.addView(follow, ui.lp(Ui.MATCH))
        column.addView(followHint, ui.lp(Ui.MATCH, top = D.GAP, left = D.TINY))

        // Sliders on the left, switches on the right: wide rather than high, so that it fits
        // above the dock and leaves the window behind it in sight.
        val halves = ui.row(Gravity.CENTER_VERTICAL)
        val sliders = ui.column()
        val sizeRow = ui.row()
        sizeRow.addView(title("Размер окон"), ui.lp(0, Ui.WRAP, 1f))
        sizeRow.addView(sizeValue)
        sliders.addView(sizeRow, ui.lp(Ui.MATCH, bottom = D.GAP))
        sliders.addView(size, ui.lp(Ui.MATCH))
        sliders.addView(light, ui.lp(Ui.MATCH, top = D.INSET))
        sliders.addView(sound, ui.lp(Ui.MATCH, top = D.INSET))
        halves.addView(sliders, ui.lp(0, Ui.WRAP, 1f, right = D.GUTTER))
        val switches = ui.column()
        for ((index, group) in listOf(listOf(depth, video, phone, centre), listOf(tidy, scenery, settings, stop)).withIndex()) {
            val row = ui.row(Gravity.TOP)
            for (button in group) row.addView(button, ui.lp(SWITCH, Ui.WRAP))
            switches.addView(row, ui.lp(Ui.WRAP, top = if (index == 0) 0 else D.INSET))
        }
        halves.addView(switches)
        column.addView(halves, ui.lp(Ui.MATCH, top = D.SPACE))
        light.contentDescription = "Яркость очков"
        sound.contentDescription = "Громкость"
        size.contentDescription = "Размер окон"
        addView(column, LayoutParams(ui.dp(WIDTH), Ui.WRAP))
    }

    private fun title(text: String) = ui.label(text, D.CAPTION, ui.p.TEXT_DIM, bold = true)

    fun refresh() {
        follow.select(
            when (prefs.stabilization) {
                Stabilization.FOLLOW -> 0
                Stabilization.FIXED -> 1
                Stabilization.OFF -> 2
            },
        )
        followHint.text = when (prefs.stabilization) {
            Stabilization.FOLLOW -> "Окна висят в воздухе и плавно идут за вами. Хорошо на ходу."
            Stabilization.FIXED -> "Окна стоят на своих местах, пока вы не нажмёте «По центру»."
            Stabilization.OFF -> "Картинка неподвижна относительно очков."
        }
        size.value = (ln(prefs.screenSizeFactor / MIN_SIZE) / ln(MAX_SIZE / MIN_SIZE)).toFloat()
        sizeValue.text = "${(prefs.screenSizeFactor * 100).roundToInt()} %"
        val brightness = VisionSession.glassesBrightness
        light.visibility = if (brightness == null) View.GONE else View.VISIBLE
        brightness?.let { light.value = it }
        audio?.let {
            val top = it.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            sound.value = it.getStreamVolume(AudioManager.STREAM_MUSIC) / top.toFloat()
        }
        depth.set(prefs.stereoDepth)
        video.set(prefs.video3d != Video3d.OFF)
        phone.set(VisionSession.screenOff)
    }

    private fun setSize(value: Float, done: Boolean) {
        val factor = MIN_SIZE * exp(value * ln(MAX_SIZE / MIN_SIZE))
        sizeValue.text = "${(factor * 100).roundToInt()} %"
        val inches = com.unrealvision.core.tracking.ViewGeometry
            .diagonalFor(factor, prefs.screenDistanceCm / 100f, prefs.glassesFov.toFloat()).roundToInt()
        if (done || kotlin.math.abs(inches - prefs.screenDiagonal) >= 3) prefs.screenDiagonal = inches
    }

    private fun setVolume(value: Float) {
        val manager = audio ?: return
        val top = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        try {
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, (value * top).roundToInt(), 0)
        } catch (e: SecurityException) {
            // «Не беспокоить» may forbid it; the slider goes back at the next refresh.
        }
    }

    private companion object {
        const val WIDTH = 640
        const val SWITCH = 82
        const val THICK = 44f
        const val MIN_SIZE = 0.5
        const val MAX_SIZE = 2.0
    }
}

/** What can be done with one window: its size, whether it shows a 3D video, where it is kept. */
@SuppressLint("ViewConstructor")
class WindowMenu(context: Context, private val ui: Ui) : FrameLayout(context) {
    private val column = ui.column()
    private var window: VdWindow? = null

    init {
        background = ui.glass(D.WINDOW)
        isClickable = true
        ui.pad(column, D.SPACE)
        addView(column, LayoutParams(ui.dp(300), Ui.WRAP))
    }

    fun show(target: VdWindow) {
        window = target
        column.removeAllViews()
        val head = ui.singleLine(ui.label(target.title.ifEmpty { "Окно" }, D.LEAD, bold = true))
        column.addView(head, ui.lp(Ui.MATCH, left = D.GAP, bottom = D.GAP))
        if (!target.remote) {
            item(R.drawable.uv_pip, "Маленькое") { VisionSession.windows.setSpaceSize(it, 1120, 630) }
            item(R.drawable.uv_window, "Обычное") { VisionSession.windows.setSpaceSize(it, VisionSession.prefs.spaceWindowWidth, VisionSession.prefs.spaceWindowHeight) }
            item(R.drawable.uv_phone, "Высокое, как телефон") { VisionSession.windows.setSpaceSize(it, 540, 840) }
        }
        item(R.drawable.uv_corners, if (target.spaceRestore != null) "Вернуть размер" else "Во весь экран") { VisionSession.toggleFill(it) }
        item(R.drawable.uv_film, "Кинозал") { VisionSession.windows.setSpaceSize(it, 1920, 1080, zoom = 1.35) }
        column.addView(ui.rule(), ui.lp(Ui.MATCH, D.HAIR_DP, top = D.GAP, bottom = D.GAP))
        val split = VisionSession.prefs.video3d != Video3d.OFF
        item(R.drawable.uv_cube, if (split) "Обычная картинка" else "Это 3D-видео (SBS)") { VisionSession.toggleVideo3d() }
        val name = target.packageName
        if (name != null) {
            val kept = name in VisionSession.prefs.dockApps
            item(R.drawable.uv_pin, if (kept) "Убрать из дока" else "Оставить в доке") { VisionSession.keepInDock(name, !kept) }
        }
        item(R.drawable.uv_close, "Закрыть", ui.p.DANGER) { VisionSession.windows.close(it) }
    }

    private fun item(icon: Int, title: String, color: Int = ui.p.TEXT, run: (VdWindow) -> Unit) {
        val row = ui.row()
        ui.pad(row, D.INSET, 0)
        val image = ImageView(context)
        image.setImageDrawable(ui.glyph(icon, color))
        row.addView(image)
        row.addView(ui.label(title, D.BODY, color), ui.lp(0, Ui.WRAP, 1f, left = D.INSET))
        row.background = ui.pressable(0, ui.p.FILL_PRESSED, D.CONTROL)
        ui.action(row) {
            VisionSession.hidePanel()
            window?.let { if (it in VisionSession.windows.windows) run(it) }
        }
        row.minimumHeight = ui.dp(D.HIT)
        column.addView(row, ui.lp(Ui.MATCH))
    }
}
