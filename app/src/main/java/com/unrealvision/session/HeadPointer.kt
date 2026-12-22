package com.unrealvision.session

import android.os.SystemClock
import com.unrealvision.ControlMode
import com.unrealvision.Prefs
import com.unrealvision.core.input.HeadGestures
import com.unrealvision.core.input.HeadTilt
import com.unrealvision.core.input.PointerArbiter
import com.unrealvision.input.CursorEngine
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The head as pointer: where it may move the cursor, when it rests, and what its gestures do. A
 * nod clicks and wakes, a shake goes back, an ear held to the shoulder listens.
 *
 * While there is something for a hand (a mouse, a gamepad, a lit touchpad) the head only looks
 * around, and a nod is the way to have the pointer follow it again; see [PointerArbiter].
 */
class HeadPointer(
    private val prefs: Prefs,
    private val engine: CursorEngine,
    private val arbiter: PointerArbiter,
    private val host: Host,
) {
    interface Host {
        /** The glasses report how the head moves. */
        val tracked: Boolean

        val walking: Boolean

        /** Pitch up, yaw left and roll, rad/s. */
        fun headRates(out: DoubleArray)

        /** How far the head is tilted to a shoulder, degrees, either sign. */
        val roll: Float

        /** Height of what the display shows, in pixels of the scene. */
        val viewHeight: Int

        /** Something is going on at the cursor (a click by resting): the head must not rest now. */
        val pointerBusy: Boolean

        fun back()

        fun haptic()

        /** Something was asked for other than by resting the cursor. */
        fun onOtherInput()

        fun listen(on: Boolean)

        /** The head took the pointer or gave it up, woke or went to rest. */
        fun onHeadPointerChanged()
    }

    private val gestures = HeadGestures()
    private val tilt = HeadTilt()
    private val rates = DoubleArray(3)

    /** The head is allowed to point at all. */
    private val enabled: Boolean get() = prefs.headWhenAway || prefs.controlMode == ControlMode.HEAD

    /** The head's movements are of use, so [frame] has to be called. */
    val needed: Boolean get() = enabled || prefs.voice

    /** The pointer is the head's right now. */
    var pointing = false
        private set

    /** The head pointer is pointing; otherwise it rests: hidden, still, clicking nothing. */
    var awake = true
        private set
    private var movedAt = 0L
    private var anchorX = 0f
    private var anchorY = 0f

    // Where the cursor was lately, to click where it was before a nod moved it.
    private val trailTime = LongArray(TRAIL_SIZE)
    private val trailX = FloatArray(TRAIL_SIZE)
    private val trailY = FloatArray(TRAIL_SIZE)
    private var trailNext = 0

    /**
     * Runs the head pointer for one frame: gestures, walking, resting. Returns whether the head
     * may move the cursor now.
     */
    fun frame(now: Long): Boolean {
        val walking = host.walking
        host.headRates(rates)
        followTilt(walking, now)

        val points = enabled && arbiter.headPoints(now) && host.tracked
        if (points != pointing) {
            pointing = points
            if (points) wake(now) else {
                awake = true
                host.onHeadPointerChanged()
            }
        }
        if (!pointing) {
            if (enabled && host.tracked && !walking && gestures.update(rates[0], rates[1], now) == HeadGestures.Gesture.NOD &&
                arbiter.askHead(now)
            ) {
                host.haptic()
            }
            return false
        }

        // Whatever showed the cursor (a key, the touchpad, a mouse) woke the pointer, too.
        if (!awake && engine.visible) wake(now)
        val gesture = if (walking) HeadGestures.Gesture.NONE else gestures.update(rates[0], rates[1], now)
        when (gesture) {
            HeadGestures.Gesture.NOD -> if (!awake) {
                wake(now)
                host.haptic()
            } else if (prefs.headNodClick && !engine.pressed) {
                clickBeforeNod()
            }
            HeadGestures.Gesture.SHAKE -> if (awake && prefs.headShakeBack) {
                host.haptic()
                host.onOtherInput()
                host.back()
                movedAt = now
            }
            HeadGestures.Gesture.NONE -> {}
        }

        if (awake) {
            // Only real pointing counts as use; the head is never quite still.
            val radius = host.viewHeight * MOVE_FRACTION
            if (abs(engine.x - anchorX) > radius || abs(engine.y - anchorY) > radius) {
                anchorX = engine.x
                anchorY = engine.y
                movedAt = now
            }
            val rest = prefs.headRestSeconds
            val busy = engine.pressed || engine.gesturing || host.pointerBusy
            if (walking || (rest > 0 && now - movedAt > rest * 1000L && !busy)) sleep()
        }
        trailTime[trailNext] = now
        trailX[trailNext] = engine.x
        trailY[trailNext] = engine.y
        trailNext = (trailNext + 1) % TRAIL_SIZE
        // While walking the cursor stays where it is, even when a key showed it.
        return awake && !walking
    }

    /** A resting pointer is only shown: true when that was needed, and the click is for next time. */
    fun wakeIfResting(): Boolean {
        if (!pointing || awake) return false
        wake(SystemClock.uptimeMillis())
        return true
    }

    private fun wake(now: Long) {
        awake = true
        movedAt = now
        anchorX = engine.x
        anchorY = engine.y
        engine.pointedBy(PointerArbiter.Source.HEAD)
        arbiter.moved(PointerArbiter.Source.HEAD, now)
        engine.wake()
        host.onHeadPointerChanged()
    }

    private fun sleep() {
        awake = false
        host.onOtherInput()
        engine.hide()
        host.onHeadPointerChanged()
    }

    /** Clicks where the cursor was just before the nod began, not where the nod took it. */
    private fun clickBeforeNod() {
        val before = gestures.nodStartedAt
        var x = engine.x
        var y = engine.y
        var best = Long.MIN_VALUE
        for (i in 0 until TRAIL_SIZE) {
            val t = trailTime[i]
            if (t != 0L && t <= before && t > best) {
                best = t
                x = trailX[i]
                y = trailY[i]
            }
        }
        host.haptic()
        engine.placeAt(x, y)
        engine.click()
        movedAt = SystemClock.uptimeMillis()
    }

    /** An ear held to the shoulder listens for as long as it stays there. */
    private fun followTilt(walking: Boolean, now: Long) {
        if (!prefs.voice || !host.tracked || walking) {
            if (tilt.reset()) host.listen(false)
            return
        }
        when (tilt.update(host.roll, hypot(rates[0], rates[1]) > TURNING_RATE, now)) {
            1 -> host.listen(true)
            -1 -> host.listen(false)
        }
    }

    /** The frames stop: the session ends or the glasses are gone. */
    fun release() {
        if (tilt.reset()) host.listen(false)
        gestures.reset()
        pointing = false
        awake = true
    }

    private companion object {
        /** Pointing further than this share of the picture's height counts as using the pointer. */
        const val MOVE_FRACTION = 0.03f
        const val TRAIL_SIZE = 64

        /** Faster than this (rad/s) the head is looking for something, not tilting. */
        const val TURNING_RATE = 0.7
    }
}
