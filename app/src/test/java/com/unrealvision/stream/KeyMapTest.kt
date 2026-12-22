package com.unrealvision.stream

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyMapTest {

    @Test
    fun lettersAndDigitsMapToTheirAsciiVirtualKeys() {
        assertEquals(0x41, KeyMap.androidToVk(KeyEvent.KEYCODE_A))
        assertEquals(0x5A, KeyMap.androidToVk(KeyEvent.KEYCODE_Z))
        assertEquals(0x30, KeyMap.androidToVk(KeyEvent.KEYCODE_0))
        assertEquals(0x39, KeyMap.androidToVk(KeyEvent.KEYCODE_9))
    }

    @Test
    fun functionKeysMapToF1ThroughF12() {
        assertEquals(0x70, KeyMap.androidToVk(KeyEvent.KEYCODE_F1))
        assertEquals(0x7B, KeyMap.androidToVk(KeyEvent.KEYCODE_F12))
    }

    @Test
    fun editingAndWhitespaceKeys() {
        assertEquals(0x0D, KeyMap.androidToVk(KeyEvent.KEYCODE_ENTER))
        assertEquals(0x08, KeyMap.androidToVk(KeyEvent.KEYCODE_DEL))
        assertEquals(0x2E, KeyMap.androidToVk(KeyEvent.KEYCODE_FORWARD_DEL))
        assertEquals(0x09, KeyMap.androidToVk(KeyEvent.KEYCODE_TAB))
        assertEquals(0x20, KeyMap.androidToVk(KeyEvent.KEYCODE_SPACE))
        assertEquals(0x1B, KeyMap.androidToVk(KeyEvent.KEYCODE_ESCAPE))
    }

    @Test
    fun modifiersKeepTheirSide() {
        assertEquals(0xA0, KeyMap.androidToVk(KeyEvent.KEYCODE_SHIFT_LEFT))
        assertEquals(0xA1, KeyMap.androidToVk(KeyEvent.KEYCODE_SHIFT_RIGHT))
        assertEquals(0xA2, KeyMap.androidToVk(KeyEvent.KEYCODE_CTRL_LEFT))
        assertEquals(0xA3, KeyMap.androidToVk(KeyEvent.KEYCODE_CTRL_RIGHT))
        assertEquals(0xA4, KeyMap.androidToVk(KeyEvent.KEYCODE_ALT_LEFT))
        assertEquals(0xA5, KeyMap.androidToVk(KeyEvent.KEYCODE_ALT_RIGHT))
        assertEquals(0x5B, KeyMap.androidToVk(KeyEvent.KEYCODE_META_LEFT))
    }

    @Test
    fun usLayoutPunctuationUsesTheOemKeys() {
        assertEquals(0xBA, KeyMap.androidToVk(KeyEvent.KEYCODE_SEMICOLON))
        assertEquals(0xBB, KeyMap.androidToVk(KeyEvent.KEYCODE_EQUALS))
        assertEquals(0xBC, KeyMap.androidToVk(KeyEvent.KEYCODE_COMMA))
        assertEquals(0xBD, KeyMap.androidToVk(KeyEvent.KEYCODE_MINUS))
        assertEquals(0xBE, KeyMap.androidToVk(KeyEvent.KEYCODE_PERIOD))
        assertEquals(0xBF, KeyMap.androidToVk(KeyEvent.KEYCODE_SLASH))
        assertEquals(0xC0, KeyMap.androidToVk(KeyEvent.KEYCODE_GRAVE))
        assertEquals(0xDB, KeyMap.androidToVk(KeyEvent.KEYCODE_LEFT_BRACKET))
        assertEquals(0xDC, KeyMap.androidToVk(KeyEvent.KEYCODE_BACKSLASH))
        assertEquals(0xDD, KeyMap.androidToVk(KeyEvent.KEYCODE_RIGHT_BRACKET))
        assertEquals(0xDE, KeyMap.androidToVk(KeyEvent.KEYCODE_APOSTROPHE))
    }

    @Test
    fun numpadKeys() {
        assertEquals(0x60, KeyMap.androidToVk(KeyEvent.KEYCODE_NUMPAD_0))
        assertEquals(0x69, KeyMap.androidToVk(KeyEvent.KEYCODE_NUMPAD_9))
        assertEquals(0x6A, KeyMap.androidToVk(KeyEvent.KEYCODE_NUMPAD_MULTIPLY))
        assertEquals(0x6B, KeyMap.androidToVk(KeyEvent.KEYCODE_NUMPAD_ADD))
        assertEquals(0x6D, KeyMap.androidToVk(KeyEvent.KEYCODE_NUMPAD_SUBTRACT))
        assertEquals(0x6E, KeyMap.androidToVk(KeyEvent.KEYCODE_NUMPAD_DOT))
        assertEquals(0x6F, KeyMap.androidToVk(KeyEvent.KEYCODE_NUMPAD_DIVIDE))
        assertEquals(0x0D, KeyMap.androidToVk(KeyEvent.KEYCODE_NUMPAD_ENTER))
    }

    @Test
    fun navigationKeysAreExtended() {
        val keys = mapOf(
            KeyEvent.KEYCODE_DPAD_LEFT to 0x25, KeyEvent.KEYCODE_DPAD_UP to 0x26,
            KeyEvent.KEYCODE_DPAD_RIGHT to 0x27, KeyEvent.KEYCODE_DPAD_DOWN to 0x28,
            KeyEvent.KEYCODE_PAGE_UP to 0x21, KeyEvent.KEYCODE_PAGE_DOWN to 0x22,
            KeyEvent.KEYCODE_MOVE_END to 0x23, KeyEvent.KEYCODE_MOVE_HOME to 0x24,
            KeyEvent.KEYCODE_INSERT to 0x2D, KeyEvent.KEYCODE_FORWARD_DEL to 0x2E,
        )
        for ((code, vk) in keys) {
            assertEquals(vk, KeyMap.androidToVk(code))
            assertTrue("keycode $code", KeyMap.isExtended(code))
        }
    }

    @Test
    fun theNumpadEnterIsExtendedButTheMainEnterIsNot() {
        assertTrue(KeyMap.isExtended(KeyEvent.KEYCODE_NUMPAD_ENTER))
        assertFalse(KeyMap.isExtended(KeyEvent.KEYCODE_ENTER))
        assertTrue(KeyMap.isExtended(KeyEvent.KEYCODE_CTRL_RIGHT))
        assertFalse(KeyMap.isExtended(KeyEvent.KEYCODE_CTRL_LEFT))
        assertTrue(KeyMap.isExtended(KeyEvent.KEYCODE_ALT_RIGHT))
        assertTrue(KeyMap.isExtended(KeyEvent.KEYCODE_NUMPAD_DIVIDE))
        assertFalse(KeyMap.isExtended(KeyEvent.KEYCODE_A))
    }

    @Test
    fun lockAndSystemKeys() {
        assertEquals(0x14, KeyMap.androidToVk(KeyEvent.KEYCODE_CAPS_LOCK))
        assertEquals(0x90, KeyMap.androidToVk(KeyEvent.KEYCODE_NUM_LOCK))
        assertTrue(KeyMap.isExtended(KeyEvent.KEYCODE_NUM_LOCK))
        assertEquals(0x91, KeyMap.androidToVk(KeyEvent.KEYCODE_SCROLL_LOCK))
        assertEquals(0x2C, KeyMap.androidToVk(KeyEvent.KEYCODE_SYSRQ))
        assertEquals(0x13, KeyMap.androidToVk(KeyEvent.KEYCODE_BREAK))
        assertEquals(0x5D, KeyMap.androidToVk(KeyEvent.KEYCODE_MENU))
    }

    @Test
    fun mediaKeysAreExtended() {
        assertEquals(0xB3, KeyMap.androidToVk(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        assertEquals(0xAD, KeyMap.androidToVk(KeyEvent.KEYCODE_VOLUME_MUTE))
        assertTrue(KeyMap.isExtended(KeyEvent.KEYCODE_MEDIA_NEXT))
    }

    @Test
    fun keysWithoutAWindowsEquivalentAreNull() {
        assertNull(KeyMap.androidToVk(KeyEvent.KEYCODE_BACK))
        assertNull(KeyMap.androidToVk(KeyEvent.KEYCODE_HOME))
        assertNull(KeyMap.androidToVk(KeyEvent.KEYCODE_UNKNOWN))
        assertNull(KeyMap.androidToVk(KeyEvent.KEYCODE_FUNCTION))
        assertFalse(KeyMap.isExtended(KeyEvent.KEYCODE_BACK))
    }
}
