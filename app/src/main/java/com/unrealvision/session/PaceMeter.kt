package com.unrealvision.session

import android.os.Handler
import android.os.SystemClock
import android.view.Choreographer
import com.unrealvision.core.power.FramePace

/** Measures how often Android gives this app a frame, over two seconds. One measurement at a time. */
class PaceMeter(private val handler: Handler) {
    private val stamps = LongArray(MAX_FRAMES)
    private var count = 0
    private var until = 0L
    private var done: ((FramePace?) -> Unit)? = null
    private val frame = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            stamps[count++] = frameTimeNanos
            if (count < stamps.size && SystemClock.uptimeMillis() < until) Choreographer.getInstance().postFrameCallback(this)
            else finish.run()
        }
    }

    /** Also ends a measurement for which no frames come at all. */
    private val finish = Runnable {
        val receiver = done
        val pace = FramePace.of(stamps, count)
        cancel()
        receiver?.invoke(pace)
    }

    /** [done] gets null when there were hardly any frames. Not called after [cancel]. */
    fun start(done: (FramePace?) -> Unit) {
        cancel()
        this.done = done
        until = SystemClock.uptimeMillis() + SPAN_MS
        Choreographer.getInstance().postFrameCallback(frame)
        handler.postDelayed(finish, SPAN_MS * 2)
    }

    fun cancel() {
        done = null
        count = 0
        Choreographer.getInstance().removeFrameCallback(frame)
        handler.removeCallbacks(finish)
    }

    private companion object {
        const val SPAN_MS = 2_000L
        const val MAX_FRAMES = 360
    }
}
