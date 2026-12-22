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
import android.os.Build
import android.view.View
import androidx.annotation.RequiresApi
import kotlin.math.min

/**
 * A pane of glass. On a [GlassStage] and with an Android that can (12 and later) it is ground
 * glass: what is behind it shines through blurred and bends at the rim, see [Backdrop]. Elsewhere,
 * and when drawn into a bitmap, it is painted: a soft grey body a little brighter towards the
 * top, and a hairline edge that catches the light above and fades around the sides.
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
    /** What ground glass adds to what shines through it, with its strength as the alpha. */
    private val ground: Int = 0,
) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val shape = Path()
    private var strength = 255

    /** The view it is drawn in, when it is not that view's background. */
    var owner: View? = null
    private var stage: GlassStage? = null
    private var pane: Any? = null
    private val thin by lazy(LazyThreadSafetyMode.NONE) { Glass(radius, hair, body * 0.4f - 2.6f, tint) }

    init {
        edge.style = Paint.Style.STROKE
        edge.strokeWidth = hair
    }

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        val top = bounds.top.toFloat()
        val bottom = bounds.bottom.toFloat()
        val base = if (tint != 0) tint else BODY
        val alpha = (255 * (0.80f + 0.17f * body)).toInt().coerceIn(0, 255)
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

    /** The ground pane, brought up to date; null where there is none. */
    @RequiresApi(31)
    private fun groundPane(): GlassPane? {
        val view = owner ?: callback as? View ?: return null
        var made = pane as? GlassPane
        if (made == null || made.owner !== view || stage == null) {
            stage = Backdrop.stageOf(view) ?: return null
            made = GlassPane(view, radius, hair, if (ground != 0) ground else GROUND).also { pane = it }
        }
        val backdrop = stage?.backdrop ?: return null
        made.setBounds(bounds.left, bounds.top, bounds.right, bounds.bottom)
        made.setAlpha(strength / 255f)
        return if (backdrop.show(made)) made else null
    }

    override fun draw(canvas: Canvas) {
        if (Build.VERSION.SDK_INT >= 31 && canvas.isHardwareAccelerated) {
            val pane = groundPane()
            if (pane != null) {
                pane.draw(canvas)
                if (pane.bare) {
                    thin.bounds = bounds
                    thin.paint(canvas, strength)
                }
                return
            }
        }
        paint(canvas, strength)
    }

    private fun paint(canvas: Canvas, strength: Int) {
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

        /** What ground glass adds to what shines through it: a little dusk, for the text's sake. */
        private const val GROUND = 0x30101218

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
