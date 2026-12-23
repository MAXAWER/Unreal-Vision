package com.unrealvision.core.settings

/** What something is found by: its name, what else people call it, and where it lives. */
class Findable(title: String, words: String = "", place: String = "") {
    internal val title = Search.words(title)
    internal val others = Search.words(words)
    internal val place = Search.words(place)

    /** How many words the name has, «и» and the like left out. */
    internal val length = this.title.count { it.length > 1 }
}

/**
 * Finds settings by the words of everyday life. A word of the query counts when it begins one of the
 * words a setting is known by, wherever that stands, or is the same word with another ending. What
 * is known by all the words is found, or failing that what is known by most of them, long words
 * counting for more than short ones: so «как» and «всё» do no harm. What is to be done, «выключить»,
 * counts for next to nothing beside what it is to be done with.
 */
object Search {
    /** [among] what matches [query], best matches first; equally good ones stay in their order. */
    fun <T> find(query: String, among: List<T>, by: (T) -> Findable): List<T> {
        val asked = words(query)
        if (asked.isEmpty()) return emptyList()
        val known = among.map { it to by(it) }
        val hits = known.map { (_, entry) -> asked.sumOf { if (cost(it, entry) == NONE) 0 else if (it in DOING) 1 else it.length } }
        val most = hits.maxOrNull() ?: 0
        if (most == 0) return emptyList()
        return known.filterIndexed { index, _ -> hits[index] == most }.sortedBy { (_, entry) ->
            // Of two names that begin alike the shorter one is meant.
            asked.sumOf { maxOf(cost(it, entry), 0) } * LONGEST_NAME + entry.length.coerceAtMost(LONGEST_NAME - 1)
        }.map { it.first }
    }

    /** The words of [text], as they are compared: lower case, ё as е, nothing but letters and digits. */
    internal fun words(text: String): List<String> =
        text.lowercase().replace('ё', 'е').split(BETWEEN).filter { it.isNotEmpty() }

    private fun cost(word: String, entry: Findable): Int = when {
        word in entry.title -> 0
        entry.title.any { it.startsWith(word) } -> 1
        word in entry.others -> 2
        entry.others.any { it.startsWith(word) } -> 3
        entry.place.any { it.startsWith(word) } -> 6
        entry.title.any { alike(word, it) } -> 8
        entry.others.any { alike(word, it) } -> 9
        else -> NONE
    }

    /** The same word with another ending: «окно» and «окна», «скорости» and «скорость». */
    private fun alike(a: String, b: String): Boolean {
        val stem = a.commonPrefixWith(b).length
        return stem >= 3 && a.substring(stem) in ENDINGS && b.substring(stem) in ENDINGS
    }

    private val BETWEEN = Regex("[^\\p{L}\\p{N}]+")

    private val DOING = "включить включи выключить выключи отключить отключи сделать поменять изменить настроить".split(' ').toHashSet()

    /** What a word may end in, or nothing after its stem. */
    private val ENDINGS = (
        " а я о е и ы у ю ь й ой ей ом ем ам ям ах ях ами ями ов ев ая яя ое ее ые ие ый ий ого его ую юю их ых" +
            " ть ет ют ут ит ат ят ться ется ются утся ится ятся"
        ).split(' ').toHashSet()
    private const val NONE = -1
    private const val LONGEST_NAME = 16
}
