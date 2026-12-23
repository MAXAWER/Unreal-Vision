package com.unrealvision.core.input

/** What was said, understood: something to do, an app to open, or text to type. */
sealed interface Spoken {
    data class Do(val act: Act, val argument: Int = 0) : Spoken
    data class Click(val button: PointerButton, val times: Int = 1) : Spoken
    data class Scroll(val vertical: Float) : Spoken
    data class Open(val app: String) : Spoken
    data class Type(val text: String) : Spoken
}

object VoiceCommands {
    /** Fed to the recogniser as EXTRA_BIASING_STRINGS, too. */
    val phrases: List<String> get() = table.flatMap { it.first }

    /** Null: not a command. Whether it is typed instead is up to the caller (a text field has the focus). */
    fun parse(said: String): Spoken? {
        val text = normal(said)
        if (text.isEmpty()) return null
        for (prefix in TYPE) if (text.startsWith("$prefix ")) {
            // The words as they were said, not as they were compared.
            return Spoken.Type(said.trim().split(Regex("\\s+")).drop(prefix.count { it == ' ' } + 1).joinToString(" "))
        }
        for ((words, meaning) in table) if (text in words) return meaning
        for (prefix in OPEN) if (text.startsWith("$prefix ")) return Spoken.Open(text.removePrefix("$prefix ").trim())
        ORDINAL.find(text)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: NUMBERS.indexOfFirst { m.groupValues[1].startsWith(it) } + 1
            if (n in 1..9) return Spoken.Do(Act.DOCK_APP, n)
        }
        return null
    }

    /**
     * What was meant, by the [guesses] of the recogniser, the best one first. A short command is
     * often only second best to a word that sounds alike; a sentence is taken as it comes.
     */
    fun choose(guesses: List<String>): Spoken? {
        val best = guesses.firstOrNull() ?: return null
        parse(best)?.let { return it }
        if (normal(best).count { it == ' ' } >= MAX_COMMAND_WORDS) return null
        return guesses.drop(1).firstNotNullOfOrNull { guess -> parse(guess)?.takeIf { it !is Spoken.Open && it !is Spoken.Type } }
    }

    fun normal(said: String): String =
        said.lowercase().replace('ё', 'е').replace(Regex("[^\\p{L}\\p{N} ]"), " ").replace(Regex("\\s+"), " ").trim()

    private const val MAX_COMMAND_WORDS = 3
    private val TYPE = listOf("напиши", "печатай", "введи", "введи текст")
        .sortedByDescending { it.length }
    private val OPEN = listOf("открой", "запусти", "включи приложение", "покажи")
    private val ORDINAL = Regex("^(?:окно|приложение) (?:номер )?(\\S+)$")
    private val NUMBERS = listOf("перв", "втор", "трет", "четв", "пят", "шест", "седьм", "восьм", "девят")

    private val table: List<Pair<List<String>, Spoken>> = listOf(
        listOf("нажми", "клик", "жми", "выбери") to Spoken.Click(PointerButton.PRIMARY),
        listOf("двойной клик", "дважды") to Spoken.Click(PointerButton.PRIMARY, 2),
        listOf("правый клик", "меню", "контекстное меню") to Spoken.Click(PointerButton.SECONDARY),
        listOf("назад", "вернись") to Spoken.Do(Act.BACK),
        listOf("домой", "главный экран", "приложения") to Spoken.Do(Act.HOME),
        listOf("окна", "все окна", "обзор", "покажи окна") to Spoken.Do(Act.OVERVIEW),
        listOf("дальше", "следующее окно", "следующее") to Spoken.Do(Act.WINDOW_STEP, 1),
        listOf("предыдущее окно", "предыдущее") to Spoken.Do(Act.WINDOW_STEP, -1),
        listOf("закрой", "закрой окно", "закрыть") to Spoken.Do(Act.CLOSE_WINDOW),
        listOf("влево", "окно влево", "налево") to Spoken.Do(Act.SNAP, -1),
        listOf("вправо", "окно вправо", "направо") to Spoken.Do(Act.SNAP, 1),
        listOf("на весь экран", "разверни") to Spoken.Do(Act.WINDOW_SIZE, 1),
        listOf("обычный размер") to Spoken.Do(Act.WINDOW_SIZE, 0),
        listOf("сверни", "сверни окно") to Spoken.Do(Act.WINDOW_SIZE, -1),
        listOf("ближе", "крупнее", "больше") to Spoken.Do(Act.ZOOM, 1),
        listOf("дальше от меня", "мельче", "меньше") to Spoken.Do(Act.ZOOM, -1),
        listOf("центр", "по центру", "выровняй") to Spoken.Do(Act.RECENTER),
        listOf("вниз", "листай", "листай вниз", "ниже") to Spoken.Scroll(-5f),
        listOf("вверх", "листай вверх", "выше") to Spoken.Scroll(5f),
        listOf("громче", "погромче") to Spoken.Do(Act.VOLUME, 1),
        listOf("тише", "потише") to Spoken.Do(Act.VOLUME, -1),
        listOf("без звука", "выключи звук") to Spoken.Do(Act.VOLUME, 0),
        listOf("пауза", "играй", "стоп", "продолжи") to Spoken.Do(Act.KEY, Keys.PLAY_PAUSE),
        listOf("ввод", "энтер", "отправь") to Spoken.Do(Act.KEY, Keys.ENTER),
        listOf("сотри", "удали") to Spoken.Do(Act.KEY, Keys.BACKSPACE),
        listOf("погаси телефон", "экран телефона") to Spoken.Do(Act.PHONE_SCREEN),
        listOf("настройки", "пульт", "панель") to Spoken.Do(Act.QUICK_PANEL),
    )
}
