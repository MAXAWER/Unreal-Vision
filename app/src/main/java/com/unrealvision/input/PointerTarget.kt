package com.unrealvision.input

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import com.unrealvision.PointerStyle
import com.unrealvision.core.IRect
import kotlin.math.abs

/**
 * Something the cursor can act on. All coordinates are pixels of the glasses' display.
 *
 * Calls come in well formed groups: press / drag* / release, scrollStart / scrollBy* / scrollEnd,
 * pinchStart / pinchTo* / pinchEnd. [cancel] aborts whatever is in progress.
 */
interface PointerTarget {
    /** The cursor moved with nothing pressed. */
    fun hover(x: Float, y: Float) {}

    fun press(x: Float, y: Float)

    fun drag(x: Float, y: Float)

    fun release(x: Float, y: Float)

    fun scrollStart(x: Float, y: Float)

    /** Moves the content by ([dx], [dy]) pixels: positive values drag it right and down. */
    fun scrollBy(dx: Float, dy: Float)

    fun scrollEnd()

    /** Two fingers [span] pixels apart are placed around ([x], [y]). */
    fun pinchStart(x: Float, y: Float, span: Float)

    /** The fingers are now [span] apart and their centre moved by ([dx], [dy]). */
    fun pinchTo(span: Float, dx: Float, dy: Float)

    fun pinchEnd()

    fun cancel()
}

/** Delivers generated input events to wherever they have to go. */
interface EventDispatcher {
    /** The area a finger put down at ([x], [y]) may travel in before it has to be lifted. */
    fun gripBounds(x: Float, y: Float): IRect

    /** Delivers [event]. The caller keeps ownership and recycles it afterwards. */
    fun dispatch(event: MotionEvent)
}

/**
 * Turns cursor actions into the stream of MotionEvents a finger or a mouse would produce.
 *
 * In [PointerStyle.TOUCH] everything is a finger: scrolling is a swipe (so lists fling the way
 * they do under a thumb) and the cursor is only a visual aid. In [PointerStyle.MOUSE] apps see a
 * real mouse: hover, buttons and a wheel.
 */
class MotionEventTarget(private val dispatcher: EventDispatcher) : PointerTarget {
    var style: PointerStyle = PointerStyle.TOUCH

    private enum class Gesture { NONE, PRESS, MOUSE_PRESS, SWIPE, WHEEL, PINCH }

    private var gesture = Gesture.NONE
    private var downTime = 0L

    // Virtual finger used for swipe scrolling.
    private var anchorX = 0f
    private var anchorY = 0f
    private var fingerX = 0f
    private var fingerY = 0f
    private var travel = 0f
    private var bounds = IRect(0, 0, 0, 0)

    // Pinch state.
    private var centerX = 0f
    private var centerY = 0f
    private var halfSpan = 0f

    // Wheel travel that is still too small to send, and whether the mouse is hovering.
    private var wheelX = 0f
    private var wheelY = 0f
    private var hovering = false

    private val properties = Array(2) { MotionEvent.PointerProperties() }
    private val coords = Array(2) { MotionEvent.PointerCoords() }

    override fun hover(x: Float, y: Float) {
        if (gesture != Gesture.NONE || style != PointerStyle.MOUSE) return
        hovering = true
        sendMouse(MotionEvent.ACTION_HOVER_MOVE, x, y, 0, SystemClock.uptimeMillis())
    }

    /** Closes the hover stream, so nothing stays highlighted once the mouse does something else. */
    private fun endHover() {
        if (!hovering) return
        hovering = false
        sendMouse(MotionEvent.ACTION_HOVER_EXIT, fingerX, fingerY, 0, SystemClock.uptimeMillis())
    }

    override fun press(x: Float, y: Float) {
        cancel()
        downTime = SystemClock.uptimeMillis()
        if (style == PointerStyle.MOUSE) {
            gesture = Gesture.MOUSE_PRESS
            sendMouse(MotionEvent.ACTION_DOWN, x, y, MotionEvent.BUTTON_PRIMARY, downTime)
            sendMouse(MotionEvent.ACTION_BUTTON_PRESS, x, y, MotionEvent.BUTTON_PRIMARY, downTime)
        } else {
            gesture = Gesture.PRESS
            sendFinger(MotionEvent.ACTION_DOWN, x, y)
        }
    }

    override fun drag(x: Float, y: Float) {
        when (gesture) {
            Gesture.PRESS -> sendFinger(MotionEvent.ACTION_MOVE, x, y)
            Gesture.MOUSE_PRESS ->
                sendMouse(MotionEvent.ACTION_MOVE, x, y, MotionEvent.BUTTON_PRIMARY, SystemClock.uptimeMillis())
            else -> {}
        }
    }

