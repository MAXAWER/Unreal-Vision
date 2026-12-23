package com.unrealvision.core.shell

import org.junit.Assert.assertEquals
import org.junit.Test

class AppSearchTest {
    private val labels = listOf(
        "Google Chrome", "YouTube", "Яндекс Карты", "Телеграм", "Discord", "Настройки", "Браузер", "Yandex Music", "Камера", "Ёлка",
    )

    private fun found(query: String) = AppSearch.find(query, labels).map { labels[it] }

    @Test
    fun `the first letters are enough`() {
        assertEquals(listOf("Настройки"), found("нас"))
        assertEquals(listOf("YouTube"), found("You"))
        assertEquals(listOf("Ёлка"), found("ел"))
    }

    @Test
    fun `a word in the middle counts, after names that begin with it`() {
        assertEquals(listOf("Камера", "Яндекс Карты"), found("ка"))
        assertEquals("Google Chrome", found("chr").first())
        assertEquals(emptyList<String>(), found("ube"))
    }

    @Test
    fun `either alphabet finds either name`() {
        assertEquals(listOf("Телеграм"), found("teleg"))
        assertEquals(listOf("Discord"), found("диск"))
        assertEquals(setOf("Яндекс Карты", "Yandex Music"), found("яндекс").toSet())
        assertEquals(setOf("Яндекс Карты", "Yandex Music"), found("yandex").toSet())
        assertEquals(listOf("YouTube"), found("ютуб"))
        assertEquals(listOf("Google Chrome"), found("хро"))
    }

    @Test
    fun `the keyboard may still be set to the other language`() {
        assertEquals(listOf("YouTube"), found("нщге"))
        assertEquals(listOf("Настройки"), found("yfcn"))
        // The first letter of this one is a comma on that keyboard.
        assertEquals("Браузер", found(",hfe").first())
        assertEquals(listOf("Браузер"), found(","))
    }

    @Test
    fun `names that are only spoken are found through the wrong layout as well`() {
        assertEquals("YouTube", found(".ne,").first())
        assertEquals(listOf("Google Chrome"), found("[hjv"))
        // A letter that is a full stop there outweighs what is left without it.
        assertEquals(listOf(1, 0), AppSearch.find(".ne,", listOf("Netflix", "YouTube")))
    }

    @Test
    fun `nothing typed leaves everything as it was`() {
        assertEquals(labels, found("  "))
        assertEquals(emptyList<String>(), found("ъъъ"))
    }

    @Test
    fun `names that fit equally keep their order`() {
        assertEquals(listOf(1, 0), AppSearch.find("a", listOf("Big A", "Ab")))
        assertEquals(listOf(0, 1), AppSearch.find("a", listOf("Az", "Ab")))
    }
}
