package com.unrealvision.phone

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import com.unrealvision.core.Size
import com.unrealvision.core.desk.DeskPreset
import com.unrealvision.core.desk.DeskScreen
import com.unrealvision.core.desk.Placing
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max

/**
 * The screens as they stand around the user, drawn small: those at the sides turn towards the
 * viewer. Without screens, a few windows standing about.
 */
@SuppressLint("ViewConstructor")
class DeskPicture(private val ui: Ui) : View(ui.context) {
    private class Shape(val path: Path, val panes: Path, val bright: Boolean)

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pane = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shapes: List<Shape> = emptyList()

    var screens: List<DeskScreen> = emptyList()
        set(value) {
            if (field == value) return
            field = value
            settle()
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val round = CornerPathEffect(ui.dp(5).toFloat())
        fill.pathEffect = round
        edge.pathEffect = round
        pane.pathEffect = CornerPathEffect(ui.dp(2.5f).toFloat())
        pane.color = Palette.WHITE
        edge.style = Paint.Style.STROKE
        edge.strokeWidth = ui.density
        edge.color = (ui.p.ACCENT and 0xFFFFFF) or 0x59000000
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = settle()

    /** Yaw and pitch of the middle, and half of the width and height, all as angles. */
    private class Seen(val yaw: Double, val pitch: Double, val wide: Double, val high: Double)

    private fun settle() {
        if (width == 0 || height == 0) return
        val seen = if (screens.isEmpty()) WINDOWS else screens.map {
            Seen(it.yaw, it.pitch, it.width * it.zoom / FOCAL / 2, it.height * it.zoom / FOCAL / 2)
        }
        val left = seen.minOf { it.yaw - it.wide }
        val right = seen.maxOf { it.yaw + it.wide }
        val low = seen.minOf { it.pitch - it.high }
        val top = seen.maxOf { it.pitch + it.high }
        // One screen alone is not to fill the picture: it would look like something else.
        val scale = minOf(width / max(right - left, ONE * 1.35), height / max(top - low, ONE * 0.72))
        val middle = (left + right) / 2
        // It stands at the end of its card, in line with what is below.
        val centre = width - (right - left) * scale / 2
        val level = (low + top) / 2
        val front = seen.minByOrNull { abs(it.yaw) }
        shapes = seen.map { one ->
            val turn = (one.yaw - middle).coerceIn(-1.2, 1.2)
            val x = centre + (one.yaw - middle) * scale
            val y = height / 2 - (one.pitch - level) * scale
            val halfWide = (one.wide * scale - ui.dp(2)) * (0.55 + 0.45 * cos(turn))
            val half = one.high * scale - ui.dp(2)
            // The outer edge is nearer to the viewer, and taller.
            val lean = 0.16 * turn
            val path = Path()
            path.moveTo((x - halfWide).toFloat(), (y - half * (1 - lean)).toFloat())
            path.lineTo((x + halfWide).toFloat(), (y - half * (1 + lean)).toFloat())
            path.lineTo((x + halfWide).toFloat(), (y + half * (1 + lean)).toFloat())
            path.lineTo((x - halfWide).toFloat(), (y + half * (1 - lean)).toFloat())
            path.close()
            // What stands on a screen: two windows sharing it, or one that fills it.
            val panes = Path()
            if (screens.isNotEmpty()) {
                val gap = ui.dp(4).toDouble()
                val split = if (one === front) x + halfWide * 0.18 else x + halfWide
                fun pane(l: Double, r: Double) {
                    fun tall(at: Double) = (half - gap) * (1 + lean * (at - x) / halfWide)
                    panes.moveTo(l.toFloat(), (y - tall(l)).toFloat())
                    panes.lineTo(r.toFloat(), (y - tall(r)).toFloat())
                    panes.lineTo(r.toFloat(), (y + tall(r)).toFloat())
                    panes.lineTo(l.toFloat(), (y + tall(l)).toFloat())
                    panes.close()
                }
                pane(x - halfWide + gap, split - if (one === front) gap / 2 else gap)
                if (one === front) pane(split + gap / 2, x + halfWide - gap)
            }
            Shape(path, panes, one === front)
        }
        val strong = ui.p.ACCENT
        fill.shader = LinearGradient(
            0f, 0f, 0f, height.toFloat(), (strong and 0xFFFFFF) or (0xE6 shl 24), (strong and 0xFFFFFF) or (0x99 shl 24), Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        for (shape in shapes) {
            fill.alpha = if (shape.bright) 255 else 110
            canvas.drawPath(shape.path, fill)
            canvas.drawPath(shape.path, edge)
            pane.alpha = if (shape.bright) 110 else 60
            canvas.drawPath(shape.panes, pane)
        }
    }

    companion object {
        /** A ready-made set as it will stand once it is up. */
        fun screensOf(preset: DeskPreset): List<DeskScreen> {
            val rows = preset.rows(Size(1920, 1080))
            val screens = rows.flatten().mapIndexed { index, size -> DeskScreen(index + 1, size.width, size.height) }
            return Placing.arrange(screens, rows.map { it.size }, FOCAL, Math.toRadians(2.0), 0.0)
        }

        /** Pixels to a radian in the middle of the glasses' view, and how wide a usual screen is there. */
        private const val FOCAL = 2595.0
        private const val ONE = 1920 / FOCAL
        private val WINDOWS = listOf(Seen(-0.62, 0.05, 0.22, 0.15), Seen(0.0, 0.0, 0.30, 0.19), Seen(0.60, -0.04, 0.20, 0.17))
    }
}
