package com.unrealvision.session

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import com.unrealvision.GlassesButtons
import com.unrealvision.Prefs
import com.unrealvision.a11y.VisionAccessibilityService
import com.unrealvision.adb.AccessLog
import com.unrealvision.core.glasses.ButtonEvent
import com.unrealvision.core.glasses.NrealProtocol
import com.unrealvision.core.input.Act
import com.unrealvision.core.input.ConnectedDevice
import com.unrealvision.core.input.DeviceList
import com.unrealvision.core.input.GamepadInput
import com.unrealvision.core.input.GetEventParser
import com.unrealvision.core.input.GlassesKeys
import com.unrealvision.core.input.InputNode
import com.unrealvision.core.input.IntentSink
import com.unrealvision.core.input.KeyboardShortcuts
import com.unrealvision.core.input.MouseBallistics
import com.unrealvision.core.input.MouseInput
import com.unrealvision.core.input.NodeKind
import com.unrealvision.core.input.PointerArbiter
import com.unrealvision.core.input.PointerButton
import com.unrealvision.core.input.VolumeKeys
import com.unrealvision.privileged.IInputSink
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.privileged.PrivilegedService

/**
 * Everything with buttons that is not the phone: mice, gamepads, keyboards, the glasses' own
 * buttons and the volume keys. Each works as soon as it is there; what it means goes to the
 * [IntentSink], and there is no mode to choose.
 *
 * Mice and gamepads come from the helper, which reads them instead of Android. What it cannot
 * take (or all of them while it is away), touchpads and keyboards stay with Android and are seen
 * through the accessibility service, which is switched on here when one of them needs it.
 *
 * Lives on the main thread.
 */
