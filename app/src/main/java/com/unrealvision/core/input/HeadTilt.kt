package com.unrealvision.core.input

import kotlin.math.abs

/**
 * An ear towards the shoulder, held: push to talk without hands. Roll is the one direction the
 * head pointer does not use, and gravity gives it without drift.
 */
class HeadTilt(var enterDegrees: Float = 22f, var leaveDegrees: Float = 12f, var holdMs: Long = 450) {
    var tilted = false
        private set
    private var since = 0L

    /** Feeds the roll ([degrees], either sign); +1 when a tilt was held long enough, -1 when it ends. */
    fun update(degrees: Float, turning: Boolean, nowMs: Long): Int {
        if (tilted) {
            if (abs(degrees) > leaveDegrees) return 0
            tilted = false
            since = 0L
            return -1
        }
        if (abs(degrees) < enterDegrees || turning) {
            since = 0L
            return 0
        }
        if (since == 0L) since = nowMs
        if (nowMs - since < holdMs) return 0
        tilted = true
        return 1
    }

    /** The head is not known any more: whatever was held is let go. Returns whether it was. */
    fun reset(): Boolean {
        val was = tilted
        tilted = false
        since = 0L
        return was
    }
}
