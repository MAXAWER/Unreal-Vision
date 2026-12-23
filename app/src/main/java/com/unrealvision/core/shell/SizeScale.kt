package com.unrealvision.core.shell

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln

/** The sizes that have a name; 1 is pixel for pixel. */
enum class SizeStep(val factor: Float) {
    COMPACT(0.75f), NORMAL(1f), LARGE(1.25f), CINEMA(1.6f);

    companion object {
        /** The step [factor] stands on, or null between two. */
        fun of(factor: Float): SizeStep? = entries.firstOrNull { abs(factor / it.factor - 1) < 0.01f }
    }
}

/**
 * The slider that everything on the desktop is made larger with. It goes in equal shares, not in
 * equal steps, and comes to rest on the sizes that have a name when it gets near to one.
 */
class SizeScale(private val least: Float, private val most: Float) {
    /** Where on the slider, 0..1, [factor] is. */
    fun place(factor: Float): Float = (ln(factor / least) / ln(most / least)).coerceIn(0f, 1f)

    /** The size at [place] of the slider. */
    fun factor(place: Float): Float {
        val free = least * exp(place.coerceIn(0f, 1f) * ln(most / least))
        return SizeStep.entries.firstOrNull { abs(free / it.factor - 1) < REACH }?.factor ?: free
    }

    private companion object {
        /** From this near a size with a name takes the slider in. */
        const val REACH = 0.045f
    }
}
