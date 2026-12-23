package com.unrealvision.phone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import com.unrealvision.R
import com.unrealvision.core.input.Keys
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.Spring
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Motion
import com.unrealvision.ui.Ui

/** How each of the three large keys feels: told apart without a look at them. */
enum class KeyFeel {
    /** One tick. */
    BACK,

    /** Two. */
    HOME,

    /** One long one. */
    WINDOWS;

    fun play(context: Context) {
        if (!VisionSession.prefs.haptics) return
        val vibrator = context.getSystemService(Vibrator::class.java) ?: return
        vibrator.vibrate(
            when (this) {
                BACK -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
                HOME -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
                WINDOWS -> VibrationEffect.createOneShot(LONG_MS, VibrationEffect.DEFAULT_AMPLITUDE)
            },
        )
    }

    private companion object {
        const val LONG_MS = 55L
    }
}

/**
 * One of the three large keys at the lower edge of the remote, found by feel: it acts as soon as it
 * is touched. No background, only the symbol, and light that spreads from it under the finger.
 */
@SuppressLint("ViewConstructor")
class RemoteKey(private val ui: Ui, icon: Int, title: String, private val feel: KeyFeel, private val act: () -> Unit) :
    View(ui.context), Motion.Moving {
    private val symbol: Drawable = ui.glyph(icon, SYMBOL, 28)
    private val light = Paint(Paint.ANTI_ALIAS_FLAG)
    private val press = Spring(0.0)
    private var down = false
    private var late = false

    /** Kept free below the symbol for the phone's own gesture bar. */
    var foot = 0
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    init {
        contentDescription = title
        isFocusable = true
        isClickable = true
        light.shader = RadialGradient(0f, 0f, ui.dp(64).toFloat(), intArrayOf(0x33FFFFFF, 0x14FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                down = true
                // From the very edge the phone's own gesture may begin; it takes such a touch away again.
                late = event.y > height - foot
                if (!late) performClick()
            }
            MotionEvent.ACTION_UP -> {
                down = false
                if (late && event.x >= 0 && event.x < width && event.y >= 0) performClick()
            }
            MotionEvent.ACTION_CANCEL -> down = false
            else -> return true
        }
        Motion.start(this)
        return true
    }

    /** Also what a screen reader presses. */
    override fun performClick(): Boolean {
        super.performClick()
        feel.play(context)
        act()
        return true
    }

    override fun step(dt: Double): Boolean {
        val target = if (down) 1.0 else 0.0
        val way = if (down) Feel.PRESS else Feel.RELEASE
        press.step(target, dt, way.response, way.damping)
        val rests = press.rests(target, 0.003) || !isAttachedToWindow
        if (rests) press.snap(target)
        invalidate()
        return !rests
    }

    override fun onDraw(canvas: Canvas) {
        val now = press.value.toFloat()
        canvas.translate(width / 2f, (height - foot) / 2f)
        if (now > 0.01f) {
            light.alpha = (255 * now.coerceIn(0f, 1f)).toInt()
            canvas.drawCircle(0f, 0f, ui.dp(64).toFloat(), light)
        }
        val size = 1f - 0.12f * now
        canvas.scale(size, size)
        canvas.translate(-symbol.bounds.width() / 2f, -symbol.bounds.height() / 2f)
        symbol.draw(canvas)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Button"
    }

    private companion object {
        const val SYMBOL = 0xB3FFFFFF.toInt()
    }
}

/**
 * The keys a phone's keyboard has not got, in one row above it: escape, tab, the arrows, delete and
 * enter. Those that are held in life go on while they are held here.
 */
@SuppressLint("ViewConstructor")
class KeyStrip(private val ui: Ui, private val press: (Int) -> Unit) : LinearLayout(ui.context) {
    init {
        orientation = HORIZONTAL
        ui.pad(this, D.TINY, D.DENSE)
        for ((code, title) in KEYS) {
            val icon = ICONS[code]
            val key = if (icon == null) {
                ui.button(title, size = D.SMALL) { press(code) }.also { it.setTextColor(ui.p.TEXT) }
            } else {
                ui.icon(icon, title) { press(code) }
            }
            key.setPadding(0, 0, 0, 0)
            key.background = ui.pressable(ui.p.FILL, ui.p.FILL_PRESSED, D.CONTROL)
            key.contentDescription = title
            if (code in HELD) Hold(key) { press(code) }
            key.minimumWidth = ui.dp(48)
            addView(key, LayoutParams(0, ui.dp(48), 1f).also { if (childCount > 0) it.marginStart = ui.dp(D.FINE) })
        }
    }

    /** Repeats [again] while [key] is held. */
    private class Hold(private val key: View, private val again: () -> Unit) : Runnable {
        private var repeated = false

        init {
            @SuppressLint("ClickableViewAccessibility")
            key.setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        repeated = false
                        view.postDelayed(this, FIRST_MS)
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.removeCallbacks(this)
                }
                // Letting go of a key that has repeated is not one more press.
                val over = repeated && event.actionMasked == MotionEvent.ACTION_UP
                if (over) view.isPressed = false
                over
            }
        }

        override fun run() {
            if (!key.isPressed || !key.isAttachedToWindow) return
            repeated = true
            if (VisionSession.prefs.haptics) key.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            again()
            key.postDelayed(this, NEXT_MS)
        }
    }

    private companion object {
        const val FIRST_MS = 400L
        const val NEXT_MS = 60L
        val KEYS = listOf(
            Keys.ESCAPE to "Esc", Keys.TAB to "Tab", Keys.LEFT to "Влево", Keys.UP to "Вверх", Keys.DOWN to "Вниз",
            Keys.RIGHT to "Вправо", Keys.BACKSPACE to "Стереть", Keys.ENTER to "Ввод",
        )
        val ICONS = mapOf(
            Keys.LEFT to R.drawable.uv_back, Keys.UP to R.drawable.uv_up, Keys.DOWN to R.drawable.uv_down,
            Keys.RIGHT to R.drawable.uv_forward, Keys.BACKSPACE to R.drawable.uv_erase, Keys.ENTER to R.drawable.uv_enter,
        )
        val HELD = setOf(Keys.LEFT, Keys.UP, Keys.DOWN, Keys.RIGHT, Keys.BACKSPACE)
    }
}
