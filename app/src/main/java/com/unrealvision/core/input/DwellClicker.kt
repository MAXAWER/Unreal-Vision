package com.unrealvision.core.input

import kotlin.math.abs

/**
 * Clicks by waiting: when the cursor is brought somewhere and then held still for a moment, that
 * counts as a click. For pointing with the head, where no finger is on a button.
 *
 * A click needs the cursor to arrive first. One that merely stays where it is, or where it just
 * clicked, does nothing, so reading a page does not press things on it.
 */
class DwellClicker {
    /** How long the cursor has to rest before it clicks. */
    var dwellMs = 900L

    /** How far (pixels) the cursor may wander and still count as resting. */
    var radius = 24f

    /** Pause between clicks while resting on something that may be clicked repeatedly. */
    var repeatMs = 500L

    /** How far the current wait has come, 0..1, for drawing it; 0 while nothing is pending. */
    var progress = 0f
        private set

    /**
     * True from the moment the cursor has arrived somewhere until it clicks there: a click is
     * being waited for, and the cursor has to stay in sight for it.
     */
    val pending: Boolean get() = armed

    private var tracking = false
    private var armed = false
    private var restX = 0f
    private var restY = 0f
    private var anchorX = 0f
    private var anchorY = 0f
    private var since = 0L
    private var lastClick = 0L
    private var clickedHere = false
    private var clickedTarget: Any? = null

    /**
     * Forgets where the cursor has been: wherever it is seen next is where it starts from, and it
     * has to arrive somewhere anew before it clicks. For when the click was made by other means,
     * or the cursor was put somewhere instead of being pointed there.
     */
    fun reset() {
        tracking = false
        armed = false
        clickedHere = false
        clickedTarget = null
        progress = 0f
    }

    /**
     * Feeds the cursor position at [nowMs]. [active] is false while dwelling must not happen (the
     * cursor is hidden, a button is held); [repeatable] tells whether what is under the cursor may
     * be clicked again and again without moving away, and [target] what that is, if it is a thing
     * of its own (a button): only the very thing that was clicked is clicked again that way.
     * Returns true when a click is due.
     */
    fun update(
        x: Float,
        y: Float,
        nowMs: Long,
        active: Boolean,
        repeatable: Boolean = false,
        target: Any? = null,
    ): Boolean {
        if (!active) {
            reset()
            return false
        }
        if (!tracking) {
            tracking = true
            armed = false
            clickedHere = false
            restX = x
            restY = y
        }
        if (!armed) {
            progress = 0f
            if (far(x, y, restX, restY, radius * REARM_FACTOR)) {
                armed = true
                clickedHere = false
                anchorX = x
                anchorY = y
                since = nowMs
            } else if (clickedHere && repeatable && target == clickedTarget && nowMs - lastClick >= repeatMs) {
                lastClick = nowMs
                return true
            }
            return false
        }
        if (far(x, y, anchorX, anchorY, radius)) {
            anchorX = x
            anchorY = y
            since = nowMs
        }
        val waited = nowMs - since
        val leadIn = dwellMs * LEAD_IN
        progress = ((waited - leadIn) / (dwellMs - leadIn)).coerceIn(0f, 1f)
        if (waited < dwellMs) return false
        armed = false
        clickedHere = true
        clickedTarget = target
        restX = x
        restY = y
        lastClick = nowMs
        progress = 0f
        return true
    }

    private fun far(x: Float, y: Float, fromX: Float, fromY: Float, limit: Float): Boolean =
        abs(x - fromX) > limit || abs(y - fromY) > limit

    private companion object {
        /** The cursor has to leave the spot of a click by this many radii before the next one. */
        const val REARM_FACTOR = 1.6f

        /** Share of the wait that passes before the progress starts to show. */
        const val LEAD_IN = 0.25f
    }
}
