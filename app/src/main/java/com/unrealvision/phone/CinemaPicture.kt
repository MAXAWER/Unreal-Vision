package com.unrealvision.phone

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import com.unrealvision.ui.Ui

/** A dark hall with a wide, slightly curved screen in it whose light falls on the floor. */
@SuppressLint("ViewConstructor")
class CinemaPicture(private val ui: Ui) : View(ui.context) {
    private val hall = Paint(Paint.DITHER_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val film = Paint(Paint.ANTI_ALIAS_FLAG)
    private val flat = Paint(Paint.ANTI_ALIAS_FLAG)
    private val floor = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val screen = Path()
    private val near = Path()
    private val far = Path()
    private val light = Path()
    private var sunX = 0f
    private var sunY = 0f

    /** Where the words over the lower part begin; the screen stands above them. */
    var floorAt = 0.66f
        set(value) {
            if (field == value) return
            field = value
            settle(width.toFloat(), height.toFloat())
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = settle(w.toFloat(), h.toFloat())

    private fun settle(w: Float, h: Float) {
        if (w <= 0 || h <= 0) return
        val room = h * floorAt
        val wide = minOf(w * 0.78f, room * 0.80f * 2.2f)
        val high = wide / 2.2f
        val left = (w - wide) / 2
        val right = left + wide
        val top = (room - high) * 0.52f
        val bottom = top + high
        val bend = high * 0.09f
        hall.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(0xFF1A1430.toInt(), 0xFF120E22.toInt(), 0xFF0B0916.toInt()), null, Shader.TileMode.CLAMP)
        glow.shader = RadialGradient(w / 2, top + high / 2, wide * 0.72f, intArrayOf(0x80E0789A.toInt(), 0x338A5AD0, 0x00000000), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        film.shader = LinearGradient(0f, top, 0f, bottom, intArrayOf(0xFF3E2D78.toInt(), 0xFFB4537F.toInt(), 0xFFFFB07C.toInt()), null, Shader.TileMode.CLAMP)
        // The upper and lower edge curve, and the corners between them and the sides are round.
        val round = ui.dp(12).toFloat()
        val dip = bend * 2 * round / wide
        screen.reset()
        screen.moveTo(left, top + round)
        screen.quadTo(left, top, left + round, top + dip)
        screen.quadTo(w / 2, top + bend, right - round, top + dip)
        screen.quadTo(right, top, right, top + round)
        screen.lineTo(right, bottom - round)
        screen.quadTo(right, bottom, right - round, bottom - dip)
        screen.quadTo(w / 2, bottom - bend, left + round, bottom - dip)
        screen.quadTo(left, bottom, left, bottom - round)
        screen.close()
        fun hills(path: Path, level: Float, rise: Float, shift: Float) {
            path.reset()
            path.moveTo(left, bottom + high)
            for (i in 0..24) {
                val t = i / 24f
                val wave = kotlin.math.sin((t * 5.2f + shift).toDouble()).toFloat() * 0.6f + kotlin.math.sin((t * 11f + shift * 2).toDouble()).toFloat() * 0.25f
                path.lineTo(left + wide * t, top + high * level - wave * high * rise)
            }
            path.lineTo(right, bottom + high)
            path.close()
        }
        hills(far, 0.70f, 0.10f, 0.4f)
        hills(near, 0.84f, 0.08f, 2.6f)
        sunX = left + wide * 0.62f
        sunY = top + high * 0.52f
        // What the screen throws on the floor grows wider towards the viewer.
        light.reset()
        light.moveTo(left + wide * 0.06f, bottom + high * 0.10f)
        light.lineTo(right - wide * 0.06f, bottom + high * 0.10f)
        light.lineTo(right + wide * 0.16f, bottom + high * 0.75f)
        light.lineTo(left - wide * 0.16f, bottom + high * 0.75f)
        light.close()
        floor.shader = LinearGradient(0f, bottom, 0f, bottom + high * 0.75f, 0x2EFF9F80, 0x00FF9F80, Shader.TileMode.CLAMP)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPaint(hall)
        canvas.drawPaint(glow)
        canvas.drawPath(light, floor)
        canvas.drawPath(screen, film)
        val save = canvas.save()
        canvas.clipPath(screen)
        flat.color = 0xFFFFE9C8.toInt()
        canvas.drawCircle(sunX, sunY, ui.dp(11).toFloat(), flat)
        flat.color = 0xFF6B3A6E.toInt()
        canvas.drawPath(far, flat)
        flat.color = 0xFF34204A.toInt()
        canvas.drawPath(near, flat)
        canvas.restoreToCount(save)
    }
}
