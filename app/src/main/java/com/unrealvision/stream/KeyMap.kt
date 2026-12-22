package com.unrealvision.stream

import android.view.KeyEvent

/**
 * Android key codes to Windows virtual keys, for the KEY message.
 *
 * Hardware keyboards report positions (the key labelled A on a US keyboard is `KEYCODE_A`
 * whatever the layout), and so do Windows virtual keys once the host turns them into scan codes;
 * so games get the right keys and the PC's own layout decides which letter is typed. Text from
 * the on-screen keyboard should go as TEXT instead.
 *
 * Volume and media keys are included: the caller decides whether the phone's own volume buttons
 * are forwarded (look at the event's source and device).
 */
object KeyMap {
    private val vk = HashMap<Int, Int>(160)
    private val extended = HashSet<Int>(48)

    init {
        for (i in 0..25) vk[KeyEvent.KEYCODE_A + i] = 0x41 + i
        for (i in 0..9) vk[KeyEvent.KEYCODE_0 + i] = 0x30 + i
        for (i in 0..11) vk[KeyEvent.KEYCODE_F1 + i] = 0x70 + i
        for (i in 0..9) vk[KeyEvent.KEYCODE_NUMPAD_0 + i] = 0x60 + i

        put(KeyEvent.KEYCODE_ENTER, 0x0D)
        put(KeyEvent.KEYCODE_NUMPAD_ENTER, 0x0D, ext = true)
        put(KeyEvent.KEYCODE_ESCAPE, 0x1B)
        put(KeyEvent.KEYCODE_DEL, 0x08)
        put(KeyEvent.KEYCODE_FORWARD_DEL, 0x2E, ext = true)
        put(KeyEvent.KEYCODE_TAB, 0x09)
        put(KeyEvent.KEYCODE_SPACE, 0x20)

        put(KeyEvent.KEYCODE_SHIFT_LEFT, 0xA0)
        put(KeyEvent.KEYCODE_SHIFT_RIGHT, 0xA1)
        put(KeyEvent.KEYCODE_CTRL_LEFT, 0xA2)
        put(KeyEvent.KEYCODE_CTRL_RIGHT, 0xA3, ext = true)
        put(KeyEvent.KEYCODE_ALT_LEFT, 0xA4)
        put(KeyEvent.KEYCODE_ALT_RIGHT, 0xA5, ext = true)
        put(KeyEvent.KEYCODE_META_LEFT, 0x5B, ext = true)
        put(KeyEvent.KEYCODE_META_RIGHT, 0x5C, ext = true)
        put(KeyEvent.KEYCODE_MENU, 0x5D, ext = true)
        put(KeyEvent.KEYCODE_CAPS_LOCK, 0x14)
        put(KeyEvent.KEYCODE_NUM_LOCK, 0x90, ext = true)
        put(KeyEvent.KEYCODE_SCROLL_LOCK, 0x91)
        put(KeyEvent.KEYCODE_SYSRQ, 0x2C, ext = true)
        put(KeyEvent.KEYCODE_BREAK, 0x13)

        put(KeyEvent.KEYCODE_DPAD_LEFT, 0x25, ext = true)
        put(KeyEvent.KEYCODE_DPAD_UP, 0x26, ext = true)
        put(KeyEvent.KEYCODE_DPAD_RIGHT, 0x27, ext = true)
        put(KeyEvent.KEYCODE_DPAD_DOWN, 0x28, ext = true)
        put(KeyEvent.KEYCODE_PAGE_UP, 0x21, ext = true)
        put(KeyEvent.KEYCODE_PAGE_DOWN, 0x22, ext = true)
        put(KeyEvent.KEYCODE_MOVE_END, 0x23, ext = true)
        put(KeyEvent.KEYCODE_MOVE_HOME, 0x24, ext = true)
        put(KeyEvent.KEYCODE_INSERT, 0x2D, ext = true)

        // US layout positions of the punctuation keys.
        put(KeyEvent.KEYCODE_SEMICOLON, 0xBA)
        put(KeyEvent.KEYCODE_EQUALS, 0xBB)
        put(KeyEvent.KEYCODE_COMMA, 0xBC)
        put(KeyEvent.KEYCODE_MINUS, 0xBD)
        put(KeyEvent.KEYCODE_PERIOD, 0xBE)
        put(KeyEvent.KEYCODE_SLASH, 0xBF)
        put(KeyEvent.KEYCODE_GRAVE, 0xC0)
        put(KeyEvent.KEYCODE_LEFT_BRACKET, 0xDB)
        put(KeyEvent.KEYCODE_BACKSLASH, 0xDC)
        put(KeyEvent.KEYCODE_RIGHT_BRACKET, 0xDD)
        put(KeyEvent.KEYCODE_APOSTROPHE, 0xDE)

        put(KeyEvent.KEYCODE_NUMPAD_MULTIPLY, 0x6A)
        put(KeyEvent.KEYCODE_NUMPAD_ADD, 0x6B)
        put(KeyEvent.KEYCODE_NUMPAD_COMMA, 0x6C)
        put(KeyEvent.KEYCODE_NUMPAD_SUBTRACT, 0x6D)
        put(KeyEvent.KEYCODE_NUMPAD_DOT, 0x6E)
        put(KeyEvent.KEYCODE_NUMPAD_DIVIDE, 0x6F, ext = true)

        put(KeyEvent.KEYCODE_VOLUME_MUTE, 0xAD, ext = true)
        put(KeyEvent.KEYCODE_VOLUME_DOWN, 0xAE, ext = true)
        put(KeyEvent.KEYCODE_VOLUME_UP, 0xAF, ext = true)
        put(KeyEvent.KEYCODE_MEDIA_NEXT, 0xB0, ext = true)
        put(KeyEvent.KEYCODE_MEDIA_PREVIOUS, 0xB1, ext = true)
        put(KeyEvent.KEYCODE_MEDIA_STOP, 0xB2, ext = true)
        put(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0xB3, ext = true)
    }

    private fun put(keyCode: Int, virtualKey: Int, ext: Boolean = false) {
        vk[keyCode] = virtualKey
        if (ext) extended.add(keyCode)
    }

    /** The Windows virtual key for an Android key code, or null when there is none. */
    fun androidToVk(keyCode: Int): Int? = vk[keyCode]

    /** Whether Windows needs the extended-key flag for this key (right Ctrl, arrows, numpad Enter...). */
    fun isExtended(keyCode: Int): Boolean = keyCode in extended
}
