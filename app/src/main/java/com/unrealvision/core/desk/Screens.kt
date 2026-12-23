package com.unrealvision.core.desk

import com.unrealvision.core.Size
import com.unrealvision.core.alignDown
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max

/**
 * A monitor of the desktop: a flat surface of [width] × [height] pixels standing in space, its
 * middle [yaw] radians to the right of the desktop's front and [pitch] radians above eye level,
 * seen [zoom] times as large as its pixels are.
 */
data class DeskScreen(
    val id: Int,
    val width: Int,
    val height: Int,
    val yaw: Double = 0.0,
    val pitch: Double = 0.0,
    val zoom: Double = 1.0,
) {
    val size: Size get() = Size(width, height)

    /** [next] pixels large, within what can be shown and used. */
    fun resized(next: Size): DeskScreen =
        copy(width = next.width.coerceIn(MIN_WIDTH, MAX_WIDTH).alignDown(2), height = next.height.coerceIn(MIN_HEIGHT, MAX_HEIGHT).alignDown(2))

    companion object {
        const val MIN_WIDTH = 480
        const val MAX_WIDTH = 3840
        const val MIN_HEIGHT = 420
        const val MAX_HEIGHT = 2160

        /** How many may stand around the viewer. */
        const val MAX = 6
    }
}

/** The shapes a screen snaps to while it is pulled at its corner. */
enum class DeskShape(val wide: Int, val high: Int) {
    WIDE(16, 9), ULTRAWIDE(21, 9), SUPERWIDE(32, 9), CLASSIC(4, 3), TALL(9, 16), SQUARE(1, 1);

    companion object {
        /**
         * [size] with its width moved to the nearest of the usual shapes when it is within
         * [reach] pixels of it, so that a screen pulled by hand comes out straight.
         */
        fun snap(size: Size, reach: Int): Size {
            var best = size
            var off = reach + 1
            for (shape in entries) {
                val width = size.height * shape.wide / shape.high
                if (abs(width - size.width) < off) {
                    off = abs(width - size.width)
                    best = Size(width, size.height)
                }
            }
            return best
        }
    }
}

/** Ready-made sets of screens, chosen with one press. */
enum class DeskPreset {
    /** No screens: every window stands on its own. */
    FREE,
    ONE,
    TWO,
    THREE,

    /** One very wide screen. */
    WIDE,

    /** A wide screen with an upright one on either side. */
    SIDES,

    /** Two rows of two. */
    FOUR,
    ;

    /** The screens' sizes, row by row from the top, for a standard screen of [base] pixels. */
    fun rows(base: Size): List<List<Size>> {
        val wide = Size((base.height * 21 / 9).alignDown(2), base.height)
        val tall = Size((base.height * 10 / 16).alignDown(2), base.height)
        return when (this) {
            FREE -> emptyList()
            ONE -> listOf(listOf(base))
            TWO -> listOf(listOf(base, base))
            THREE -> listOf(listOf(base, base, base))
            WIDE -> listOf(listOf(wide))
            SIDES -> listOf(listOf(tall, base, tall))
            FOUR -> listOf(listOf(base, base), listOf(base, base))
        }
    }

    companion object {
        /** The preset [screens] look like, or null for an arrangement of the user's own. */
        fun of(screens: List<DeskScreen>, base: Size): DeskPreset? = entries.firstOrNull { preset ->
            val rows = preset.rows(base)
            val sizes = rows.flatten()
            sizes.size == screens.size && sizes.indices.all { sizes[it] == screens[it].size } && standIn(screens, rows.map { it.size })
        }

        /** [screens] stand in rows of so many, one above the other: four in a row are not two times two. */
        private fun standIn(screens: List<DeskScreen>, rows: List<Int>): Boolean {
            var next = 0
            var above = Double.MAX_VALUE
            for (count in rows) {
                val row = screens.subList(next, next + count).map { it.pitch }
                if (row.isEmpty()) continue
                if (row.max() - row.min() > LEVEL || above - row.max() < LEVEL) return false
                above = row.min()
                next += count
            }
            return true
        }

        /** What still counts as the same height, radians. */
        private const val LEVEL = 0.1
    }
}

