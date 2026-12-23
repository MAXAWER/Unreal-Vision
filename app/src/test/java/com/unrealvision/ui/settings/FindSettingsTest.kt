package com.unrealvision.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** The search over the settings there really are, with what somebody would type. */
class FindSettingsTest {
    private fun first(query: String) = Settings.find(query, phone = true).firstOrNull()?.title.orEmpty()

    private fun leads(vararg expected: Pair<String, String>) =
        assertEquals(expected.toMap(), expected.associate { (query, _) -> query to first(query) })

    @Test
    fun everydayWordsLeadToTheRightRow() = leads(
        "яркость" to "Яркость очков",
        "ярче" to "Яркость очков",
        "мышь" to "Мышь и клавиатура",
        "уведомления" to "Уведомления в очках",
        "120" to "Частота",
        "стерео" to "Объём",
        "шрифт" to "Текст в окнах",
        "крупнее" to "Размер",
        "язык" to "Сочетания клавиш",
        "кнопка питания" to "Кнопка блокировки гасит только телефон",
        "отключить" to "Кнопка блокировки гасит только телефон",
        "автозапуск" to "Начинать, когда подключены очки",
        "журнал" to "Доступ",
        "дёргается" to "Дрожит",
        "тряска" to "Дрожит",
        "нагрев" to "Частота",
        "заряд" to "Частота",
        "сброс" to "Вернуть обычные настройки",
    )

    /** What is to be done with it says little; what it is about says all. */
    @Test
    fun whatToDoCountsForLessThanWhat() = leads(
        "выключить голос" to "Управлять голосом",
        "отключить звук" to "Кнопки громкости управляют",
        "выключить вибрацию" to "Вибрация",
        "отключить уведомления" to "Уведомления в очках",
        "выключить экран" to "Кнопка блокировки гасит только телефон",
        "сделать шрифт больше" to "Текст в окнах",
    )
}
