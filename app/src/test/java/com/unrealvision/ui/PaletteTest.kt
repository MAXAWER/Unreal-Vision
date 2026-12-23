package com.unrealvision.ui

import kotlin.math.pow
import org.junit.Assert.assertTrue
import org.junit.Test

/** Words can be read on what they lie on: 4.5 to 1, as the web's rules for contrast ask for. */
class PaletteTest {
    private fun part(value: Int): Double {
        val v = value / 255.0
        return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    private fun light(colour: Int) =
        0.2126 * part(colour shr 16 and 0xFF) + 0.7152 * part(colour shr 8 and 0xFF) + 0.0722 * part(colour and 0xFF)

    /** [colour] with its alpha, laid over [ground]. */
    private fun over(colour: Int, ground: Int): Int {
        val alpha = (colour ushr 24) / 255.0
        fun mix(shift: Int) = ((colour shr shift and 0xFF) * alpha + (ground shr shift and 0xFF) * (1 - alpha)).toInt() shl shift
        return mix(16) or mix(8) or mix(0)
    }

    private fun readable(what: String, colour: Int, ground: Int) {
        val words = light(over(colour, ground))
        val under = light(ground)
        val contrast = (maxOf(words, under) + 0.05) / (minOf(words, under) + 0.05)
        assertTrue("$what: $contrast", contrast >= 4.5)
    }

    @Test
    fun `buttons of the phone can be read`() {
        for ((name, scheme) in listOf("day" to Palette.day, "night" to Palette.night)) {
            readable("$name, a quiet button", scheme.ACCENT, scheme.FILL)
            readable("$name, the main button", scheme.INK, scheme.KEY)
            readable("$name, a note", scheme.TEXT_DIM, scheme.CARD)
        }
        readable("day, a button that takes something away", Palette.day.DANGER, Palette.day.FILL)
    }

    @Test
    fun `words on the glasses can be read where the glass is lightest`() {
        // Measured in the previews: panes over a white page, and a card on Home before the evening sky.
        val pane = 0xFF4D5466.toInt()
        val button = 0xFF606777.toInt()
        val card = 0xFF6B4A5B.toInt()
        readable("a note", Palette.glass.TEXT_DIM, pane)
        readable("the state of a tile", Palette.TEXT_DIM_RAISED, button)
        readable("the accent", Palette.ACCENT_WORDS, card)
        readable("a warning", Palette.glass.DANGER, 0xFF484950.toInt())
    }
}
