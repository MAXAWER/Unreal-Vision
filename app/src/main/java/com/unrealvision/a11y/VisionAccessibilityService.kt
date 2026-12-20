package com.unrealvision.a11y

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Build
import android.util.Log
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.accessibility.AccessibilityEvent
import com.unrealvision.core.IRect
import com.unrealvision.input.PointerTarget
import com.unrealvision.session.VisionSession
import kotlin.math.roundToInt

/**
 * What only an accessibility service may do: draw the cursor above other apps, turn the volume
 * keys into buttons, hand a Bluetooth or USB mouse to the cursor on the glasses and, while the
 * privileged helper is not running, tap, drag and swipe in other apps through gestures.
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

    /**
     * Asks the system for the events of mice, or gives them back (Android 14 and later). While
     * asked for they arrive in [onMotionEvent] and are kept from the apps. The system's own
     * pointer arrow is not: it is moved before the events get this far, so it stays where the
     * system shows it and follows the mouse there.
     */
    fun setMouseCapture(enabled: Boolean) {
        if (Build.VERSION.SDK_INT < 34) return
        try {
            val info = serviceInfo ?: return
            val sources = if (enabled) InputDevice.SOURCE_MOUSE else 0
            if (info.motionEventSources == sources) return
            info.motionEventSources = sources
            serviceInfo = info
        } catch (t: Throwable) {
            Log.w(TAG, "mouse capture unavailable: $t")
        }
    }

    override fun onMotionEvent(event: MotionEvent) {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE)) VisionSession.onExternalMouse(event)
    }

    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    /** A pointer target that performs its gestures on [displayId] inside [bounds]. */
    fun gestureTarget(displayId: Int, bounds: () -> IRect): PointerTarget = GestureTarget(this, displayId, bounds)

    companion object {
        private const val TAG = "UnrealVision"

        @Volatile
        var instance: VisionAccessibilityService? = null
            private set
    }
}

/**
 * Drives one virtual finger with accessibility gestures. A held finger is a chain of short
 * strokes, each continuing the previous one, so a drag can follow the cursor while it happens.
 *
 * Two rules of that API shape this class. A stroke may only be dispatched once the previous one
 * was performed, because any new gesture cancels the one in progress. And positions are whole
 * pixels: the system rounds them, and refuses a continuing stroke that moves nowhere.
 */
private class GestureTarget(
    private val service: AccessibilityService,
    private val displayId: Int,
    private val bounds: () -> IRect,
) : PointerTarget {
    /** A press that has to wait until the previous finger is up. */
    private class Queued(val x: Float, val y: Float, var lift: Boolean)

    /** The last stroke sent; not null while the system has the finger down. */
    private var stroke: GestureDescription.StrokeDescription? = null
    private var inFlight = false
    private var fingerDown = false
    private var lastX = 0
    private var lastY = 0
    private var wantX = 0f
    private var wantY = 0f
    private var generation = 0
    private var queued: Queued? = null

    private var pinchX = 0f
    private var pinchY = 0f
    private var pinchStartSpan = 0f
    private var pinchSpan = 0f
    private var pinching = false

    override fun press(x: Float, y: Float) = fingerDownAt(x, y)

    override fun drag(x: Float, y: Float) = fingerTo(x, y)

    override fun release(x: Float, y: Float) {
        if (fingerDown) {
            wantX = x
            wantY = y
        }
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
        generation++
        try {
            val gesture = GestureDescription.Builder().setDisplayId(displayId)
                .addStroke(finger(-1f)).addStroke(finger(1f)).build()
            service.dispatchGesture(gesture, null, null)
        } catch (t: Throwable) {
            // The service is going away; nothing to clean up.
        }
    }

    override fun cancel() {
        pinching = false
        queued = null
        // A finger that is already on its way up finishes by itself.
        if (!fingerDown) return
        generation++
        stroke = null
        inFlight = false
        fingerDown = false
        // There is no call to cancel a gesture, but any new gesture makes the system cancel the
        // one in progress. This one touches down far outside the display, where nothing is hit.
        try {
            val area = bounds()
            val path = Path()
            path.moveTo(area.right + OFFSCREEN, area.bottom + OFFSCREEN)
            val nowhere = GestureDescription.StrokeDescription(path, 0, 1)
            service.dispatchGesture(GestureDescription.Builder().setDisplayId(displayId).addStroke(nowhere).build(), null, null)
        } catch (t: Throwable) {
            // Ignored: the finger is released when the service disconnects.
        }
    }

    private fun fingerDownAt(x: Float, y: Float) {
        queued = null
        // A press without a release before it: drop the old one.
        if (fingerDown) cancel()
        if (stroke != null || inFlight) {
            // The previous finger is still going up, and a new gesture now would cancel it.
            queued = Queued(x, y, lift = false)
            return
        }
        startStroke(x, y, lift = false)
    }

    private fun startStroke(x: Float, y: Float, lift: Boolean) {
        fingerDown = !lift
        wantX = x
        wantY = y
        lastX = pixel(x)
        lastY = pixel(y)
        val path = Path()
        path.moveTo(lastX.toFloat(), lastY.toFloat())
        dispatch { GestureDescription.StrokeDescription(path, 0, SEGMENT_MS, !lift) }
    }

    private fun fingerTo(x: Float, y: Float) {
        if (!fingerDown) return
        wantX = x
        wantY = y
        pump()
    }

    private fun fingerUp() {
        queued?.let {
            // The press has not even started yet: it becomes a tap when it does.
            it.lift = true
            return
        }
        if (!fingerDown) return
        fingerDown = false
        pump()
    }

    /** Sends the next piece of the stroke once the previous piece has been performed. */
    private fun pump() {
        if (inFlight) return
        val previous = stroke ?: return
        val x = pixel(wantX)
        val y = pixel(wantY)
        val moved = x != lastX || y != lastY
        if (fingerDown && !moved) return
        val path = Path()
        path.moveTo(lastX.toFloat(), lastY.toFloat())
        if (moved) path.lineTo(x.toFloat(), y.toFloat())
        lastX = x
        lastY = y
        val held = fingerDown
        dispatch { previous.continueStroke(path, 0, SEGMENT_MS, held) }
    }

    private fun dispatch(build: () -> GestureDescription.StrokeDescription) {
        inFlight = true
        val expected = ++generation
        val accepted = try {
            val next = build()
            stroke = next
            val callback = object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (expected != generation) return
                    inFlight = false
                    if (next.willContinue()) {
                        pump()
                    } else {
                        stroke = null
                        startQueued()
                    }
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (expected != generation) return
                    fingerLost()
                }
            }
            val gesture = GestureDescription.Builder().setDisplayId(displayId).addStroke(next).build()
            service.dispatchGesture(gesture, callback, null)
        } catch (t: Throwable) {
            false
        }
        if (!accepted) fingerLost()
    }

    /** The system dropped the gesture (a real touch got in the way, or the service is leaving). */
    private fun fingerLost() {
        inFlight = false
        stroke = null
        fingerDown = false
        startQueued()
    }

    private fun startQueued() {
        val next = queued ?: return
        queued = null
        startStroke(next.x, next.y, next.lift)
    }

    private fun pixel(value: Float): Int = value.roundToInt().coerceAtLeast(0)

    private companion object {
        const val SEGMENT_MS = 24L
        const val PINCH_REPLAY_MS = 220L
        const val OFFSCREEN = 4000f
    }
}
