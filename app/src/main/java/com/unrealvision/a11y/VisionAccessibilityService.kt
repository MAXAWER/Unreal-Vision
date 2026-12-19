package com.unrealvision.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import com.unrealvision.core.IRect
import com.unrealvision.input.PointerTarget
import com.unrealvision.session.VisionSession

/**
 * Fallback for phones without Shizuku: lets the cursor tap, drag and swipe in other apps through
 * the accessibility gesture API, draws the cursor above them, and can turn the volume keys into
 * mouse buttons.
 */
class VisionAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
        VisionSession.onAccessibilityChanged()
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        VisionSession.onAccessibilityChanged()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        VisionSession.onAccessibilityChanged()
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    override fun onKeyEvent(event: KeyEvent): Boolean = VisionSession.onHardwareKey(event)

    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    /** A pointer target that performs its gestures on [displayId] inside [bounds]. */
    fun gestureTarget(displayId: Int, bounds: () -> IRect): PointerTarget = GestureTarget(this, displayId, bounds)

    companion object {
        @Volatile
        var instance: VisionAccessibilityService? = null
            private set
    }
}

/**
 * Drives one virtual finger with accessibility gestures. A held finger is a chain of short
 * strokes, each continuing the previous one, so a drag can follow the cursor while it happens.
 */
private class GestureTarget(
    private val service: AccessibilityService,
    private val displayId: Int,
    private val bounds: () -> IRect,
) : PointerTarget {
    private var stroke: GestureDescription.StrokeDescription? = null
    private var inFlight = false
    private var fingerDown = false
    private var lastX = 0f
    private var lastY = 0f
    private var wantX = 0f
    private var wantY = 0f
    private var generation = 0

    private var pinchX = 0f
    private var pinchY = 0f
    private var pinchStartSpan = 0f
    private var pinchSpan = 0f
    private var pinching = false

    override fun press(x: Float, y: Float) = fingerDownAt(x, y)

    override fun drag(x: Float, y: Float) = fingerTo(x, y)

    override fun release(x: Float, y: Float) {
        wantX = x
        wantY = y
        fingerUp()
    }

    override fun scrollStart(x: Float, y: Float) = fingerDownAt(x, y)

    override fun scrollBy(dx: Float, dy: Float) {
        val area = bounds()
        fingerTo(
            (wantX + dx).coerceIn(area.left + 1f, area.right - 2f),
            (wantY + dy).coerceIn(area.top + 1f, area.bottom - 2f),
        )
    }

    override fun scrollEnd() = fingerUp()

    override fun pinchStart(x: Float, y: Float, span: Float) {
        cancel()
        pinching = true
        pinchX = x
        pinchY = y
        pinchStartSpan = span
        pinchSpan = span
    }

    override fun pinchTo(span: Float, dx: Float, dy: Float) {
        pinchSpan = span
    }

    /** The accessibility API cannot stream two fingers, so the pinch is replayed when it ends. */
    override fun pinchEnd() {
        if (!pinching) return
        pinching = false
        val area = bounds()
        fun finger(sign: Float): GestureDescription.StrokeDescription {
            val path = Path()
            path.moveTo((pinchX + sign * pinchStartSpan / 2f).coerceIn(area.left + 1f, area.right - 2f), pinchY)
            path.lineTo((pinchX + sign * pinchSpan / 2f).coerceIn(area.left + 1f, area.right - 2f), pinchY)
            return GestureDescription.StrokeDescription(path, 0, PINCH_REPLAY_MS)
        }
        val gesture = GestureDescription.Builder().setDisplayId(displayId)
            .addStroke(finger(-1f)).addStroke(finger(1f)).build()
        generation++
        try {
            service.dispatchGesture(gesture, null, null)
        } catch (t: Throwable) {
            // The service is going away; nothing to clean up.
        }
    }

    override fun cancel() {
        pinching = false
        if (stroke == null && !inFlight) return
        // Dispatching anything new cancels the gesture in progress; an empty-handed state is enough.
        generation++
        stroke = null
        inFlight = false
        fingerDown = false
        try {
            val path = Path()
            path.moveTo(lastX, lastY)
            val lift = GestureDescription.StrokeDescription(path, 0, 1)
            service.dispatchGesture(GestureDescription.Builder().setDisplayId(displayId).addStroke(lift).build(), null, null)
        } catch (t: Throwable) {
            // Ignored: the finger is released when the service disconnects.
        }
    }

    private fun fingerDownAt(x: Float, y: Float) {
        if (stroke != null || inFlight) cancel()
        fingerDown = true
        wantX = x
        wantY = y
        lastX = x
        lastY = y
        val path = Path()
        path.moveTo(x, y)
        dispatch(GestureDescription.StrokeDescription(path, 0, SEGMENT_MS, true))
    }

    private fun fingerTo(x: Float, y: Float) {
        if (!fingerDown) return
        wantX = x
        wantY = y
        pump()
    }

    private fun fingerUp() {
        if (!fingerDown) return
        fingerDown = false
        pump()
    }

    /** Sends the next piece of the stroke once the previous piece has been performed. */
    private fun pump() {
        if (inFlight) return
        val previous = stroke ?: return
        if (fingerDown && wantX == lastX && wantY == lastY) return
        val path = Path()
        path.moveTo(lastX, lastY)
        path.lineTo(wantX, wantY)
        lastX = wantX
        lastY = wantY
        dispatch(previous.continueStroke(path, 0, SEGMENT_MS, fingerDown))
    }

    private fun dispatch(next: GestureDescription.StrokeDescription) {
        stroke = next
        inFlight = true
        val expected = ++generation
        val callback = object : AccessibilityService.GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (expected != generation) return
                inFlight = false
                if (next.willContinue()) pump() else stroke = null
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (expected != generation) return
                inFlight = false
                stroke = null
                fingerDown = false
            }
        }
        val accepted = try {
            val gesture = GestureDescription.Builder().setDisplayId(displayId).addStroke(next).build()
            service.dispatchGesture(gesture, callback, null)
        } catch (t: Throwable) {
            false
        }
        if (!accepted) {
            inFlight = false
            stroke = null
            fingerDown = false
        }
    }

    private companion object {
        const val SEGMENT_MS = 24L
        const val PINCH_REPLAY_MS = 220L
    }
}
