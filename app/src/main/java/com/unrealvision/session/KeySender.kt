package com.unrealvision.session

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import com.unrealvision.a11y.VisionAccessibilityService
import com.unrealvision.adb.AccessLog
import com.unrealvision.core.input.Keys
import com.unrealvision.privileged.IPrivilegedService
import com.unrealvision.privileged.PrivilegedClient

/**
 * Keys and text for the apps in the windows, and the focus they need: Android sends what is typed
 * to one display only, so that one has to be the display of the window in use.
 *
 * The calls wait for Android's window manager and for each other, never for the slow calls of
 * [PrivilegedClient] (starting apps, creating displays), and never on the main thread.
 */
class KeySender(context: Context) {
    private val app = context.applicationContext
    private val thread = HandlerThread("keys").apply { start() }
    private val handler = Handler(thread.looper)

    @Volatile private var followed = NOWHERE
    private val focus = Runnable {
        val display = followed
        if (display != NOWHERE) call { it.focusDisplay(display) }
    }
    private var checked = false
    private val check = Runnable { checkFocus() }

    private inline fun call(block: (IPrivilegedService) -> Unit) = PrivilegedClient.call(Unit) { block(it) }

    /**
     * The window in use is on [displayId] now: what is typed goes there. Going through the windows
     * quickly only ends at the last one.
     */
    fun follow(displayId: Int) {
        if (!PrivilegedClient.isReady || displayId < 0) return
        followed = displayId
        handler.removeCallbacks(focus)
        handler.postDelayed(focus, SETTLE_MS)
        if (checked) return
        checked = true
        handler.postDelayed(check, CHECK_MS)
    }

    /** Whether the focus went where it was sent can only be read from Android's own report. */
    private fun checkFocus() = PrivilegedClient.async("", { it.exec("dumpsys input | grep -i -m 1 FocusedDisplayId") }) { report ->
        AccessLog.add("клавиатура: окно на дисплее $followed, Android отвечает «${report.trim().ifEmpty { "ничего" }}»")
    }

    /** Presses and lets go of [keyCode], with [metaState] held, on [displayId]. */
    fun key(displayId: Int, keyCode: Int, metaState: Int = 0) {
        handler.post {
            val now = SystemClock.uptimeMillis()
            fun event(action: Int) = KeyEvent(
                now, now, action, keyCode, 0, metaState, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD,
            )
            call {
                it.focusDisplay(displayId)
                it.injectKey(event(KeyEvent.ACTION_DOWN), displayId)
                it.injectKey(event(KeyEvent.ACTION_UP), displayId)
            }
        }
    }

    /** The next layout of the keyboard, or the one before. */
    fun switchLayout(displayId: Int, back: Boolean) = key(displayId, Keys.LANGUAGE_SWITCH, if (back) KeyEvent.META_SHIFT_ON else 0)

    /**
     * Puts [text] into the field that has the focus on [displayId]. False when none has, as far
     * as that can be known: before Android 13 it cannot, and the text is pasted on trust.
     */
    fun type(displayId: Int, text: String): Boolean {
        val service = VisionAccessibilityService.instance
        if (service != null && service.canType) return service.commit(text)
        if (!PrivilegedClient.isReady) return false
        val clipboard = app.getSystemService(ClipboardManager::class.java) ?: return false
        clipboard.setPrimaryClip(ClipData.newPlainText("", text))
        key(displayId, KeyEvent.KEYCODE_PASTE)
        return true
    }

    /**
     * What is being typed on the phone, passed on while it is typed: [erase] characters go, then
     * [add] comes. Since Android 14 a window's display keeps a focus of its own ([ownFocus]), so the
     * phone's keyboard stays with the phone's field meanwhile. Letters a keyboard has are typed,
     * others are pasted.
     */
    fun edit(displayId: Int, erase: Int, add: String, ownFocus: Boolean) {
        handler.post {
            call { service ->
                fun press(code: Int) {
                    val now = SystemClock.uptimeMillis()
                    for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                        service.injectKey(KeyEvent(now, now, action, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD), displayId)
                    }
                }
                if (!ownFocus || Build.VERSION.SDK_INT < 34) service.focusDisplay(displayId)
                repeat(erase) { press(KeyEvent.KEYCODE_DEL) }
                val strokes = if (add.isEmpty()) null else KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(add.toCharArray())
                if (strokes != null) {
                    for (stroke in strokes) service.injectKey(stroke, displayId)
                } else if (add.isNotEmpty()) {
                    app.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", add))
                    press(KeyEvent.KEYCODE_PASTE)
                    // The app reads it when it gets to the key; the next word must not be there yet.
                    Thread.sleep(PASTE_MS)
                }
            }
        }
    }

    /** The session ends: nothing is to be typed into any more. */
    fun stop() {
        followed = NOWHERE
        handler.removeCallbacks(focus)
        handler.removeCallbacks(check)
        checked = false
    }

    private companion object {
        const val NOWHERE = -1
        const val SETTLE_MS = 50L
        const val CHECK_MS = 1500L
        const val PASTE_MS = 80L
    }
}
