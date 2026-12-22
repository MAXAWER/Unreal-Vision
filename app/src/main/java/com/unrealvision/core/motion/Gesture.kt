package com.unrealvision.core.motion

import kotlin.math.abs
import kotlin.math.sign

/**
 * How fast something held is moving, from its positions of the last moment: the slope of the line
 * through them, which a single jittery sample cannot throw off. A hand that stopped before
 * letting go has no speed left.
 */
class GestureVelocity(private val windowMs: Long = 100, private val restMs: Long = 40) {
    private val times = LongArray(SIZE)
    private val places = DoubleArray(SIZE)
    private var count = 0
    private var next = 0

    fun reset() {
        count = 0
        next = 0
    }

    fun add(timeMs: Long, place: Double) {
        if (count > 0) {
            val last = (next + SIZE - 1) % SIZE
            if (timeMs < times[last]) reset() else if (timeMs == times[last]) {
                places[last] = place
                return
            }
        }
        times[next] = timeMs
        places[next] = place
        next = (next + 1) % SIZE
        if (count < SIZE) count++
    }

    /** Units a second at [nowMs]. */
    fun velocity(nowMs: Long): Double {
        if (count < 2) return 0.0
        val newest = (next + SIZE - 1) % SIZE
        if (nowMs - times[newest] > restMs) return 0.0
        var n = 0
        var sumT = 0.0
        var sumX = 0.0
        for (i in 0 until count) {
            val at = (newest + SIZE - i) % SIZE
            if (times[newest] - times[at] > windowMs) break
            sumT += (times[at] - times[newest]).toDouble()
            sumX += places[at]
            n++
        }
        if (n < 2) return 0.0
        val meanT = sumT / n
        val meanX = sumX / n
        var tt = 0.0
        var tx = 0.0
        for (i in 0 until n) {
            val at = (newest + SIZE - i) % SIZE
            val t = (times[at] - times[newest]) - meanT
            tt += t * t
            tx += t * (places[at] - meanX)
        }
        return if (tt <= 0.0) 0.0 else tx / tt * 1000
    }

    companion object {
        private const val SIZE = 24

        /**
         * How much further something let go at [velocity] would glide by itself. Snap to what is
         * nearest to that point, not to the point of release, and throws land where they aim.
         * [deceleration] is what is left of the speed after a millisecond.
         */
        fun glide(velocity: Double, deceleration: Double = 0.996): Double = velocity / 1000 * deceleration / (1 - deceleration)

        /** Pulled [over] beyond its end, a thing follows less and less and never by more than [room]. */
        fun rubber(over: Double, room: Double, give: Double = 0.55): Double =
            if (room <= 0.0) 0.0 else sign(over) * room * (1 - 1 / (abs(over) * give / room + 1))
    }
}

/** The row of a dock swelling under the pointer. */
object Magnify {
    /**
     * Fills [scales] and [shifts] for things [cell] wide standing side by side from 0, with the
     * pointer at [x] (NaN: nowhere). The nearest grows by [gain], its neighbours up to [reach] cells
     * away by less; they make room for each other, and the spot under the pointer stays where it is.
     */
    fun row(count: Int, cell: Double, x: Double, gain: Double, reach: Double, scales: DoubleArray, shifts: DoubleArray) {
        if (x.isNaN() || cell <= 0.0) {
            for (i in 0 until count) {
                scales[i] = 1.0
                shifts[i] = 0.0
            }
            return
        }
        var pinned = 0.0
        for (i in 0 until count) {
            val away = (abs(x - (i + 0.5) * cell) / (reach * cell)).coerceAtMost(1.0)
            val c = kotlin.math.cos(away * Math.PI / 2)
            scales[i] = 1 + gain * c * c
            pinned += (scales[i] - 1) * cell * ((x - i * cell) / cell).coerceIn(0.0, 1.0)
        }
        var before = 0.0
        for (i in 0 until count) {
            val extra = (scales[i] - 1) * cell
            shifts[i] = before + extra / 2 - pinned
            before += extra
        }
    }
}
