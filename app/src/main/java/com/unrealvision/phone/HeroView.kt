package com.unrealvision.phone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import com.unrealvision.Scenery
import com.unrealvision.shell.SceneryView
import com.unrealvision.ui.Glass
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui

/**
 * The picture at the top of the phone's main screen: the spatial desktop as the glasses show it,
 * three windows standing around the viewer in the evening light with the dock below them.
 */
@SuppressLint("ViewConstructor")
class HeroView(context: Context, private val ui: Ui) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val matrix = Matrix()
    private val shape = Path()
    private val frame = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        // The place, seen towards the light.
        val scenery = picture()
        val shader = BitmapShader(scenery, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val scale = h / (scenery.height * 0.62f)
        matrix.setScale(scale, scale)
        matrix.postTranslate(w / 2 - scenery.width / 2f * scale, -scenery.height * 0.26f * scale)
        shader.setLocalMatrix(matrix)
        paint.shader = shader
        canvas.drawRect(0f, 0f, w, h, paint)

        val high = minOf(h * 0.36f, w * 0.31f)
        val wide = high * 1.6f
        val middle = h * 0.29f
        pane(canvas, w / 2 - wide * 1.04f, middle, wide, high, 38f, SIDE)
        pane(canvas, w / 2 + wide * 1.04f, middle, wide, high, -38f, SIDE)
        pane(canvas, w / 2, middle, wide, high, 0f, FRONT)

        // The bar the front window is held by, and the dock.
        paint.shader = null
        paint.color = 0xCCFFFFFF.toInt()
        val bar = middle + high / 2 + high * 0.075f
        val thick = high * 0.013f
        canvas.drawRoundRect(w / 2 - high * 0.14f, bar - thick, w / 2 + high * 0.14f, bar + thick, thick, thick, paint)
        val dot = high * 0.075f
        val dockY = middle + high / 2 + high * 0.29f
        val dock = Glass(h, ui.density, 0.6f)
        val count = COLOURS.size
        dock.setBounds((w / 2 - dot * 2.7f * count / 2 - dot * 0.4f).toInt(), (dockY - dot * 1.75f).toInt(), (w / 2 + dot * 2.7f * count / 2 + dot * 0.4f).toInt(), (dockY + dot * 1.75f).toInt())
        dock.draw(canvas)
        COLOURS.forEachIndexed { i, colour ->
            paint.color = colour
            canvas.drawCircle(w / 2 + (i - (count - 1) / 2f) * dot * 2.7f, dockY, dot, paint)
        }
    }

    /** The lower part darkens, so that the words lying on it are easy to read. */
    override fun onDrawForeground(canvas: Canvas) {
        paint.shader = LinearGradient(0f, height * 0.55f, 0f, height * 0.82f, 0x000B0914, 0xE60B0914.toInt(), Shader.TileMode.CLAMP)
        canvas.drawRect(0f, height * 0.55f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
    }

    /** One window, turned [angle] degrees about its own upright axis. */
    private fun pane(canvas: Canvas, cx: Float, cy: Float, w: Float, h: Float, angle: Float, lines: Int) {
        val save = canvas.save()
        // Seen from the middle: the edge that is turned towards the viewer stands taller.
        val turn = Math.toRadians(angle.toDouble())
        val away = h * 4f
        val half = (w / 2 * Math.cos(turn)).toFloat()
        val near = away / (away - w / 2 * Math.sin(-turn).toFloat())
        val far = away / (away + w / 2 * Math.sin(-turn).toFloat())
        val from = floatArrayOf(-w / 2, -h / 2, w / 2, -h / 2, w / 2, h / 2, -w / 2, h / 2)
        val to = floatArrayOf(
            cx - half * far, cy - h / 2 * far, cx + half * near, cy - h / 2 * near,
            cx + half * near, cy + h / 2 * near, cx - half * far, cy + h / 2 * far,
        )
        matrix.setPolyToPoly(from, 0, to, 0, 4)
        canvas.concat(matrix)
        frame.set(-w / 2, -h / 2, w / 2, h / 2)
        Glass.smoothRect(shape, frame, h * 0.1f)
        paint.shader = LinearGradient(0f, -h / 2, 0f, h / 2, 0xF7FFFFFF.toInt(), if (lines == FRONT) 0xF0F0F1F6.toInt() else 0xD9E9EAF1.toInt(), Shader.TileMode.CLAMP)
        canvas.drawPath(shape, paint)
        paint.shader = null
        val unit = h / 20
        fun block(x: Float, y: Float, width: Float, height: Float, colour: Int) {
            paint.color = colour
            canvas.drawRoundRect(-w / 2 + x * unit, -h / 2 + y * unit, -w / 2 + (x + width) * unit, -h / 2 + (y + height) * unit, unit * 0.5f, unit * 0.5f, paint)
        }
        if (lines == FRONT) {
            block(1.6f, 1.6f, 7f, 16.8f, 0xFFE4E6EE.toInt())
            block(2.4f, 2.8f, 4.2f, 1.1f, 0xFF9FA3B2.toInt())
            for (i in 0..3) block(2.4f, 5.2f + i * 2.2f, 5.4f - i % 2, 0.9f, 0xFFC3C6D2.toInt())
            block(10.6f, 2.4f, 11f, 1.8f, 0xFF2B2E3A.toInt())
            for (i in 0..2) block(10.6f, 5.8f + i * 1.9f, 18.6f - i * 3, 0.9f, 0xFFB8BBC8.toInt())
            block(10.6f, 12f, 9f, 6f, 0xFF5B8DFF.toInt())
            block(20.4f, 12f, 9f, 6f, 0xFFFFB057.toInt())
        } else {
            block(1.8f, 2.2f, 12f, 1.6f, 0xFF3A3D4B.toInt())
            for (i in 0..4) block(1.8f, 6f + i * 2.3f, 22f - i * 2.6f, 0.9f, 0xFFAEB1C0.toInt())
        }
        canvas.restoreToCount(save)
    }

    private companion object {
        const val FRONT = 0
        const val SIDE = 1
        val COLOURS = intArrayOf(0xFFFF5B52.toInt(), 0xFFFFC23D.toInt(), 0xFF3FCB74.toInt(), 0xFF3B93FF.toInt(), 0xFF9B6BFF.toInt())
        private var kept: Bitmap? = null

        /** Painted once for the process; small, as it is soft anyway. */
        fun picture(): Bitmap = kept ?: SceneryView.bitmapOf(Scenery.DUSK, 1600, 400).also { kept = it }
    }
}
