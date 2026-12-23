package com.unrealvision.session

import android.content.Context
import android.graphics.Bitmap
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.unrealvision.core.tracking.PoseRecenter
import com.unrealvision.core.tracking.Quat
import com.unrealvision.scene.VdWindow
import com.unrealvision.scene.WindowController
import com.unrealvision.stream.HostInfo
import com.unrealvision.stream.StreamRequest
import com.unrealvision.stream.StreamStats
import com.unrealvision.stream.UvLinkClient

/**
 * The computer's side of the app: one connection to an Unreal Vision host on a PC, shown either
 * as a window of the scene (the PC's screen) or over the whole glasses (SteamVR's picture).
 *
 * Pointer and keys over the PC's window go to the PC; in SteamVR mode the head's pose does.
 * Everything here runs on the main thread except the head samples.
 */
object PcLink : UvLinkClient.Listener, WindowController.RemoteHost, VisionSession.RemoteKeys {

    private lateinit var app: Context
    private var client: UvLinkClient? = null
    private val listeners = ArrayList<() -> Unit>()

    var state = UvLinkClient.State.IDLE
        private set
    var message: String? = null
        private set
    var host: HostInfo? = null
        private set
    var stats: StreamStats? = null
        private set

    /** The session streams SteamVR's picture rather than a screen. */
    var steamVr = false
        private set

