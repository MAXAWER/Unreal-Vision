package com.unrealvision.core.layout

import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import com.unrealvision.core.alignDown
import kotlin.math.atan
import kotlin.math.hypot

/** How the screens of the multi-display mode stand around the user. */
enum class Arrangement(val label: String) {
    /** In a row on an arc around the user, each one facing them. */
    ARC("Дугой"),

    /** In a row on one flat wall, like monitors side by side. */
    FLAT("Плоско"),

    /** On an arc in two rows, one above the other. */
    TWO_ROWS("Два ряда"),

    /** One above the other, each facing the user. */
    COLUMN("Столбиком"),
}

/** The shape of one screen, as width to height. */
enum class ScreenShape(val label: String, val wide: Int, val high: Int) {
    WIDE("16:9", 16, 9),
    TALL("9:16", 9, 16),
    ULTRAWIDE("21:9", 21, 9),
    CLASSIC("4:3", 4, 3),
    SQUARE("1:1", 1, 1),
}

/** One screen: its [shape] and its height in percent of the glasses' view. */
data class ScreenSpec(val shape: ScreenShape = ScreenShape.WIDE, val sizePercent: Int = 100) {
    fun format(): String = "${shape.name}@$sizePercent"

    companion object {
        const val MIN_SIZE = 50
        const val MAX_SIZE = 160

        fun parse(text: String): ScreenSpec? {
            val parts = text.trim().split('@')
            val shape = ScreenShape.entries.firstOrNull { it.name == parts.getOrNull(0) } ?: return null
            val size = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(MIN_SIZE, MAX_SIZE) ?: 100
            return ScreenSpec(shape, size)
        }

        fun parseList(text: String?): List<ScreenSpec> = text.orEmpty().split(',').mapNotNull { parse(it) }

        fun formatList(specs: List<ScreenSpec>): String = specs.joinToString(",") { it.format() }

        /** [specs] made exactly [count] long: missing screens are like the last one (or 16:9). */
        fun fit(specs: List<ScreenSpec>, count: Int): List<ScreenSpec> =
            List(count) { specs.getOrNull(it) ?: specs.lastOrNull() ?: ScreenSpec() }
    }
}

/**
 * Where the screens of the multi-display mode are.
 *
 * For input and layout every screen is a rectangle on one flat canvas, laid out in a grid of
 * [rows] × [columns] cells [gap] pixels apart, in the same order as they stand in space; the
 * cursor goes from one to the next across their touching edges. In space each one hangs on its
 * own plane one focal length away, so that it is seen pixel for pixel when faced, except in the
 * [Arrangement.FLAT] arrangement, where they share one plane.
 */
