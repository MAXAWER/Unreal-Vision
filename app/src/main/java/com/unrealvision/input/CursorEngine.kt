package com.unrealvision.input

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.unrealvision.ControlMode
import com.unrealvision.Prefs
import com.unrealvision.core.IRect
import com.unrealvision.core.input.PointerBallistics
import com.unrealvision.core.input.TouchpadGestureDetector

/**
 * Owns the cursor: where it is, what is pressed, and which gestures are in flight.
 *
 * Input arrives from the phone's touchpad (as recognised gestures), from the air mouse (as
 * relative movement) and from buttons; output goes to whichever [PointerTarget] the host says is
 * in front right now.
 */
class CursorEngine(private val prefs: Prefs, private val host: Host) : TouchpadGestureDetector.Listener {

    interface Host {
        /** The area the cursor may move in, in display pixels. */
        val cursorBounds: IRect

        /** What the cursor acts on right now; null when nothing can be controlled. */
        fun pointerTarget(): PointerTarget?

        /** Position, visibility or pressed state changed; redraw the cursor. */
        fun onCursorChanged()

        fun onBack()

        fun onHome()

        fun onThreeFingerHold()

        fun haptic(strong: Boolean)
    }

    var x = 0f
        private set
    var y = 0f
        private set
    var visible = false
        private set
    var pressed = false
        private set

    /** While true only the three finger hold is honoured (the phone is dark and in a pocket). */
    var blocked = false
        set(value) {
            if (field == value) return
            if (value) cancelGestures()
            field = value
        }

    private val handler = Handler(Looper.getMainLooper())
    private val ballistics = PointerBallistics()
    private var activeTarget: PointerTarget? = null
    private var lastActivity = 0L

    private var tapReleasePending = false
    private var tapX = 0f
    private var tapY = 0f
    private val tapRelease = Runnable { finishTap() }
    private val autoHide = Runnable { checkAutoHide() }

    private var scrolling = false
    private var pinching = false
    private var lastSpan = 0f
    private var pinchSpan = 0f

    /** Re-reads the settings that shape pointer behaviour. */
    fun applySettings() {
        ballistics.sensitivity = BASE_SENSITIVITY * prefs.touchpadSensitivity
        ballistics.acceleration = prefs.touchpadAcceleration
        scheduleAutoHide()
    }

    /** Configures a gesture detector for the current control mode. */
    fun configure(config: TouchpadGestureDetector.Config) {
        config.tapDrag = prefs.tapDrag
        config.oneFingerScrolls = prefs.controlMode == ControlMode.AIR_MOUSE
    }

    /** Puts the cursor in the middle of its area, e.g. after the display changed. */
    fun center() {
        val bounds = host.cursorBounds
        x = bounds.centerX.toFloat()
        y = bounds.centerY.toFloat()
        host.onCursorChanged()
    }

    /** Keeps the cursor inside the (possibly changed) bounds. */
    fun clampToBounds() {
        val bounds = host.cursorBounds
        if (bounds.isEmpty) return
        x = x.coerceIn(bounds.left.toFloat(), bounds.right - 1f)
        y = y.coerceIn(bounds.top.toFloat(), bounds.bottom - 1f)
        host.onCursorChanged()
    }

    /** Relative movement in display pixels, from the touchpad or the air mouse. */
    fun moveBy(dx: Float, dy: Float) {
        if (blocked || (dx == 0f && dy == 0f)) return
        val bounds = host.cursorBounds
        if (bounds.isEmpty) return
        x = (x + dx).coerceIn(bounds.left.toFloat(), bounds.right - 1f)
        y = (y + dy).coerceIn(bounds.top.toFloat(), bounds.bottom - 1f)
        wake()
        if (pressed) target()?.drag(x, y) else if (!tapReleasePending) target()?.hover(x, y)
        host.onCursorChanged()
    }

    /** Presses the primary button and keeps it down until [primaryUp]. */
    fun primaryDown() {
        if (pressed || blocked) return
        finishTap()
        endMultiTouch()
        pressed = true
        wake()
        target()?.press(x, y)
        host.onCursorChanged()
    }

    fun primaryUp() {
        if (!pressed) return
        pressed = false
        wake()
        activeTarget?.release(x, y)
        host.onCursorChanged()
    }

    fun click() {
        if (pressed || blocked) return
        finishTap()
        endMultiTouch()
        wake()
        val target = target() ?: return
        tapX = x
        tapY = y
        tapReleasePending = true
        target.press(tapX, tapY)
        handler.postDelayed(tapRelease, TAP_DURATION_MS)
    }