class InputDevices(
    context: Context,
    private val prefs: Prefs,
    private val arbiter: PointerArbiter,
    private val sink: IntentSink,
    private val host: Host,
) : VisionAccessibilityService.Listener {

    interface Host {
        /** A computer's window is in use: it gets the keys that are not ours. */
        val remoteFocused: Boolean

        /** Hands one key of the keyboard to the computer. False when there is none to hand it to. */
        fun remoteKey(keyCode: Int, down: Boolean): Boolean

        /** The phone lies lit in the user's hand and is a touchpad. */
        val touchpadLit: Boolean

        /** Width of what the display shows, in pixels of the scene. */
        val viewWidth: Int

        /**
         * The pointer is on a screen the user looks at. One that only hides because nothing moved
         * it for a while counts as well: it comes back where it was.
         */
        val pointerInSight: Boolean

        /** Brings the pointer to the middle of what the user looks at. */
        fun fetchPointer()

        /** Told before anything of [source] moves the pointer. */
        fun pointedBy(source: PointerArbiter.Source)

        /** Shows a head pointer that rests. True when that was all there was to do. */
        fun wakePointer(): Boolean

        /** Lets go of whatever the pointer holds, without a click. */
        fun dropPress()

        fun haptic(strong: Boolean)

        /** The glasses' brightness buttons control now, or are for the brightness again. */
        fun onGlassesButtonsAct(act: Boolean)

        /** The accessibility service came or went; see [VisionAccessibilityService.instance]. */
        fun onAccessibilityChanged()

        /** [devices] is another list now. */
        fun onDevicesChanged()
    }

    private val app = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private val manager: InputManager? = app.getSystemService(InputManager::class.java)
    private val player = IntentPlayer(handler, sink)

    /** What is connected now, for the settings. */
    var devices: List<ConnectedDevice> = emptyList()
        private set

    /** There is a picture on the glasses to control. */
    private var live = false

    val hasMouse: Boolean get() = devices.any { it.kind == NodeKind.MOUSE || it.kind == NodeKind.TOUCHPAD }

    init {
        VisionAccessibilityService.listener = this
        PrivilegedClient.addListener { sync() }
    }

    // ------------------------------------------------------------ on and off

    /**
     * To be told whenever the session starts or ends, the glasses come or go, a setting changes
     * or the phone's touchpad lights up or goes dark. [live]: there is a picture to control.
     */
    fun sync(live: Boolean) {
        if (this.live != live) {
            this.live = live
            if (live) {
                manager?.registerInputDeviceListener(deviceListener, handler)
                refreshList()
            } else {
                manager?.unregisterInputDeviceListener(deviceListener)
                handler.removeCallbacks(refresh)
                letGo()
            }
        }
        sync()
    }

    private fun sync() {
        syncHelper()
        syncService()
        ballistics.speed = BASE_SPEED * prefs.pointerSpeed
        syncHands()
    }

    /** Nothing stays held when the picture goes. */
    private fun letGo() {
        player.stop()
        releaseFallbackMouse()
        releaseKeys()
    }

    /** Who has the pointer, and what the glasses' buttons are for, follows from what is there. */
    private fun syncHands() {
        // A gamepad that plays is in somebody's hands, too: a nod in a game is no click.
        arbiter.handDevice = live && (mice.isNotEmpty() || pads.isNotEmpty() || fallbackPointer || host.touchpadLit)
        val act = live && when (prefs.glassesButtons) {
            GlassesButtons.BRIGHTNESS -> false
            GlassesButtons.CONTROL -> true
            GlassesButtons.AUTO -> !arbiter.handDevice
        }
        if (act != glassesButtonsAct) {
            glassesButtonsAct = act
            host.onGlassesButtonsAct(act)
        }
    }

    // ------------------------------------------------------------ what is connected

    private var listed: List<DeviceList.Listed> = emptyList()
    private val refresh = Runnable { refreshList() }

    private val deviceListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) = changed()

        override fun onInputDeviceChanged(deviceId: Int) = changed()

        override fun onInputDeviceRemoved(deviceId: Int) {
            // It will not report the release of a button it went away with.
            if (deviceId == fallbackDevice) releaseFallbackMouse()
            changed()
        }

        private fun changed() {
            PrivilegedClient.call(Unit) { it.rescanInput() }
            handler.removeCallbacks(refresh)
            handler.postDelayed(refresh, SETTLE_MS)
        }
    }

    /** Looks at what is connected while no session does so all the time. */
    fun look() {
        if (!live) refreshList()
    }

    private fun refreshList() {
        val keyboardBefore = hasKeyboard
        listed = InputDevice.getDeviceIds().toList().mapNotNull { InputDevice.getDevice(it) }
            .filter { it.isExternal && !it.isVirtual && it.isEnabled }
            .map {
                DeviceList.Listed(
                    it.name, it.vendorId, it.productId, it.sources,
                    letters = it.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC,
                )
            }
        if (keyboardBefore && !hasKeyboard) releaseKeyboard()
        listChanged()
    }

    private fun listChanged() {
        val taken = mice.values.map { it.node } + pads.values.map { it.node }
        val before = devices
        devices = DeviceList.of(listed, taken)
        syncService()
        syncHands()
        if (devices != before) host.onDevicesChanged()
    }

    private val hasKeyboard: Boolean get() = listed.any { it.letters }

    // ------------------------------------------------------------ mice and gamepads, from the helper

    private class Mouse(val node: InputNode, val input: MouseInput)

    private class Pad(val node: InputNode, val input: GamepadInput)

    private val ballistics = MouseBallistics()
    private val mice = HashMap<Int, Mouse>()
    private val pads = HashMap<Int, Pad>()
    private var receiver: Receiver? = null

    /** The helper that was asked last, and what for. */
    private var asked: IBinder? = null
    private var askedKinds = 0

    private fun syncHelper() {
        val service = PrivilegedClient.service?.takeIf { PrivilegedClient.isReady }
        val kinds = when {
            !live -> 0
            prefs.externalMouse -> PrivilegedService.INPUT_MICE or PrivilegedService.INPUT_GAMEPADS
            else -> PrivilegedService.INPUT_GAMEPADS
        }
        val binder = service?.asBinder()
        if (binder === asked && kinds == askedKinds) return
        asked = binder
        askedKinds = kinds
        // Whoever was heard until now is not any more, or will be announced again.
        forgetAll()
        receiver = null
        if (service == null) return
        val next = if (kinds == 0) null else Receiver()
        receiver = next
        PrivilegedClient.call(Unit) { it.readInput(next, kinds) }
    }

    /** What the helper reads; its calls come on binder threads, in order. */
    private inner class Receiver : IInputSink.Stub() {
        private var ids = IntArray(16)
        private var values = IntArray(16)

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            val caller = getCallingUid()
            if (caller != Process.SHELL_UID && caller != 0 && caller != Process.myUid()) {
                throw SecurityException("uid $caller is not the helper")
            }
            return super.onTransact(code, data, reply, flags)
        }

        private inline fun onMain(crossinline block: () -> Unit) {
            handler.post { if (receiver === this) block() }
        }

        override fun attached(node: Int, getevent: String, grabbed: Boolean) = onMain {
            GetEventParser.parse(getevent).firstOrNull()?.let { attach(node, it) }
        }

        override fun detached(node: Int) = onMain {
            forget(node)
            listChanged()
        }

        override fun dropped(node: Int) = onMain {
            mice[node]?.input?.release()
            pads[node]?.input?.release()
        }

        override fun frame(node: Int, timeNanos: Long, idsAndValues: IntArray) = onMain {
            val count = idsAndValues.size / 2
            if (count > ids.size) {
                ids = IntArray(count)
                values = IntArray(count)
            }
            for (i in 0 until count) {
                ids[i] = idsAndValues[2 * i]
                values[i] = idsAndValues[2 * i + 1]
            }
            mice[node]?.input?.onFrame(timeNanos, ids, values, count)
            pads[node]?.let {
                it.input.onFrame(ids, values, count)
                if (it.input.busy) startTicking()
            }
        }

        override fun journal(line: String) = AccessLog.add(line)
    }

    private fun attach(id: Int, node: InputNode) {
        // Attached again under the same number: only the grab changed, its state goes on.
        if (id in mice || id in pads) return
        when (node.kind) {
            NodeKind.MOUSE -> mice[id] = Mouse(node, MouseInput(node, ballistics, Hand(PointerArbiter.Source.MOUSE, id)))
            NodeKind.GAMEPAD -> pads[id] = Pad(node, GamepadInput(node, Hand(PointerArbiter.Source.GAMEPAD, id)))
            else -> return
        }
        listChanged()
    }

    private fun forget(id: Int) {
        mice.remove(id)?.input?.release()
        pads.remove(id)?.input?.release()
    }

    private fun forgetAll() {
        if (mice.isEmpty() && pads.isEmpty()) return
        for (id in mice.keys + pads.keys) forget(id)
        listChanged()
    }

    /** What a hand on a mouse or a gamepad wants, on its way to the session. */
    private inner class Hand(private val source: PointerArbiter.Source, private val id: Int) : IntentSink {
        private val isMouse = source == PointerArbiter.Source.MOUSE

        /** The pointer is this hand's now, also when it only presses or turns the wheel. */
        private fun take() {
            host.pointedBy(source)
            arbiter.moved(source, SystemClock.uptimeMillis())
        }

        override fun move(dx: Float, dy: Float) {
            if (arbiter.fetchPointer(SystemClock.uptimeMillis(), host.pointerInSight)) host.fetchPointer()
            take()
            sink.move(dx, dy)
        }

        override fun press(button: PointerButton) {
            if (isMouse && button == PointerButton.SECONDARY && prefs.mouseRightIsBack) {
                sink.act(Act.BACK)
                return
            }
            take()
            sink.press(button)
        }

        override fun release(button: PointerButton) = sink.release(button)

        override fun scroll(horizontal: Float, vertical: Float) {
            take()
            val sign = if (isMouse && prefs.mouseNaturalScroll) -1f else 1f
            sink.scroll(horizontal * sign, vertical * sign)
        }

        override fun act(act: Act, argument: Int) {
            if (act == Act.PAD_TO_APP) PrivilegedClient.call(Unit) { it.setNodeGrabbed(id, argument == 0) }
            sink.act(act, argument)
        }
    }

    // A stick that is held says nothing new, and the pointer has to go on moving all the same.
    private var ticking = false
    private var lastFrame = 0L
    private val frame = Choreographer.FrameCallback { tick(it) }

    private fun startTicking() {
        if (ticking) return
        ticking = true
        lastFrame = 0L
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun tick(frameNanos: Long) {
        val dt = if (lastFrame == 0L) FIRST_FRAME_SECONDS else ((frameNanos - lastFrame) / 1e9f).coerceIn(0.001f, 0.1f)
        lastFrame = frameNanos
        val width = host.viewWidth * prefs.pointerSpeed
        for (pad in pads.values.toList()) if (pad.input.busy) pad.input.tick(dt, width)
        ticking = pads.values.any { it.input.busy }
        if (ticking) Choreographer.getInstance().postFrameCallback(frame)
    }

    // ------------------------------------------------------------ mice and touchpads left to Android

    private val fallbackHand = Hand(PointerArbiter.Source.MOUSE, -1)
    private var fallbackButtons = 0

    /** The device that was last heard from, so that its going away can be told from another's. */
    private var fallbackDevice = -1

    /** A mouse or touchpad that can be used although the helper did not take it over. */
    private val fallbackPointer: Boolean
        get() = Build.VERSION.SDK_INT >= 34 && prefs.externalMouse && VisionAccessibilityService.instance != null &&
            devices.any { !it.taken && (it.kind == NodeKind.MOUSE || it.kind == NodeKind.TOUCHPAD) }

    override fun onMouse(event: MotionEvent) {
        if (!live || !prefs.externalMouse) return
        fallbackDevice = event.deviceId
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) {
            // The system took the gesture away. What is held is let go; a button that is still
            // down in fact only counts again once it was released and pressed anew.
            releaseFallbackMouse()
            fallbackButtons = event.buttonState
            return
        }

        // One report of the mouse arrives as several events (button, movement, wheel) that all
        // carry its movement; it is taken from the ones that are about movement only.
        if (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_HOVER_MOVE) {
            var dx = event.getAxisValue(MotionEvent.AXIS_RELATIVE_X)
            var dy = event.getAxisValue(MotionEvent.AXIS_RELATIVE_Y)
            for (i in 0 until event.historySize) {
                dx += event.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_X, i)
                dy += event.getHistoricalAxisValue(MotionEvent.AXIS_RELATIVE_Y, i)
            }
            // Android has accelerated it already.
            val gain = FALLBACK_GAIN * prefs.pointerSpeed
            if (dx != 0f || dy != 0f) fallbackHand.move(dx * gain, dy * gain)
        }

        val pressed = event.buttonState and fallbackButtons.inv()
        val released = fallbackButtons and event.buttonState.inv()
        fallbackButtons = event.buttonState
        // The side button for "back" is not handled here: the system turns it into a back key
        // of its own accord, and that key is not held back from the apps.
        for ((mask, button) in BUTTONS) {
            if (pressed and mask != 0) fallbackHand.press(button)
            if (released and mask != 0) fallbackHand.release(button)
        }

        if (action == MotionEvent.ACTION_SCROLL) {
            fallbackHand.scroll(-event.getAxisValue(MotionEvent.AXIS_HSCROLL), event.getAxisValue(MotionEvent.AXIS_VSCROLL))
        }
    }

    /** Lets go of what that mouse holds; its buttons count as up until they are pressed anew. */
    private fun releaseFallbackMouse() {
        for ((mask, button) in BUTTONS) if (fallbackButtons and mask != 0) fallbackHand.release(button)
        fallbackButtons = 0
    }

    // ------------------------------------------------------------ keys

    private val shortcuts = KeyboardShortcuts(sink)

    /** Keys the computer was told are down; it is told of their release wherever the focus is then. */
    private val remoteHeld = LinkedHashSet<Int>()

    private val volumeHold = Runnable { volume.held() }
    private val volume: VolumeKeys = VolumeKeys(sink, object : VolumeKeys.Host {
        override fun wakePointer(): Boolean = host.wakePointer().also { if (it) host.haptic(false) }

        override fun dropPress() = host.dropPress()

        override fun haptic(strong: Boolean) = host.haptic(strong)

        override fun waitForHold() {
            handler.postDelayed(volumeHold, VolumeKeys.HOLD_MS)
        }

        override fun cancelWait() = handler.removeCallbacks(volumeHold)
    })

    override fun onKey(event: KeyEvent): Boolean {
        val code = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        val repeat = event.repeatCount > 0
        if (code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN) {
            return volume.onKey(code == KeyEvent.KEYCODE_VOLUME_UP, down, repeat, live && prefs.volumeKeysAsButtons)
        }
        if (!live || !fromKeyboard(event)) return false
        val remote = host.remoteFocused
        if (shortcuts.onKey(code, event.metaState, down, repeat, remote)) return true
        if (down && remote && host.remoteKey(code, true)) {
            remoteHeld += code
            return true
        }
        if (!down && remoteHeld.remove(code)) {
            host.remoteKey(code, false)
            return true
        }
        return false
    }

    /** The phone's own buttons, gamepads and the side buttons of mice are none of our business here. */
    private fun fromKeyboard(event: KeyEvent): Boolean {
        val device = event.device ?: return false
        return device.isExternal && device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC
    }

    /** Forgets keys that are down: whoever reported them is gone, and so is their release. */
    private fun releaseKeys() {
        volume.release()
        releaseKeyboard()
    }

    private fun releaseKeyboard() {
        shortcuts.reset()
        for (code in remoteHeld) host.remoteKey(code, false)
        remoteHeld.clear()
    }

    // ------------------------------------------------------------ the glasses' own buttons

    private val glassesKeys = GlassesKeys()
    private var glassesButtonsAct = false
    private val buttonsSeen = HashSet<Pair<Int, Int>>()

    fun onGlassesButton(event: ButtonEvent) {
        // What a long press sends is written down nowhere.
        if (buttonsSeen.add(event.physical to event.virtual)) {
            AccessLog.add("кнопка очков: физическая ${event.physical}, значение ${event.virtual}, данные ${event.value}")
        }
        if (!glassesButtonsAct) return
        val up = when (event.virtual) {
            NrealProtocol.BUTTON_BRIGHTNESS_UP -> true
            NrealProtocol.BUTTON_BRIGHTNESS_DOWN -> false
            else -> return
        }
        val meaning = glassesKeys.onPress(up, SystemClock.uptimeMillis())
        host.haptic(false)
        when (meaning) {
            GlassesKeys.Meaning.CLICK -> if (!host.wakePointer()) player.click(PointerButton.PRIMARY)
            GlassesKeys.Meaning.BACK -> sink.act(Act.BACK)
            GlassesKeys.Meaning.CENTRE -> sink.act(Act.RECENTER)
        }
    }

    // ------------------------------------------------------------ the accessibility service

    /** It ran in this session, or was switched on for it: whoever switches it off now means it. */
    private var serviceTried = false

    override fun onAccessibilityChanged() {
        // Whatever it reported as held, the release will not be seen.
        releaseFallbackMouse()
        releaseKeys()
        sync()
        host.onAccessibilityChanged()
    }

    private fun syncService() {
        if (!live) serviceTried = false
        val service = VisionAccessibilityService.instance
        if (service != null) {
            if (live) serviceTried = true
            service.setKeyFilter(live)
            service.setMouseCapture(live && prefs.externalMouse)
            service.setTextInput(live && prefs.voice)
        } else if (live && !serviceTried && serviceNeeded) {
            serviceTried = true
            switchServiceOn()
        }
        val left = live && service == null && !serviceTried && leftToAndroid(NodeKind.MOUSE)
        if (!left) handler.removeCallbacks(mouseLeft) else if (!handler.hasCallbacks(mouseLeft)) handler.postDelayed(mouseLeft, TAKEOVER_MS)
    }

    /** The helper has had its time to take the mouse over and did not, or there is no helper. */
    private val mouseLeft = Runnable {
        serviceTried = true
        switchServiceOn()
    }

    private val serviceNeeded: Boolean
        get() = hasKeyboard || prefs.volumeKeysAsButtons || prefs.voice || leftToAndroid(NodeKind.TOUCHPAD)

    /** There is a device of this [kind] which only the service can bring to the glasses. */
    private fun leftToAndroid(kind: NodeKind): Boolean =
        Build.VERSION.SDK_INT >= 34 && prefs.externalMouse && devices.any { !it.taken && it.kind == kind }

    /** With the right the helper gave this app there is no need to send the user to the settings. */
    private fun switchServiceOn() {
        if (app.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return
        val ours = ComponentName(app, VisionAccessibilityService::class.java)
        try {
            if (ours in enabledServices()) return
            val before = Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            val list = if (before.isNullOrEmpty()) ours.flattenToString() else "$before:${ours.flattenToString()}"
            Settings.Secure.putString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, list)
            Settings.Secure.putInt(app.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        } catch (t: Throwable) {
            AccessLog.fail("включение службы для клавиатуры", t)
            return
        }
        handler.postDelayed({
            val works = VisionAccessibilityService.instance != null
            AccessLog.add(
                "служба для клавиатуры включена приложением: " +
                    if (works) "работает" else if (ours in enabledServices()) "включена, но не запустилась" else "телефон выключил её снова",
            )
        }, SERVICE_CHECK_MS)
    }

    private fun enabledServices(): List<ComponentName> =
        Settings.Secure.getString(app.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            .split(':').mapNotNull { ComponentName.unflattenFromString(it) }

    private companion object {
        /** Pixels for each count of a slowly moving mouse, at speed 1. */
        const val BASE_SPEED = 0.8f
        const val FALLBACK_GAIN = 1.25f
        const val FIRST_FRAME_SECONDS = 1f / 120
        const val SETTLE_MS = 300L
        const val SERVICE_CHECK_MS = 2500L

        /** Finding a mouse and taking it takes the helper less than a second; starting it, a few. */
        const val TAKEOVER_MS = 6000L

        val BUTTONS = listOf(
            MotionEvent.BUTTON_PRIMARY to PointerButton.PRIMARY,
            MotionEvent.BUTTON_SECONDARY to PointerButton.SECONDARY,
            MotionEvent.BUTTON_TERTIARY to PointerButton.MIDDLE,
        )
    }
}
