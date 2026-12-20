package com.unrealvision.core.tracking

import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Tells from the glasses' accelerometer whether the wearer is walking: steps shake the head up
 * and down a little, one to three times a second, and keep doing so. A nod or a turn of the head
 * is over too soon to count, and the fast buzz of a car or a train is filtered out.
 *
 * Fed with every sample (acceleration in g, any frame); [walking] then holds the verdict.
 */
class WalkDetector {
    /** Shake (g, root mean square) above which the wearer may be walking. */
    var startLevel = 0.055

    /** Shake below which walking may have stopped. */
    var stopLevel = 0.03

    /** How long the shake has to last before it counts, and how long the calm before walking ends. */
    var startSeconds = 1.2
    var stopSeconds = 1.5

    /** True while the wearer walks. */
    @Volatile
    var walking = false
        private set

    /** The current shake, g RMS; for tests and tuning. */
    var level = 0.0
        private set

    private var gravity = 1.0
    private var smooth = 0.0
    private var power = 0.0
    private var started = false
    private var above = 0.0
    private var below = 0.0

    fun reset() {
        walking = false
        started = false
        level = 0.0
        power = 0.0
        smooth = 0.0
        above = 0.0
        below = 0.0
    }

    fun update(ax: Double, ay: Double, az: Double, dt: Double) {
        if (dt <= 0.0 || dt > 0.1) return
        val magnitude = sqrt(ax * ax + ay * ay + az * az)
        if (!started) {
            started = true
            gravity = magnitude
            smooth = 0.0
        }
        // The slow part is gravity (and the head's posture); what is left is movement.
        gravity += (magnitude - gravity) * (1.0 - exp(-dt / GRAVITY_SECONDS))
        // Steps are slow; vehicles and the sensor's noise buzz fast. Keep the slow part only.
        smooth += ((magnitude - gravity) - smooth) * (1.0 - exp(-dt / BAND_SECONDS))
        power += (smooth * smooth - power) * (1.0 - exp(-dt / POWER_SECONDS))
        level = sqrt(power.coerceAtLeast(0.0))

        if (level > startLevel) above += dt else above = 0.0
        if (level < stopLevel) below += dt else below = 0.0
        if (!walking && above >= startSeconds) walking = true
        if (walking && below >= stopSeconds) walking = false
    }

    private companion object {
        const val GRAVITY_SECONDS = 0.8

        /** Low-pass at about 4 Hz: steps pass, vibration does not. */
        const val BAND_SECONDS = 0.04
        const val POWER_SECONDS = 0.6
    }
}
