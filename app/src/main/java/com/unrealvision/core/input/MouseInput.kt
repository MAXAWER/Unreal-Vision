package com.unrealvision.core.input

import kotlin.math.exp
import kotlin.math.hypot

/**
 * Pointer acceleration for a real mouse. Counts in, pixels out: slow movement is one to one
 * (times [speed]), fast flicks go further, and the change between the two is smooth.
 */
class MouseBallistics {
    /** Pixels per count when moving slowly. */
    var speed = 0.8f

    var outX = 0f
        private set
    var outY = 0f
        private set
    private var smoothed = 0f

    fun apply(dx: Float, dy: Float, dtMs: Float) {
        // Reports of a 1000 Hz mouse jitter by whole counts; judged one by one they would make
        // the gain flicker. After a pause the old speed means nothing any more.
        val dt = dtMs.coerceIn(0.5f, 50f)
        val now = hypot(dx, dy) / dt
        smoothed = if (dtMs > 50f) now else smoothed + (now - smoothed) * (1f - exp(-dt / SMOOTH_MS))
        val t = ((smoothed - SLOW) / (FAST - SLOW)).coerceIn(0f, 1f)
        val gain = speed * (1f + EXTRA * t * t * (3f - 2f * t))
        outX = dx * gain
        outY = dy * gain
    }

    private companion object {
        /** Counts per millisecond; an ordinary 1000-1600 dpi mouse. */
        const val SLOW = 0.6f
        const val FAST = 9f
        const val EXTRA = 1.4f
        const val SMOOTH_MS = 10f
    }
}

/** Turns the frames of a mouse node into intents. */
class MouseInput(node: InputNode, private val ballistics: MouseBallistics, private val sink: IntentSink) {
    private val fineV = Ev.REL_WHEEL_HI_RES in node.rels
    private val fineH = Ev.REL_HWHEEL_HI_RES in node.rels
    private val down = HashSet<PointerButton>()
    private var lastTime = 0L

    fun onFrame(timeNanos: Long, ids: IntArray, values: IntArray, count: Int) {
        var dx = 0
        var dy = 0
        var wheel = 0
        var tilt = 0
        for (i in 0 until count) {
            val value = values[i]
            when (ids[i]) {
                Ev.id(Ev.REL, Ev.REL_X) -> dx += value
                Ev.id(Ev.REL, Ev.REL_Y) -> dy += value
                // The kernel sends both; the coarse one is only for mice without the fine one.
                Ev.id(Ev.REL, Ev.REL_WHEEL_HI_RES) -> wheel += value
                Ev.id(Ev.REL, Ev.REL_HWHEEL_HI_RES) -> tilt += value
                Ev.id(Ev.REL, Ev.REL_WHEEL) -> if (!fineV) wheel += value * NOTCH
                Ev.id(Ev.REL, Ev.REL_HWHEEL) -> if (!fineH) tilt += value * NOTCH
            }
        }
        // Movement first: a click belongs to where the mouse was when the button went down.
        if (dx != 0 || dy != 0) {
            val dt = if (lastTime == 0L) 100f else (timeNanos - lastTime) / 1e6f
            lastTime = timeNanos
            ballistics.apply(dx.toFloat(), dy.toFloat(), dt)
            sink.move(ballistics.outX, ballistics.outY)
        }
        for (i in 0 until count) if (ids[i] ushr 16 == Ev.KEY) button(ids[i] and 0xffff, values[i])
        // The wheel is positive away from the user; a wheel tilted right is positive.
        if (wheel != 0 || tilt != 0) sink.scroll(-tilt / NOTCH.toFloat(), wheel / NOTCH.toFloat())
    }

    private fun button(code: Int, value: Int) {
        if (value == 2) return
        when (code) {
            Ev.BTN_LEFT -> hold(PointerButton.PRIMARY, value == 1)
            Ev.BTN_RIGHT -> hold(PointerButton.SECONDARY, value == 1)
            Ev.BTN_MIDDLE -> hold(PointerButton.MIDDLE, value == 1)
            Ev.BTN_SIDE, Ev.BTN_BACK -> if (value == 1) sink.act(Act.BACK)
            Ev.BTN_EXTRA, Ev.BTN_FORWARD -> if (value == 1) sink.act(Act.KEY, Keys.FORWARD)
            Ev.BTN_TASK -> if (value == 1) sink.act(Act.OVERVIEW)
        }
    }

    private fun hold(button: PointerButton, pressed: Boolean) {
        if (pressed) {
            if (down.add(button)) sink.press(button)
        } else if (down.remove(button)) {
            sink.release(button)
        }
    }

    /** The mouse is gone, or its reports were lost: nothing stays held. */
    fun release() {
        for (button in ArrayList(down)) hold(button, false)
        lastTime = 0L
    }

    private companion object {
        /** One detent, in the units of the high resolution wheel. */
        const val NOTCH = 120
    }
}
