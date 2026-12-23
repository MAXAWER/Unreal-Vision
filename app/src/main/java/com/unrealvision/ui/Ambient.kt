package com.unrealvision.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import com.unrealvision.Scenery
import kotlin.math.max

/**
 * What the phone's pages lie on: soft light in the colours of the surroundings the user has chosen
 * for the glasses. Without it the glass above would have nothing to show.
 */
class Ambient(private val day: Boolean, scenery: Scenery) : Drawable() {
    private class Glow(val x: Float, val y: Float, val reach: Float, val color: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    }

    private val base = if (day) 0xFFF1F2F7.toInt() else 0xFF0B0C10.toInt()
    private val glows = tints(scenery).let { (first, second, third) ->
        val strength = if (day) 0x70 else 0x5C
        listOf(
            Glow(0.02f, 0.02f, 0.95f, tint(first, strength)),
            Glow(1.05f, 0.34f, 0.85f, tint(second, strength)),
            Glow(0.10f, 1.02f, 0.95f, tint(third, strength)),
        )
    }

    private fun tint(color: Int, alpha: Int) = (alpha shl 24) or (color and 0xFFFFFF)

    /** Pale by day, deep by night. */
    private fun tints(scenery: Scenery): Triple<Int, Int, Int> = when (scenery) {
        Scenery.ROOM -> if (day) Triple(0xA9C8FF, 0xD9C7FF, 0xFFD9BF) else Triple(0x2A4FA8, 0x5A3A9C, 0x0E5A70)
        Scenery.DUSK -> if (day) Triple(0xFFC6B0, 0xF3BFE0, 0xC4C6FF) else Triple(0x8A3550, 0x5C2F86, 0x7A4A20)
        Scenery.AURORA -> if (day) Triple(0xA8E9D2, 0xB4D6FF, 0xCFF0B8) else Triple(0x0E6B5C, 0x1F4F9A, 0x2F6B2C)
        Scenery.NIGHT -> if (day) Triple(0xB4C3FF, 0xC9D3F5, 0xBFE0FF) else Triple(0x26348C, 0x3A2A78, 0x123C66)
        Scenery.STUDIO -> if (day) Triple(0xD5DAE6, 0xE3E0EC, 0xD9E4EA) else Triple(0x3A3F52, 0x33313F, 0x2A3B44)
    }

    override fun onBoundsChange(bounds: Rect) {
        val side = max(bounds.width().toFloat(), bounds.height() * 0.62f)
        for (glow in glows) {
            val clear = glow.color and 0xFFFFFF
            glow.paint.shader = RadialGradient(
                bounds.left + bounds.width() * glow.x, bounds.top + bounds.height() * glow.y,
                (side * glow.reach).coerceAtLeast(1f),
                // Falls off like light, not like a cone.
                intArrayOf(glow.color, tint(glow.color, (glow.color ushr 24) * 5 / 9), tint(glow.color, (glow.color ushr 24) / 6), clear),
                floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP,
            )
        }
    }

    override fun draw(canvas: Canvas) {
        val save = canvas.save()
        canvas.clipRect(bounds)
        canvas.drawColor(base)
        for (glow in glows) canvas.drawPaint(glow.paint)
        canvas.restoreToCount(save)
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(filter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}

/**
 * A card of the phone: a pane so near to the soft light behind it that blurring that would change
 * nothing. It is lit from above, and pressed it takes in more light.
 */
class SoftCard(private val radius: Float, private val hair: Float, private val day: Boolean, private val lit: Boolean = false) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.style = Paint.Style.STROKE
        it.strokeWidth = hair
    }
    private val shape = Path()
    private val box = RectF()

    override fun onBoundsChange(bounds: Rect) {
        box.set(bounds)
        box.inset(hair / 2, hair / 2)
        Glass.smoothRect(shape, box, radius)
        fill.color = when {
            day -> if (lit) 0xE0FFFFFF.toInt() else 0xB8FFFFFF.toInt()
            else -> if (lit) 0x2EFFFFFF else 0x17FFFFFF
        }
        val above = if (day) 0xFFFFFFFF.toInt() else 0x40FFFFFF
        val below = if (day) 0x5CFFFFFF else 0x12FFFFFF
        edge.shader = LinearGradient(
            0f, bounds.top.toFloat(), 0f, bounds.bottom.toFloat(), above, below, Shader.TileMode.CLAMP,
        )
    }

    override fun draw(canvas: Canvas) {
        canvas.drawPath(shape, fill)
        canvas.drawPath(shape, edge)
    }

    override fun getOutline(outline: Outline) {
        outline.setRoundRect(bounds, radius)
    }

    override fun setAlpha(alpha: Int) = Unit

    override fun setColorFilter(filter: ColorFilter?) = Unit

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