class ScreenLayout(
    specs: List<ScreenSpec>,
    val arrangement: Arrangement,
    val view: Size,
    val gap: Int,
) : PlaneLayout {
    val specs: List<ScreenSpec> = specs.ifEmpty { listOf(ScreenSpec()) }
    override val count: Int get() = specs.size

    val rows: Int = when (arrangement) {
        Arrangement.TWO_ROWS -> if (specs.size > 1) 2 else 1
        Arrangement.COLUMN -> specs.size
        else -> 1
    }
    val columns: Int = (specs.size + rows - 1) / rows

    fun row(index: Int): Int = index / columns

    fun column(index: Int): Int = index % columns

    /** Pixel size of screen [index]: its height is a share of the view's, its width follows the shape. */
    fun size(index: Int): Size {
        val spec = specs[index]
        val height = (view.height * spec.sizePercent / 100).alignDown(2).coerceAtLeast(100)
        val width = (height.toLong() * spec.shape.wide / spec.shape.high).toInt().alignDown(2).coerceAtLeast(100)
        return Size(width, height)
    }

    private val columnWidth = IntArray(columns) { c -> (0 until count).filter { column(it) == c }.maxOf { size(it).width } }
    private val rowHeight = IntArray(rows) { r -> (0 until count).filter { row(it) == r }.maxOf { size(it).height } }
    private val columnLeft = IntArray(columns).also { left -> for (c in 1 until columns) left[c] = left[c - 1] + columnWidth[c - 1] + gap }
    private val rowTop = IntArray(rows).also { top -> for (r in 1 until rows) top[r] = top[r - 1] + rowHeight[r - 1] + gap }

    override val canvas: Size = Size(
        columnLeft[columns - 1] + columnWidth[columns - 1],
        rowTop[rows - 1] + rowHeight[rows - 1],
    )

    /** Screen [index] on the canvas: centred in its grid cell. */
    override fun rect(index: Int): IRect {
        val size = size(index)
        val c = column(index)
        val r = row(index)
        val left = columnLeft[c] + (columnWidth[c] - size.width) / 2
        val top = rowTop[r] + (rowHeight[r] - size.height) / 2
        return IRect.ofSize(left, top, size.width, size.height)
    }

    /** Screen [index] without the strip of [taskbar] pixels at its bottom. */
    fun usable(index: Int, taskbar: Int): IRect {
        val rect = rect(index)
        return IRect(rect.left, rect.top, rect.right, (rect.bottom - taskbar).coerceAtLeast(rect.top + 1))
    }

    /** The screen at ([x], [y]) on the canvas, or -1 in a gap. */
    override fun screenAt(x: Float, y: Float): Int = (0 until count).firstOrNull { rect(it).contains(x, y) } ?: -1

    /** The screen nearest to ([x], [y]). */
    override fun nearest(x: Float, y: Float): Int = (0 until count).minBy { distanceTo(it, x, y) }

    private fun distanceTo(index: Int, x: Float, y: Float): Float {
        val rect = rect(index)
        val dx = maxOf(rect.left - x, 0f, x - rect.right)
        val dy = maxOf(rect.top - y, 0f, y - rect.bottom)
        return hypot(dx, dy)
    }

    enum class Side { LEFT, RIGHT, UP, DOWN }

    /** The screen next to [index] on [side], or -1. */
    fun neighbor(index: Int, side: Side): Int {
        val c = column(index)
        val r = row(index)
        val target = when (side) {
            Side.LEFT -> if (c > 0) index - 1 else -1
            Side.RIGHT -> if (c < columns - 1) index + 1 else -1
            Side.UP -> if (r > 0) index - columns else -1
            Side.DOWN -> if (r < rows - 1) index + columns else -1
        }
        return if (target in 0 until count) target else -1
    }

    /**
     * Where a cursor that was on screen [from] ends up when moved to ([x], [y]): on [from] if the
     * point lies there, across the edge on the neighbouring screen if there is one on that side
     * (at the same relative height or width), or else held at the edge of [from].
     */
    override fun transport(from: Int, x: Float, y: Float): Pair<Float, Float> {
        val here = rect(from)
        if (here.contains(x, y)) return x to y
        val direct = screenAt(x, y)
        if (direct >= 0) return x to y
        val side = when {
            x >= here.right -> Side.RIGHT
            x < here.left -> Side.LEFT
            y >= here.bottom -> Side.DOWN
            else -> Side.UP
        }
        val next = neighbor(from, side)
        if (next < 0) return clampInto(here, x, y)
        val there = rect(next)
        val fx = ((x - here.left) / here.width).coerceIn(0f, 0.999f)
        val fy = ((y - here.top) / here.height).coerceIn(0f, 0.999f)
        return when (side) {
            Side.RIGHT -> (there.left + minOf(x - here.right, there.width - 1f)) to (there.top + fy * there.height)
            Side.LEFT -> (there.right - 1f - minOf(here.left - x, there.width - 1f)) to (there.top + fy * there.height)
            Side.DOWN -> (there.left + fx * there.width) to (there.top + minOf(y - here.bottom, there.height - 1f))
            Side.UP -> (there.left + fx * there.width) to (there.bottom - 1f - minOf(here.top - y, there.height - 1f))
        }
    }

    private fun clampInto(rect: IRect, x: Float, y: Float): Pair<Float, Float> =
        x.coerceIn(rect.left.toFloat(), rect.right - 1f) to y.coerceIn(rect.top.toFloat(), rect.bottom - 1f)

    // ------------------------------------------------------------ in space

    /** True when all screens share one plane. */
    val isFlat: Boolean get() = arrangement == Arrangement.FLAT

    private fun angle(pixels: Int, focal: Double): Double = 2.0 * atan(pixels / 2.0 / focal)

    /**
     * Direction of screen [index]'s centre, radians, positive to the right ([yaw]) and up
     * ([pitch]), with the arrangement centred straight ahead. On a flat wall this is the direction
     * of its centre on the wall.
     */
    fun yaw(index: Int, focal: Double, gapAngle: Double): Double {
        if (isFlat) return atan((rect(index).centerX - canvas.width / 2.0) / focal)
        val widths = DoubleArray(columns) { angle(columnWidth[it], focal) }
        val total = widths.sum() + gapAngle * (columns - 1)
        var start = -total / 2
        val c = column(index)
        for (i in 0 until c) start += widths[i] + gapAngle
        return start + widths[c] / 2
    }

    fun pitch(index: Int, focal: Double, gapAngle: Double): Double {
        if (isFlat) return atan((canvas.height / 2.0 - rect(index).centerY) / focal)
        val heights = DoubleArray(rows) { angle(rowHeight[it], focal) }
        val total = heights.sum() + gapAngle * (rows - 1)
        var start = total / 2
        val r = row(index)
        for (i in 0 until r) start -= heights[i] + gapAngle
        return start - heights[r] / 2
    }

    /** Angular bounds of a monitor as seen from the eye, in degrees. On a flat
     * wall off-centre edges are foreshortened, so project each edge separately. */
    fun angularBounds(index: Int, focal: Double, gapAngle: Double): DoubleArray {
        val bounds = rect(index)
        val x = planeYaw(index, focal, gapAngle)
        val y = -planePitch(index, focal, gapAngle)
        fun horizontal(edge: Int) = Math.toDegrees(x + atan((edge - planeOriginX(index)) / focal))
        fun vertical(edge: Int) = Math.toDegrees(y + atan((edge - planeOriginY(index)) / focal))
        return doubleArrayOf(horizontal(bounds.left), vertical(bounds.top), horizontal(bounds.right), vertical(bounds.bottom))
    }

    /** The turn of screen [index]'s plane: its own direction, or none for a flat wall. */
    fun planeYaw(index: Int, focal: Double, gapAngle: Double): Double = if (isFlat) 0.0 else yaw(index, focal, gapAngle)

    fun planePitch(index: Int, focal: Double, gapAngle: Double): Double = if (isFlat) 0.0 else pitch(index, focal, gapAngle)

    /** The canvas point that lies straight ahead on screen [index]'s plane. */
    fun planeOriginX(index: Int): Double = if (isFlat) canvas.width / 2.0 else rect(index).centerX.toDouble()

    fun planeOriginY(index: Int): Double = if (isFlat) canvas.height / 2.0 else rect(index).centerY.toDouble()

    /** Half the angle the whole arrangement spans, horizontally and vertically. */
    fun halfSpanX(focal: Double, gapAngle: Double): Double {
        if (isFlat) return atan(canvas.width / 2.0 / focal)
        return ((0 until columns).sumOf { angle(columnWidth[it], focal) } + gapAngle * (columns - 1)) / 2
    }

    fun halfSpanY(focal: Double, gapAngle: Double): Double {
        if (isFlat) return atan(canvas.height / 2.0 / focal)
        return ((0 until rows).sumOf { angle(rowHeight[it], focal) } + gapAngle * (rows - 1)) / 2
    }

    companion object {
        const val MAX_SCREENS = 6
    }
}
