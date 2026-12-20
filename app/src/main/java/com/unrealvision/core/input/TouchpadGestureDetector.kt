package com.unrealvision.core.input

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Recognises touchpad gestures on the phone screen and reports them as pointer intents.
 *
 * Gestures:
 *  - one finger: move the cursor; a short touch is a click; resting the finger presses and holds
 *    (drag, long-press, text selection) until it is lifted;
 *  - two fingers: move together to scroll, apart or together to pinch, tap for the secondary action;
 *  - three fingers: tap, rest for a long hold, or swipe left / right;
 *  - from the edges, as on the phone itself: in from the left or right edge goes back, up from
 *    the bottom edge goes home, and up from the bottom edge with a pause before letting go opens
 *    the list of running apps. These never move the cursor.
 *
 * With [Config.oneFingerScrolls] (air mouse mode, where the cursor follows the phone's rotation)
 * a moving finger scrolls instead of moving the cursor.
 *
 * The class knows nothing about Android: it is fed plain samples and needs [onTime] to be called
 * regularly while [needsTicks] is true so that time based gestures can fire.
 */
class TouchpadGestureDetector(private val listener: Listener) {

    class Config {
        /** Finger travel, in input units, below which a touch still counts as stationary. */
        var slop: Float = 12f
        var holdTimeoutMs: Long = 320
        var twoFingerTapTimeoutMs: Long = 300
        var threeFingerTapTimeoutMs: Long = 350
        var threeFingerHoldMs: Long = 700

        /**
         * Laptop style tap-and-drag: tap, then touch again and move to drag. Costs a click delay of
         * [doubleTapWindowMs], so it is optional.
         */
        var tapDrag: Boolean = false
        var doubleTapWindowMs: Long = 200
        var secondTouchHoldMs: Long = 140

        var oneFingerScrolls: Boolean = false
        var pinchEnabled: Boolean = true

        /** Size of the pad in input units; edge gestures need it. Zero switches them off. */
        var padWidth: Float = 0f
        var padHeight: Float = 0f

        /** How far from an edge a touch must start to be an edge swipe, in input units. */
        var edgeZone: Float = 40f

        /** How far an edge swipe has to travel, as a share of the pad's width (sides) or height (bottom). */
        var edgeTravel: Float = 0.12f

        /** Holding still this long at the end of a swipe up from the bottom opens the app list. */
        var edgePauseMs: Long = 350
    }

    interface Listener {
        /** One finger moved by ([dx], [dy]) input units over [dtMs] milliseconds. */
        fun onCursorMove(dx: Float, dy: Float, dtMs: Float)

        fun onTap()

        /** The primary button goes down and stays down until [onPressEnd]. */
        fun onPressStart()

        fun onPressEnd()

        fun onScrollStart()

        fun onScroll(dx: Float, dy: Float)

        fun onScrollEnd()

        fun onPinchStart(span: Float)

        /** [span] is the current distance between the fingers; ([dx], [dy]) is the centre's travel. */
        fun onPinch(span: Float, dx: Float, dy: Float)

        fun onPinchEnd()

        fun onTwoFingerTap()

        fun onThreeFingerTap()

        fun onThreeFingerHold()

        /** Swipe in from the left or right edge. */
        fun onEdgeBack() {}

        /** Swipe up from the bottom edge. */
        fun onSwipeHome() {}

        /** Swipe up from the bottom edge, held still for a moment before letting go. */
        fun onAppSwitcher() {}

        /** Three fingers swiped sideways: +1 to the right, -1 to the left. */
        fun onThreeFingerSwipe(direction: Int) {}
    }

    enum class Action { DOWN, POINTER_DOWN, MOVE, POINTER_UP, UP, CANCEL }

    private enum class State {
        IDLE, ONE_PENDING, CURSOR, HOLD, ONE_SCROLL, TAP_WAIT, SECOND_PENDING,
        TWO_PENDING, SCROLL, PINCH, THREE_PENDING,

        /** A swipe from an edge is under way; [edge] tells which. */
        EDGE,

        /** A multi-finger touch that never became a gesture is down to its last finger. */
        ONE_LEFT,
        IGNORE
    }

    val config = Config()

    private var state = State.IDLE
    private var downTime = 0L
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var lastTime = 0L
    private var tapUpTime = 0L

    private var multiDownTime = 0L
    private var startCentroidX = 0f
    private var startCentroidY = 0f
    private var lastCentroidX = 0f
    private var lastCentroidY = 0f
    private var startSpan = 0f
    private var multiMoved = false
    private var multiLifted = false
    private var multiFingers = 0
    private var threeHoldFired = false

    private enum class Edge { NONE, LEFT, RIGHT, BOTTOM }

    /** The edge the current one-finger touch started at, if any. */
    private var edge = Edge.NONE
    private var edgeStillSince = 0L
    private var edgeStillX = 0f
    private var edgeStillY = 0f
    private var edgeFired = false

    /** True while a time based transition is pending; call [onTime] every frame or so. */
    val needsTicks: Boolean
        get() = state == State.ONE_PENDING || state == State.SECOND_PENDING ||
            state == State.TAP_WAIT || state == State.THREE_PENDING || state == State.EDGE

    /** True while a press started by [Listener.onPressStart] is active. */
    val isHolding: Boolean get() = state == State.HOLD

    /**
     * Feeds one touch sample. [xs]/[ys] hold the first [count] pointers; for [Action.POINTER_UP]
     * the lifted pointer is still included and [actionIndex] names it.
     */
    fun onTouch(timeMs: Long, action: Action, actionIndex: Int, count: Int, xs: FloatArray, ys: FloatArray) {
        // Cancellation must never trigger a delayed tap or a hold.
        if (action != Action.CANCEL) onTime(timeMs)
        when (action) {
            Action.DOWN -> onFirstDown(timeMs, xs[0], ys[0])
            Action.POINTER_DOWN -> onExtraDown(timeMs, count, xs, ys)
            Action.MOVE -> onMove(timeMs, count, xs, ys)
            Action.POINTER_UP -> onPointerUp(count, actionIndex, xs, ys)
            Action.UP -> onLastUp(timeMs)
            Action.CANCEL -> cancel()
        }
    }

    /** Advances time based transitions (hold, deferred tap, three finger hold). */
    fun onTime(timeMs: Long) {
        when (state) {
            State.ONE_PENDING -> if (timeMs - downTime >= config.holdTimeoutMs) startHold()
            State.SECOND_PENDING -> if (timeMs - downTime >= config.secondTouchHoldMs) startHold()
            State.TAP_WAIT -> if (timeMs - tapUpTime >= config.doubleTapWindowMs) {
                state = State.IDLE
                listener.onTap()
            }
            State.THREE_PENDING -> if (!threeHoldFired && !multiMoved && !multiLifted &&
                timeMs - multiDownTime >= config.threeFingerHoldMs
            ) {
                threeHoldFired = true
                listener.onThreeFingerHold()
            }
            State.EDGE -> if (edge == Edge.BOTTOM && !edgeFired && edgeReached() &&
                timeMs - edgeStillSince >= config.edgePauseMs
            ) {
                // Up from the bottom and holding still: the list of apps, as on the phone.
                edgeFired = true
                listener.onAppSwitcher()
            }
            else -> Unit
        }
    }

    /** Ends whatever is in progress, e.g. when the touchpad loses the touch stream. */
    fun cancel() {
        when (state) {
            State.HOLD -> listener.onPressEnd()
            State.SCROLL, State.ONE_SCROLL -> listener.onScrollEnd()
            State.PINCH -> listener.onPinchEnd()
            else -> Unit
        }
        state = State.IDLE
    }

    private fun onFirstDown(timeMs: Long, x: Float, y: Float) {
        val secondTouch = state == State.TAP_WAIT
        if (state != State.IDLE && !secondTouch) cancel()
        threeHoldFired = false
        downTime = timeMs
        startX = x
        startY = y
        lastX = x
        lastY = y
        lastTime = timeMs
        state = if (secondTouch) State.SECOND_PENDING else State.ONE_PENDING
        edge = if (secondTouch) Edge.NONE else edgeAt(x, y)
    }

    private fun edgeAt(x: Float, y: Float): Edge {
        val width = config.padWidth
        val height = config.padHeight
        if (width <= 0f || height <= 0f) return Edge.NONE
        val zone = config.edgeZone
        return when {
            y >= height - zone -> Edge.BOTTOM
            x <= zone -> Edge.LEFT
            x >= width - zone -> Edge.RIGHT
            else -> Edge.NONE
        }
    }

    /** The edge swipe has gone far enough to count. */
    private fun edgeReached(): Boolean = when (edge) {
        Edge.LEFT -> lastX - startX >= config.padWidth * config.edgeTravel
        Edge.RIGHT -> startX - lastX >= config.padWidth * config.edgeTravel
        Edge.BOTTOM -> startY - lastY >= config.padHeight * config.edgeTravel
        Edge.NONE -> false
    }

    /** A touch that started at an edge became an edge swipe if it first moved away from that edge. */
    private fun startsEdgeSwipe(x: Float, y: Float): Boolean {
        val dx = x - startX
        val dy = y - startY
        return when (edge) {
            Edge.LEFT -> dx > 0 && dx > abs(dy)
            Edge.RIGHT -> dx < 0 && -dx > abs(dy)
            Edge.BOTTOM -> dy < 0 && -dy > abs(dx)
            Edge.NONE -> false
        }
    }

    private fun onExtraDown(timeMs: Long, count: Int, xs: FloatArray, ys: FloatArray) {
        when (state) {
            State.ONE_PENDING, State.CURSOR, State.SECOND_PENDING, State.TWO_PENDING, State.ONE_LEFT -> {
                if (state == State.SECOND_PENDING) {
                    // The first tap was being held back for a possible tap-drag; it was a plain tap.
                    listener.onTap()
                }
                if (count >= 3) {
                    state = State.THREE_PENDING
                    threeHoldFired = false
                } else {
                    state = State.TWO_PENDING
                }
                beginMulti(timeMs, count, xs, ys)
            }
            State.SCROLL -> {
                listener.onScrollEnd()
                state = State.IGNORE
            }
            State.ONE_SCROLL -> {
                listener.onScrollEnd()
                state = State.IGNORE
            }
            State.PINCH -> {
                listener.onPinchEnd()
                state = State.IGNORE
            }
            else -> Unit
        }
    }

    private fun beginMulti(timeMs: Long, count: Int, xs: FloatArray, ys: FloatArray) {
        multiDownTime = timeMs
        multiMoved = false
        multiLifted = false
        multiFingers = count
        startCentroidX = centroid(xs, count)
        startCentroidY = centroid(ys, count)
        lastCentroidX = startCentroidX
        lastCentroidY = startCentroidY
        startSpan = span(xs, ys, count)
    }

    private fun onMove(timeMs: Long, count: Int, xs: FloatArray, ys: FloatArray) {
        val x = xs[0]
        val y = ys[0]
        when (state) {
            State.ONE_PENDING -> if (travelled(x, y)) {
                if (edge != Edge.NONE && startsEdgeSwipe(x, y)) {
                    state = State.EDGE
                    edgeFired = false
                    edgeStillSince = timeMs
                    edgeStillX = x
                    edgeStillY = y
                } else if (config.oneFingerScrolls) {
                    state = State.ONE_SCROLL
                    listener.onScrollStart()
                } else {
                    state = State.CURSOR
                }
                rememberPosition(x, y, timeMs)
            }
            State.SECOND_PENDING -> if (travelled(x, y)) {
                startHold()
                rememberPosition(x, y, timeMs)
            }
            State.CURSOR -> {
                emitCursorMove(x, y, timeMs)
            }
            State.HOLD -> {
                // In air mouse mode the phone's rotation drags; the resting finger must not.
                if (config.oneFingerScrolls) rememberPosition(x, y, timeMs) else emitCursorMove(x, y, timeMs)
            }
            State.ONE_SCROLL -> {
                listener.onScroll(x - lastX, y - lastY)
                rememberPosition(x, y, timeMs)
            }
            State.TWO_PENDING -> if (count >= 2) decideTwoFingerGesture(xs, ys)
            State.SCROLL -> if (count >= 2) {
                val cx = centroid(xs, 2)
                val cy = centroid(ys, 2)
                listener.onScroll(cx - lastCentroidX, cy - lastCentroidY)
                lastCentroidX = cx
                lastCentroidY = cy
            }
            State.PINCH -> if (count >= 2) {
                val cx = centroid(xs, 2)
                val cy = centroid(ys, 2)
                listener.onPinch(span(xs, ys, 2), cx - lastCentroidX, cy - lastCentroidY)
                lastCentroidX = cx
                lastCentroidY = cy
            }
            State.THREE_PENDING -> if (count >= 3) {
                lastCentroidX = centroid(xs, count)
                lastCentroidY = centroid(ys, count)
                if (!multiMoved) {
                    val moved = hypot(lastCentroidX - startCentroidX, lastCentroidY - startCentroidY)
                    if (moved > config.slop * 3f) multiMoved = true
                }
            }
            State.EDGE -> {
                lastX = x
                lastY = y
                // Moving on restarts the pause that opens the app list.
                if (hypot(x - edgeStillX, y - edgeStillY) > config.slop) {
                    edgeStillSince = timeMs
                    edgeStillX = x
                    edgeStillY = y
                }
            }
            State.ONE_LEFT -> if (travelled(x, y)) {
                // The other fingers only brushed the pad: carry on with the one that stayed.
                if (config.oneFingerScrolls) {
                    state = State.ONE_SCROLL
                    listener.onScrollStart()
                } else {
                    state = State.CURSOR
                }
                rememberPosition(x, y, timeMs)
            }
            else -> Unit
        }
    }

    private fun decideTwoFingerGesture(xs: FloatArray, ys: FloatArray) {
        val cx = centroid(xs, 2)
        val cy = centroid(ys, 2)
        val centroidTravel = hypot(cx - startCentroidX, cy - startCentroidY)
        val currentSpan = span(xs, ys, 2)
        val spanChange = abs(currentSpan - startSpan)
        if (config.pinchEnabled && spanChange > config.slop * 2f && spanChange > centroidTravel * 1.5f) {
            multiMoved = true
            state = State.PINCH
            lastCentroidX = cx
            lastCentroidY = cy
            listener.onPinchStart(startSpan)
            listener.onPinch(currentSpan, 0f, 0f)
        } else if (centroidTravel > config.slop) {
            multiMoved = true
            state = State.SCROLL
            lastCentroidX = cx
            lastCentroidY = cy
            listener.onScrollStart()
        }
    }

    private fun onPointerUp(count: Int, actionIndex: Int, xs: FloatArray, ys: FloatArray) {
        when (state) {
            State.SCROLL -> {
                listener.onScrollEnd()
                state = State.IGNORE
            }
            State.PINCH -> {
                listener.onPinchEnd()
                state = State.IGNORE
            }
            State.CURSOR, State.HOLD, State.ONE_SCROLL -> {
                // Pointer 0 may be the one leaving; continue from whichever finger stays down.
                val remaining = if (actionIndex == 0 && count > 1) 1 else 0
                lastX = xs[remaining]
                lastY = ys[remaining]
            }
            State.TWO_PENDING, State.THREE_PENDING -> {
                // Fingers of a tap leave one after the other. Once a finger is gone the touch can
                // no longer turn into a hold, and the last one may go back to moving the cursor.
                multiLifted = true
                if (count == 2) {
                    val remaining = if (actionIndex == 0) 1 else 0
                    startX = xs[remaining]
                    startY = ys[remaining]
                    lastX = startX
                    lastY = startY
                    state = State.ONE_LEFT
                }
            }
            else -> Unit
        }
    }

    private fun onLastUp(timeMs: Long) {
        when (state) {
            State.ONE_PENDING -> {
                if (config.tapDrag) {
                    tapUpTime = timeMs
                    state = State.TAP_WAIT
                    return
                }
                listener.onTap()
            }
            State.SECOND_PENDING -> {
                listener.onTap()
                listener.onTap()
            }
            State.HOLD -> listener.onPressEnd()
            State.ONE_SCROLL, State.SCROLL -> listener.onScrollEnd()
            State.PINCH -> listener.onPinchEnd()
            State.TWO_PENDING, State.THREE_PENDING, State.ONE_LEFT -> finishMultiTap(timeMs)
            State.EDGE -> finishEdgeSwipe()
            else -> Unit
        }
        state = State.IDLE
        edge = Edge.NONE
    }

    private fun finishEdgeSwipe() {
        if (edgeFired || !edgeReached()) return
        when (edge) {
            Edge.LEFT, Edge.RIGHT -> listener.onEdgeBack()
            Edge.BOTTOM -> listener.onSwipeHome()
            Edge.NONE -> Unit
        }
    }

    /** All fingers of a multi-finger touch are up: it was a tap if it was short and stayed put. */
    private fun finishMultiTap(timeMs: Long) {
        if (threeHoldFired) return
        if (multiMoved) {
            // Three fingers moved sideways, mostly: to the next or the previous app.
            val dx = lastCentroidX - startCentroidX
            val dy = lastCentroidY - startCentroidY
            val far = config.padWidth > 0f && abs(dx) >= config.padWidth * THREE_SWIPE_TRAVEL
            if (multiFingers >= 3 && far && abs(dx) > 2f * abs(dy)) listener.onThreeFingerSwipe(if (dx > 0) 1 else -1)
            return
        }
        val held = timeMs - multiDownTime
        if (multiFingers >= 3) {
            if (held <= config.threeFingerTapTimeoutMs) listener.onThreeFingerTap()
        } else if (held <= config.twoFingerTapTimeoutMs) {
            listener.onTwoFingerTap()
        }
    }

    private fun startHold() {
        state = State.HOLD
        listener.onPressStart()
    }

    private fun travelled(x: Float, y: Float): Boolean = hypot(x - startX, y - startY) > config.slop

    private fun rememberPosition(x: Float, y: Float, timeMs: Long) {
        lastX = x
        lastY = y
        lastTime = timeMs
    }

    private fun emitCursorMove(x: Float, y: Float, timeMs: Long) {
        val dx = x - lastX
        val dy = y - lastY
        val dt = (timeMs - lastTime).toFloat()
        rememberPosition(x, y, timeMs)
        if (dx != 0f || dy != 0f) listener.onCursorMove(dx, dy, dt)
    }

    private fun centroid(values: FloatArray, count: Int): Float {
        var sum = 0f
        for (i in 0 until count) sum += values[i]
        return sum / count
    }

    private fun span(xs: FloatArray, ys: FloatArray, count: Int): Float =
        if (count < 2) 0f else hypot(xs[1] - xs[0], ys[1] - ys[0])

    private companion object {
        /** A three-finger swipe travels at least this share of the pad's width. */
        const val THREE_SWIPE_TRAVEL = 0.2f
    }
}
