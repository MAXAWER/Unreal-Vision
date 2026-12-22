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
        VisionSession.desktop.hidePanel()
    }
    private val tidy = RoundSwitch(context, ui, R.drawable.uv_split, "Окна в ряд") {
        VisionSession.desktop.tidy()
        VisionSession.desktop.hidePanel()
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
        size.value = (ln(prefs.windowSize / MIN_SIZE) / ln(MAX_SIZE / MIN_SIZE)).toFloat()
        sizeValue.text = "${(prefs.windowSize * 100).roundToInt()} %"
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
        if (done || kotlin.math.abs(factor / prefs.windowSize - 1) > 0.02) prefs.windowSize = factor.toFloat()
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
