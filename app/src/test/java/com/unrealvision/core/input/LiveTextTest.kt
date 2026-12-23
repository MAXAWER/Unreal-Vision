package com.unrealvision.core.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTextTest {
    private val live = LiveText()

    /** A field that only knows what it is told. */
    private var field = ""

    private fun type(text: String): LiveText.Edit {
        val edit = live.change(text)
        field = field.substring(0, field.offsetByCodePoints(field.length, -edit.erase)) + edit.add
        assertEquals(text, field)
        return edit
    }

    @Test
    fun lettersAreAdded() {
        assertEquals(LiveText.Edit(0, "п"), type("п"))
        assertEquals(LiveText.Edit(0, "ривет"), type("привет"))
        assertTrue(live.change("привет").isNothing)
    }

    @Test
    fun aCorrectedWordIsReplacedFromWhereItDiffers() {
        type("превет ")
        assertEquals(LiveText.Edit(5, "ивет "), type("привет "))
        assertEquals(LiveText.Edit(7, ""), type(""))
    }

    @Test
    fun aPictureIsErasedWhole() {
        type("да \uD83D\uDE00")
        assertEquals(LiveText.Edit(1, "\uD83D\uDE01"), type("да \uD83D\uDE01"))
        assertEquals(LiveText.Edit(1, ""), type("да "))
    }

    @Test
    fun afterTheLineANewOneBegins() {
        type("раз")
        live.clear()
        field = ""
        assertEquals(LiveText.Edit(0, "два"), type("два"))
    }

    @Test
    fun wordsGoInOnePiece() {
        assertFalse(LiveText.endsWord("при"))
        assertTrue(LiveText.endsWord("привет "))
        assertTrue(LiveText.endsWord("да!"))
        assertTrue(LiveText.endsWord(""))
    }
}
