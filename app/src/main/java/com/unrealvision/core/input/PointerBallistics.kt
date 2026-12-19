package com.unrealvision.core.input

import kotlin.math.hypot

/**
 * Turns finger travel on the phone's touchpad into cursor travel on the glasses.
 *
 * Input is in density independent pixels so the feel is the same on every phone. Slow movement
 * maps one-to-one (times [sensitivity]) for precise aiming; fast flicks are amplified so the whole
 * display can be crossed with one swipe.
 */
class PointerBallistics {
    /** Display pixels per touchpad dp at slow speed. */
    var sensitivity: Float = 3f

    /** 0 = no acceleration, 1 = default, 2 = aggressive. */
    var acceleration: Float = 1f

    var outDx: Float = 0f
        private set
    var outDy: Float = 0f
        private set

    /** Computes [outDx]/[outDy] for a finger movement of ([dxDp], [dyDp]) that took [dtMs]. */
    fun apply(dxDp: Float, dyDp: Float, dtMs: Float) {
        val gain = sensitivity * gainFor(speed(dxDp, dyDp, dtMs))
        outDx = dxDp * gain
        outDy = dyDp * gain
    }

    fun gainFor(speedDpPerMs: Float): Float {
        if (acceleration <= 0f) return 1f
        val t = ((speedDpPerMs - SLOW_SPEED) / (FAST_SPEED - SLOW_SPEED)).coerceIn(0f, 1f)
        // Smoothstep keeps the transition from precise to fast free of a perceptible kink.
        val eased = t * t * (3f - 2f * t)
        return 1f + eased * MAX_EXTRA_GAIN * acceleration
    }

    private fun speed(dxDp: Float, dyDp: Float, dtMs: Float): Float {
        val dt = if (dtMs < MIN_DT_MS) MIN_DT_MS else dtMs
        return hypot(dxDp, dyDp) / dt
    }

    private companion object {
        const val SLOW_SPEED = 0.05f
        const val FAST_SPEED = 0.9f
        const val MAX_EXTRA_GAIN = 2.5f
        const val MIN_DT_MS = 1f
    }
}
