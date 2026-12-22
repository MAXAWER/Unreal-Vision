package com.unrealvision.core.workspace

import kotlin.math.abs

/** How a window kept from before is doing. */
enum class WindowPhase {
    /** Its app runs and draws. */
    LIVE,

    /** Shown as its last picture; the app is started when its turn comes or it is looked at. */
    ASLEEP,

    /** The app was asked to start and has not drawn yet. */
    STARTING,

    /** It does not start, or closed at once; only the user starts it again. */
    FAILED,

    /** The app is in use on the phone's own screen. */
    ELSEWHERE,

    /** No longer installed. */
    GONE,
}

/**
 * Brings the apps of a kept desktop back one at a time: first the window in use, then what is in
 * view from the middle outwards, then, with pauses, the rest. A window the user turns to jumps the
 * queue. Times are any steady clock in milliseconds.
 */
class RestoreQueue(
    order: List<Int>,
    private val near: Set<Int>,
    private val gapMs: Long = 350L,
    private val farGapMs: Long = 2_500L,
    private val timeoutMs: Long = 6_000L,
) {
    private val waiting = ArrayList(order)
    private val urgent = HashSet<Int>()
    private var running = NONE
    private var startedAt = 0L
    private var freeSince = Long.MIN_VALUE / 2

    val isDone: Boolean get() = waiting.isEmpty() && running == NONE

    /**
     * The window whose app is to be started now, or null. While the phone is short of memory or
     * hot ([strained]) only what is in view or asked for is started.
     */
    fun next(now: Long, strained: Boolean = false): Int? {
        if (running != NONE) {
            if (now - startedAt < timeoutMs) return null
            // It takes its time; do not let it hold up the others.
            running = NONE
            freeSince = now
        }
        val key = waiting.firstOrNull() ?: return null
        val wanted = key in urgent
        if (!wanted) {
            val close = key in near
            if (strained && !close) return null
            if (now - freeSince < if (close) gapMs else farGapMs) return null
        }
        waiting.removeAt(0)
        urgent -= key
        running = key
        startedAt = now
        return key
    }

    /** The app of [key] has drawn, failed or needs no start: the next one may come. */
    fun settled(key: Int, now: Long) {
        waiting.remove(key)
        urgent -= key
        if (running != key) return
        running = NONE
        freeSince = now
    }

    /** The user turned to [key], or closed another: it comes next, without a pause. */
    fun wake(key: Int) {
        if (key == running) return
        waiting.remove(key)
        waiting.add(0, key)
        urgent += key
    }

    fun remove(key: Int, now: Long) = settled(key, now)

    companion object {
        private const val NONE = Int.MIN_VALUE

        /** The order of start: [focused], then by distance from the middle of the view. */
        fun order(distances: Map<Int, Double>, focused: Int): List<Int> =
            distances.entries.sortedWith(compareBy({ it.key != focused }, { abs(it.value) }, { it.key })).map { it.key }
    }
}
