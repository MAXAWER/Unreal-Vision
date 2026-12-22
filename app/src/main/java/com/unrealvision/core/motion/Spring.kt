package com.unrealvision.core.motion

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A value on a spring. It is described by what one sees instead of by mass and stiffness:
 * *response*, about how many seconds the way takes, and *damping*, 1 for landing without a swing,
 * less for going a little too far and coming back, more for a slow arrival.
 *
 * The motion is computed exactly for any time step, so it looks the same at 60 and at 120 frames
 * a second and cannot run away after a dropped frame. A new target, response or damping keeps the
 * [velocity] there is: something caught in mid-flight turns round, it does not start again.
 */
class Spring(var value: Double) {
    /** Units a second. Set it to what the finger or the pointer was doing when it let go. */
    var velocity = 0.0

    /** Moves for [dt] seconds towards [target]. */
    fun step(target: Double, dt: Double, response: Double, damping: Double = 1.0): Double {
        if (dt <= 0.0) return value
        if (response <= 0.0) {
            snap(target)
            return value
        }
        val w = 2 * PI / response
        val x = value - target
        val v = velocity
        when {
            abs(damping - 1.0) < 1e-4 -> {
                val pull = v + w * x
                val decay = exp(-w * dt)
                value = target + (x + pull * dt) * decay
                velocity = (v - w * pull * dt) * decay
            }
            damping < 1.0 -> {
                val z = damping.coerceAtLeast(0.0)
                val wd = w * sqrt(1 - z * z)
                val decay = exp(-z * w * dt)
                val c = cos(wd * dt)
                val s = sin(wd * dt)
                value = target + decay * (x * c + (v + z * w * x) / wd * s)
                velocity = decay * (v * c - (w * w * x + z * w * v) / wd * s)
            }
            else -> {
                val root = w * sqrt(damping * damping - 1)
                val slow = -damping * w + root
                val fast = -damping * w - root
                val b = (v - slow * x) / (fast - slow)
                val a = x - b
                val atSlow = a * exp(slow * dt)
                val atFast = b * exp(fast * dt)
                value = target + atSlow + atFast
                velocity = slow * atSlow + fast * atFast
            }
        }
        return value
    }

    fun snap(target: Double) {
        value = target
        velocity = 0.0
    }

    /** Nothing left to see of the motion: nearer than [near] and slower than [near] in a tenth of a second. */
    fun rests(target: Double, near: Double): Boolean = abs(value - target) < near && abs(velocity) < near * 10
}

/** The ways things move here, as pairs of response and damping. */
enum class Feel(val response: Double, val damping: Double) {
    /** Planes and panes taking their place: a hint of a swing. */
    PLACE(0.42, 0.86),

    /** Something giving under a press: at once, without a swing. */
    PRESS(0.16, 1.0),

    /** Coming back from a press or a squeeze: lively. */
    RELEASE(0.36, 0.58),

    /** Growing under the pointer. */
    HOVER(0.30, 0.78),

    /** Fading: never beyond its end. */
    FADE(0.26, 1.0),

    /** Thumbs of switches and choices. */
    SLIDE(0.34, 0.80),
}
