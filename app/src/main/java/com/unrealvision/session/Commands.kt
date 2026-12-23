package com.unrealvision.session

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent
import com.unrealvision.Prefs
import com.unrealvision.core.desk.Direction
import com.unrealvision.core.input.Act
import com.unrealvision.core.input.IntentSink
import com.unrealvision.core.input.Keys
import com.unrealvision.core.input.PointerButton
import com.unrealvision.input.CursorEngine
import com.unrealvision.scene.VdWindow
import com.unrealvision.scene.WindowController
import com.unrealvision.ui.AppRepository

/**
 * Carries out what mice, keyboards, gamepads, the glasses' buttons, the head and the voice ask for:
 * all of them speak the same few words, whichever is at hand.
 */
class Commands(
    context: Context,
    private val prefs: Prefs,
    private val windows: WindowController,
    private val desktop: Desktop,
    private val engine: CursorEngine,
    private val host: Host,
) : IntentSink {
    interface Host {
        val running: Boolean

        /** A hand was used: a click by letting the head rest is off. */
        fun onOtherInput()
        fun listen(on: Boolean)

        /** Sends [keyCode] with [meta] held to what is typed into now. */
        fun key(keyCode: Int, meta: Int = 0)
        fun switchLayout(back: Boolean)

        /** Something short to read on the glasses only. */
        fun say(text: String)
    }

    private val audio = context.applicationContext.getSystemService(AudioManager::class.java)

    override fun move(dx: Float, dy: Float) = engine.moveBy(dx, dy)

    override fun press(button: PointerButton) {
        if (button != PointerButton.PRIMARY) host.onOtherInput()
        engine.press(button)
    }

    override fun release(button: PointerButton) = engine.release(button)

    override fun scroll(horizontal: Float, vertical: Float) =
        engine.wheelNotches(horizontal, vertical, windows.physicalViewport.height * WHEEL_FRACTION * prefs.scrollSpeed)

    override fun act(act: Act, argument: Int) {
        if (!host.running) return
        host.onOtherInput()
        val window = windows.focused
        when (act) {
            Act.BACK -> VisionSession.goBack()
            Act.HOME -> VisionSession.goHome()
            Act.OVERVIEW -> VisionSession.showAppSwitcher()
            Act.WINDOW_STEP -> VisionSession.switchApp(argument)
            Act.SWITCH_STEP -> desktop.stepChoice(argument)
            Act.SWITCH_COMMIT -> desktop.commitChoice()
            Act.CLOSE_WINDOW -> window?.let { windows.close(it) }
            Act.SNAP -> window?.let { snap(it, argument) }
            Act.WINDOW_SIZE -> window?.let { size(it, argument) }
            Act.WINDOW_TO_SCREEN -> window?.let { desktop.toNextScreen(it, argument) }
            Act.LOOK -> desktop.look(argument)
            Act.ZOOM -> window?.let { zoom(it, argument) }
            Act.RECENTER -> VisionSession.recenterView()
            Act.DOCK_APP -> openFromDock(argument)
            Act.QUICK_PANEL -> desktop.toggleControls()
            Act.KEY -> if (argument == Keys.PLAY_PAUSE) playPause() else VisionSession.sendKey(argument)
            Act.LAYOUT_SWITCH -> host.switchLayout(back = argument < 0)
            Act.VOLUME -> changeVolume(argument)
            Act.LISTEN_START -> host.listen(true)
            Act.LISTEN_STOP -> host.listen(false)
            Act.PHONE_SCREEN -> VisionSession.toggleScreenOff()
            Act.PAD_TO_APP -> host.say(if (argument == 1) "Геймпад теперь у игры" else "Геймпад ведёт курсор")
        }
    }

    private fun snap(window: VdWindow, where: Int) = desktop.send(
        window,
        when (where) {
            -1 -> Direction.LEFT
            1 -> Direction.RIGHT
            2 -> Direction.UP
            else -> Direction.DOWN
        },
    )

    private fun size(window: VdWindow, to: Int) {
        when {
            to < 0 -> desktop.minimize(window)
            to > 0 -> if (!window.fills) desktop.toggleFill(window)
            window.screen != 0 -> windows.change { loosen(window) }
            window.fills -> desktop.toggleFill(window)
        }
    }

    /** A window by itself comes nearer or goes away; what lies on a screen makes its own text larger. */
    private fun zoom(window: VdWindow, direction: Int) {
        if (window.screen != 0) {
            host.key(if (direction > 0) Keys.EQUALS else Keys.MINUS, Keys.WITH_CTRL)
            return
        }
        val next = (window.zoom * if (direction > 0) ZOOM_STEP else 1 / ZOOM_STEP).coerceIn(0.5, 2.5)
        desktop.setSize(window, window.width, window.height, next)
    }

    /** By the order the dock shows. */
    private fun openFromDock(number: Int) {
        val (kept, others) = desktop.dock
        val app = kept.getOrNull(number - 1)
        if (app != null) {
            val window = windows.windows.firstOrNull { it.packageName == app }
            if (window != null) desktop.toggle(window) else AppRepository.find(app)?.let { VisionSession.launchApp(it) }
        } else {
            others.getOrNull(number - 1 - kept.size)?.let { desktop.toggle(it) }
        }
    }

    private fun playPause() {
        val audio = audio ?: return
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, Keys.PLAY_PAUSE))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, Keys.PLAY_PAUSE))
    }

    private fun changeVolume(step: Int) {
        val audio = audio ?: return
        val stream = AudioManager.STREAM_MUSIC
        val direction = if (step > 0) AudioManager.ADJUST_RAISE else if (step < 0) AudioManager.ADJUST_LOWER else AudioManager.ADJUST_TOGGLE_MUTE
        try {
            audio.adjustStreamVolume(stream, direction, 0)
        } catch (t: SecurityException) {
            // Do not disturb is on, and it is not for this app to end it.
            return
        }
        val percent = if (audio.isStreamMute(stream)) 0 else audio.getStreamVolume(stream) * 100 / audio.getStreamMaxVolume(stream).coerceAtLeast(1)
        host.say("Громкость $percent %")
    }

    private companion object {
        /** Part of the picture's height a finger swipes for one notch of a wheel. */
        const val WHEEL_FRACTION = 0.12f

        /** How much nearer one press brings a window. */
        const val ZOOM_STEP = 1.15
    }
}
