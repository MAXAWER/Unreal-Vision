package com.unrealvision.scene

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View

/**
 * The pointer arrow. Its hot spot is the view's top-left corner, so placing the cursor is a
 * plain translation.
 */
class CursorView(context: Context) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arrow = Path()
    private var sizePx = 0
    private var pressed = false

    init {
        fill.style = Paint.Style.FILL
        outline.style = Paint.Style.STROKE
        outline.strokeJoin = Paint.Join.ROUND
        // Not pure black: black is invisible on the glasses.
        outline.color = 0xFF2A2F36.toInt()
        setSize(48)
    }

    /** Edge of the square the arrow is drawn in, in pixels. */
    fun setSize(size: Int) {
        val clamped = size.coerceIn(16, 256)
        if (clamped == sizePx) return
        sizePx = clamped
        val s = clamped.toFloat()
        arrow.reset()
        arrow.moveTo(0.04f * s, 0.04f * s)
        arrow.lineTo(0.04f * s, 0.80f * s)
        arrow.lineTo(0.24f * s, 0.62f * s)
        arrow.lineTo(0.40f * s, 0.96f * s)
        arrow.lineTo(0.53f * s, 0.90f * s)
        arrow.lineTo(0.38f * s, 0.57f * s)
        arrow.lineTo(0.64f * s, 0.57f * s)
        arrow.close()
        outline.strokeWidth = (s * 0.055f).coerceAtLeast(1.5f)
        requestLayout()
        invalidate()
    }

    fun setPressed(pressed: Boolean, redraw: Boolean) {
        if (this.pressed == pressed) return
        this.pressed = pressed
        if (redraw) invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(sizePx, sizePx)
    }

    override fun onDraw(canvas: Canvas) {
        fill.color = if (pressed) 0xFF4C8DFF.toInt() else 0xFFFFFFFF.toInt()
        canvas.drawPath(arrow, fill)
        canvas.drawPath(arrow, outline)
    }
}
