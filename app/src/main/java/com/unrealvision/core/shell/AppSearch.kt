package com.unrealvision.core.shell

import com.unrealvision.core.input.AppNames

/**
 * Finds apps by the first letters of their names or of a word in them: written in Russian or in
 * Latin letters, whichever the name itself is in, and also when the keyboard was still set to the
 * other language.
 */
object AppSearch {
    /** The places of the [labels] that fit [query], the best first; those that fit equally keep their order. */
    fun find(query: String, labels: List<String>): List<Int> {
        val ways = ways(query)
        if (ways.isEmpty()) return labels.indices.toList()
        return labels.indices
            .mapNotNull { index -> rank(ways, plain(labels[index])).takeIf { it < NOWHERE }?.let { index to it } }
            .sortedBy { it.second }
            .map { it.first }
    }

    /** What may have been meant, the most likely first; [byEar]: spelling counts only as it sounds. */
    private class Way(val text: String, val byEar: Boolean)

    private fun ways(query: String): List<Way> = buildList {
        val typed = plain(query)
        val other = plain(switched(query))
        // Nobody means a comma in the middle of a name: on the other keyboard it is a letter.
        val slipped = query.trim().any { !it.isLetterOrDigit() && it in LATIN_KEYS }
        for (text in (if (slipped) listOf(other, typed) else listOf(typed, other)).distinct()) {
            if (text.isEmpty()) continue
            add(Way(text, byEar = false))
            add(Way(sound(text), byEar = true))
            if (text.length >= SPOKEN_FROM) for ((said, name) in AppNames.SPOKEN) if (said.startsWith(text)) add(Way(plain(name), byEar = false))
        }
    }

    private fun rank(ways: List<Way>, label: String): Int {
        val heard = sound(label)
        ways.forEachIndexed { index, way ->
            if (way.text.isEmpty()) return@forEachIndexed
            val name = if (way.byEar) heard else label
            if (name.startsWith(way.text)) return index * 2
            if (" ${way.text}" in name) return index * 2 + 1
        }
        return NOWHERE
    }

    /** Small letters and digits, words parted by single spaces. */
    private fun plain(text: String): String = buildString {
        for (letter in text.lowercase()) {
            if (letter.isLetterOrDigit()) append(if (letter == 'ё') 'е' else letter) else if (isNotEmpty() && last() != ' ') append(' ')
        }
    }.trimEnd()

    /** Latin letters with those made equal that stand for the same sound. */
    private fun sound(text: String): String = buildString {
        val latin = AppNames.latin(text).replace("ph", "f").replace("ck", "k")
        latin.forEachIndexed { index, letter ->
            val same = when (letter) {
                'c' -> if (latin.getOrNull(index + 1) == 'h') "c" else "k"
                'x' -> "ks"
                'w' -> "v"
                'y', 'j' -> "i"
                else -> letter.toString()
            }
            // Doubled letters are not heard.
            if (letter == ' ' || !endsWith(same)) append(same)
        }
    }

    /** [text] as it comes out of the same keys in the other language. */
    private fun switched(text: String): String = buildString {
        for (letter in text.lowercase()) {
            val latin = LATIN_KEYS.indexOf(letter)
            val russian = RUSSIAN_KEYS.indexOf(letter)
            append(if (latin >= 0) RUSSIAN_KEYS[latin] else if (russian >= 0) LATIN_KEYS[russian] else letter)
        }
    }

    private const val LATIN_KEYS = "qwertyuiop[]asdfghjkl;'zxcvbnm,.`"
    private const val RUSSIAN_KEYS = "йцукенгшщзхъфывапролджэячсмитьбюё"
    private const val NOWHERE = Int.MAX_VALUE

    /** One letter alone would bring up names nobody thought of. */
    private const val SPOKEN_FROM = 2
}
