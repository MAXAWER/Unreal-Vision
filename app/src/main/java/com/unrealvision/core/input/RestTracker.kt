package com.unrealvision.core.input

import kotlin.math.abs

/**
 * Remembers where the cursor last stayed for a moment. A cursor that is on its way somewhere
 * passes over many things; what it was "on" is where it last came to rest.
 *
 * It is told where the cursor is whenever that changes, and nothing while the cursor keeps still:
 * how long a place was stayed at is only known once the cursor leaves it.
 */
class RestTracker {
    /** How far (pixels) the cursor may wander and still count as staying. */
    var radius = 24f

    /** How long the cursor has to stay for a place to count. */
    var restMs = 300L

    /** True once a place is known; [x] and [y] then hold it. */
    var known = false
        private set
    var x = 0f
        private set
    var y = 0f
        private set

    private var following = false
    private var anchorX = 0f
    private var anchorY = 0f
    private var since = 0L

    /** The cursor is at ([cursorX], [cursorY]) at [nowMs]. */
    fun at(cursorX: Float, cursorY: Float, nowMs: Long) {
        if (following && abs(cursorX - anchorX) <= radius && abs(cursorY - anchorY) <= radius) return
        settle(nowMs)
        following = true
        anchorX = cursorX
        anchorY = cursorY
        since = nowMs
    }

    /** The cursor went where staying does not count (onto the buttons this is kept for). */
    fun away(nowMs: Long) {
        settle(nowMs)
        following = false
    }

    /** Forgets everything, e.g. when the cursor was put somewhere else. */
    fun clear() {
        known = false
        following = false
    }

    /** The place the cursor is leaving becomes the remembered one, if it stayed long enough. */
    private fun settle(nowMs: Long) {
        if (!following || nowMs - since < restMs) return
        known = true
        x = anchorX
        y = anchorY
    }
}