    private var window: VdWindow? = null
    private var buttons = 0
    private var cursor: Bitmap? = null
    private var cursorHotX = 0
    private var cursorHotY = 0
    private val recenter = PoseRecenter()
    private val pose = Quat()
    private val rates = DoubleArray(3)

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
    }

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    val connected: Boolean
        get() = state == UvLinkClient.State.CONNECTING || state == UvLinkClient.State.STREAMING

    private fun client(): UvLinkClient = client ?: UvLinkClient(app, this).also { client = it }

    // ------------------------------------------------------------ actions

    /** Starts pairing with [target]; the PIN shown on the PC then goes to [submitPin]. */
    fun pair(target: HostInfo) {
        host = target
        client().pair(target, android.os.Build.MODEL ?: "Android")
    }

    fun submitPin(pin: String) = client().submitPin(pin)

    /** Shows [target]'s screen as a window of the scene. */
    fun connectDesktop(target: HostInfo) {
        val prefs = VisionSession.prefs
        disconnect()
        host = target
        steamVr = false
        prefs.pcLastHost = target.id
        val opened = VisionSession.openRemoteWindow(target.name, prefs.pcWidth, prefs.pcHeight)
        if (opened == null) {
            fail("Экран компьютера открывается в окне, а для окон нужен доступ. Настройте его на первой странице.")
            return
        }
        window = opened
        VisionSession.remoteKeys = this
        val request = StreamRequest(
            kind = 0,
            width = prefs.pcWidth,
            height = prefs.pcHeight,
            fps = prefs.pcFps,
            bitrateKbps = prefs.pcBitrateMbps * 1000,
            audio = prefs.pcAudio,
            display = if (prefs.pcDisplay == 2) 0 else prefs.pcDisplay,
            monitor = prefs.pcMonitor,
            makePrimary = prefs.pcDisplay == 2,
        )
        client().connect(target, request, opened.surface)
    }

    /** Uses the glasses as [target]'s SteamVR headset: its picture over both eyes, the head to the PC. */
    fun connectSteamVr(target: HostInfo) {
        val prefs = VisionSession.prefs
        disconnect()
        host = target
        steamVr = true
        prefs.pcLastHost = target.id
        recenter.recenter()
        VisionSession.setExternalImmersive({ context -> headsetView(context) }, stereo = true)
        VisionSession.extraHeadSink = SpaceController.HeadSink { raw, headRates, _, _, _, nanos -> sendPose(raw, headRates, nanos) }
        val request = StreamRequest(
            kind = 1,
            width = 3840,
            height = 1080,
            fps = if (prefs.refreshRate == 0) 60 else minOf(prefs.refreshRate, 90),
            bitrateKbps = prefs.pcBitrateMbps * 1000 * 3 / 2,
            audio = prefs.pcAudio,
            display = 0,
            monitor = 0,
            makePrimary = false,
        )
        client().connect(target, request, null)
    }

    /** Where SteamVR's picture goes now; the view of an earlier scene may only go away later. */
    private var headset: SurfaceHolder? = null

    /** The surface SteamVR's picture is decoded into, over both eyes of the glasses. */
    private fun headsetView(context: Context): SurfaceView {
        val view = SurfaceView(context)
        view.setZOrderOnTop(true)
        view.holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) {
                headset = holder
                client?.setSurface(holder.surface)
            }

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {}

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                if (headset !== holder) return
                headset = null
                client?.setSurface(null)
            }
        })
        return view
    }

    /** What is straight ahead now becomes the front for SteamVR. */
    fun recenterHeadset() = recenter.recenter()

    fun disconnect() {
        client?.disconnect()
        tearDown()
    }

    private fun tearDown() {
        VisionSession.extraHeadSink = null
        if (VisionSession.remoteKeys === this) VisionSession.remoteKeys = null
        VisionSession.remotePointerShown = false
        if (steamVr) VisionSession.setExternalImmersive(null, stereo = false)
        window?.let { if (!it.released) VisionSession.closeRemoteWindow(it) }
        window = null
        buttons = 0
        cursor = null
    }

    private fun fail(text: String) {
        state = UvLinkClient.State.ERROR
        message = text
        notifyListeners()
    }

    // ------------------------------------------------------------ the head, for SteamVR

    /** On the sensor's thread: the pose in OpenVR's space (y up, −z ahead), rates in that space. */
    private fun sendPose(raw: Quat, headRates: DoubleArray, nanos: Long) {
        val current = client ?: return
        recenter.apply(raw, pose)
        rates[0] = headRates[0]
        rates[1] = headRates[1]
        rates[2] = headRates[2]
        pose.rotate(rates)
        current.sendPose(
            pose.x.toFloat(), pose.y.toFloat(), pose.z.toFloat(), pose.w.toFloat(),
            rates[0].toFloat(), rates[1].toFloat(), rates[2].toFloat(), nanos,
        )
    }

    // ------------------------------------------------------------ UvLinkClient.Listener

    override fun onState(state: UvLinkClient.State, message: String?) {
        this.state = state
        this.message = message
        if (state == UvLinkClient.State.ERROR || state == UvLinkClient.State.IDLE) tearDown()
        notifyListeners()
    }

    override fun onVideoSize(width: Int, height: Int) {
        window?.let { VisionSession.setRemoteSize(it, width, height) }
    }

    override fun onCursorShape(bitmap: Bitmap, hotX: Int, hotY: Int) {
        cursor = bitmap
        cursorHotX = hotX
        cursorHotY = hotY
        val target = window ?: return
        VisionSession.remotePointerShown = true
        VisionSession.showRemoteCursorShape(target, bitmap, hotX, hotY)
    }

    override fun onCursorPos(x: Int, y: Int, visible: Boolean) {
        val target = window ?: return
        VisionSession.showRemoteCursorPosition(target, x, y, visible)
    }

    override fun onStats(stats: StreamStats) {
        this.stats = stats
        notifyListeners()
    }

    // ------------------------------------------------------------ WindowController.RemoteHost

    override fun onRemoteSurface(window: VdWindow, surface: Surface?) {
        if (window !== this.window) return
        client?.setSurface(surface)
        // A new view of the same window: show the pointer on it again.
        cursor?.let { if (surface != null) VisionSession.showRemoteCursorShape(window, it, cursorHotX, cursorHotY) }
    }

    override fun onRemoteClosed(window: VdWindow) {
        if (window !== this.window) return
        this.window = null
        disconnect()
    }

    override fun onRemotePointer(window: VdWindow, event: MotionEvent) {
        val current = client ?: return
        if (window !== this.window) return
        val x = event.x.toInt().coerceAtLeast(0)
        val y = event.y.toInt().coerceAtLeast(0)
        when (event.actionMasked) {
            MotionEvent.ACTION_SCROLL -> {
                current.sendMouseAbs(x, y)
                val vertical = (event.getAxisValue(MotionEvent.AXIS_VSCROLL) * WHEEL_NOTCH).toInt()
                val horizontal = (event.getAxisValue(MotionEvent.AXIS_HSCROLL) * WHEEL_NOTCH).toInt()
                if (vertical != 0 || horizontal != 0) current.sendWheel(vertical, horizontal)
                return
            }
            MotionEvent.ACTION_HOVER_EXIT -> return
        }
        current.sendMouseAbs(x, y)
        // Mouse-style events carry their buttons; touch-style ones press the left button.
        val wanted = if (event.isFromSource(android.view.InputDevice.SOURCE_MOUSE) || event.buttonState != 0) {
            event.buttonState
        } else {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_POINTER_DOWN -> MotionEvent.BUTTON_PRIMARY
                else -> 0
            }
        }
        val pressedNow = if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) 0 else wanted
        for ((mask, button) in BUTTONS) {
            val was = buttons and mask != 0
            val now = pressedNow and mask != 0
            if (was != now) current.sendButton(button, now)
        }
        buttons = pressedNow
    }

    // ------------------------------------------------------------ VisionSession.RemoteKeys

    override fun key(keyCode: Int) {
        press(keyCode, down = true)
        press(keyCode, down = false)
    }

    override fun press(keyCode: Int, down: Boolean): Boolean = client?.sendAndroidKey(keyCode, down) == true

    override fun text(value: String) {
        client?.sendText(value)
    }

    private fun notifyListeners() {
        for (listener in ArrayList(listeners)) listener()
    }

    private const val WHEEL_NOTCH = 120f
    private val BUTTONS = listOf(
        MotionEvent.BUTTON_PRIMARY to 1,
        MotionEvent.BUTTON_SECONDARY to 2,
        MotionEvent.BUTTON_TERTIARY to 3,
        MotionEvent.BUTTON_BACK to 4,
        MotionEvent.BUTTON_FORWARD to 5,
    )
}