    override fun release(x: Float, y: Float) {
        when (gesture) {
            Gesture.PRESS -> sendFinger(MotionEvent.ACTION_UP, x, y)
            Gesture.MOUSE_PRESS -> {
                val now = SystemClock.uptimeMillis()
                sendMouse(MotionEvent.ACTION_BUTTON_RELEASE, x, y, 0, now)
                sendMouse(MotionEvent.ACTION_UP, x, y, 0, now)
            }
            else -> return
        }
        gesture = Gesture.NONE
    }

    override fun scrollStart(x: Float, y: Float) {
        cancel()
        anchorX = x
        anchorY = y
        if (style == PointerStyle.MOUSE) {
            gesture = Gesture.WHEEL
            wheelX = 0f
            wheelY = 0f
            return
        }
        gesture = Gesture.SWIPE
        bounds = dispatcher.gripBounds(x, y)
        putFingerDown(x, y)
    }

    override fun scrollBy(dx: Float, dy: Float) {
        when (gesture) {
            Gesture.WHEEL -> sendWheel(dx, dy)
            Gesture.SWIPE -> swipeBy(dx, dy)
            else -> {}
        }
    }

    override fun scrollEnd() {
        if (gesture == Gesture.SWIPE) liftFinger()
        if (gesture == Gesture.SWIPE || gesture == Gesture.WHEEL) gesture = Gesture.NONE
    }

    private fun putFingerDown(x: Float, y: Float) {
        fingerX = x
        fingerY = y
        travel = 0f
        downTime = SystemClock.uptimeMillis()
        sendFinger(MotionEvent.ACTION_DOWN, fingerX, fingerY)
    }

    /** Lifting after real travel lets the list fling; a twitch is cancelled so it is no click. */
    private fun liftFinger() {
        val action = if (travel < MIN_SWIPE_TRAVEL) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP
        sendFinger(action, fingerX, fingerY)
    }

    private fun swipeBy(dx: Float, dy: Float) {
        val nextX = fingerX + dx
        val nextY = fingerY + dy
        val left = bounds.left + EDGE_MARGIN
        val right = bounds.right - EDGE_MARGIN
        val top = bounds.top + EDGE_MARGIN
        val bottom = bounds.bottom - EDGE_MARGIN
        val leavesX = nextX < left || nextX > right
        val leavesY = nextY < top || nextY > bottom
        if ((leavesX || leavesY) && travel > 0f) {
            // The finger ran out of room: lift it and grip again where there is space to go on.
            liftFinger()
            var gripX = anchorX
            var gripY = anchorY
            if (leavesX) gripX = roomyPosition(anchorX, bounds.left, bounds.right, dx)
            if (leavesY) gripY = roomyPosition(anchorY, bounds.top, bounds.bottom, dy)
            putFingerDown(gripX, gripY)
        }
        fingerX += dx
        fingerY += dy
        travel += abs(dx) + abs(dy)
        sendFinger(MotionEvent.ACTION_MOVE, fingerX, fingerY)
    }

    /** A grip position near [preferred] that leaves at least a third of the range in [direction]. */
    private fun roomyPosition(preferred: Float, start: Int, end: Int, direction: Float): Float {
        val size = (end - start).toFloat()
        if (size <= 0f) return preferred
        val room = size / 3f
        return if (direction > 0f) {
            preferred.coerceIn(start + EDGE_MARGIN, maxOf(start + EDGE_MARGIN, end - room))
        } else {
            preferred.coerceIn(minOf(end - EDGE_MARGIN, start + room), end - EDGE_MARGIN)
        }
    }

    private fun sendWheel(dx: Float, dy: Float) {
        // Lists turn every wheel event into whole pixels, so steps too small to count are
        // collected until they add up to something.
        wheelX += dx
        wheelY += dy
        if (abs(wheelX) < WHEEL_MIN_PX && abs(wheelY) < WHEEL_MIN_PX) return
        val now = SystemClock.uptimeMillis()
        fillPointer(0, anchorX, anchorY, MotionEvent.TOOL_TYPE_MOUSE, 0f)
        // Wheel up (positive) moves the content down; wheel right (positive) moves it left.
        coords[0].setAxisValue(MotionEvent.AXIS_VSCROLL, wheelY / WHEEL_STEP_PX)
        coords[0].setAxisValue(MotionEvent.AXIS_HSCROLL, -wheelX / WHEEL_STEP_PX)
        wheelX = 0f
        wheelY = 0f
        deliver(now, now, MotionEvent.ACTION_SCROLL, 1, 0, InputDevice.SOURCE_MOUSE)
    }

    override fun pinchStart(x: Float, y: Float, span: Float) {
        cancel()
        gesture = Gesture.PINCH
        bounds = dispatcher.gripBounds(x, y)
        centerX = x
        centerY = y
        halfSpan = (span / 2f).coerceAtLeast(MIN_HALF_SPAN)
        downTime = SystemClock.uptimeMillis()
        sendPinch(MotionEvent.ACTION_DOWN, 1)
        sendPinch(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2)
    }