/** Where screens and windows go so that none hides another. */
object Placing {
    /** The angle [pixels] span when looked at squarely from [focal] pixels away. */
    fun angle(pixels: Double, focal: Double): Double = 2 * atan(pixels / 2 / focal)

    /**
     * [screens] put side by side around the viewer, [perRow] of them (from the left) in each row,
     * the rows one above the other around [lift], [gap] radians between neighbours. The middle of
     * every row is straight ahead. What each one is otherwise is left as it is.
     */
    fun arrange(screens: List<DeskScreen>, perRow: List<Int>, focal: Double, gap: Double, lift: Double): List<DeskScreen> {
        if (screens.isEmpty()) return screens
        val rows = ArrayList<List<DeskScreen>>()
        var next = 0
        for (count in perRow) {
            if (next >= screens.size) break
            rows += screens.subList(next, minOf(next + count, screens.size))
            next += count
        }
        if (next < screens.size) rows += screens.subList(next, screens.size)
        val heights = rows.map { row -> row.maxOf { angle(it.height * it.zoom, focal) } }
        var top = lift + (heights.sum() + gap * (rows.size - 1)) / 2
        val out = ArrayList<DeskScreen>(screens.size)
        rows.forEachIndexed { r, row ->
            val widths = row.map { angle(it.width * it.zoom, focal) }
            var left = -(widths.sum() + gap * (row.size - 1)) / 2
            row.forEachIndexed { c, screen ->
                out += screen.copy(yaw = left + widths[c] / 2, pitch = top - heights[r] / 2)
                left += widths[c] + gap
            }
            top -= heights[r] + gap
        }
        return out
    }

    /** Something that already stands somewhere: its middle and half of what it spans, radians. */
    data class Taken(val yaw: Double, val pitch: Double, val halfWidth: Double, val halfHeight: Double)

    /**
     * The direction nearest to [prefer] where something [halfWidth] to either side finds room at
     * height [pitch] beside all that is [taken], [gap] away from its neighbours. Nothing goes
     * further round than [limit]; when all is full it goes where it was asked to.
     */
    fun spot(taken: List<Taken>, halfWidth: Double, halfHeight: Double, pitch: Double, gap: Double, prefer: Double, limit: Double): Double {
        val beside = taken.filter { abs(it.pitch - pitch) < it.halfHeight + halfHeight }
        fun free(yaw: Double) = beside.all { abs(it.yaw - yaw) >= it.halfWidth + halfWidth + gap - 1e-9 }
        if (free(prefer)) return prefer
        var best = Double.NaN
        for (one in beside) {
            val away = one.halfWidth + halfWidth + gap
            for (yaw in doubleArrayOf(one.yaw - away, one.yaw + away)) {
                if (abs(yaw) > limit || !free(yaw)) continue
                // Of two places equally far away the one on the right: that is where one reads on.
                if (best.isNaN() || abs(yaw - prefer) < abs(best - prefer) - 1e-9 ||
                    (abs(abs(yaw - prefer) - abs(best - prefer)) < 1e-9 && yaw > best)
                ) {
                    best = yaw
                }
            }
        }
        return if (best.isNaN()) prefer else best
    }

    /** The screen the view points at, or the nearest one no further than [reach] beyond an edge; null for none. */
    fun facing(screens: List<DeskScreen>, focal: Double, yaw: Double, pitch: Double, reach: Double): DeskScreen? {
        var best: DeskScreen? = null
        var bestMiss = Double.MAX_VALUE
        for (screen in screens) {
            val aside = max(0.0, abs(screen.yaw - yaw) - angle(screen.width * screen.zoom, focal) / 2)
            val above = max(0.0, abs(screen.pitch - pitch) - angle(screen.height * screen.zoom, focal) / 2)
            val miss = kotlin.math.hypot(aside, above)
            if (miss <= reach && miss < bestMiss) {
                bestMiss = miss
                best = screen
            }
        }
        return best
    }
}
