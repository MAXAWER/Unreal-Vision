package com.unrealvision.session

import android.os.Handler
import com.unrealvision.core.input.IntentSink
import com.unrealvision.core.input.PointerButton

/** Plays what takes a moment (a click, two of them, a long scroll) for devices that only say "do it". */
class IntentPlayer(private val handler: Handler, private val sink: IntentSink) {
    private val steps = ArrayDeque<() -> Unit>()
    private val next = Runnable { step() }

    fun click(button: PointerButton, times: Int = 1) {
        repeat(times) {
            steps += { sink.press(button) }
            steps += { sink.release(button) }
        }
        begin()
    }

    /** [vertical] notches in all, positive towards the top. */
    fun scroll(vertical: Float) {
        repeat(SCROLL_STEPS) { steps += { sink.scroll(0f, vertical / SCROLL_STEPS) } }
        begin()
    }

    private fun begin() {
        if (!handler.hasCallbacks(next)) step()
    }

    private fun step() {
        val action = steps.removeFirstOrNull() ?: return
        action()
        handler.postDelayed(next, STEP_MS)
    }

    /** Ends what is being played; a button it holds is let go. */
    fun stop() {
        handler.removeCallbacks(next)
        steps.clear()
        for (button in PointerButton.entries) sink.release(button)
    }

    private companion object {
        const val STEP_MS = 40L
        const val SCROLL_STEPS = 8
    }
}
