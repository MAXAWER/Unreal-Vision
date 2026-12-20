package com.unrealvision.core.layout

import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import kotlin.math.atan

/**
 * Where the desktops of the multi-desktop mode are.
 *
 * Every desktop is one display-sized virtual screen. For input and layout they lie side by side
 * on one flat canvas, in [rows] rows, [gap] pixels apart. In space each one is a screen of its own,
 * turned to face the viewer: the columns stand on an arc around them, the rows above each other,
 * so that each desktop is seen pixel for pixel when looked at straight.
 */
class DesktopLayout(
    val count: Int,
    val rows: Int,
    val display: Size,
    val gap: Int,
) {
    init {
        require(count >= 1 && rows >= 1) { "count and rows must be positive" }
    }

    val columns: Int get() = (count + rows - 1) / rows

    /** Rows actually used: no empty row with fewer desktops than rows were asked for. */
    val usedRows: Int get() = minOf(rows, count)

    val canvas: Size
        get() = Size(
            columns * display.width + (columns - 1) * gap,
            usedRows * display.height + (usedRows - 1) * gap,
        )

    fun row(index: Int): Int = index / columns

    fun column(index: Int): Int = index % columns

    /** Desktop [index] on the canvas. */
    fun rect(index: Int): IRect {
        val left = column(index) * (display.width + gap)
        val top = row(index) * (display.height + gap)
        return IRect.ofSize(left, top, display.width, display.height)
    }

    /** The desktop that contains ([x], [y]) on the canvas, or the nearest one. */
    fun nearest(x: Float, y: Float): Int {
        var best = 0
        var bestDistance = Float.MAX_VALUE
        for (index in 0 until count) {
            val rect = rect(index)
            val dx = maxOf(rect.left - x, 0f, x - rect.right)
            val dy = maxOf(rect.top - y, 0f, y - rect.bottom)
            val distance = dx * dx + dy * dy
            if (distance < bestDistance) {
                bestDistance = distance
                best = index
            }
        }
        return best
    }

    /** Angular width of one desktop seen from [focal] pixels away, radians. */
    fun angularWidth(focal: Double): Double = 2.0 * atan(display.width / 2.0 / focal)

    fun angularHeight(focal: Double): Double = 2.0 * atan(display.height / 2.0 / focal)

    /**
     * Direction of desktop [index]'s centre, radians, positive to the right ([yaw]) and up
     * ([pitch]), with the whole arrangement centred straight ahead.
     */
    fun yaw(index: Int, focal: Double, gapAngle: Double): Double =
        (column(index) - (columns - 1) / 2.0) * (angularWidth(focal) + gapAngle)

    fun pitch(index: Int, focal: Double, gapAngle: Double): Double =
        ((usedRows - 1) / 2.0 - row(index)) * (angularHeight(focal) + gapAngle)

    /** Half the angle the whole arrangement spans, horizontally and vertically. */
    fun halfSpanX(focal: Double, gapAngle: Double): Double =
        (columns * angularWidth(focal) + (columns - 1) * gapAngle) / 2.0

    fun halfSpanY(focal: Double, gapAngle: Double): Double =
        (usedRows * angularHeight(focal) + (usedRows - 1) * gapAngle) / 2.0

    /**
     * Moves the point ([x], [y]) on desktop [from] to the same place on desktop [to], so that a
     * cursor keeps its spot when the desktop in front changes.
     */
    fun carry(x: Float, y: Float, from: Int, to: Int): Pair<Float, Float> {
        val a = rect(from)
        val b = rect(to)
        return (x - a.left + b.left) to (y - a.top + b.top)
    }

    companion object {
        const val MIN_COUNT = 2
        const val MAX_COUNT = 6
    }
}
