package com.unrealvision.core.input

import org.junit.Assert.assertEquals
import org.junit.Test

class AppNamesTest {
    private val labels = listOf("YouTube Music", "YouTube", "Telegram", "Google Chrome", "Яндекс Музыка", "Настройки", "VLC")

    private fun found(said: String) = labels.getOrNull(AppNames.find(said, labels))

    @Test
    fun `a Latin label is found by its Russian name`() {
        assertEquals("YouTube", found("ютуб"))
        assertEquals("Telegram", found("телеграм"))
        assertEquals("Google Chrome", found("хром"))
    }

    @Test
    fun `a part of the label will do`() {
        assertEquals("Яндекс Музыка", found("музыка"))
        assertEquals("Настройки", found("Настройки."))
    }

    @Test
    fun `what is not there is not guessed`() {
        assertEquals(null, found("погоду"))
        assertEquals(null, found(""))
    }
}
