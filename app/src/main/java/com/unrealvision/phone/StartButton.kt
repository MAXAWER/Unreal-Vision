package com.unrealvision.phone

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.widget.TextView
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Fonts
import com.unrealvision.ui.Motion
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Squish
import com.unrealvision.ui.Ui
import kotlin.math.PI
import kotlin.math.sin

/**
 * The one button that makes sense now: a white capsule, the brightest thing on the page. When it is
 * to say something else it gives and springs back with the new word; while the app is busy it is a
 * trace of itself with three dots breathing in it.
 */
@SuppressLint("ViewConstructor")
class StartButton(private val ui: Ui, private val press: () -> Unit) : TextView(ui.context), Motion.Moving {
    private val squish = Squish(this, 1.0, 0.95).also { it.follow() }
    private val swap = Swap(this)
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    private var clock = 0.0
    private var busy = false
    private var shown: Pair<String, Boolean>? = null

    init {
        gravity = Gravity.CENTER
        includeFontPadding = false
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.sp(D.LEAD))
        typeface = Fonts.get(600, D.LEAD)
        setTextColor(INK)
        ui.pad(this, D.GUTTER, D.INSET)
        dot.color = Palette.WHITE
        ui.action(this) { if (!busy) press() }
        minimumHeight = ui.dp(HEIGHT)
    }

    fun show(title: String, working: Boolean) {
        val next = title to working
        if (next == shown) return
        shown = next
        squish.aim(Squish.State.PRESS)
        swap.to(next) {
            busy = working
            text = if (working) "" else title
            contentDescription = if (working) "Подождите" else title
            background = if (working) ui.rounded(0x33FFFFFF, D.CAPSULE) else ui.pressable(Palette.WHITE, 0xFFD9DBE3.toInt(), D.CAPSULE)
            isEnabled = !working
            if (working) Motion.start(this)
            squish.aim(Squish.State.REST)
        }
    }

    override fun step(dt: Double): Boolean {
        clock += dt
        invalidate()
        return busy && isShown && !Motion.still
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && busy) Motion.start(this)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!busy) return
        val radius = ui.dp(4).toFloat()
        for (i in -1..1) {
            val swell = 0.5f + 0.5f * sin(clock * 2 * PI / PERIOD - i * 0.9).toFloat()
            dot.alpha = (110 + 145 * swell).toInt()
            canvas.drawCircle(width / 2f + i * radius * 3.6f, height / 2f, radius * (0.78f + 0.34f * swell), dot)
        }
    }

    private companion object {
        const val HEIGHT = 56
        const val PERIOD = 1.3
        const val INK = 0xFF121317.toInt()
    }
}
