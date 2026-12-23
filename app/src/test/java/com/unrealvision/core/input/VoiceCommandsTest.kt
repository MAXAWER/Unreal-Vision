package com.unrealvision.core.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceCommandsTest {
    @Test
    fun `commands are understood whatever their case and punctuation`() {
        assertEquals(Spoken.Do(Act.BACK), VoiceCommands.parse("Назад."))
        assertEquals(Spoken.Do(Act.OVERVIEW), VoiceCommands.parse("покажи окна"))
        assertEquals(Spoken.Click(PointerButton.PRIMARY, 2), VoiceCommands.parse("двойной клик"))
    }

    /** An arrow of the keyboard would take a window that lies on a half to a quarter instead. */
    @Test
    fun `a size is asked for by its name, not step by step`() {
        assertEquals(Spoken.Do(Act.WINDOW_SIZE, 1), VoiceCommands.parse("На весь экран"))
        assertEquals(Spoken.Do(Act.WINDOW_SIZE, 0), VoiceCommands.parse("обычный размер"))
        assertEquals(Spoken.Do(Act.WINDOW_SIZE, -1), VoiceCommands.parse("сверни"))
    }

    @Test
    fun `an app is opened by its name`() {
        assertEquals(Spoken.Open("ютуб"), VoiceCommands.parse("Открой Ютуб"))
    }

    @Test
    fun `windows have numbers`() {
        assertEquals(Spoken.Do(Act.DOCK_APP, 3), VoiceCommands.parse("окно третье"))
        assertEquals(Spoken.Do(Act.DOCK_APP, 2), VoiceCommands.parse("окно номер 2"))
    }

    @Test
    fun `text is typed as it was said`() {
        assertEquals(Spoken.Type("Привет, как дела?"), VoiceCommands.parse("Напиши Привет, как дела?"))
        assertEquals(Spoken.Type("раз два"), VoiceCommands.parse("введи текст раз два"))
    }

    @Test
    fun `anything else is no command`() {
        assertNull(VoiceCommands.parse("сегодня хорошая погода"))
        assertNull(VoiceCommands.parse(" ... "))
    }

    @Test
    fun `a short command may be the second guess`() {
        assertEquals(Spoken.Do(Act.BACK), VoiceCommands.choose(listOf("на зад", "назад")))
        assertEquals(Spoken.Do(Act.HOME), VoiceCommands.choose(listOf("домой", "назад")))
    }

    @Test
    fun `a sentence is not bent into a command`() {
        assertNull(VoiceCommands.choose(listOf("я уже еду к тебе домой", "домой")))
        assertNull(VoiceCommands.choose(emptyList()))
    }
}
