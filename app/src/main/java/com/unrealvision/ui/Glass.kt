package com.unrealvision.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.min

/**
 * A pane of lit glass: a soft grey body a little brighter towards the top, and a hairline edge
 * that catches the light above and fades around the sides.
 *
 * The glasses add light to the world, so a pane cannot darken what is behind it with a shadow; the
 * edge is what lifts it off the background.
 */
class Glass(
    private val radius: Float,
    private val hair: Float,
    /** 0 a thin pane for controls floating alone, 1 the body of a panel. */
    private val body: Float = 1f,
    private val tint: Int = 0,
) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val shape = Path()
    private var strength = 255

    init {
        edge.style = Paint.Style.STROKE
        edge.strokeWidth = hair
    }

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        val top = bounds.top.toFloat()
        val bottom = bounds.bottom.toFloat()
        val base = if (tint != 0) tint else BODY
        val alpha = (255 * (0.80f + 0.17f * body)).toInt()
        fill.shader = LinearGradient(
            0f, top, 0f, bottom,
            intArrayOf(lift(base, 0.115f, alpha), lift(base, 0.045f, alpha), lift(base, 0.02f, alpha)),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
        )
        edge.shader = LinearGradient(
            bounds.left.toFloat(), top, bounds.left + bounds.width() * 0.35f, bottom,
            intArrayOf(0x8CFFFFFF.toInt(), 0x24FFFFFF, 0x14FFFFFF, 0x3DFFFFFF),
            floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP,
        )
        box.set(bounds)
        box.inset(hair / 2, hair / 2)
        val r = min(radius, min(box.width(), box.height()) / 2)
        smoothRect(shape, box, r)
    }

    override fun draw(canvas: Canvas) {
        fill.alpha = strength
        edge.alpha = strength
        canvas.drawPath(shape, fill)
        canvas.drawPath(shape, edge)
    }

    override fun getOutline(outline: android.graphics.Outline) {
        outline.setRoundRect(bounds, min(radius, min(bounds.width(), bounds.height()) / 2f))
    }

    override fun setAlpha(alpha: Int) {
        strength = alpha
        invalidateSelf()
    }

    override fun setColorFilter(filter: ColorFilter?) {
        fill.colorFilter = filter
        edge.colorFilter = filter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        private const val BODY = 0xFF1A1B20.toInt()

        /** [color] mixed with [amount] of white, at [alpha]. */
        private fun lift(color: Int, amount: Float, alpha: Int): Int {
            fun channel(shift: Int): Int {
                val c = color shr shift and 0xFF
                return (c + (255 - c) * amount).toInt()
            }
            return (alpha shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
        }

        /**
         * A rectangle whose corners grow out of the sides instead of starting at once: the
         * curve begins earlier than a circular arc of [radius] would, which the eye reads as one
         * continuous outline.
         */
        fun smoothRect(path: Path, box: RectF, radius: Float) {
            path.reset()
            val limit = min(box.width(), box.height()) / 2
            val r = min(radius, limit)
            if (r <= 0f) {
                path.addRect(box, Path.Direction.CW)
                return
            }
            // Where there is no room for the longer approach (capsules) a plain arc it is.
            val reach = min(r * 1.32f, limit)
            if (reach < r * 1.12f) {
                path.addRoundRect(box, r, r, Path.Direction.CW)
                return
            }
            // One curve per corner that passes the diagonal where the circular arc would.
            val c = (8 * 0.2929f * r - reach) / 3
            with(box) {
                path.moveTo(left + reach, top)
                path.lineTo(right - reach, top)
                path.cubicTo(right - c, top, right, top + c, right, top + reach)
                path.lineTo(right, bottom - reach)
                path.cubicTo(right, bottom - c, right - c, bottom, right - reach, bottom)
                path.lineTo(left + reach, bottom)
                path.cubicTo(left + c, bottom, left, bottom - c, left, bottom - reach)
                path.lineTo(left, top + reach)
                path.cubicTo(left, top + c, left + c, top, left + reach, top)
            }
            path.close()
        }
    }
}
