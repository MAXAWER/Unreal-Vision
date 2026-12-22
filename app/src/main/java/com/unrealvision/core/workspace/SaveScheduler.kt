package com.unrealvision.core.workspace

/**
 * When to write the workspace: once things have been quiet for [quietMs], but at the latest
 * [maxMs] after the first change, so that a long drag is neither written at every step nor lost.
 */
class SaveScheduler(private val quietMs: Long = 800L, private val maxMs: Long = 5_000L) {
    private var first = NEVER
    private var last = NEVER

    val pending: Boolean get() = first != NEVER

    fun changed(now: Long) {
        if (first == NEVER) first = now
        last = now
    }

    /** Milliseconds until it is time to write (0: now), or null when there is nothing to write. */
    fun dueIn(now: Long): Long? {
        if (first == NEVER) return null
        return (minOf(last + quietMs, first + maxMs) - now).coerceAtLeast(0L)
    }

    fun written() {
        first = NEVER
        last = NEVER
    }

    private companion object {
        const val NEVER = Long.MIN_VALUE
    }
}
