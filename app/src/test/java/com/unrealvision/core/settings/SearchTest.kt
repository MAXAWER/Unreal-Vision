package com.unrealvision.core.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTest {
    private val entries = listOf(
        Findable("Размер", "мелко крупно масштаб", "Вид"),
        Findable("Окна", "стоят на месте следуют", "Вид"),
        Findable("Текст в окнах", "буквы шрифт мелко", "Вид"),
        Findable("Кнопка блокировки", "питания выключить экран", "Телефон"),
        Findable("Кнопки громкости управляют", "нажатие", "Телефон"),
        Findable("Дрожание", "дёргается трясётся", "Дополнительно"),
        Findable("Размер курсора", "мелкий", "Дополнительно"),
        Findable("Голова", "кивок", "Управление"),
        Findable("Голос", "микрофон", "Управление"),
        Findable("Скорость курсора", "быстро медленно", "Управление"),
    )

    private fun find(query: String) = Search.find(query, entries) { it }.map { it.title.joinToString(" ") }

    @Test
    fun nothingIsAskedNothingIsFound() {
        assertTrue(find("").isEmpty())
        assertTrue(find("  … ").isEmpty())
        assertTrue(find("абракадабра").isEmpty())
    }

    @Test
    fun theNameItselfComesFirst() {
        assertEquals(listOf("размер", "размер курсора"), find("размер"))
        assertEquals("окна", find("окна").first())
    }

    @Test
    fun beginningsOfWordsAreEnough() {
        assertEquals(listOf("дрожание"), find("дрож"))
        assertEquals("скорость курсора", find("кур скор").first())
    }

    @Test
    fun yoIsWrittenAsPeopleWriteIt() {
        assertEquals(listOf("дрожание"), find("дергается"))
        assertEquals(listOf("дрожание"), find("ДЁРГАЕТСЯ"))
    }

    @Test
    fun everydayWordsFind() {
        assertEquals(listOf("размер", "текст в окнах", "размер курсора"), find("мелко"))
        assertEquals("кнопка блокировки", find("кнопка питания").first())
    }

    @Test
    fun allWordsCount() {
        assertEquals(listOf("размер курсора"), find("размер курсора"))
        assertEquals(listOf("кнопки громкости управляют"), find("громкость кнопки"))
    }

    @Test
    fun wordsNothingIsKnownByAreLeftOut() {
        assertEquals(listOf("текст в окнах"), find("как сделать шрифт больше"))
    }

    @Test
    fun failingAllTheWordsMostOfThemCount() {
        assertEquals(listOf("скорость курсора"), find("скорость курсора микрофон"))
    }

    @Test
    fun anotherEndingIsTheSameWordButComesLater() {
        assertEquals(listOf("окна", "текст в окнах"), find("окно").take(2))
        assertEquals("скорость курсора", find("скорости").first())
        assertEquals(listOf("голос"), find("голос"))
    }

    @Test
    fun thePlaceCountsLeast() {
        assertEquals(listOf("кнопка блокировки", "кнопки громкости управляют"), find("телефон"))
    }
}
