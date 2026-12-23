package com.unrealvision.core.glasses

/**
 * Keeps the app from throwing the glasses' picture away again and again. Another mode takes their
 * display away for a moment, and newer versions of Android ask the user anew each time it returns:
 * asked for at every return, that never ends. Times are in milliseconds.
 */
class LinkGuard {
    private var asked: GlassesDisplayMode? = null
    private var askedAt = 0L
    private var excused = true
    private var since = -1L
    private var short = 0

    /** The picture went away soon after it came, twice in a row and not because of a wanted mode. */
    val unsteady: Boolean get() = short >= MOST

    /** Whether [mode] may be asked for: a mode the glasses forgot with the picture is not asked for at once again. */
    fun mayAsk(mode: GlassesDisplayMode, now: Long): Boolean = mode != asked || now - askedAt >= AGAIN_MS

    fun ask(mode: GlassesDisplayMode, now: Long) {
        asked = mode
        askedAt = now
        excused = false
    }

    /** The user wants something else, or the same once more. */
    fun wish() {
        asked = null
    }

    fun came(now: Long) {
        since = now
    }

    /** The picture is gone; returns for how long it was there. */
    fun lost(now: Long): Long {
        if (since < 0) return 0
        val lived = now - since
        since = -1
        if (!excused && now - askedAt < SWITCH_MS) excused = true
        else if (lived < STEADY_MS) short++
        else short = 0
        return lived
    }

    /** The user begins by hand: a new chance. */
    fun forgive() {
        short = 0
    }

    private companion object {
        const val MOST = 2
        const val STEADY_MS = 20_000L
        const val SWITCH_MS = 8_000L
        const val AGAIN_MS = 10 * 60_000L
    }
}
