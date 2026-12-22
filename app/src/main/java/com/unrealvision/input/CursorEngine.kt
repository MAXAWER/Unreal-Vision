package com.unrealvision.input

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.unrealvision.PointerStyle
import com.unrealvision.Prefs
import com.unrealvision.core.IRect
import com.unrealvision.core.input.PointerArbiter
import com.unrealvision.core.input.PointerBallistics
import com.unrealvision.core.input.PointerButton
import com.unrealvision.core.input.TouchpadGestureDetector
import kotlin.math.abs

/**
 * Owns the cursor: where it is, what is pressed, and which gestures are in flight.
 *
 * Input arrives from the phone's touchpad (as recognised gestures), from a mouse, a gamepad or the
 * air mouse (as relative movement), from the head (as a position) and from buttons; output goes to
 * whichever [PointerTarget] the host says is in front right now. For apps a mouse is a mouse and
 * everything else is a finger, see [pointedBy].
 *
 * The cursor changes place in two ways, and they are kept apart. It is *pointed* somewhere by
 * the user ([moveBy], [moveTo], [nudgeBy]), or it is *placed* somewhere by the app ([center],
 * [placeAt], [shiftBy], [clampToBounds]). Only the former says anything about what the user
 * wants; of the latter the host is told through [Host.onCursorPlaced].
 */
class CursorEngine(private val prefs: Prefs, private val host: Host) : TouchpadGestureDetector.Listener {

    interface Host {
        /** The area the cursor may move in, in display pixels. */
        val cursorBounds: IRect

        /** What the cursor acts on right now; null when nothing can be controlled. */
        fun pointerTarget(): PointerTarget?

        /** What is under the cursor knows mice only (a computer's window), whatever moves it. */
        val mouseOnly: Boolean get() = false

        /** Position, visibility or pressed state changed; redraw the cursor. */
        fun onCursorChanged()

        /**
         * The cursor was put somewhere instead of being pointed there (centred, moved along with
         * the picture, pulled back into its area). It has not arrived anywhere by the user's
         * doing, and what it was over before is left behind. Called before [onCursorChanged].
         */
        fun onCursorPlaced() {}

        /**
         * True while something is going on at the cursor although it keeps still (a click that
         * comes from letting it rest is counting down): it must not hide meanwhile.
         */
        val cursorInUse: Boolean get() = false

        /**
         * A press is about to happen at ([x], [y]). Returning true means the host used it up
         * itself (a button of its own is there) and nothing is to be sent to the target.
         */
        fun interceptPress(x: Float, y: Float): Boolean = false

        /** The same for the second or the middle button: a menu of the host's own opens there. */
        fun interceptOther(x: Float, y: Float, button: PointerButton): Boolean = false

        fun onBack()

        fun onHome()

        fun onThreeFingerHold()

        /** A finger on the touchpad moves the cursor. */
        fun onTouchpadPointing() {}

        /**
         * Where the cursor goes when moved from ([fromX], [fromY]) towards ([toX], [toY]); written
         * to [out]. False leaves it to the plain bounds.
         */
        fun constrainCursor(fromX: Float, fromY: Float, toX: Float, toY: Float, out: FloatArray): Boolean = false

        /** Leave whatever is shown for the launcher (a swipe up from the bottom edge). */
        fun onShowHome() = onHome()

        /** Show the list of running apps and windows. */
        fun onAppSwitcher() {}

        /** Go to the next (+1) or previous (-1) app, window or desktop. */
        fun onSwitchApp(direction: Int) {}

        fun haptic(strong: Boolean)
    }

    var x = 0f
        private set
    var y = 0f
        private set
    var visible = false
        private set

    /** The button that is held down. */
    private var held: PointerButton? = null
    val pressed: Boolean get() = held != null

    /** What moves the cursor is the user's mouse, or something else, which acts as a finger. */
    private var style = PointerStyle.TOUCH

