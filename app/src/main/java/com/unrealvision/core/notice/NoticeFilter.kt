package com.unrealvision.core.notice

/** One of the phone's notifications, as far as it matters for showing it for a moment. */
data class Notice(
    /** Android's name for it; the same one again is an update. */
    val key: String,
    val packageName: String,
    val title: String,
    val text: String,
    /** Android's scale: from 3 on it may make a sound, below that it is silent. */
    val importance: Int = 3,
    /** Do not disturb lets it through. */
    val allowed: Boolean = true,
    /** It stays there while something goes on: a download, music, navigation. */
    val ongoing: Boolean = false,
    /** Only the head of a group, whose members come by themselves. */
    val summary: Boolean = false,
    /** The phone rings. */
    val call: Boolean = false,
    /** Its app wants its contents kept to itself. */
    val secret: Boolean = false,
)

/** Decides which notifications are worth a place before the user's eyes, and that none is told twice. */
class NoticeFilter(private val ownPackage: String) {
    private class Shown(val words: String, val at: Long)

    private val shown = object : LinkedHashMap<String, Shown>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, Shown>) = size > REMEMBERED
    }

    fun wants(notice: Notice, now: Long): Boolean {
        if (notice.packageName == ownPackage || !notice.allowed) return false
        if (!notice.call && (notice.ongoing || notice.summary || notice.importance < AUDIBLE)) return false
        val words = if (notice.call) "call" else "${notice.title}\n${notice.text}"
        if (words.isBlank()) return false
        val before = shown[notice.key]
        // An app that rewrites its notification every second is not to flicker.
        if (before != null && (before.words == words || now - before.at < PAUSE_MS)) return false
        shown[notice.key] = Shown(words, now)
        return true
    }

    /** It was read or taken back: the same words may be news again. */
    fun gone(key: String) {
        shown.remove(key)
    }

    private companion object {
        const val AUDIBLE = 3
        const val PAUSE_MS = 3_000L
        const val REMEMBERED = 64
    }
}