    override fun pinchTo(span: Float, dx: Float, dy: Float) {
        if (gesture != Gesture.PINCH) return
        centerX += dx
        centerY += dy
        halfSpan = (span / 2f).coerceAtLeast(MIN_HALF_SPAN)
        sendPinch(MotionEvent.ACTION_MOVE, 2)
    }

    override fun pinchEnd() {
        if (gesture != Gesture.PINCH) return
        sendPinch(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2)
        sendPinch(MotionEvent.ACTION_UP, 1)
        gesture = Gesture.NONE
    }

    override fun cancel() {
        endHover()
        val now = SystemClock.uptimeMillis()
        when (gesture) {
            Gesture.NONE, Gesture.WHEEL -> {}
            Gesture.PRESS -> sendFinger(MotionEvent.ACTION_CANCEL, fingerX, fingerY)
            Gesture.SWIPE -> sendFinger(MotionEvent.ACTION_CANCEL, fingerX, fingerY)
            Gesture.MOUSE_PRESS -> {
                sendMouse(MotionEvent.ACTION_BUTTON_RELEASE, fingerX, fingerY, 0, now)
                sendMouse(MotionEvent.ACTION_CANCEL, fingerX, fingerY, 0, now)
            }
            Gesture.PINCH -> sendPinch(MotionEvent.ACTION_CANCEL, 2)
        }
        gesture = Gesture.NONE
    }

    private fun sendFinger(action: Int, x: Float, y: Float) {
        fingerX = x
        fingerY = y
        val pressure = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) 0f else 1f
        fillPointer(0, x, y, MotionEvent.TOOL_TYPE_FINGER, pressure)
        deliver(downTime, SystemClock.uptimeMillis(), action, 1, 0, InputDevice.SOURCE_TOUCHSCREEN)
    }

    private fun sendMouse(action: Int, x: Float, y: Float, buttons: Int, time: Long) {
        fingerX = x
        fingerY = y
        fillPointer(0, x, y, MotionEvent.TOOL_TYPE_MOUSE, if (buttons != 0) 1f else 0f)
        val hover = action == MotionEvent.ACTION_HOVER_MOVE || action == MotionEvent.ACTION_HOVER_EXIT
        deliver(if (hover) time else downTime, time, action, 1, buttons, InputDevice.SOURCE_MOUSE)
    }

    /**
     * Both fingers are kept inside the area the pinch started in: one that strays onto a
     * neighbouring window or off the display would break the gesture.
     */
    private fun sendPinch(action: Int, count: Int) {
        val left = bounds.left + EDGE_MARGIN
        val right = bounds.right - EDGE_MARGIN
        val top = bounds.top + EDGE_MARGIN
        val bottom = bounds.bottom - EDGE_MARGIN
        var half = halfSpan
        var x = centerX
        if (right - left >= 2f * MIN_HALF_SPAN) {
            half = minOf(half, (right - left) / 2f)
            x = x.coerceIn(left + half, right - half)
        }
        val y = if (bottom > top) centerY.coerceIn(top, bottom) else centerY
        fillPointer(0, x - half, y, MotionEvent.TOOL_TYPE_FINGER, 1f)
        fillPointer(1, x + half, y, MotionEvent.TOOL_TYPE_FINGER, 1f)
        deliver(downTime, SystemClock.uptimeMillis(), action, count, 0, InputDevice.SOURCE_TOUCHSCREEN)
    }

    private fun fillPointer(index: Int, x: Float, y: Float, toolType: Int, pressure: Float) {
        properties[index].clear()
        properties[index].id = index
        properties[index].toolType = toolType
        coords[index].clear()
        coords[index].x = x
        coords[index].y = y
        coords[index].pressure = pressure
        coords[index].size = if (pressure > 0f) 1f else 0f
    }

    private fun deliver(downTime: Long, eventTime: Long, action: Int, count: Int, buttons: Int, source: Int) {
        val event = MotionEvent.obtain(
            downTime, eventTime, action, count, properties, coords,
            0, buttons, 1f, 1f, INJECTED_DEVICE_ID, 0, source, 0,
        )
        try {
            dispatcher.dispatch(event)
        } finally {
            event.recycle()
        }
    }

    private companion object {
        const val INJECTED_DEVICE_ID = 0
        const val EDGE_MARGIN = 12f
        const val MIN_SWIPE_TRAVEL = 10f
        const val MIN_HALF_SPAN = 24f

        /** Pixels of finger travel that equal one wheel notch. */
        const val WHEEL_STEP_PX = 96f

        /** Wheel travel below this is held back and sent with the next step. */
        const val WHEEL_MIN_PX = 4f
    }
}
