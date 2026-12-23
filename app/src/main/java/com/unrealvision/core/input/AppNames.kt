package com.unrealvision.core.input

/** Finds the app that was named aloud: labels are often Latin, what is said is Russian. */
object AppNames {
    /** The index of the label that fits [said] best, or -1. */
    fun find(said: String, labels: List<String>): Int {
        val name = VoiceCommands.normal(said)
        if (name.isEmpty()) return -1
        val wanted = listOfNotNull(name, SPOKEN[name], latin(name)).distinct()
        var best = -1
        var bestScore = 0
        for ((index, label) in labels.withIndex()) {
            val shown = VoiceCommands.normal(label)
            val score = wanted.maxOf { score(it, shown) }
            if (score > bestScore) {
                bestScore = score
                best = index
            }
        }
        return best
    }

    private fun score(wanted: String, shown: String): Int = when {
        shown == wanted -> 4
        shown.replace(" ", "") == wanted.replace(" ", "") -> 3
        shown.startsWith("$wanted ") -> 2
        " $wanted " in " $shown " -> 1
        else -> 0
    }

    /** [name] in Latin letters, the way it would be spelt by ear. */
    fun latin(name: String): String = buildString {
        for (letter in name) append(LATIN[letter] ?: letter.toString())
    }

    private val LATIN = mapOf(
        'а' to "a", 'б' to "b", 'в' to "v", 'г' to "g", 'д' to "d", 'е' to "e", 'ж' to "zh", 'з' to "z", 'и' to "i",
        'й' to "y", 'к' to "k", 'л' to "l", 'м' to "m", 'н' to "n", 'о' to "o", 'п' to "p", 'р' to "r", 'с' to "s",
        'т' to "t", 'у' to "u", 'ф' to "f", 'х' to "h", 'ц' to "ts", 'ч' to "ch", 'ш' to "sh", 'щ' to "sch", 'ъ' to "",
        'ы' to "y", 'ь' to "", 'э' to "e", 'ю' to "yu", 'я' to "ya",
    )

    /** Names whose spelling does not follow from how they are said. */
    val SPOKEN = mapOf(
        "ютуб" to "youtube", "ютюб" to "youtube", "телеграмм" to "telegram", "телега" to "telegram",
        "вотсап" to "whatsapp", "ватсап" to "whatsapp", "хром" to "chrome", "браузер" to "chrome",
        "гугл" to "google", "карты" to "maps", "почта" to "gmail", "вк" to "вконтакте", "дискорд" to "discord",
        "стим" to "steam", "нетфликс" to "netflix", "твич" to "twitch", "спотифай" to "spotify",
        "инстаграм" to "instagram", "тик ток" to "tiktok", "плей маркет" to "google play",
        "файлы" to "files", "фото" to "photos", "календарь" to "calendar", "калькулятор" to "calculator",
        "часы" to "clock", "камера" to "camera", "галерея" to "gallery", "заметки" to "notes",
    )
}