    /**
     * While true the touchpad is ignored except for the three finger hold (the phone is dark and
     * may be touched by accident). Pointing by other means goes on working.
     */
    var blocked = false
        set(value) {
            if (field == value) return
            if (value) cancelGestures()
            field = value
        }

    /**
     * Set by the host while something other than a finger moves the cursor (the air mouse, the
     * head). A finger on the touchpad then scrolls; otherwise it is what moves the cursor.
     */
    var pointedElsewhere = false

    private val handler = Handler(Looper.getMainLooper())
    private val ballistics = PointerBallistics()
    private var activeTarget: PointerTarget? = null
    private var lastActivity = 0L

    private var tapReleasePending = false

    /** The tap in flight is a finger held still: what a finger has instead of a second button. */
    private var tapHolds = false
    private var tapX = 0f
    private var tapY = 0f
    private val tapRelease = Runnable { endTap(done = true) }
    private val autoHide = Runnable { checkAutoHide() }

    private var scrolling = false
    private var pinching = false
    private var lastSpan = 0f
    private var pinchSpan = 0f

    // Scrolling without a touchpad: a wheel, or a button that scrolls.
    private var wheeling = false
    private val wheelEnd = Runnable { endWheel() }
    private var glide: Runnable? = null
    private var wakeX = 0f
    private var wakeY = 0f

    /** Scratch for [Host.constrainCursor]. */
    private val constrained = FloatArray(2)

    // A pointer that knows where it points ([moveTo]), and what [nudgeBy] added to it.
    private var pointed = false
    private var pointX = 0f
    private var pointY = 0f
    private var nudgeX = 0f
    private var nudgeY = 0f

    /** A scroll or a pinch is under way: fingers on the touchpad, a wheel, a button that scrolls. */
    val gesturing: Boolean get() = scrolling || pinching || wheeling

    /** Whether ([px], [py]) is a place the cursor can be at right now. */
    fun inBounds(px: Float, py: Float): Boolean = host.cursorBounds.contains(px, py)

    /** Re-reads the settings that shape pointer behaviour. */
    fun applySettings() {
        ballistics.sensitivity = BASE_SENSITIVITY * prefs.touchpadSensitivity
        ballistics.acceleration = prefs.touchpadAcceleration
        scheduleAutoHide()
    }

    /** Configures a gesture detector for the current control mode. */
    fun configure(config: TouchpadGestureDetector.Config) {
        config.tapDrag = prefs.tapDrag
        config.oneFingerScrolls = pointedElsewhere
    }

    // ------------------------------------------------------------ placing the cursor

    /** Puts the cursor in the middle of its area, e.g. after the display changed. */
    fun center() {
        val bounds = host.cursorBounds
        placeAt(bounds.centerX.toFloat(), bounds.centerY.toFloat())
    }

    /**
     * Puts the cursor at a position that nothing pointed at, e.g. after the view was re-centred.
     * Whatever [nudgeBy] added to the pointer is dropped with it.
     */
    fun placeAt(newX: Float, newY: Float) {
        val bounds = host.cursorBounds
        x = if (bounds.isEmpty) newX else newX.coerceIn(bounds.left.toFloat(), bounds.right - 1f)
        y = if (bounds.isEmpty) newY else newY.coerceIn(bounds.top.toFloat(), bounds.bottom - 1f)
        // Several screens: not in the gap between two.
        if (host.constrainCursor(x, y, x, y, constrained)) {
            x = constrained[0]
            y = constrained[1]
        }
        pointed = false
        nudgeX = 0f
        nudgeY = 0f
        host.onCursorPlaced()
        host.onCursorChanged()
    }

    /** Keeps the cursor inside the (possibly changed) bounds. */
    fun clampToBounds() {
        val bounds = host.cursorBounds
        if (bounds.isEmpty) return
        var nextX = x.coerceIn(bounds.left.toFloat(), bounds.right - 1f)
        var nextY = y.coerceIn(bounds.top.toFloat(), bounds.bottom - 1f)
        // Several screens: a cursor left in a gap between them goes onto the nearest.
        if (host.constrainCursor(nextX, nextY, nextX, nextY, constrained)) {
            nextX = constrained[0]
            nextY = constrained[1]
        }
        val pulled = nextX != x || nextY != y
        x = nextX
        y = nextY
        if (pulled) host.onCursorPlaced()
        host.onCursorChanged()
    }

