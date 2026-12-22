package com.unrealvision.core.desk

import com.unrealvision.core.IRect
import com.unrealvision.core.alignDown
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * A part of a screen that a window can fill, in shares of the screen's width and height, so that
 * it stays the same part when the screen changes its size or shape.
 */
data class Zone(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    init {
        require(left in 0f..1f && right in 0f..1f && top in 0f..1f && bottom in 0f..1f && left < right && top < bottom) {
            "not a part of a screen: $left $top $right $bottom"
        }
    }

    val full: Boolean get() = left == 0f && top == 0f && right == 1f && bottom == 1f

    /** The pixels of [area] this is, with [gap] pixels left free between it and its neighbours. */
    fun of(area: IRect, gap: Int = 0): IRect {
        fun edge(from: Int, size: Int, share: Float, inward: Int): Int = when (share) {
            0f -> from
            1f -> from + size
            else -> from + (size * share).roundToInt() + inward
        }
        val x = edge(area.left, area.width, left, gap - gap / 2)
        val y = edge(area.top, area.height, top, gap - gap / 2)
        val width = (edge(area.left, area.width, right, -(gap / 2)) - x).alignDown(2)
        val height = (edge(area.top, area.height, bottom, -(gap / 2)) - y).alignDown(2)
        return IRect.ofSize(x, y, width.coerceAtLeast(2), height.coerceAtLeast(2))
    }

    /** What is left of the screen beside this, when that is one piece. */
    fun rest(): Zone? = when {
        full -> null
        top == 0f && bottom == 1f && left == 0f -> Zone(right, 0f, 1f, 1f)
        top == 0f && bottom == 1f && right == 1f -> Zone(0f, 0f, left, 1f)
        left == 0f && right == 1f && top == 0f -> Zone(0f, bottom, 1f, 1f)
        left == 0f && right == 1f && bottom == 1f -> Zone(0f, 0f, 1f, top)
        else -> null
    }

    fun overlaps(other: Zone): Boolean =
        left < other.right - EDGE && other.left < right - EDGE && top < other.bottom - EDGE && other.top < bottom - EDGE

    companion object {
        private const val EDGE = 0.001f
        private const val THIRD = 1f / 3

        val FULL = Zone(0f, 0f, 1f, 1f)
        val LEFT = Zone(0f, 0f, 0.5f, 1f)
        val RIGHT = Zone(0.5f, 0f, 1f, 1f)
        val TOP = Zone(0f, 0f, 1f, 0.5f)
        val BOTTOM = Zone(0f, 0.5f, 1f, 1f)
        val TOP_LEFT = Zone(0f, 0f, 0.5f, 0.5f)
        val TOP_RIGHT = Zone(0.5f, 0f, 1f, 0.5f)
        val BOTTOM_LEFT = Zone(0f, 0.5f, 0.5f, 1f)
        val BOTTOM_RIGHT = Zone(0.5f, 0.5f, 1f, 1f)
        val LEFT_TWO_THIRDS = Zone(0f, 0f, 2 * THIRD, 1f)
        val RIGHT_THIRD = Zone(2 * THIRD, 0f, 1f, 1f)
        val LEFT_THIRD = Zone(0f, 0f, THIRD, 1f)
        val MIDDLE_THIRD = Zone(THIRD, 0f, 2 * THIRD, 1f)
        val RIGHT_TWO_THIRDS = Zone(THIRD, 0f, 1f, 1f)
        val MIDDLE_HALF = Zone(0.25f, 0f, 0.75f, 1f)
        val LEFT_QUARTER = Zone(0f, 0f, 0.25f, 1f)
        val RIGHT_QUARTER = Zone(0.75f, 0f, 1f, 1f)

        /** The ways to divide a screen of [width] × [height] that are offered, most useful first. */
        fun divisions(width: Int, height: Int): List<List<Zone>> {
            val aspect = width.toFloat() / height.coerceAtLeast(1)
            return when {
                aspect < 1f -> listOf(
                    listOf(FULL), listOf(TOP, BOTTOM),
                    listOf(Zone(0f, 0f, 1f, 2 * THIRD), Zone(0f, 2 * THIRD, 1f, 1f)),
                    listOf(Zone(0f, 0f, 1f, THIRD), Zone(0f, THIRD, 1f, 2 * THIRD), Zone(0f, 2 * THIRD, 1f, 1f)),
                )
                aspect > 2f -> listOf(
                    listOf(FULL), listOf(LEFT, RIGHT), listOf(LEFT_THIRD, MIDDLE_THIRD, RIGHT_THIRD),
                    listOf(LEFT_QUARTER, MIDDLE_HALF, RIGHT_QUARTER), listOf(LEFT_TWO_THIRDS, RIGHT_THIRD),
                    listOf(LEFT, TOP_RIGHT, BOTTOM_RIGHT),
                )
                else -> listOf(
                    listOf(FULL), listOf(LEFT, RIGHT), listOf(LEFT_TWO_THIRDS, RIGHT_THIRD),
                    listOf(LEFT, TOP_RIGHT, BOTTOM_RIGHT), listOf(TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT),
                )
            }
        }

        /**
         * The part of [area] a window let go at ([x], [y]) fills, or null where it stays loose:
         * the top edge is the whole screen, the sides are halves and the corners quarters. On an
         * upright screen the halves lie one above the other.
         */
        fun at(x: Float, y: Float, area: IRect, edge: Float): Zone? {
            if (area.isEmpty) return null
            val fromLeft = x - area.left
            val fromRight = area.right - x
            val fromTop = y - area.top
            val fromBottom = area.bottom - y
            val side = minOf(fromLeft, fromRight) < edge
            if (area.width < area.height) {
                return when {
                    fromTop < edge -> FULL
                    fromBottom < edge -> BOTTOM
                    side -> if (fromTop < area.height / 2f) TOP else BOTTOM
                    else -> null
                }
            }
            val corner = edge * CORNER
            val nearLeft = fromLeft < fromRight
            return when {
                side && fromTop < corner -> if (nearLeft) TOP_LEFT else TOP_RIGHT
                side && fromBottom < corner -> if (nearLeft) BOTTOM_LEFT else BOTTOM_RIGHT
                side -> if (nearLeft) LEFT else RIGHT
                fromTop < edge && fromLeft < corner -> TOP_LEFT
                fromTop < edge && fromRight < corner -> TOP_RIGHT
                fromTop < edge -> FULL
                else -> null
            }
        }

        /** How much longer the corners' reach along the edges is than the edges are thick. */
        private const val CORNER = 5f

        /**
         * Where a window goes from [now] when it is sent [direction] with the keyboard, as on
         * Windows: sideways to a half, up to the whole screen or a quarter, down to a quarter or
         * loose. Null: loose.
         */
        fun moved(now: Zone?, direction: Direction): Step = when (direction) {
            Direction.LEFT -> when (now) {
                LEFT, TOP_LEFT, BOTTOM_LEFT -> Step.NextScreen
                TOP_RIGHT -> Step.To(TOP_LEFT)
                BOTTOM_RIGHT -> Step.To(BOTTOM_LEFT)
                else -> Step.To(LEFT)
            }
            Direction.RIGHT -> when (now) {
                RIGHT, TOP_RIGHT, BOTTOM_RIGHT -> Step.NextScreen
                TOP_LEFT -> Step.To(TOP_RIGHT)
                BOTTOM_LEFT -> Step.To(BOTTOM_RIGHT)
                else -> Step.To(RIGHT)
            }
            Direction.UP -> when (now) {
                LEFT -> Step.To(TOP_LEFT)
                RIGHT -> Step.To(TOP_RIGHT)
                BOTTOM_LEFT -> Step.To(LEFT)
                BOTTOM_RIGHT -> Step.To(RIGHT)
                else -> Step.To(FULL)
            }
            Direction.DOWN -> when (now) {
                LEFT -> Step.To(BOTTOM_LEFT)
                RIGHT -> Step.To(BOTTOM_RIGHT)
                TOP_LEFT -> Step.To(LEFT)
                TOP_RIGHT -> Step.To(RIGHT)
                null -> Step.Minimize
                else -> Step.Loose
            }
        }
    }
}

