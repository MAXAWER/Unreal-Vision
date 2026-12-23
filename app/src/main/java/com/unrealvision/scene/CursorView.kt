package com.unrealvision.scene

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.Spring
import com.unrealvision.ui.Motion

/**
 * The pointer: a soft dot, or an arrow for those who prefer one. A dark ring keeps it legible on a
 * white page, a thin light one around that on anything dark. It swells over what can be clicked and
 * gives under a press, and a ring around it fills up while letting it rest is about to click.
 *
 * What it points at sits [hotSpotInset] pixels in from the view's top-left corner, leaving room for the
 * ring: place the view at the cursor position minus that inset.
 */
class CursorView(context: Context) : View(context), Motion.Moving {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG)
    private val arrow = Path()
    private val ringBox = RectF()
    private var sizePx = 0
    private var pressed = false
    private var over = false
    private var progress = 0f

    /** How large it is drawn, 1 being at rest. */
    private val swell = Spring(1.0)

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
        line.style = Paint.Style.STROKE
        line.strokeJoin = Paint.Join.ROUND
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
        ring.strokeWidth = (s * 0.11f).coerceAtLeast(2f)
        val radius = s * 0.56f
        hotSpotInset = (radius + ring.strokeWidth).toInt() + 1
        ringBox.set(-radius, -radius, radius, radius)
        requestLayout()
        invalidate()
    }

    fun setPressed(pressed: Boolean, redraw: Boolean) {
        if (this.pressed == pressed) return
        this.pressed = pressed
        if (redraw) move()
    }

    /** It is over something that can be clicked. */
    fun setOver(over: Boolean) {
        if (this.over == over) return
        this.over = over
        move()
    }

    private val target: Double get() = if (pressed) GIVEN else if (over) SWOLLEN else 1.0

    private fun move() {
        if (Motion.still || !isAttachedToWindow || visibility != VISIBLE) {
            swell.snap(target)
            invalidate()
        } else {
            Motion.start(this)
        }
    }

    override fun step(dt: Double): Boolean {
        val feel = if (pressed) Feel.PRESS else if (over) Feel.HOVER else Feel.RELEASE
        swell.step(target, dt, feel.response, feel.damping)
        val rests = swell.rests(target, 0.002) || !isAttachedToWindow
        if (rests) swell.snap(target)
        invalidate()
        return !rests
    }

    /** How full the dwell ring is, 0..1; 0 hides it. */
    fun setProgress(fraction: Float) {
        val next = fraction.coerceIn(0f, 1f)
        if (next == progress) return
        progress = next
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // Swollen, the arrow reaches a little further than its square.
        val far = hotSpotInset + (sizePx * SWOLLEN * 1.08).toInt() + 1
        setMeasuredDimension(far, far)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.translate(hotSpotInset.toFloat(), hotSpotInset.toFloat())
        if (progress > 0f) {
            val width = ring.strokeWidth
            ring.color = DARK
            canvas.drawOval(ringBox, ring)
            // Its way is there on black as well, where the dark cannot be seen.
            ring.strokeWidth = width * 0.6f
            ring.color = WAY
            canvas.drawOval(ringBox, ring)
            ring.color = ACCENT
            canvas.drawArc(ringBox, -90f, 360f * progress, false, ring)
            ring.strokeWidth = width
        }
        val scale = swell.value.toFloat()
        if (arrowShape) drawArrow(canvas, scale) else drawDot(canvas, scale)
    }

    private fun drawDot(canvas: Canvas, scale: Float) {
        val radius = sizePx * DOT * scale
        val dark = sizePx * 0.055f
        val light = (sizePx * 0.028f).coerceAtLeast(1f)
        line.strokeWidth = light
        line.color = LIGHT_RING
        canvas.drawCircle(0f, 0f, radius + dark + light / 2, line)
        fill.color = DARK
        canvas.drawCircle(0f, 0f, radius + dark, fill)
        fill.color = if (pressed) PRESSED else BODY
        canvas.drawCircle(0f, 0f, radius, fill)
    }

    private fun drawArrow(canvas: Canvas, scale: Float) {
        canvas.scale(scale, scale)
        line.strokeWidth = sizePx * 0.15f
        line.color = LIGHT_RING
        canvas.drawPath(arrow, line)
        line.strokeWidth = sizePx * 0.095f
        line.color = DARK_RING
        canvas.drawPath(arrow, line)
        fill.color = if (pressed) PRESSED else BODY
        canvas.drawPath(arrow, fill)
    }

    private companion object {
        /** The dot's radius, as a share of the arrow's square. */
        const val DOT = 0.25f
        const val SWOLLEN = 1.3
        const val GIVEN = 0.78
        const val BODY = 0xFFF4F5F8.toInt()
        const val PRESSED = 0xFFFFFFFF.toInt()
        const val ACCENT = 0xFF6DB1FF.toInt()

        // On the glasses black is a hole in the light: nothing is darker on a white page.
        const val DARK = 0xC2000000.toInt()
        const val DARK_RING = 0xFF000000.toInt()
        const val WAY = 0x4DFFFFFF
        const val LIGHT_RING = 0x8CFFFFFF.toInt()
    }
}