    /**
     * The picture under the cursor was shifted by ([dx], [dy]); the cursor goes with it. Nothing
     * is reported to the target: for it nothing moved.
     */
    fun shiftBy(dx: Float, dy: Float) {
        x += dx
        y += dy
        if (dx != 0f || dy != 0f) host.onCursorPlaced()
        clampToBounds()
    }

    // ------------------------------------------------------------ pointing

    /**
     * Says what is about to move the cursor. Gestures that are under way go on as they began;
     * the next one is a mouse's or a finger's accordingly.
     */
    fun pointedBy(source: PointerArbiter.Source) {
        style = if (source == PointerArbiter.Source.MOUSE) PointerStyle.MOUSE else PointerStyle.TOUCH
    }

    /**
     * Relative movement in display pixels, from the touchpad, the air mouse or a real mouse that
     * moves the cursor all by itself. Taken as it is: acceleration is up to the device. With a pointer that knows where it points in charge, use
     * [nudgeBy] instead.
     */
    fun moveBy(dx: Float, dy: Float) {
        if (dx == 0f && dy == 0f) return
        val bounds = host.cursorBounds
        if (bounds.isEmpty) return
        pointed = false
        nudgeX = 0f
        nudgeY = 0f
        stepTo(x + dx, y + dy, bounds)
        wake()
        moved()
    }

    /** Moves the cursor towards ([toX], [toY]), within [bounds] and as the host's screens allow. */
    private fun stepTo(toX: Float, toY: Float, bounds: IRect) {
        if (host.constrainCursor(x, y, toX, toY, constrained)) {
            x = constrained[0]
            y = constrained[1]
        } else {
            x = toX.coerceIn(bounds.left.toFloat(), bounds.right - 1f)
            y = toY.coerceIn(bounds.top.toFloat(), bounds.bottom - 1f)
        }
    }


    /**
     * Says where a pointer that knows where it points (the head) points right now, to be called
     * for as long as it is in charge. The cursor goes there, plus what [nudgeBy] added. Such a
     * pointer is never quite still, so the cursor is only woken by real movement and can still
     * hide while the head rests.
     */
    fun moveTo(newX: Float, newY: Float) {
        val bounds = host.cursorBounds
        if (bounds.isEmpty) return
        pointed = true
        pointX = newX
        pointY = newY
        val nextX = (newX + nudgeX).coerceIn(bounds.left.toFloat(), bounds.right - 1f)
        val nextY = (newY + nudgeY).coerceIn(bounds.top.toFloat(), bounds.bottom - 1f)
        if (nextX == x && nextY == y) return
        x = nextX
        y = nextY
        if (abs(x - wakeX) > WAKE_DISTANCE || abs(y - wakeY) > WAKE_DISTANCE) wake()
        moved()
    }

    /**
     * Relative movement next to a pointer that knows where it points: a mouse while the head is
     * the pointer. The cursor moves from where it is seen and then keeps that distance from
     * where [moveTo] says, until it is placed anew ([center], [placeAt]) or something moves it
     * all by itself ([moveBy]).
     */
    fun nudgeBy(dx: Float, dy: Float) {
        if (!pointed) {
            moveBy(dx, dy)
            return
        }
        if (dx == 0f && dy == 0f) return
        val bounds = host.cursorBounds
        if (bounds.isEmpty) return
        stepTo(x + dx, y + dy, bounds)
        nudgeX = x - pointX
        nudgeY = y - pointY
        wake()
        moved()
    }

    private fun moved() {
        // What was pressed keeps the pointer until it is let go, whatever is in front by then.
        if (pressed) activeTarget?.drag(x, y) else if (!tapReleasePending) target()?.hover(x, y)
        host.onCursorChanged()
    }

