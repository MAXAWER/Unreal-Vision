package com.unrealvision.core.workspace

/** What may be started by itself after the app came up again. */
enum class RestoreLevel {
    /** Everything. */
    FULL,

    /** The windows are there, but every app waits to be asked for. */
    ASLEEP,

    /** Nothing but the screens and Home; the windows only stay in the file, for the next time. */
    EMPTY,
}

/**
 * Keeps a desktop that brings this app (or the phone) down from doing so for ever. An attempt that
 * is not followed by [settled] within a while counts against the next one. Also remembers which
 * apps closed right after they were started. Wall clock milliseconds; kept as one line of text.
 */
class RestartGuard(text: String? = null) {
    private var attempts = 0
    private var lastAt = 0L
    private val failures = LinkedHashMap<String, Int>()
    private val startedAt = HashMap<String, Long>()

    init {
        val parts = text.orEmpty().split('|')
        attempts = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 99) ?: 0
        lastAt = parts.getOrNull(1)?.toLongOrNull() ?: 0L
        for (entry in parts.drop(2)) {
            val count = entry.substringAfterLast('=', "").toIntOrNull() ?: continue
            failures[entry.substringBeforeLast('=')] = count.coerceIn(0, 99)
        }
    }

    fun encode(): String = (listOf("$attempts", "$lastAt") + failures.map { "${it.key}=${it.value}" }).joinToString("|")

    /** A restore begins. Write [encode] to flash before starting anything. */
    fun begin(now: Long): RestoreLevel {
        if (now - lastAt !in 0..WINDOW_MS) attempts = 0
        attempts++
        lastAt = now
        return when {
            attempts <= 2 -> RestoreLevel.FULL
            attempts == 3 -> RestoreLevel.ASLEEP
            else -> RestoreLevel.EMPTY
        }
    }

    /** The desktop has stood for a while, or the user ended it on purpose. */
    fun settled() {
        attempts = 0
    }

    /** [app] was started by the restore, not by the user. */
    fun started(app: String, now: Long) {
        startedAt[app] = now
    }

    /** The app's window is empty although nobody closed it. Returns true when it should stay asleep. */
    fun vanished(app: String, now: Long): Boolean {
        val since = now - (startedAt.remove(app) ?: return false)
        if (since in 0..EARLY_MS) failures[app] = (failures[app] ?: 0) + 1
        return isHeld(app)
    }

    /** Still there: it is forgiven once it has lasted. */
    fun alive(app: String, now: Long) {
        val since = now - (startedAt[app] ?: return)
        if (since <= EARLY_MS) return
        startedAt -= app
        failures -= app
    }

    fun isHeld(app: String): Boolean = (failures[app] ?: 0) >= MAX_FAILURES

    /** The user asks for it again. */
    fun forgive(app: String) {
        failures -= app
        startedAt -= app
    }

    companion object {
        const val WINDOW_MS = 3 * 60_000L
        const val EARLY_MS = 12_000L
        const val MAX_FAILURES = 2
    }
}
