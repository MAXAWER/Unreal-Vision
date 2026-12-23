package com.unrealvision.core.shell

/**
 * Keeps the messages on the glasses from nagging: what was said a moment ago is not said again
 * unless the user did something to hear it. Times are any steady clock in milliseconds.
 */
class MessageGate {
    private val said = HashMap<String, Long>()

    /** Whether [text] may be shown now; [asked]: it answers something the user has just done. */
    fun admits(text: String, nowMs: Long, asked: Boolean): Boolean {
        said.values.removeAll { nowMs - it >= QUIET_MS }
        if (!asked && text in said) return false
        said[text] = nowMs
        return true
    }

    companion object {
        const val QUIET_MS = 60_000L
        private const val SHORTEST_MS = 3_000L
        private const val LETTER_MS = 65L
        private const val WITH_ACTION_MS = 7_000L
        private const val LONGEST_MS = 12_000L

        /** How long [text] takes to be noticed and read, and, with an [action] beside it, to be acted on. */
        fun readingTime(text: String, action: Boolean): Long =
            (SHORTEST_MS + text.length * LETTER_MS).coerceIn(if (action) WITH_ACTION_MS else SHORTEST_MS, LONGEST_MS)
    }
}