    /**
     * Presses [button] and keeps it down until [release]. One button at a time: another one
     * pressed meanwhile is left out. A finger has no second button and holds still for a moment
     * instead, which opens the same menus nearly everywhere.
     */
    fun press(button: PointerButton) {
        if (pressed) return
        finishTap()
        endMultiTouch()
        wake()
        if (button == PointerButton.PRIMARY) {
            if (host.interceptPress(x, y)) return
            held = button
            target()?.press(x, y)
        } else {
            if (host.interceptOther(x, y, button)) return
            val target = target() ?: return
            if (!target.pressOther(x, y, button)) {
                tap(target, holds = true)
                return
            }
            held = button
        }
        host.onCursorChanged()
    }

    fun release(button: PointerButton) {
        if (held != button) return
        held = null
        wake()
        activeTarget?.release(x, y)
        host.onCursorChanged()
    }

    fun primaryDown() = press(PointerButton.PRIMARY)

    fun primaryUp() = release(PointerButton.PRIMARY)

    fun click() {
        if (pressed) return
        finishTap()
        endMultiTouch()
        wake()
        if (host.interceptPress(x, y)) return
        tap(target() ?: return, holds = false)
    }

    private fun tap(target: PointerTarget, holds: Boolean) {
        tapX = x
        tapY = y
        tapReleasePending = true
        tapHolds = holds
        target.press(tapX, tapY)
        handler.postDelayed(tapRelease, if (holds) LONG_PRESS_MS else TAP_DURATION_MS)
    }

    /**
     * Turns the wheel where the cursor is, in notches: positive scrolls towards the left and the
     * top. A mouse has one; a finger swipes [step] pixels for each notch.
     */
    fun wheelNotches(horizontal: Float, vertical: Float, step: Float) {
        if (scrolling || pinching) return
        finishTap()
        val target = if (pressed || wheeling) activeTarget else target()
        if (!wheeling && target?.wheel(x, y, horizontal, vertical) == true) wake() else wheel(horizontal * step, vertical * step)
    }

    /**
     * Scrolls what is at ([atX], [atY]) by ([dx], [dy]) pixels without a touchpad: positive
     * values move the content right and down. Calls in quick succession form one gesture.
     */
    fun wheel(dx: Float, dy: Float, atX: Float = x, atY: Float = y) {
        if (pressed || scrolling || pinching) return
        finishTap()
        wake()
        if (!wheeling) {
            val target = target() ?: return
            wheeling = true
            target.scrollStart(atX, atY)
        }
        activeTarget?.scrollBy(dx, dy)
        handler.removeCallbacks(wheelEnd)
        handler.postDelayed(wheelEnd, WHEEL_IDLE_MS)
    }

    /** Like [wheel], but spread over a few frames so the content glides instead of jumping. */
    fun glide(dx: Float, dy: Float, atX: Float = x, atY: Float = y) {
        glide?.let { handler.removeCallbacks(it) }
        var remaining = GLIDE_STEPS
        val step = object : Runnable {
            override fun run() {
                wheel(dx / GLIDE_STEPS, dy / GLIDE_STEPS, atX, atY)
                if (--remaining > 0 && glide === this) handler.postDelayed(this, GLIDE_STEP_MS) else glide = null
            }
        }
        glide = step
        step.run()
    }

    private fun endWheel() {
        handler.removeCallbacks(wheelEnd)
        if (!wheeling) return
        wheeling = false
        activeTarget?.scrollEnd()
    }

    /** Aborts everything in flight, e.g. when the thing under the cursor is replaced. */
    fun cancelGestures() {
        handler.removeCallbacks(tapRelease)
        handler.removeCallbacks(wheelEnd)
        glide?.let { handler.removeCallbacks(it) }
        glide = null
        tapReleasePending = false
        held = null
        scrolling = false
        pinching = false
        wheeling = false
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
        wakeX = x
        wakeY = y
        if (!visible) {
            visible = true
            host.onCursorChanged()
            scheduleAutoHide()
        }
    }