enum class Direction { LEFT, RIGHT, UP, DOWN }

/** What a keyboard move of a window comes to. */
sealed interface Step {
    data class To(val zone: Zone) : Step
    data object Loose : Step
    data object Minimize : Step

    /** Over the edge: to the screen beyond, where there is one. */
    data object NextScreen : Step
}

/** The line between two or more zones of one screen that is being moved. */
object Divider {
    private const val SAME = 0.004f
    private const val SMALLEST = 0.15f

    /**
     * [zones] after the edge of zone [index] on its [side] was moved to share [to]: every zone
     * that touches the same line goes along, so that the windows keep filling the screen. Nothing
     * moves for an edge that lies on the screen's own.
     */
    fun move(zones: List<Zone>, index: Int, side: Direction, to: Float): List<Zone> {
        val one = zones.getOrNull(index) ?: return zones
        val upright = side == Direction.LEFT || side == Direction.RIGHT
        val line = when (side) {
            Direction.LEFT -> one.left
            Direction.RIGHT -> one.right
            Direction.UP -> one.top
            Direction.DOWN -> one.bottom
        }
        if (line <= SAME || line >= 1f - SAME) return zones
        // Which of them touch that line, from which side.
        fun ends(z: Zone) = abs((if (upright) z.right else z.bottom) - line) < SAME
        fun begins(z: Zone) = abs((if (upright) z.left else z.top) - line) < SAME
        var low = 0f
        var high = 1f
        for (z in zones) {
            if (ends(z)) low = maxOf(low, (if (upright) z.left else z.top) + SMALLEST)
            if (begins(z)) high = minOf(high, (if (upright) z.right else z.bottom) - SMALLEST)
        }
        if (low > high) return zones
        val at = to.coerceIn(low, high)
        return zones.map { z ->
            when {
                ends(z) -> if (upright) z.copy(right = at) else z.copy(bottom = at)
                begins(z) -> if (upright) z.copy(left = at) else z.copy(top = at)
                else -> z
            }
        }
    }
}
