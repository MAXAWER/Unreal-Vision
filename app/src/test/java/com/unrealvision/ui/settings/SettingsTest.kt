package com.unrealvision.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list of all settings, without building any of their rows. */
class SettingsTest {
    private fun find(query: String, phone: Boolean = true) = Settings.find(query, phone).map { it.title }

    @Test
    fun everyPageHasSomethingToShow() {
        for (page in SettingsPage.entries) if (page != SettingsPage.SCREENS) {
            assertTrue(page.name, Settings.on(page, phone = true).isNotEmpty())
            assertTrue(page.name, Settings.on(page, phone = false).isNotEmpty())
        }
    }

    @Test
    fun noNameIsUsedTwiceOnAPage() {
        val names = Settings.all.filter { it.title.isNotEmpty() }.map { it.page to it.title }
        assertEquals(names.distinct(), names)
    }

    @Test
    fun aControlThatStandsTwiceIsFoundOnce() {
        val found = find("дёргается")
        assertTrue("Дрожит" in found && "Сглаживать дрожание" !in found)
    }

    @Test
    fun aPageIsNotOverloaded() {
        for (page in SettingsPage.topics - SettingsPage.MORE) assertTrue(page.name, Settings.on(page, phone = true).size <= 7)
    }

    @Test
    fun theSurroundingsAreATabOfTheirOwnOnTheGlasses() {
        assertTrue("Окружение" in find("фон"))
        assertTrue("Окружение" !in find("фон", phone = false))
    }

    @Test
    fun everydayWordsLeadToTheRightPlace() {
        assertEquals("Дрожит", find("дёргается").first())
        assertEquals("Сглаживать дрожание", find("сглаживать").first())
        assertTrue("Размер" in find("мелко") && "Текст в окнах" in find("мелко"))
        assertEquals(listOf("Частота"), find("герцы"))
        assertEquals("Кнопка блокировки гасит только телефон", find("кнопка питания").first())
        assertEquals("Чёрное окно", find("черный экран").first())
        assertTrue("Двоится" in find("двоится"))
        assertEquals("Вернуть обычные настройки", find("сбросить всё").first())
        assertTrue("Мышь и клавиатура" in find("подключить мышку"))
        assertTrue("Наклоны головы" in find("камера"))
        assertEquals("Управлять голосом", find("голос").first())
        assertTrue("Текст в окнах" in find("шрифт"))
        assertTrue("Окна" in find("окно"))
        assertEquals("Экраны", find("монитор").first())
        assertEquals("Доступ", find("вайфай").first())
        assertTrue("Подключить по Bluetooth" in find("блютус"))
        assertEquals("Объём", find("3д").first())
        assertEquals("Двоится", find("расплывается").first())
        assertEquals("Прятать курсор", find("курсор пропадает").first())
    }
}
