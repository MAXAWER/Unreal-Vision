package com.unrealvision.core.start

import org.junit.Assert.assertEquals
import org.junit.Test

class WordsTest {
    @Test
    fun numbersTakeTheirForm() {
        val said = listOf(0, 1, 2, 4, 5, 11, 12, 14, 21, 22, 25, 111, 121).map { Words.windows(it).substringAfter(' ') }
        assertEquals(listOf("окон", "окно", "окна", "окна", "окон", "окон", "окон", "окон", "окно", "окна", "окон", "окон", "окно"), said)
    }

    @Test
    fun listsStayShort() {
        assertEquals("", Words.list(emptyList()))
        assertEquals("Код", Words.list(listOf("Код")))
        assertEquals("Код и Чат", Words.list(listOf("Код", "Чат")))
        assertEquals("Код, Чат и Фото", Words.list(listOf("Код", "Чат", "Фото")))
        assertEquals("Код, Чат и ещё 2", Words.list(listOf("Код", "Чат", "Фото", "Кино")))
    }
}
