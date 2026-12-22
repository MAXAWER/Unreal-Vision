package com.unrealvision.core.input

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardShortcutsTest {
    private val seen = Recorder()
    private val keys = KeyboardShortcuts(seen)

    private fun down(code: Int, state: Int = 0, remote: Boolean = false) = keys.onKey(code, state, true, false, remote)

    private fun up(code: Int, state: Int = 0, remote: Boolean = false) = keys.onKey(code, state, false, false, remote)

    @Test
    fun `the Windows key alone goes home`() {
        assertTrue(down(Keys.META_LEFT, Keys.WITH_META))
        assertTrue(up(Keys.META_LEFT))
        assertEquals(listOf("HOME 0"), seen.take())
    }

    @Test
    fun `together with another key it is only that shortcut`() {
        down(Keys.META_LEFT, Keys.WITH_META)
        assertTrue(down(Keys.LEFT, Keys.WITH_META))
        assertTrue(up(Keys.META_LEFT))
        assertTrue("the release goes where the press went", up(Keys.LEFT))
        assertEquals(listOf("SNAP -1"), seen.take())
    }

    @Test
    fun `an unknown combination with the Windows key is kept from Android all the same`() {
        assertTrue(down(KeyEvent.KEYCODE_S, Keys.WITH_META))
        assertEquals(emptyList<String>(), seen.take())
    }

    @Test
    fun `alt and tab choose while alt is held`() {
        assertFalse(down(Keys.ALT_LEFT, Keys.WITH_ALT))
        assertTrue(down(Keys.TAB, Keys.WITH_ALT))
        assertTrue(up(Keys.TAB, Keys.WITH_ALT))
        assertTrue(down(Keys.TAB, Keys.WITH_ALT or Keys.WITH_SHIFT))
        assertFalse(up(Keys.ALT_LEFT))
        assertEquals(listOf("SWITCH_STEP 1", "SWITCH_STEP -1", "SWITCH_COMMIT 0"), seen.take())
    }

    @Test
    fun `alt and shift let go change the layout, but not as part of something longer`() {
        down(Keys.ALT_LEFT, Keys.WITH_ALT)
        down(Keys.SHIFT_LEFT, Keys.WITH_ALT or Keys.WITH_SHIFT)
        up(Keys.SHIFT_LEFT, Keys.WITH_ALT)
        up(Keys.ALT_LEFT)
        assertEquals(listOf("LAYOUT_SWITCH 0"), seen.take())

        down(Keys.CTRL_LEFT, Keys.WITH_CTRL)
        down(Keys.SHIFT_LEFT, Keys.WITH_CTRL or Keys.WITH_SHIFT)
        assertFalse(down(KeyEvent.KEYCODE_T, Keys.WITH_CTRL or Keys.WITH_SHIFT))
        up(Keys.SHIFT_LEFT, Keys.WITH_CTRL)
        assertEquals(emptyList<String>(), seen.take())
    }

    @Test
    fun `typing is left alone`() {
        assertFalse(down(KeyEvent.KEYCODE_A))
        assertFalse(up(KeyEvent.KEYCODE_A))
    }

    @Test
    fun `a computer's window gets every key, the Windows key too`() {
        assertFalse(down(Keys.TAB, Keys.WITH_ALT, remote = true))
        assertFalse(down(Keys.META_LEFT, Keys.WITH_META, remote = true))
        assertFalse(down(Keys.L, Keys.WITH_META, remote = true))
        assertFalse(up(Keys.META_LEFT, 0, remote = true))
        assertEquals(emptyList<String>(), seen.take())
    }

    @Test
    fun `with Ctrl the Windows key leads out of a computer's window`() {
        assertTrue(down(Keys.RIGHT, Keys.WITH_META or Keys.WITH_CTRL, remote = true))
        assertTrue(down(Keys.D, Keys.WITH_META or Keys.WITH_CTRL, remote = true))
        assertEquals(listOf("LOOK 1", "HOME 0"), seen.take())
    }

    @Test
    fun `a key that is held down repeats as what it was`() {
        assertTrue(down(Keys.EQUALS, Keys.WITH_META))
        assertTrue(keys.onKey(Keys.EQUALS, Keys.WITH_META, true, true, false))
        assertFalse(keys.onKey(KeyEvent.KEYCODE_A, 0, true, true, false))
        assertEquals(listOf("ZOOM 1"), seen.take())
    }

    @Test
    fun `a keyboard that goes away while choosing takes what was chosen`() {
        down(Keys.TAB, Keys.WITH_ALT)
        keys.reset()
        assertEquals(listOf("SWITCH_STEP 1", "SWITCH_COMMIT 0"), seen.take())
        assertFalse(up(Keys.TAB))
    }

    @Test
    fun `the numbers are Android's`() {
        assertEquals(KeyEvent.KEYCODE_BACK, Keys.BACK)
        assertEquals(KeyEvent.KEYCODE_0, Keys.DIGIT_0)
        assertEquals(KeyEvent.KEYCODE_1, Keys.DIGIT_1)
        assertEquals(KeyEvent.KEYCODE_9, Keys.DIGIT_9)
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, Keys.UP)
        assertEquals(KeyEvent.KEYCODE_DPAD_DOWN, Keys.DOWN)
        assertEquals(KeyEvent.KEYCODE_DPAD_LEFT, Keys.LEFT)
        assertEquals(KeyEvent.KEYCODE_DPAD_RIGHT, Keys.RIGHT)
        assertEquals(KeyEvent.KEYCODE_VOLUME_UP, Keys.VOLUME_UP)
        assertEquals(KeyEvent.KEYCODE_VOLUME_DOWN, Keys.VOLUME_DOWN)
        assertEquals(KeyEvent.KEYCODE_A, Keys.A)
        assertEquals(KeyEvent.KEYCODE_C, Keys.C)
        assertEquals(KeyEvent.KEYCODE_D, Keys.D)
        assertEquals(KeyEvent.KEYCODE_H, Keys.H)
        assertEquals(KeyEvent.KEYCODE_I, Keys.I)
        assertEquals(KeyEvent.KEYCODE_L, Keys.L)
        assertEquals(KeyEvent.KEYCODE_N, Keys.N)
        assertEquals(KeyEvent.KEYCODE_Q, Keys.Q)
        assertEquals(KeyEvent.KEYCODE_ALT_LEFT, Keys.ALT_LEFT)
        assertEquals(KeyEvent.KEYCODE_ALT_RIGHT, Keys.ALT_RIGHT)
        assertEquals(KeyEvent.KEYCODE_SHIFT_LEFT, Keys.SHIFT_LEFT)
        assertEquals(KeyEvent.KEYCODE_SHIFT_RIGHT, Keys.SHIFT_RIGHT)
        assertEquals(KeyEvent.KEYCODE_TAB, Keys.TAB)
        assertEquals(KeyEvent.KEYCODE_SPACE, Keys.SPACE)
        assertEquals(KeyEvent.KEYCODE_ENTER, Keys.ENTER)
        assertEquals(KeyEvent.KEYCODE_DEL, Keys.BACKSPACE)
        assertEquals(KeyEvent.KEYCODE_MINUS, Keys.MINUS)
        assertEquals(KeyEvent.KEYCODE_EQUALS, Keys.EQUALS)
        assertEquals(KeyEvent.KEYCODE_PLUS, Keys.PLUS)
        assertEquals(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, Keys.PLAY_PAUSE)
        assertEquals(KeyEvent.KEYCODE_ESCAPE, Keys.ESCAPE)
        assertEquals(KeyEvent.KEYCODE_CTRL_LEFT, Keys.CTRL_LEFT)
        assertEquals(KeyEvent.KEYCODE_CTRL_RIGHT, Keys.CTRL_RIGHT)
        assertEquals(KeyEvent.KEYCODE_META_LEFT, Keys.META_LEFT)
        assertEquals(KeyEvent.KEYCODE_META_RIGHT, Keys.META_RIGHT)
        assertEquals(KeyEvent.KEYCODE_MOVE_HOME, Keys.MOVE_HOME)
        assertEquals(KeyEvent.KEYCODE_FORWARD, Keys.FORWARD)
        assertEquals(KeyEvent.KEYCODE_F4, Keys.F4)
        assertEquals(KeyEvent.KEYCODE_NUMPAD_SUBTRACT, Keys.NUMPAD_MINUS)
        assertEquals(KeyEvent.KEYCODE_NUMPAD_ADD, Keys.NUMPAD_PLUS)
        assertEquals(KeyEvent.KEYCODE_LANGUAGE_SWITCH, Keys.LANGUAGE_SWITCH)
        assertEquals(KeyEvent.META_SHIFT_ON, Keys.WITH_SHIFT)
        assertEquals(KeyEvent.META_ALT_ON, Keys.WITH_ALT)
        assertEquals(KeyEvent.META_CTRL_ON, Keys.WITH_CTRL)
        assertEquals(KeyEvent.META_META_ON, Keys.WITH_META)
    }
}
