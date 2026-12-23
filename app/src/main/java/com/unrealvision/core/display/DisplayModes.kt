package com.unrealvision.core.display

import kotlin.math.abs

/** A display timing as reported by Android (Display.Mode), free of android.* for unit tests. */
data class ModeInfo(val id: Int, val width: Int, val height: Int, val refreshRate: Float)

object ModePicker {
    /**
     * Picks the display mode to request for a wanted refresh rate.
     *
     * Only modes with the largest resolution are considered, so asking for 120 Hz never trades
     * resolution for speed. Among those the fastest mode not above [desiredHz] wins; if every mode
     * is faster than asked, the slowest one is taken.
     */
    fun pick(modes: List<ModeInfo>, desiredHz: Int): ModeInfo? {
        if (modes.isEmpty()) return null
        val maxArea = modes.maxOf { it.width.toLong() * it.height }
        val native = modes.filter { it.width.toLong() * it.height == maxArea }
        val limit = desiredHz + RATE_TOLERANCE
        return native.filter { it.refreshRate <= limit }.maxByOrNull { it.refreshRate }
            ?: native.minByOrNull { it.refreshRate }
    }

    /**
     * The mode that lets another screen keep pace with a picture of [hz]: the same rate, else the
     * next faster one. A slower one only where there is nothing else.
     */
    fun pace(modes: List<ModeInfo>, hz: Float): ModeInfo? =
        modes.filter { it.refreshRate >= hz - RATE_TOLERANCE }.minByOrNull { it.refreshRate } ?: modes.maxByOrNull { it.refreshRate }

    /** True when [mode] already runs at (about) [desiredHz]. */
    fun matches(mode: ModeInfo, desiredHz: Int): Boolean = abs(mode.refreshRate - desiredHz) <= RATE_TOLERANCE

    /** Distinct refresh rates available at the largest resolution, rounded, ascending. */
    fun refreshRates(modes: List<ModeInfo>): List<Int> {
        if (modes.isEmpty()) return emptyList()
        val maxArea = modes.maxOf { it.width.toLong() * it.height }
        return modes.filter { it.width.toLong() * it.height == maxArea }
            .map { Math.round(it.refreshRate) }
            .distinct()
            .sorted()
    }

    // Panels report 59.94, 119.88 and the like.
    private const val RATE_TOLERANCE = 1.0f
}