    // ------------------------------------------------------------ touchpad gestures

    override fun onCursorMove(dx: Float, dy: Float, dtMs: Float) {
        if (blocked) return
        host.onTouchpadPointing()
        pointedBy(PointerArbiter.Source.TOUCHPAD)
        ballistics.apply(dx, dy, dtMs)
        moveBy(ballistics.outDx, ballistics.outDy)
    }

    override fun onTap() {
        if (blocked) return
        host.haptic(false)
        pointedBy(PointerArbiter.Source.TOUCHPAD)
        click()
    }

    override fun onPressStart() {
        if (blocked) return
        host.haptic(true)
        pointedBy(PointerArbiter.Source.TOUCHPAD)
        primaryDown()
    }

    override fun onPressEnd() {
        primaryUp()
    }

    override fun onScrollStart() {
        finishTap()
        if (pressed || blocked) return
        stopWheel()
        wake()
        pointedBy(PointerArbiter.Source.TOUCHPAD)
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
        stopWheel()
        wake()
        pointedBy(PointerArbiter.Source.TOUCHPAD)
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

    override fun onEdgeBack() {
        if (blocked) return
        host.haptic(false)
        host.onBack()
    }

    override fun onSwipeHome() {
        if (blocked) return
        host.haptic(false)
        host.onShowHome()
    }

    override fun onAppSwitcher() {
        if (blocked) return
        host.haptic(true)
        host.onAppSwitcher()
    }

    override fun onThreeFingerSwipe(direction: Int) {
        if (blocked) return
        host.haptic(false)
        host.onSwitchApp(direction)
    }

    // ------------------------------------------------------------ internals

    /** The target for a new gesture; switching targets aborts what the old one was doing. */
    private fun target(): PointerTarget? {
        val current = host.pointerTarget()
        if (current !== activeTarget) {
            activeTarget?.cancel()
            activeTarget = current
        }
        current?.style = if (host.mouseOnly) PointerStyle.MOUSE else style
        return current
    }

    /** Something new begins: the tap in flight is over now. */
    private fun finishTap() = endTap(done = false)

    private fun endTap(done: Boolean) {
        if (!tapReleasePending) return
        handler.removeCallbacks(tapRelease)
        tapReleasePending = false
        // A finger that was to hold still and is lifted too early would be a click.
        if (tapHolds && !done) activeTarget?.cancel() else activeTarget?.release(tapX, tapY)
    }

    private fun endMultiTouch() {
        if (scrolling) onScrollEnd()
        if (pinching) onPinchEnd()
        stopWheel()
    }

    private fun stopWheel() {
        glide?.let { handler.removeCallbacks(it) }
        glide = null
        endWheel()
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
        // Not while a button is held, and not from under a click that is counting down.
        val needed = pressed || host.cursorInUse
        if (idle >= timeout && !needed) hide() else handler.postDelayed(autoHide, maxOf(250L, timeout - idle))
    }

    private companion object {
        /** Display pixels per touchpad dp at sensitivity 1. */
        const val BASE_SENSITIVITY = 3f
        const val SCROLL_GAIN = 2.5f
        const val TAP_DURATION_MS = 40L

        /** Android's own threshold is 400 to 500 ms. */
        const val LONG_PRESS_MS = 600L
        const val PINCH_GAIN = 2f
        const val PINCH_START_SPAN = 320f
        const val PINCH_MIN_SPAN = 60f
        const val PINCH_MAX_SPAN = 1400f

        /** A wheel that has been quiet for this long has finished its scroll. */
        const val WHEEL_IDLE_MS = 140L
        const val GLIDE_STEPS = 10
        const val GLIDE_STEP_MS = 14L

        /** Pixels a positioned cursor has to travel before that counts as activity. */
        const val WAKE_DISTANCE = 6f
    }
}
