package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import com.unrealvision.ControlMode
import com.unrealvision.Prefs
import com.unrealvision.R
import com.unrealvision.Stabilization
import com.unrealvision.core.input.PointerArbiter
import com.unrealvision.core.shell.SizeScale
import com.unrealvision.core.shell.SizeStep
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Ui
import com.unrealvision.ui.title
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The control centre, what one reaches for in the middle of something: how the windows behave, how
 * large everything is, light and sound; beside them what has a state, and below that what is done
 * with one click. Opens above the dock and is wide rather than high, so that the window behind it
 * stays in sight.
 */
@SuppressLint("ViewConstructor")
class ControlPanel(context: Context, private val ui: Ui) : FrameLayout(context) {
    private val prefs = VisionSession.prefs
    private val audio = context.getSystemService(AudioManager::class.java)
    private val follow = ChoiceBar(ui, listOf("Идут за мной", "Стоят на месте", "Перед глазами")) {
        prefs.stabilization = arrayOf(Stabilization.FOLLOW, Stabilization.FIXED, Stabilization.OFF)[it]
    }
    private val hint = ui.label("", D.SMALL, ui.p.TEXT_DIM)

    private val scale = SizeScale(Prefs.MIN_WINDOW_SIZE, Prefs.MAX_WINDOW_SIZE)
    private val size = LevelSlider(ui, R.drawable.uv_size, "Размер", SizeStep.entries.map { scale.place(it.factor) }.toFloatArray()) { place, done ->
        setSize(place, done)
    }
    private val light = LevelSlider(ui, R.drawable.uv_sun, "Яркость") { place, done ->
        VisionSession.setGlassesBrightness(place)
        // Let go, it comes to rest at the step there really is.
        if (done) VisionSession.glassesBrightness ?: place else place
    }
    private val sound = LevelSlider(ui, R.drawable.uv_sound, "Звук") { place, done ->
        setVolume(place)
        if (done) volume else place
    }

    private val screens = StateTile(context, ui, "Экраны") { VisionSession.openHome(HomeView.Tab.SCREENS) }
    private val control = StateTile(context, ui, "Управление") { nextControl() }
    private val depth = StateTile(context, ui, "Объём") { prefs.stereoDepth = !prefs.stereoDepth }

    private val centre = RoundButton(context, ui, R.drawable.uv_focus, "По центру") {
        VisionSession.recenterView()
        VisionSession.desktop.hidePanel()
    }
    private val phone = RoundButton(context, ui, R.drawable.uv_phone_off, "Погасить\nтелефон") { VisionSession.toggleScreenOff() }
    private val tidy = RoundButton(context, ui, R.drawable.uv_split, "Выровнять\nокна") {
        VisionSession.desktop.tidy()
        VisionSession.desktop.hidePanel()
    }
    private val scenery = RoundButton(context, ui, R.drawable.uv_scenery, "Окружение") { VisionSession.openHome(HomeView.Tab.SCENERY) }
    private val settings = RoundButton(context, ui, R.drawable.uv_settings, "Настройки") { VisionSession.openHome(HomeView.Tab.SETTINGS) }
    private val end = RoundButton(context, ui, R.drawable.uv_stop, "Закончить") { ending.click() }
    private val ending: SecondClick = SecondClick(end, { asks ->
        end.warning = asks
        end.show(R.drawable.uv_stop, if (asks) "Точно?" else "Закончить")
    }) { VisionSession.stop() }

    init {
        background = ui.glass(D.WINDOW)
        isClickable = true
        clipChildren = false
        val column = ui.column()
        column.clipChildren = false
        column.clipToPadding = false
        ui.pad(column, D.GUTTER + D.FINE)
        column.addView(follow, ui.lp(Ui.MATCH, D.ACTION))
        hint.gravity = Gravity.CENTER
        column.addView(hint, ui.lp(Ui.MATCH, top = D.GAP, bottom = D.SPACE))

        // Three sliders are exactly as high as the tiles and the round buttons with their names.
        val halves = ui.row(Gravity.TOP)
        val levels = ui.column()
        for ((index, slider) in listOf(size, light, sound).withIndex()) {
            levels.addView(slider, ui.lp(Ui.MATCH, top = if (index == 0) 0 else D.OFFSET))
        }
        val rest = ui.column()
        val states = ui.row()
        for ((index, tile) in listOf(screens, control, depth).withIndex()) {
            states.addView(tile, ui.lp(0, TILE, 1f, left = if (index == 0) 0 else D.INSET))
        }
        rest.addView(states, ui.lp(Ui.MATCH))
        val once = ui.row(Gravity.TOP)
        for (button in listOf(centre, phone, tidy, scenery, settings, end)) once.addView(button, ui.lp(0, Ui.WRAP, 1f))
        rest.addView(once, ui.lp(Ui.MATCH, top = D.OFFSET))
        for (group in arrayOf(halves, levels, rest, states, once)) group.clipChildren = false
        halves.addView(levels, ui.lp(LEVELS))
        halves.addView(rest, ui.lp(REST, left = D.GUTTER + D.FINE))
        column.addView(halves, ui.lp(Ui.WRAP))
        addView(column, LayoutParams(Ui.WRAP, Ui.WRAP))
    }

