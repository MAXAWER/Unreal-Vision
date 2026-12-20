package com.unrealvision.core.input

import kotlin.math.abs

/**
 * Recognises two deliberate head gestures from the head's rotation rates:
 *  - a nod: a quick tilt down and straight back up ("yes");
 *  - a shake: a quick turn to one side, the other, and back ("no").
 *
 * Looking around is slower and does not reverse so quickly, so it is not mistaken for either.
 * Rates are in radians per second, pitch positive when tilting up, yaw positive when turning
 * left; fed once a frame with the time in milliseconds.
 */
class HeadGestures {
    enum class Gesture { NONE, NOD, SHAKE }

    /** Speed (rad/s) a nod's swing has to reach on the way down and on the way up. */
    var nodSpeed = 1.0

    /** Speed a shake's swings have to reach. */
    var shakeSpeed = 1.4

    /** The way back up has to come this soon after the swing down. */
    var nodWindowMs = 450L

    /** The three swings of a shake have to fit into this. */
    var shakeWindowMs = 900L

    /** After a gesture nothing is recognised for this long. */
    var refractoryMs = 600L

    /** Smallest and largest tilt (radians) of a nod's swing down. */
    var nodMinAngle = Math.toRadians(4.0)
    var nodMaxAngle = Math.toRadians(35.0)

    /** When the current nod started (its swing down), for finding where the cursor was before. */
    var nodStartedAt = 0L
        private set

    private var downAt = 0L
    private var downAngle = 0.0
    private var inDown = false
    private var nodArmed = false
    private var lastTime = 0L
    private var quietUntil = 0L

    private var swings = 0
    private var swingSign = 0
    private var firstSwingAt = 0L
    private var inSwing = false

    fun reset() {
        inDown = false
        nodArmed = false
        swings = 0
        swingSign = 0
        inSwing = false
        lastTime = 0L
    }

    /** Feeds one reading; returns the gesture that just completed, if any. */
    fun update(pitchRate: Double, yawRate: Double, nowMs: Long): Gesture {
        val dt = if (lastTime == 0L) 0.0 else ((nowMs - lastTime) / 1000.0).coerceIn(0.0, 0.1)
        lastTime = nowMs
        if (nowMs < quietUntil) return Gesture.NONE

        // Nod: down fast (mostly pitch), then up fast soon after.
        val mostlyPitch = abs(pitchRate) > 1.5 * abs(yawRate)
        if (!inDown && !nodArmed && pitchRate < -nodSpeed && mostlyPitch) {
            inDown = true
            downAt = nowMs
            nodStartedAt = nowMs - LEAD_MS
            downAngle = 0.0
        }
        if (inDown) {
            if (pitchRate < 0) downAngle += -pitchRate * dt
            if (pitchRate >= 0) {
                inDown = false
                nodArmed = downAngle in nodMinAngle..nodMaxAngle
            }
        }
        if (nodArmed) {
            if (nowMs - downAt > nodWindowMs) {
                nodArmed = false
            } else if (pitchRate > nodSpeed && mostlyPitch) {
                nodArmed = false
                return fire(nowMs, Gesture.NOD)
            }
        }

        // Shake: three fast swings of alternating direction, mostly yaw.
        val mostlyYaw = abs(yawRate) > 1.5 * abs(pitchRate)
        if (swings > 0 && nowMs - firstSwingAt > shakeWindowMs) {
            swings = 0
            swingSign = 0
        }
        if (abs(yawRate) > shakeSpeed && mostlyYaw) {
            val sign = if (yawRate > 0) 1 else -1
            if (!inSwing && sign != swingSign) {
                inSwing = true
                if (swings == 0) firstSwingAt = nowMs
                swings++
                swingSign = sign
                if (swings >= 3) return fire(nowMs, Gesture.SHAKE)
            }
        } else if (abs(yawRate) < shakeSpeed * 0.5) {
            inSwing = false
        }
        return Gesture.NONE
    }

    private fun fire(nowMs: Long, gesture: Gesture): Gesture {
        quietUntil = nowMs + refractoryMs
        swings = 0
        swingSign = 0
        inSwing = false
        inDown = false
        nodArmed = false
        return gesture
    }

    private companion object {
        /** A nod is under way a little before it is fast enough to be seen. */
        const val LEAD_MS = 120L
    }
}