    /** Aborts everything in flight, e.g. when the thing under the cursor is replaced. */
    fun cancelGestures() {
        handler.removeCallbacks(tapRelease)
        tapReleasePending = false
        pressed = false
        scrolling = false
        pinching = false
        activeTarget?.cancel()
        activeTarget = null
        host.onCursorChanged()
    }

    fun hide() {
        if (!visible) return
        visible = false
        host.onCursorChanged()
    }

    /** Shows the cursor and restarts the auto-hide timer. */
    fun wake() {
        lastActivity = SystemClock.uptimeMillis()
        if (!visible) {
            visible = true
            host.onCursorChanged()
            scheduleAutoHide()
        }
    }

    // ------------------------------------------------------------ touchpad gestures

    override fun onCursorMove(dx: Float, dy: Float, dtMs: Float) {
        ballistics.apply(dx, dy, dtMs)
        moveBy(ballistics.outDx, ballistics.outDy)
    }

    override fun onTap() {
        if (blocked) return
        host.haptic(false)
        click()
    }

    override fun onPressStart() {
        if (blocked) return
        host.haptic(true)
        primaryDown()
    }

    override fun onPressEnd() {
        primaryUp()
    }

    override fun onScrollStart() {
        finishTap()
        if (pressed || blocked) return
        wake()
        scrolling = true
        target()?.scrollStart(x, y)
    }

    override fun onScroll(dx: Float, dy: Float) {
        if (!scrolling) return
        wake()
        val direction = if (prefs.naturalScroll) 1f else -1f
        val gain = SCROLL_GAIN * prefs.scrollSpeed * direction
        activeTarget?.scrollBy(dx * gain, dy * gain)
    }

    override fun onScrollEnd() {
        if (!scrolling) return
        scrolling = false
        activeTarget?.scrollEnd()
    }

    override fun onPinchStart(span: Float) {
        finishTap()
        if (pressed || blocked) return
        wake()
        pinching = true
        lastSpan = span
        target()?.pinchStart(x, y, PINCH_START_SPAN)
        pinchSpan = PINCH_START_SPAN
    }

    override fun onPinch(span: Float, dx: Float, dy: Float) {
        if (!pinching) return
        wake()
        pinchSpan = (pinchSpan + (span - lastSpan) * PINCH_GAIN).coerceIn(PINCH_MIN_SPAN, PINCH_MAX_SPAN)
        lastSpan = span
        activeTarget?.pinchTo(pinchSpan, dx * PINCH_GAIN, dy * PINCH_GAIN)
    }

    override fun onPinchEnd() {
        if (!pinching) return
        pinching = false
        activeTarget?.pinchEnd()
    }

    override fun onTwoFingerTap() {
        if (blocked) return
        host.haptic(false)
        host.onBack()
    }

    override fun onThreeFingerTap() {
        if (blocked) return
        host.haptic(false)
        host.onHome()
    }

    override fun onThreeFingerHold() {
        host.haptic(true)
        host.onThreeFingerHold()
    }

    // ------------------------------------------------------------ internals

    /** The target for a new gesture; switching targets aborts what the old one was doing. */
    private fun target(): PointerTarget? {
        val current = host.pointerTarget()
        if (current !== activeTarget) {
            activeTarget?.cancel()
            activeTarget = current
        }
        return current
    }

    private fun finishTap() {
        if (!tapReleasePending) return
        handler.removeCallbacks(tapRelease)
        tapReleasePending = false
        activeTarget?.release(tapX, tapY)
    }

    private fun endMultiTouch() {
        if (scrolling) onScrollEnd()
        if (pinching) onPinchEnd()
    }

    private fun scheduleAutoHide() {
        handler.removeCallbacks(autoHide)
        val seconds = prefs.cursorAutoHideSeconds
        if (seconds > 0 && visible) handler.postDelayed(autoHide, seconds * 1000L)
    }

    private fun checkAutoHide() {
        val seconds = prefs.cursorAutoHideSeconds
        if (seconds <= 0 || !visible) return
        val idle = SystemClock.uptimeMillis() - lastActivity
        val timeout = seconds * 1000L
        if (idle >= timeout && !pressed) hide() else handler.postDelayed(autoHide, maxOf(250L, timeout - idle))
    }

    private companion object {
        /** Display pixels per touchpad dp at sensitivity 1. */
        const val BASE_SENSITIVITY = 3f
        const val SCROLL_GAIN = 2.5f
        const val TAP_DURATION_MS = 40L
        const val PINCH_GAIN = 2f
        const val PINCH_START_SPAN = 320f
        const val PINCH_MIN_SPAN = 60f
        const val PINCH_MAX_SPAN = 1400f
    }
}