    /** The phone's screen, the glasses' light and what leads change without the desktop changing. */
    private val changed: () -> Unit = { if ((parent as? View)?.alpha != 0f) refresh() }

    /** The phone's keys, the keyboard or a voice made it louder. */
    private val louder = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = sound.show(volume)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        VisionSession.addListener(changed)
        val volume = IntentFilter(VOLUME_CHANGED)
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(louder, volume, Context.RECEIVER_NOT_EXPORTED) else context.registerReceiver(louder, volume)
    }

    override fun onDetachedFromWindow() {
        VisionSession.removeListener(changed)
        context.unregisterReceiver(louder)
        super.onDetachedFromWindow()
    }

    /** Brings everything in line with how things stand. */
    fun refresh() {
        follow.select(prefs.stabilization.let { if (it == Stabilization.FOLLOW) 0 else if (it == Stabilization.FIXED) 1 else 2 })
        hint.say(
            when (prefs.stabilization) {
                Stabilization.FOLLOW -> "Повернётесь — плавно догонят."
                Stabilization.FIXED -> "Как мебель: остаются там, где поставили."
                Stabilization.OFF -> "Всегда посередине."
            },
        )
        size.show(scale.place(prefs.windowSize))
        size.word = nameOf(prefs.windowSize)
        val brightness = VisionSession.glassesBrightness
        light.known = brightness != null
        light.show(brightness ?: 0f)
        sound.show(volume)
        screens.show(R.drawable.uv_displays, VisionSession.windows.desk.preset?.title ?: "По-своему")
        showControl()
        depth.show(R.drawable.uv_cube, if (prefs.stereoDepth) "Включён" else "Выключен", lit = prefs.stereoDepth)
        if (VisionSession.screenOff) phone.show(R.drawable.uv_phone, "Включить\nтелефон") else phone.show(R.drawable.uv_phone_off, "Погасить\nтелефон")
    }

    /** 0..1, in the phone's own steps. */
    private val volume: Float
        get() = audio?.let { it.getStreamVolume(AudioManager.STREAM_MUSIC) / it.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1).toFloat() } ?: 0f

    private fun nameOf(factor: Float): String = when (SizeStep.of(factor)) {
        SizeStep.COMPACT -> "Компактный"
        SizeStep.NORMAL -> "Обычный"
        SizeStep.LARGE -> "Большой"
        SizeStep.CINEMA -> "Кинозал"
        null -> "Размер"
    }

    private fun setSize(place: Float, done: Boolean): Float {
        val factor = scale.factor(place)
        size.word = nameOf(factor)
        // Everything is laid out anew for it: not for every pixel of the way.
        if (done || SizeStep.of(factor) != null || abs(factor / prefs.windowSize - 1) > 0.02f) prefs.windowSize = factor
        return scale.place(factor)
    }

    private fun setVolume(place: Float) {
        val manager = audio ?: return
        val top = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        try {
            manager.setStreamVolume(AudioManager.STREAM_MUSIC, (place * top).roundToInt(), 0)
        } catch (e: SecurityException) {
            // «Не беспокоить» may forbid it; let go, the slider goes back.
        }
    }

    /** Who clicked here last: what was chosen with it is shown, not whose click it was, until another one takes over. */
    private var clicked: PointerArbiter.Source? = null
    private var shownHand: PointerArbiter.Source? = null

    /** The pointer moves: another hand may lead now. */
    fun onPointer() {
        if (VisionSession.pointedBy != shownHand) showControl()
    }

    /** Which hand leads now. */
    private fun showControl() {
        shownHand = VisionSession.pointedBy
        if (clicked != shownHand || (parent as? View)?.alpha == 0f) clicked = null
        val hand = shownHand.takeIf { clicked == null }
        when {
            hand == PointerArbiter.Source.MOUSE -> control.show(R.drawable.uv_mouse, "Мышь")
            hand == PointerArbiter.Source.GAMEPAD -> control.show(R.drawable.uv_gamepad, "Геймпад")
            prefs.controlMode == ControlMode.AIR_MOUSE -> control.show(R.drawable.uv_air, "Указка")
            prefs.controlMode == ControlMode.HEAD || hand == PointerArbiter.Source.HEAD && VisionSession.headTracked -> control.show(R.drawable.uv_glasses, "Голова")
            else -> control.show(R.drawable.uv_phone, "Тачпад")
        }
    }

    /** What the phone is for, one after the other; a mouse or a gamepad works beside any of them. */
    private fun nextControl() {
        clicked = VisionSession.pointedBy
        prefs.controlMode = when (prefs.controlMode) {
            ControlMode.TOUCHPAD -> ControlMode.AIR_MOUSE
            ControlMode.AIR_MOUSE -> ControlMode.HEAD
            ControlMode.HEAD -> ControlMode.TOUCHPAD
        }
        showControl()
    }

    private companion object {
        const val LEVELS = 224
        const val REST = 564

        /** Sent by the system alone. */
        const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"

        /** Together with the round buttons and the gap between them as high as three sliders and their gaps. */
        const val TILE = 80
    }
}
