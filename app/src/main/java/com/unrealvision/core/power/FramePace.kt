package com.unrealvision.core.power

import java.util.Locale

/**
 * How often frames really came. The median says what the picture runs at; the mean would be
 * spoilt by the one long frame that is normal while a panel is being switched.
 */
data class FramePace(val medianMs: Double, val worstMs: Double, val frames: Int) {
    /** For the journal. */
    val line: String get() = String.format(Locale.US, "%.2f мс, худший %.1f мс, кадров %d", medianMs, worstMs, frames)

    companion object {
        /** Fewer frames than this say nothing. */
        private const val ENOUGH = 20

        /** From the first [count] of the frames' time stamps in nanoseconds; null when there are too few. */
        fun of(stamps: LongArray, count: Int = stamps.size): FramePace? {
            if (count < ENOUGH) return null
            val gaps = DoubleArray(count - 1) { (stamps[it + 1] - stamps[it]) / 1e6 }
            gaps.sort()
            return FramePace(gaps[gaps.size / 2], gaps.last(), count)
        }
    }
}
