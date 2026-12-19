package com.unrealvision.core.input

import kotlin.math.PI
import kotlin.math.abs

/**
 * The "1 Euro" low-pass filter (Casiez, Roussel, Vogel): heavy smoothing while the signal is slow,
 * to kill hand tremor, and almost none while it is fast, to avoid lag.
 */
class OneEuroFilter(
    var minCutoff: Float = 1f,
    var beta: Float = 0f,
    private val derivativeCutoff: Float = 1f,
) {
    private var initialized = false
    private var previous = 0f
    private var previousDerivative = 0f

    fun reset() {
        initialized = false
        previousDerivative = 0f
    }

    /** Shifts the remembered signal by [delta], for callers that move the signal's origin. */
    fun shift(delta: Float) {
        previous += delta
    }

    /** Filters [value] sampled [dt] seconds after the previous one. */
    fun filter(value: Float, dt: Float): Float {
        if (!initialized || dt <= 0f) {
            initialized = true
            previous = value
            previousDerivative = 0f
            return value
        }
        val derivative = (value - previous) / dt
        val derivativeAlpha = alpha(derivativeCutoff, dt)
        val smoothedDerivative = derivativeAlpha * derivative + (1f - derivativeAlpha) * previousDerivative
        val cutoff = minCutoff + beta * abs(smoothedDerivative)
        val a = alpha(cutoff, dt)
        val result = a * value + (1f - a) * previous
        previous = result
        previousDerivative = smoothedDerivative
        return result
    }

    private fun alpha(cutoff: Float, dt: Float): Float {
        val tau = 1f / (2f * PI.toFloat() * cutoff)
        return 1f / (1f + tau / dt)
    }
}
