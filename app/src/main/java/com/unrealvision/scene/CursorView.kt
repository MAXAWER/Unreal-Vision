package com.unrealvision.scene

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import com.unrealvision.ui.Palette

/**
 * The pointer: a soft dot, or an arrow for those who prefer one, with a ring around it that
 * fills up while a dwell click is pending.
 *
 * What it points at sits [hotSpotInset] pixels in from the view's top-left corner, leaving room for the
 * ring: place the view at the cursor position minus that inset.
 */
class CursorView(context: Context) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arrow = Path()
    private val ringBox = RectF()
    private var sizePx = 0
    private var pressed = false
    private var progress = 0f

    /** An arrow instead of the dot. */
    var arrowShape = false
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** Distance from the view's corner to the point that is clicked, on both axes. */
    var hotSpotInset = 0
        private set

    init {
        fill.style = Paint.Style.FILL
        outline.style = Paint.Style.STROKE
        outline.strokeJoin = Paint.Join.ROUND
        // Not pure black: black is invisible on the glasses.
        outline.color = Palette.PANEL
        ring.style = Paint.Style.STROKE
        ring.strokeCap = Paint.Cap.ROUND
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
        ring.strokeWidth = (s * 0.11f).coerceAtLeast(2f)
        val radius = s * 0.5f
        hotSpotInset = (radius + ring.strokeWidth).toInt() + 1
        ringBox.set(-radius, -radius, radius, radius)
        requestLayout()
        invalidate()
    }

    fun setPressed(pressed: Boolean, redraw: Boolean) {
        if (this.pressed == pressed) return
        this.pressed = pressed
        if (redraw) invalidate()
    }

    /** How full the dwell ring is, 0..1; 0 hides it. */
    fun setProgress(fraction: Float) {
        val next = fraction.coerceIn(0f, 1f)
        if (next == progress) return
        progress = next
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(sizePx + hotSpotInset, sizePx + hotSpotInset)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.translate(hotSpotInset.toFloat(), hotSpotInset.toFloat())
        if (progress > 0f) {
            ring.color = Palette.TRACK
            canvas.drawOval(ringBox, ring)
            ring.color = Palette.ACCENT
            canvas.drawArc(ringBox, -90f, 360f * progress, false, ring)
        }
        if (!arrowShape) {
            // The rim is dark, for pages as white as the dot itself.
            val radius = sizePx * if (pressed) 0.2f else 0.27f
            fill.color = RIM
            canvas.drawCircle(0f, 0f, radius + outline.strokeWidth * 0.7f, fill)
            fill.color = if (pressed) Palette.WHITE else DOT
            canvas.drawCircle(0f, 0f, radius, fill)
            return
        }
        fill.color = if (pressed) Palette.ACCENT else Palette.WHITE
        canvas.drawPath(arrow, fill)
        canvas.drawPath(arrow, outline)
    }

    private companion object {
        const val DOT = 0xE6FFFFFF.toInt()
        const val RIM = 0x73202126
    }
}
