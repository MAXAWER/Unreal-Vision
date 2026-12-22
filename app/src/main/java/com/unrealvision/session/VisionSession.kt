package com.unrealvision.session

import android.app.Activity
import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Choreographer
import android.view.Display
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import com.unrealvision.ControlMode
import com.unrealvision.DockMode
import com.unrealvision.DwellScope
import com.unrealvision.GlassesButtons
import com.unrealvision.PinnedEye
import com.unrealvision.Prefs
import com.unrealvision.Stabilization
import com.unrealvision.WindowMode
import com.unrealvision.a11y.VisionAccessibilityService
import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import com.unrealvision.core.display.ModeInfo
import com.unrealvision.core.display.ModePicker
import com.unrealvision.core.glasses.ButtonEvent
import com.unrealvision.core.glasses.GlassesDisplayMode
import com.unrealvision.core.layout.SceneLayout
import com.unrealvision.core.layout.Video3d
import com.unrealvision.core.workspace.WindowPhase
import com.unrealvision.glasses.NrealAirUsb
import com.unrealvision.input.AirMouseController
import com.unrealvision.input.CursorEngine
import com.unrealvision.input.EventDispatcher
import com.unrealvision.input.MotionEventTarget
import com.unrealvision.input.PointerTarget
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.scene.FocusActivity
import com.unrealvision.scene.GlassesActivity
import com.unrealvision.scene.GlassesPresentation
import com.unrealvision.scene.GlassesScene
import com.unrealvision.scene.OverlayCursor
import com.unrealvision.scene.SceneHost
import com.unrealvision.scene.VdWindow
import com.unrealvision.scene.WindowController
import com.unrealvision.ui.AppEntry
import com.unrealvision.ui.AppRepository
import com.unrealvision.shell.HomeView
import java.lang.ref.WeakReference
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The one place that knows the whole picture: which display is the glasses, what mode they are
 * in, where the cursor's input goes, and how to start, steer and stop everything.
 *
 * All of it lives on the main thread.
 */
object VisionSession : CursorEngine.Host, WindowController.Listener, NrealAirUsb.Listener,
    DisplayManager.DisplayListener {

    private const val TAG = "UnrealVision"

    lateinit var prefs: Prefs
        private set
    lateinit var usb: NrealAirUsb
        private set
    lateinit var engine: CursorEngine
        private set
    lateinit var windows: WindowController
        private set
    lateinit var airMouse: AirMouseController
        private set
    lateinit var space: SpaceController
        private set
    lateinit var handsFree: HandsFree
        private set
    lateinit var desktop: Desktop
        private set
    lateinit var keeper: WorkspaceKeeper
        private set

    private lateinit var app: Context
    private lateinit var displayManager: DisplayManager
    private val handler = Handler(Looper.getMainLooper())
    private val listeners = ArrayList<() -> Unit>()

    /** The glasses' display, or null while they are not connected. */
    var glassesDisplay: Display? = null
        private set
    var displaySize = Size(0, 0)
        private set
    var displayRefreshRate = 0f
        private set

    /** True between [start] and [stop]. */
    var active = false
        private set

    /** The user asked for the phone's screen to be dark. */
    var screenOff = false
        private set

    /** The dark screen is faked with a black window, because the panel cannot be powered off. */
    var softBlackout = false
        private set

    private var scene: GlassesScene? = null
    private var sceneHost: SceneHost? = null
    private var sceneFront = false
    private var presentationFallback = false
    private var overlay: OverlayCursor? = null
    private var phoneActivity = WeakReference<Activity>(null)

    private var sceneTarget: MotionEventTarget? = null
    private var sceneTargetOwner: GlassesScene? = null
    private var nativeTarget: MotionEventTarget? = null
    private var nativeTargetDisplay = -1
    private var gestureTarget: PointerTarget? = null
    private var gestureTargetKey: Any? = null

    private var appliedUserMode: String? = null
    private var appliedDensity: String? = null
    private var appliedKeyboardOnPhone: Boolean? = null
    private var appliedUiDensity = 0f
    private var sceneCheck: Runnable? = null
    private var usbPermissionAsked = false
    private val panelRestore = Runnable { if (glassesDisplay == null) setScreenOff(false) }

    /** The display mode the glasses are being asked for, and the one they last turned down. */
    private var pendingGlassesMode: GlassesDisplayMode? = null
    private var rejectedGlassesMode: GlassesDisplayMode? = null

    // The frame ticker behind the screen in space, the head pointer and dwell clicks.
    private var ticking = false
    private var lastFrameNanos = 0L
    private val frameCallback = Choreographer.FrameCallback { onFrame(it) }

    /** The head's pose is known, give or take a short gap in the stream of samples. */
    var headTracked = false
        private set
    private var headSeenAt = 0L

    /** The scene or the overlay the dock was last drawn on. */
    private var dockSurface: Any? = null
    private val dockRedraw = Runnable { updateCursor() }

    /** The phone is put away: its proximity sensor is covered, so touches on it are not meant. */
    var pocketLocked = false
        private set
    private var sensors: SensorManager? = null
    private var proximityOn = false
    private val pocketGate = com.unrealvision.core.input.PocketGate()
    private val pocketEngage = Runnable {
        if (proximityOn) setPocketLocked(pocketGate.covered)
    }

    /** An external mouse was used in this session. */
    private var mouseUsed = false
    private var mouseButtons = 0

    /** The mouse that was last heard from, so that its going away can be told from another's. */
    private var mouseDevice = -1
    private var mouseWatched = false
    private val mouseWatcher = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) {}

        override fun onInputDeviceChanged(deviceId: Int) {}

        override fun onInputDeviceRemoved(deviceId: Int) {
            // It will not report the release of a button it went away with.
            if (deviceId == mouseDevice) releaseMouse()
        }
    }

    // Volume keys as buttons. A key that was taken from the system when it went down is taken
    // when it comes up as well, and one that was left to the system is left to it throughout.
    private var volumeUpTaken = false
    private var volumeDownTaken = false

    /** Volume up is holding the pointer's button down. */
    private var volumeUpHeld = false

    /** Volume down has done its part for this press (or is not down). */
    private var volumeDownUsed = true
    private val volumeDownHold = Runnable {
        volumeDownUsed = true
        haptic(true)
        handsFree.onOtherInput()
        goHome()
    }

    private var overlayRetryAt = 0L
    private var sceneRecoverCount = 0
    private var sceneRecoverSince = 0L
    private val sceneRecover = Runnable { if (active && scene == null && glassesDisplay != null) showScene() }

    fun init(context: Context) {
        if (::app.isInitialized) return
        app = context.applicationContext
        prefs = Prefs(app)
        usb = NrealAirUsb(app)
        usb.listener = this
        engine = CursorEngine(prefs, this)
        windows = WindowController(prefs)
        windows.listener = this
        airMouse = AirMouseController(app, prefs, usb, engine)
        space = SpaceController(prefs, usb)
        com.unrealvision.vr.VrPlayback.onChanged = { onVrChanged() }
        PcLink.init(context)
        windows.remoteHost = PcLink
        desktop = Desktop(prefs, windows, space, engine, desktopHost)
        windows.onSpaceChanged = { before, _ -> desktop.onSpaceChanged(before) }
        keeper = WorkspaceKeeper(app, prefs, windows, keeperSession)
        handsFree = HandsFree(engine, handsFreeActions)
        sensors = app.getSystemService(SensorManager::class.java)
        displayManager = app.getSystemService(DisplayManager::class.java)
        displayManager.registerDisplayListener(this, handler)

        // Keeps the launcher's app list in step with what is installed.
        val packages = IntentFilter()
        packages.addAction(Intent.ACTION_PACKAGE_ADDED)
        packages.addAction(Intent.ACTION_PACKAGE_REMOVED)
        packages.addAction(Intent.ACTION_PACKAGE_CHANGED)
        packages.addDataScheme("package")
        val packagesChanged = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                AppRepository.invalidate()
                notifyChanged()
            }
        }
        if (Build.VERSION.SDK_INT >= 33) {
            app.registerReceiver(packagesChanged, packages, Context.RECEIVER_NOT_EXPORTED)
        } else {
            app.registerReceiver(packagesChanged, packages)
        }

        PrivilegedClient.init(app)
        PrivilegedClient.addListener { onPrivilegesChanged() }
        prefs.addListener { applySettings() }
        engine.applySettings()
        airMouse.applySettings()
        refreshDisplay()
        ready = true
    }

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun notifyChanged() {
        for (listener in ArrayList(listeners)) listener()
        scene?.syncHome()
    }

    // ------------------------------------------------------------ lifecycle

    /** Starts the session, or makes sure a running one is still showing on the glasses. */
    fun start() {
        val fresh = !active
        if (fresh) {
            active = true
            prefs.sessionWanted = true
            keeper.begin()
            VisionService.start(app)
            // After a reboot the helper process has to be started again; rate limited inside.
            PrivilegedClient.ensureStarted()
        }
        refreshDisplay()
        if (usb.isPresent && !usb.isConnected) {
            if (usb.hasPermission()) {
                usb.connect()
            } else if (!usbPermissionAsked) {
                usbPermissionAsked = true
                usb.requestPermission()
            }
        }
        if (fresh) {
            applyGlassesTiming()
            applyNativeDensity()
            applyNativeImePolicy()
            desktop.pointAtFront()
        }
        syncHelpers()
        // Only a missing scene is (re)created here: a running app on the glasses stays in front.
        if (scene == null) showScene()
        notifyChanged()
    }

    /** False while the app comes up: glasses that were there already did not just arrive. */
    private var ready = false
    private var pluggedUntil = 0L
    private var stoppedAt = -STOP_QUIET_MS

    /** Android says the glasses were plugged in; their display follows within seconds. */
    fun onGlassesPlugged() {
        pluggedUntil = SystemClock.uptimeMillis() + PLUG_WAIT_MS
        autoStart()
    }

    /** The glasses were plugged in while nothing ran. */
    private fun autoStart() {
        // Any other monitor or a cast must not be taken for them.
        if (active || glassesDisplay == null || !usb.isPresent || !prefs.autoStart) return
        // Going back from 3D to 2D as a session ends looks like plugging them in again.
        if (SystemClock.uptimeMillis() - stoppedAt < STOP_QUIET_MS) return
        Log.i(TAG, "glasses plugged in, starting by itself")
        start()
    }

    /** Goes on where a session was cut off, not ended: the process died, or the phone restarted. */
    fun resumeIfWanted() {
        if (active || !prefs.sessionWanted) return
        if (glassesDisplay == null && !usb.isPresent) return
        Log.i(TAG, "resuming the session that was cut off")
        start()
    }

    private val keeperSession = object : WorkspaceKeeper.Session {
        override val showing: Boolean get() = active && glassesDisplay != null && scene != null

        override fun distanceTo(window: VdWindow): Double {
            val plane = windows.desk.planeOf(window)
            return if (plane >= 0) windows.space.relativeYaw(plane) else FAR_AWAY
        }

        override fun inView(window: VdWindow): Boolean = !window.minimized && kotlin.math.abs(distanceTo(window)) < IN_VIEW

        override fun pictureOf(window: VdWindow) = scene?.pictureOf(window)

        override fun onPutBack() {
            if (windows.windows.isNotEmpty() || windows.desk.screens.isNotEmpty()) desktop.showHome(windows.windows.all { it.minimized })
            desktop.pointAtFront()
        }

        override fun say(text: String) = showMessage(text)
    }

    /** Keeps how the windows look and where they are, before their pictures go away. */
    private fun keepDesktop() {
        for (window in windows.windows) keeper.keepPicture(window)
        keeper.flush()
    }

    /** The desktop goes away for a while: the user is done, but nothing is thrown away. */
    fun stop() {
        if (!active) return
        keepDesktop()
        setScreenOff(false)
        prefs.sessionWanted = false
        stoppedAt = SystemClock.uptimeMillis()
        keeper.end()
        active = false
        handler.removeCallbacks(panelRestore)
        handler.removeCallbacks(sceneRecover)
        cancelSceneCheck()
        handler.removeCallbacks(volumeDownHold)
        volumeUpHeld = false
        volumeDownUsed = true
        mouseUsed = false
        handsFree.release()
        syncHelpers()
        engine.cancelGestures()
        engine.hide()
        windows.leaveAll()
        val closeApps = prefs.closeAppsWithWindow
        PrivilegedClient.async(Unit, {
            it.keepSession(false, PARK_SECONDS, closeApps)
            it.parkVirtualDisplays()
        })
        sceneHost?.close()
        removeOverlay()
        resetDisplayOverrides()
        usb.disconnect()
        VisionService.stop(app)
        notifyChanged()
    }

    /** The phone-side activity that is currently visible; used to start other activities. */
    fun setPhoneActivity(activity: Activity?) {
        phoneActivity = WeakReference(activity)
    }

    // ------------------------------------------------------------ the glasses' display

    fun isGlassesDisplay(display: Display?): Boolean =
        display != null && display.displayId == glassesDisplay?.displayId

    override fun onDisplayAdded(displayId: Int) = refreshDisplay()

    override fun onDisplayRemoved(displayId: Int) = refreshDisplay()

    override fun onDisplayChanged(displayId: Int) {
        if (displayId == glassesDisplay?.displayId) refreshDisplay()
    }

    fun onSceneConfigurationChanged() = refreshDisplay()

    private fun findGlassesDisplay(): Display? {
        fun usable(display: Display): Boolean =
            display.displayId != Display.DEFAULT_DISPLAY &&
                !display.name.orEmpty().startsWith(WindowController.DISPLAY_NAME_PREFIX) &&
                display.flags and Display.FLAG_PRIVATE == 0

        val presentation = displayManager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)
        presentation.firstOrNull { usable(it) }?.let { return it }
        return displayManager.displays.firstOrNull { usable(it) }
    }

    private fun refreshDisplay() {
        val previous = glassesDisplay
        val found = findGlassesDisplay()
        glassesDisplay = found
        if (found == null) {
            if (previous != null) {
                onGlassesGone()
                syncHelpers()
                notifyChanged()
            }
            return
        }
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        found.getRealMetrics(metrics)
        val size = Size(metrics.widthPixels, metrics.heightPixels)
        val rate = found.refreshRate
        val newDisplay = previous?.displayId != found.displayId
        val resized = size != displaySize
        // Display events also arrive for every virtual display that comes and goes.
        if (!newDisplay && !resized && rate == displayRefreshRate) return
        displaySize = size
        displayRefreshRate = rate
        handler.removeCallbacks(panelRestore)
        if (newDisplay || resized) {
            windows.setDisplaySize(eyeSize)
            syncUiDensity()
            windows.relayout()
            syncSpace()
        }

        if (newDisplay) {
            Log.i(TAG, "glasses display ${found.displayId}: $displaySize @ $displayRefreshRate Hz")
            engine.cancelGestures()
            removeOverlay()
            overlayRetryAt = 0L
            appliedUserMode = null
            appliedDensity = null
            desktop.pointAtFront()
            if (!active && (ready || SystemClock.uptimeMillis() < pluggedUntil)) handler.post { autoStart() }
            if (active) {
                if (usb.hasPermission()) usb.connect()
                applyNativeDensity()
                applyNativeImePolicy()
                // A scene that outlived the previous display sits on the phone now; starting the
                // activity again moves it over. One that is already closing is replaced later.
                if (scene != null && !presentationFallback) startGlassesActivity(found) else showScene()
            }
        }
        engine.clampToBounds()
        applyAndroidRefreshRate()
        if (newDisplay || resized) scene?.rebuild()
        syncStereo()
        syncVr()
        syncHelpers()
        updateCursor()
        notifyChanged()
    }

    // ------------------------------------------------------------ depth and 3D

    /** The glasses show two eyes' pictures side by side. */
    private val sideBySide: Boolean get() = SceneLayout.isSideBySide(displaySize)

    /** One eye's picture. */
    private val eyeSize: Size get() = if (sideBySide) Size(displaySize.width / 2, displaySize.height) else displaySize

    /** Some window is there for one eye only. */
    private val oneEyed: Boolean get() = prefs.pinnedEye != PinnedEye.BOTH && windows.windows.any { it.pinned && !it.minimized }

    /** The glasses should be in side-by-side mode: for depth, a 3D video or a window for one eye. */
    private val stereoTimingWanted: Boolean get() = (prefs.stereoWanted || oneEyed) && !appInFront

    /** Something else (an app shown directly) has been in front of the scene for a while. */
    private var appInFront = false

    /** Tells the scene what the glasses can show: two eyes' pictures, and a 3D video's halves. */
    private fun syncStereo() {
        val current = scene ?: return
        current.stereoFrame?.stereo = sideBySide
        current.setVideo(prefs.video3d, prefs.video3dSwap)
    }

    // ------------------------------------------------------------ the VR player

    private var vrView: com.unrealvision.vr.VrView? = null
    private var vrViewScene: GlassesScene? = null
    private val vrPose = com.unrealvision.core.tracking.Quat()

    /** Something plays in the VR player and the glasses can show it. */
    private val vrActive: Boolean
        get() = com.unrealvision.vr.VrPlayback.active && active && glassesDisplay != null

    private fun onVrChanged() {
        if (!::app.isInitialized) return
        if (com.unrealvision.vr.VrPlayback.active && !active) {
            toast("Запустите вывод на очки, чтобы смотреть в VR-плеере")
        }
        syncVr()
        applyGlassesTiming()
        syncSpace()
        notifyChanged()
    }

    /**
     * Makes the view of a picture of someone else's over the whole display (SteamVR's) for the
     * current scene; the scene can be replaced (switching the glasses to 3D does that), and the
     * view is made again for the new one.
     */
    private var externalImmersive: ((Context) -> android.view.View)? = null
    private var externalView: android.view.View? = null
    private var externalViewScene: GlassesScene? = null
    private var externalStereo = false

    /** Shows what [factory] makes over both eyes in place of the scene, or the scene again with null. */
    fun setExternalImmersive(factory: ((Context) -> android.view.View)?, stereo: Boolean) {
        if (factory != null && com.unrealvision.vr.VrPlayback.active) com.unrealvision.vr.VrPlayback.close()
        externalImmersive = factory
        externalView = null
        externalViewScene = null
        externalStereo = factory != null && stereo
        syncVr()
        applyGlassesTiming()
    }

    /** The context of the glasses' scene, for views that are to be shown there. */
    fun sceneContext(): Context? = scene?.context

    // ------------------------------------------------------------ a computer's window

    /** Opens a window for a computer's screen, bringing the scene forward; null where none can be. */
    fun openRemoteWindow(title: String, width: Int, height: Int): VdWindow? {
        if (!active || glassesDisplay == null) return null
        val window = windows.openRemote(title, width, height, desktop.lookYaw) ?: return null
        desktop.activate(window)
        if (!sceneFront) showScene()
        return window
    }

    fun closeRemoteWindow(window: VdWindow) = windows.close(window)

    fun setRemoteSize(window: VdWindow, width: Int, height: Int) = windows.setRemoteSize(window, width, height)

    fun showRemoteCursorShape(window: VdWindow, bitmap: android.graphics.Bitmap, hotX: Int, hotY: Int) {
        scene?.setRemoteCursorShape(window, bitmap, hotX, hotY)
        updateCursor()
    }

    fun showRemoteCursorPosition(window: VdWindow, x: Int, y: Int, visible: Boolean) {
        scene?.setRemoteCursorPosition(window, x, y, visible)
    }

    /** Puts the VR player's picture over the scene while something plays, and takes it away after. */
    private fun syncVr() {
        val current = scene
        val frame = current?.stereoFrame
        if (!vrActive || current == null || frame == null) {
            vrView = null
            vrViewScene = null
            val factory = externalImmersive
            if (factory != null && frame != null && current != null) {
                val view = externalView?.takeIf { externalViewScene === current } ?: factory(current.context).also {
                    externalView = it
                    externalViewScene = current
                }
                frame.setImmersive(view)
            } else {
                frame?.setImmersive(null)
            }
            return
        }
        val view = vrView?.takeIf { vrViewScene === current } ?: com.unrealvision.vr.VrView(current.context).also {
            vrView = it
            vrViewScene = current
            space.recenterVr()
        }
        frame.setImmersive(view)
        val renderer = view.renderer
        renderer.format = com.unrealvision.vr.VrPlayback.format
        renderer.videoWidth = com.unrealvision.vr.VrPlayback.videoWidth
        renderer.videoHeight = com.unrealvision.vr.VrPlayback.videoHeight
        renderer.stereo = com.unrealvision.core.layout.SceneLayout.isSideBySide(displaySize)
        renderer.screenDiagonal = prefs.screenDiagonal * 0.0254f
        renderer.screenDistance = prefs.screenDistanceCm / 100f
        renderer.ipd = prefs.ipdMm / 1000f
        renderer.convergence = prefs.stereoZeroCm / 100f
        renderer.fovDegrees = prefs.glassesFov.toFloat()
    }

    private fun onGlassesGone() {
        Log.i(TAG, "glasses display gone")
        keepDesktop()
        engine.cancelGestures()
        removeOverlay()
        cancelSceneCheck()
        // Switching the glasses between 2D and 3D drops the display for a moment; only give the
        // phone its screen back when it stays away.
        if (screenOff) handler.postDelayed(panelRestore, PANEL_RESTORE_DELAY_MS)
    }

    private fun syncUiDensity() {
        // The display's own height: the interface keeps its size when the scene grows beyond it.
        val height = windows.physicalViewport.height.coerceAtLeast(1)
        val density = (height / 600f).coerceAtLeast(0.75f) * prefs.uiScale
        if (density == appliedUiDensity) return
        appliedUiDensity = density
        windows.uiDensity = density
    }

    // ------------------------------------------------------------ scene hosting

    private fun showScene() {
        val display = glassesDisplay ?: return
        if (!active) return
        if (scene != null) {
            if (!sceneFront) bringSceneToFront()
            return
        }
        if (presentationFallback) {
            showPresentation(display)
            return
        }
        startGlassesActivity(display)
        // If the activity never shows up on the glasses, use a presentation window instead.
        cancelSceneCheck()
        val check = Runnable {
            sceneCheck = null
            if (active && scene == null && glassesDisplay != null) onSceneMisplaced()
        }
        sceneCheck = check
        handler.postDelayed(check, SCENE_START_TIMEOUT_MS)
    }

    private fun cancelSceneCheck() {
        sceneCheck?.let { handler.removeCallbacks(it) }
        sceneCheck = null
    }

    private fun startGlassesActivity(display: Display) {
        val intent = Intent(app, GlassesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // With nothing of this app on the phone's screen Android would silently drop the start.
        startOnDisplay(intent, display.displayId, preferPrivileged = phoneActivity.get() == null && !sceneFront)
    }

    /** The glasses activity landed on the phone's screen (or never started). */
    fun onSceneMisplaced() {
        if (presentationFallback) return
        Log.w(TAG, "activity could not be shown on the glasses; falling back to a presentation")
        presentationFallback = true
        cancelSceneCheck()
        val display = glassesDisplay ?: return
        if (active && scene == null) showPresentation(display)
    }

    private fun showPresentation(display: Display) {
        try {
            GlassesPresentation(phoneActivity.get() ?: app, display).show()
        } catch (t: Throwable) {
            Log.e(TAG, "presentation failed", t)
            toast("Не удалось вывести изображение на очки: ${t.message}")
        }
    }

    private fun bringSceneToFront() {
        val display = glassesDisplay ?: return
        if (sceneHost?.bringToFront() == true) return
        startGlassesActivity(display)
    }

    fun attachScene(created: GlassesScene, host: SceneHost) {
        cancelSceneCheck()
        handler.removeCallbacks(sceneRecover)
        engine.cancelGestures()
        val replaced = sceneHost
        scene = created
        sceneHost = host
        // The new host reports itself as being in front once it is resumed.
        sceneFront = false
        // An activity that turns up after the presentation fallback was shown takes over from it.
        if (replaced != null && replaced !== host) replaced.close()
        if (host is GlassesActivity) presentationFallback = false
        applyAndroidRefreshRate()
        created.syncHome()
        syncStereo()
        syncVr()
        syncHelpers()
        desktop.onWindowsChanged()
        updateCursor()
        keeper.putBack()
        keeper.onHelper()
        notifyChanged()
    }

    fun detachScene(old: GlassesScene) {
        if (vrViewScene === old) {
            vrView = null
            vrViewScene = null
        }
        val current = scene === old
        if (current) {
            engine.cancelGestures()
            space.rest()
            scene = null
            sceneHost = null
            sceneFront = false
        }
        if (dockSurface === old) dockSurface = null
        if (sceneTargetOwner === old) {
            sceneTarget = null
            sceneTargetOwner = null
        }
        if (!current) return
        // A running session should not be without its scene: the host was closed by a display
        // switch, or a stop was followed by a quick start. Bring it back, but never in a loop.
        val now = SystemClock.uptimeMillis()
        if (now - sceneRecoverSince > SCENE_RECOVER_WINDOW_MS) {
            sceneRecoverSince = now
            sceneRecoverCount = 0
        }
        handler.removeCallbacks(sceneRecover)
        if (active && sceneRecoverCount++ < MAX_SCENE_RECOVERIES) handler.postDelayed(sceneRecover, SCENE_RECOVER_DELAY_MS)
        notifyChanged()
    }

    /**
     * Android gives key focus to one display at a time, and a dialog or a settings page on the
     * phone takes it away from the glasses. This hands it back, so that keys — the injected ones,
     * but also the volume keys and the phone's own back gesture — reach what is shown there.
     */
    fun refocusGlasses() {
        val display = glassesDisplay ?: return
        if (!active || softBlackout) return
        if (sceneFront && sceneHost is GlassesActivity) {
            // Starting the activity that is already in front only moves the focus.
            startGlassesActivity(display)
            return
        }
        if (PrivilegedClient.isReady) {
            val id = display.displayId
            PrivilegedClient.async(false, { it.focusDisplay(id) }) { focused -> if (!focused) startFocusActivity() }
        } else {
            startFocusActivity()
        }
    }

    private fun startFocusActivity() {
        val display = glassesDisplay ?: return
        // Pointless on phones that do not show activities on the glasses at all.
        if (!active || presentationFallback) return
        val intent = Intent(app, FocusActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION or Intent.FLAG_ACTIVITY_NO_ANIMATION,
        )
        startOnDisplay(intent, display.displayId, preferPrivileged = false)
    }

    /** Reported by the scene's host; a host that has already been replaced is ignored. */
    fun onSceneFront(reporter: GlassesScene, front: Boolean) {
        if (scene !== reporter) return
        handler.removeCallbacks(sceneBehind)
        if (!front && sceneFront) {
            // Bringing the activity to the front again (to hand the key focus back) pauses it for
            // a moment; only a scene that stays behind is treated as such.
            handler.postDelayed(sceneBehind, SCENE_BEHIND_DELAY_MS)
            return
        }
        applySceneFront(front)
    }

    private val sceneBehind = Runnable { applySceneFront(false) }

    private fun applySceneFront(front: Boolean) {
        if (sceneFront == front) return
        engine.cancelGestures()
        sceneFront = front
        appInFront = !front
        // An app shown directly cannot be split in two: the glasses go back to one picture.
        if (prefs.stereoWanted || oneEyed) applyGlassesTiming()
        // Above other apps the cursor lives in the display's pixels, on the desktop in the canvas'.
        if (front) desktop.pointAtFront() else engine.center()
        if (front) scene?.syncHome()
        syncHelpers()
        updateCursor()
        notifyChanged()
    }

    // ------------------------------------------------------------ modes and settings

    private fun applySettings() {
        usb.buttonsAsControls = prefs.glassesButtons == GlassesButtons.CONTROL
        engine.applySettings()
        airMouse.applySettings()
        sceneTarget?.style = prefs.pointerStyle
        nativeTarget?.style = prefs.pointerStyle
        val densityBefore = appliedUiDensity
        syncUiDensity()
        windows.relayout()
        if (appliedKeyboardOnPhone != prefs.keyboardOnPhone) {
            appliedKeyboardOnPhone = prefs.keyboardOnPhone
            windows.applyImePolicyToAll()
            applyNativeImePolicy()
        }
        applyGlassesTiming()
        applyNativeDensity()
        // The dark-screen rule for the touchpad may have been changed.
        engine.blocked = screenOff && !prefs.touchpadWhileScreenOff
        syncHelpers()
        if (densityBefore != appliedUiDensity) scene?.rebuild()
        syncStereo()
        syncVr()
        updateCursor()
        notifyChanged()
    }

    private fun onPrivilegesChanged() {
        if (!PrivilegedClient.isReady) {
            windows.onPrivilegesLost()
            nativeTarget = null
            appliedUserMode = null
            appliedDensity = null
            if (screenOff && !softBlackout) {
                // The panel was powered down through the service that just went away, and
                // nothing else here can power it up again.
                softBlackout = true
                showMessage("Служебный процесс остановился. Экран телефона включится после двойного нажатия кнопки питания.")
            }
        }
        if (active) {
            applyGlassesTiming()
            applyNativeDensity()
            applyNativeImePolicy()
            keeper.putBack()
            keeper.onHelper()
        } else if (PrivilegedClient.isReady) {
            resumeIfWanted()
        }
        if (PrivilegedClient.isReady) allowGlassesUsb()
        notifyChanged()
    }

    /** With the helper there is no need for Android's question about the glasses' USB. */
    private fun allowGlassesUsb() {
        val device = usb.findDevice() ?: return
        if (usb.hasPermission()) return
        PrivilegedClient.async(false, { it.allowUsb(device) }) { allowed ->
            Log.i(TAG, "USB access through the helper: $allowed")
            if (allowed && active) usb.connect()
        }
    }

    fun onAccessibilityChanged() {
        if (!::app.isInitialized) return
        gestureTarget = null
        gestureTargetKey = null
        // Recreate the overlay so it becomes (or stops being) a trusted accessibility overlay.
        removeOverlay()
        overlayRetryAt = 0L
        releaseMouse()
        releaseVolumeKeys()
        syncMouseCapture()
        updateCursor()
        notifyChanged()
    }

    fun onUsbPermissionResult() {
        if (!::app.isInitialized) return
        if (usb.hasPermission()) usb.connect()
        notifyChanged()
    }

    private fun updateAirMouse() {
        val mode = prefs.controlMode
        airMouse.headOnly = mode == ControlMode.HEAD
        // A phone that is put away or dark is not being pointed with.
        airMouse.phoneLocked = pocketLocked || engine.blocked
        if (active && glassesDisplay != null && mode != ControlMode.TOUCHPAD) airMouse.start() else airMouse.stop()
        // Without a working sensor behind them these modes would leave nothing to move the
        // cursor with, so the touchpad stays a touchpad until there is one.
        engine.pointedElsewhere = when (mode) {
            ControlMode.TOUCHPAD -> false
            ControlMode.AIR_MOUSE -> airMouse.isRunning
            ControlMode.HEAD -> headTracked
        }
    }

    /** True when the head is meant to point but the glasses' sensor is not heard. */
    val headPointerWaiting: Boolean get() = active && headPointing && !headTracked

    /** Everything that follows from the session running, or not, with the glasses attached. */
    private fun syncHelpers() {
        updateAirMouse()
        syncPocketSensor()
        syncMouseCapture()
        syncSpace()
    }

    // ------------------------------------------------------------ the desktop in space

    /** The head is the pointer. */
    private val headPointing: Boolean get() = prefs.controlMode == ControlMode.HEAD

    /** Whether the desktop should hang in space right now, provided the head's pose is known. */
    private val stabilizationWanted: Boolean get() = prefs.stabilization != Stabilization.OFF

    /** Brings head tracking in line with the settings and the state of things. */
    private fun syncSpace() {
        val live = active && glassesDisplay != null
        syncHeadSink(live)
        val listen = live && (stabilizationWanted || headPointing || vrActive || space.headSink != null)
        space.setListening(listen)
        if (!listen) {
            headTracked = false
            headSeenAt = 0L
        }
        desktop.configure()
        syncTicker()
    }

    // ------------------------------------------------------------ the head for others

    private val androidPose = DoubleArray(4)

    /** Feeds the glasses' motion to apps on windows of the sensor-carrying virtual device. */
    private val appSensorSink = SpaceController.HeadSink { pose, rates, ax, ay, az, _ ->
        val service = PrivilegedClient.service ?: return@HeadSink
        val q = com.unrealvision.core.tracking.AndroidFrames.toAndroidWorld(pose, androidPose)
        try {
            service.sendHeadSample(
                q[0].toFloat(), q[1].toFloat(), q[2].toFloat(), q[3].toFloat(),
                rates[0].toFloat(), rates[1].toFloat(), rates[2].toFloat(),
                ax * GRAVITY, ay * GRAVITY, az * GRAVITY,
                SystemClock.elapsedRealtimeNanos(),
            )
        } catch (ignored: Exception) {
        }
    }

    /** Extra receivers of every head sample; the PC link adds itself here. */
    var extraHeadSink: SpaceController.HeadSink? = null
        set(value) {
            field = value
            if (::app.isInitialized) syncSpace()
        }

    private fun syncHeadSink(live: Boolean) {
        val apps = live && prefs.headSensorsForApps && PrivilegedClient.isReady && windows.anyHeadSensors
        val extra = extraHeadSink.takeIf { live }
        space.headSink = when {
            apps && extra != null -> SpaceController.HeadSink { pose, rates, ax, ay, az, nanos ->
                appSensorSink.onHeadSample(pose, rates, ax, ay, az, nanos)
                extra.onHeadSample(pose, rates, ax, ay, az, nanos)
            }
            apps -> appSensorSink
            else -> extra
        }
    }

    private val desktopHost = object : Desktop.Host {
        override val inScene: Boolean get() = sceneFront && VisionSession.scene != null
        override val scene: GlassesScene? get() = VisionSession.scene
        override val headPointing: Boolean get() = VisionSession.headPointing

        override fun showScene() = VisionSession.showScene()

        override fun onDesktopChanged() {
            syncStereo()
            if (prefs.headSensorsForApps) syncHeadSink(active && glassesDisplay != null)
            if (stereoTimingWanted != sideBySide) applyGlassesTiming()
            for (listener in ArrayList(listeners)) listener()
        }

        override fun onWindowWanted(window: VdWindow) = keeper.wake(window)

        override fun say(text: String) = showMessage(text)
    }

    private fun syncTicker() {
        val want = active && glassesDisplay != null && (scene != null || vrActive)
        if (want == ticking) return
        ticking = want
        val choreographer = Choreographer.getInstance()
        if (want) {
            lastFrameNanos = 0L
            choreographer.postFrameCallback(frameCallback)
        } else {
            choreographer.removeFrameCallback(frameCallback)
            airMouse.muted = false
            space.rest()
        }
    }

    private fun onFrame(frameNanos: Long) {
        if (!ticking) return
        Choreographer.getInstance().postFrameCallback(frameCallback)
        val dt = if (lastFrameNanos == 0L) DEFAULT_FRAME_SECONDS else ((frameNanos - lastFrameNanos) / 1e9).coerceIn(0.001, 0.1)
        lastFrameNanos = frameNanos
        val now = SystemClock.uptimeMillis()

        if (space.tracking) headSeenAt = now
        val tracked = headSeenAt != 0L && now - headSeenAt < HEAD_LOST_MS
        if (tracked != headTracked) {
            headTracked = tracked
            updateAirMouse()
            notifyChanged()
        }

        val vr = vrView
        if (vr != null) {
            if (space.vrPose(vrPose, displayRefreshRate)) {
                vr.renderer.setHead(vrPose.w.toFloat(), vrPose.x.toFloat(), vrPose.y.toFloat(), vrPose.z.toFloat())
            }
        } else if (sceneFront) {
            desktop.frame(dt)
            space.frame(windows.desk, stabilizationWanted, dt, displayRefreshRate, sideBySide)
            scene?.show(space.picture)
        }
        // The head points at a place on the desktop; without that it nudges the cursor. A resting
        // head pointer moves nothing at all.
        val follow = headPointerFrame(now)
        val gaze = headPointing && follow && sceneFront && space.gazeValid
        airMouse.muted = gaze || (headPointing && !follow)
        if (gaze) desktop.gaze(space.gazePlane, space.gazeX, space.gazeY)
        if (handsFree.frame(now)) updateCursor()
    }

    /** Whether a 3D video can be shown: the windows are drawn by the scene. */
    val canUseVideo3d: Boolean get() = active && windows.focused != null

    /** The last 3D format used, for the quick switch. */
    private var lastVideo3d = Video3d.SBS_HALF

    /** Turns the 3D video split on (with the format used last) or off. */
    fun toggleVideo3d() {
        if (!::app.isInitialized) return
        val current = prefs.video3d
        if (current == Video3d.OFF) {
            prefs.video3d = lastVideo3d
            showMessage("3D-видео: каждый глаз видит свою половину. Формат и смена глаз — в настройках, раздел «3D-видео».")
        } else {
            lastVideo3d = current
            prefs.video3d = Video3d.OFF
        }
    }

    /** Puts the desktop straight ahead again, and the cursor in the middle of what is in front. */
    fun recenterView() {
        if (!::app.isInitialized) return
        space.recenterVr()
        if (sceneFront) desktop.recenter() else centerCursor()
        engine.wake()
    }

    // ------------------------------------------------------------ the head as pointer

    private val headGestures = com.unrealvision.core.input.HeadGestures()
    private val headRates = DoubleArray(3)

    /** The head pointer is pointing; otherwise it rests: hidden, still, clicking nothing. */
    var headAwake = true
        private set
    private var headMovedAt = 0L
    private var headAnchorX = 0f
    private var headAnchorY = 0f

    // Where the cursor was lately, to click where it was before a nod moved it.
    private val trailTime = LongArray(TRAIL_SIZE)
    private val trailX = FloatArray(TRAIL_SIZE)
    private val trailY = FloatArray(TRAIL_SIZE)
    private var trailNext = 0

    /**
     * Runs the head pointer for one frame: gestures, walking, resting. Returns whether the head
     * may move the cursor now.
     */
    private fun headPointerFrame(now: Long): Boolean {
        if (!headPointing) {
            headAwake = true
            return true
        }
        val walking = space.walking
        // Whatever showed the cursor (a key, the touchpad, a mouse) woke the pointer, too.
        if (!headAwake && engine.visible) wakeHead(now)

        space.headRates(headRates)
        val gesture = if (walking) com.unrealvision.core.input.HeadGestures.Gesture.NONE
        else headGestures.update(headRates[0], headRates[1], now)
        when (gesture) {
            com.unrealvision.core.input.HeadGestures.Gesture.NOD -> if (!headAwake) {
                wakeHead(now)
                haptic(false)
            } else if (prefs.headNodClick && !engine.pressed) {
                clickBeforeNod()
            }
            com.unrealvision.core.input.HeadGestures.Gesture.SHAKE -> if (headAwake && prefs.headShakeBack) {
                haptic(false)
                handsFree.onOtherInput()
                goBack()
                headMovedAt = now
            }
            else -> Unit
        }

        if (headAwake) {
            // Only real pointing counts as use; the head is never quite still.
            val radius = windows.physicalViewport.height * HEAD_MOVE_FRACTION
            if (kotlin.math.abs(engine.x - headAnchorX) > radius || kotlin.math.abs(engine.y - headAnchorY) > radius) {
                headAnchorX = engine.x
                headAnchorY = engine.y
                headMovedAt = now
            }
            val rest = prefs.headRestSeconds
            val busy = engine.pressed || handsFree.dwellPending || engine.gesturing
            if (walking || (rest > 0 && now - headMovedAt > rest * 1000L && !busy)) sleepHead()
        }
        trailTime[trailNext] = now
        trailX[trailNext] = engine.x
        trailY[trailNext] = engine.y
        trailNext = (trailNext + 1) % TRAIL_SIZE
        // While walking the cursor stays where it is, even when a key showed it.
        return headAwake && !walking
    }

    private fun wakeHead(now: Long) {
        headAwake = true
        headMovedAt = now
        headAnchorX = engine.x
        headAnchorY = engine.y
        engine.wake()
        notifyChanged()
    }

    private fun sleepHead() {
        headAwake = false
        handsFree.onOtherInput()
        engine.hide()
        notifyChanged()
    }

    /** Clicks where the cursor was just before the nod began, not where the nod took it. */
    private fun clickBeforeNod() {
        val before = headGestures.nodStartedAt
        var x = engine.x
        var y = engine.y
        var best = Long.MIN_VALUE
        for (i in 0 until TRAIL_SIZE) {
            val t = trailTime[i]
            if (t != 0L && t <= before && t > best) {
                best = t
                x = trailX[i]
                y = trailY[i]
            }
        }
        haptic(false)
        engine.placeAt(x, y)
        engine.click()
        headMovedAt = SystemClock.uptimeMillis()
    }

    // ------------------------------------------------------------ the desktop

    override fun constrainCursor(fromX: Float, fromY: Float, toX: Float, toY: Float, out: FloatArray): Boolean =
        desktop.constrain(fromX, fromY, toX, toY, out)

    /** Home, opened on [tab]. */
    fun openHome(tab: HomeView.Tab) {
        if (active) desktop.openHome(tab)
    }

    /** The glasses' brightness, 0..1; null while it is not known. */
    val glassesBrightness: Float?
        get() = usb.brightness?.let { it / NrealAirUsb.MAX_BRIGHTNESS.toFloat() }

    fun setGlassesBrightness(value: Float) = usb.setBrightness((value * NrealAirUsb.MAX_BRIGHTNESS).roundToInt())

    /** True while the picture can be re-centred, i.e. the head's pose is in use. */
    val canRecenterView: Boolean get() = active && (prefs.stabilization != Stabilization.OFF || headPointing)

    // ------------------------------------------------------------ control without hands

    private fun dockWanted(): Boolean = when (prefs.dockMode) {
        DockMode.ALWAYS -> true
        DockMode.OFF -> false
        DockMode.AUTO -> headPointing || mouseUsed
    }

    private val handsFreeActions = object : HandsFree.Actions {
        override fun back() = goBack()

        override fun home() = goHome()

        override fun switchApp() = VisionSession.switchApp()

        override fun recenter() = recenterView()

        override fun haptic() = VisionSession.haptic(false)

        override fun scrollStep(): Float = windows.physicalViewport.height * DOCK_SCROLL_FRACTION

        override fun dockChanged() {
            handler.removeCallbacks(dockRedraw)
            handler.post(dockRedraw)
        }
    }

    private val proximityListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            val near = event.values[0] < minOf(event.sensor.maximumRange, PROXIMITY_NEAR_CM)
            if (!proximityOn) return
            val delay = pocketGate.sample(near) ?: return
            handler.removeCallbacks(pocketEngage)
            if (near != pocketLocked) handler.postDelayed(pocketEngage, delay)
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private fun syncPocketSensor() {
        val manager = sensors
        val sensor = manager?.getDefaultSensor(Sensor.TYPE_PROXIMITY)
        val want = active && glassesDisplay != null && prefs.pocketLock && sensor != null
        if (want == proximityOn) return
        proximityOn = want
        if (want) {
            proximityOn = manager?.registerListener(proximityListener, sensor, SensorManager.SENSOR_DELAY_NORMAL, handler) == true
        } else {
            manager?.unregisterListener(proximityListener)
            pocketGate.reset()
            handler.removeCallbacks(pocketEngage)
            setPocketLocked(false)
        }
    }

    private fun setPocketLocked(locked: Boolean) {
        if (pocketLocked == locked) return
        pocketLocked = locked
        if (proximityOn) haptic(locked)
        updateAirMouse()
        for (listener in ArrayList(listeners)) listener()
    }

    /** Routes a Bluetooth or USB mouse to the cursor on the glasses while the session runs. */
    private fun syncMouseCapture() {
        val want = active && glassesDisplay != null && prefs.externalMouse
        VisionAccessibilityService.instance?.setMouseCapture(want)
        if (want != mouseWatched) {
            mouseWatched = want
            val input = app.getSystemService(InputManager::class.java)
            if (want) {
                input?.registerInputDeviceListener(mouseWatcher, handler)
            } else {
                input?.unregisterInputDeviceListener(mouseWatcher)
            }
        }
        if (!want) releaseMouse()
    }

    /** Lets go of what the mouse holds; its buttons count as up until they are pressed anew. */
    private fun releaseMouse() {
        if (mouseButtons and MotionEvent.BUTTON_PRIMARY != 0) engine.primaryUp()
        mouseButtons = 0
    }

    /** An event of an external mouse, handed over by the accessibility service. */
    fun onExternalMouse(event: MotionEvent) {
        if (!::app.isInitialized || !active || glassesDisplay == null || !prefs.externalMouse) return
        if (!mouseUsed) {
            mouseUsed = true
            updateCursor()
        }
        mouseDevice = event.deviceId
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) {
            // The system took the gesture away. What is held is let go; a button that is still
            // down in fact only counts again once it was released and pressed anew.
            if (mouseButtons and MotionEvent.BUTTON_PRIMARY != 0) engine.primaryUp()
            mouseButtons = event.buttonState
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
            val gain = MOUSE_GAIN * prefs.touchpadSensitivity
            engine.moveBy(dx * gain, dy * gain)
        }

        val buttons = event.buttonState
        val pressedNow = buttons and mouseButtons.inv()
        val releasedNow = mouseButtons and buttons.inv()
        mouseButtons = buttons
        if (pressedNow and MotionEvent.BUTTON_PRIMARY != 0) engine.primaryDown()
        if (releasedNow and MotionEvent.BUTTON_PRIMARY != 0) engine.primaryUp()
        // The side button for "back" is not handled here: the system turns it into a back key
        // of its own accord, and that key is not held back from the apps.
        if (pressedNow and MotionEvent.BUTTON_SECONDARY != 0) {
            handsFree.onOtherInput()
            goBack()
        }
        if (pressedNow and MotionEvent.BUTTON_TERTIARY != 0) {
            handsFree.onOtherInput()
            goHome()
        }

        if (action == MotionEvent.ACTION_SCROLL) {
            // One notch of the wheel; forward moves the content down, as on a desktop.
            val step = windows.physicalViewport.height * MOUSE_WHEEL_FRACTION * prefs.scrollSpeed
            engine.wheel(-event.getAxisValue(MotionEvent.AXIS_HSCROLL) * step, event.getAxisValue(MotionEvent.AXIS_VSCROLL) * step)
        }
    }

    // ------------------------------------------------------------ refresh rate and density

    private fun applyGlassesTiming() {
        if (!active) return
        val wanted = GlassesDisplayMode.pick(
            stereoTimingWanted || vrActive || externalStereo,
            prefs.refreshRate,
        )
        if (stereoTimingWanted && !usb.isConnected && !stereoUsbExplained) {
            stereoUsbExplained = true
            showMessage("Для объёма и 3D нужен доступ к очкам по USB: разрешите его в уведомлении или переподключите очки.")
        }
        // A mode the glasses turned down is not asked for again until another one was wanted.
        if (wanted != rejectedGlassesMode) rejectedGlassesMode = null
        if (usb.isConnected && usb.displayMode != wanted && wanted != pendingGlassesMode && wanted != rejectedGlassesMode) {
            pendingGlassesMode = wanted
            usb.setDisplayMode(wanted) { accepted ->
                if (pendingGlassesMode == wanted) pendingGlassesMode = null
                if (!accepted && usb.isConnected) {
                    rejectedGlassesMode = wanted
                    showMessage("Очки не приняли режим ${wanted.width}×${wanted.height} @ ${wanted.refreshRate} Гц. Обновите прошивку очков или выберите частоту ниже.")
                }
                // Something else may have been chosen while this request was on its way.
                applyGlassesTiming()
            }
        }
        applyAndroidRefreshRate()
    }

    private var stereoUsbExplained = false

    /** Asks Android for the display mode matching the wanted refresh rate, by every available means. */
    private fun applyAndroidRefreshRate() {
        val display = glassesDisplay ?: return
        if (!active) return
        val modes = display.supportedModes.map { ModeInfo(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
        val pick = ModePicker.pick(modes, prefs.refreshRate) ?: return
        sceneHost?.setPreferredDisplayMode(pick.id)
        overlay?.setPreferredDisplayMode(pick.id)
        if (PrivilegedClient.isReady && Build.VERSION.SDK_INT >= 33) {
            val rate = String.format(Locale.US, "%.3f", pick.refreshRate)
            val key = "${display.displayId}:${pick.width}x${pick.height}@$rate"
            if (key != appliedUserMode) {
                appliedUserMode = key
                val command = "cmd display set-user-preferred-display-mode ${pick.width} ${pick.height} $rate ${display.displayId}"
                PrivilegedClient.async("", { it.exec(command) })
            }
        }
    }

    private fun applyNativeDensity() {
        val display = glassesDisplay ?: return
        if (!active || !PrivilegedClient.isReady) return
        val dpi = prefs.nativeDpi
        val key = "${display.displayId}:$dpi"
        if (key == appliedDensity) return
        appliedDensity = key
        // Android keeps an override for a display across sessions and re-plugging; without one
        // there is nothing to undo.
        if (dpi == 0 && !prefs.densityOverridden) return
        prefs.densityOverridden = dpi > 0
        val command = if (dpi > 0) "wm density $dpi -d ${display.displayId}" else "wm density reset -d ${display.displayId}"
        PrivilegedClient.async("", { it.exec(command) })
    }

    private fun applyNativeImePolicy() {
        val display = glassesDisplay ?: return
        if (!active || !PrivilegedClient.isReady) return
        val policy = if (prefs.keyboardOnPhone) IME_POLICY_PHONE else IME_POLICY_LOCAL
        val id = display.displayId
        PrivilegedClient.async(Unit, { it.setDisplayImePolicy(id, policy) })
    }

    private fun resetDisplayOverrides() {
        val display = glassesDisplay ?: return
        if (!PrivilegedClient.isReady) return
        val id = display.displayId
        val commands = ArrayList<String>()
        if (appliedUserMode != null && Build.VERSION.SDK_INT >= 33) commands += "cmd display clear-user-preferred-display-mode $id"
        if (prefs.densityOverridden) {
            prefs.densityOverridden = false
            commands += "wm density reset -d $id"
        }
        appliedUserMode = null
        appliedDensity = null
        if (commands.isNotEmpty()) PrivilegedClient.async("", { it.exec(commands.joinToString("; ")) })
        // An external display shows the keyboard on the phone unless it was told otherwise.
        if (!prefs.keyboardOnPhone) PrivilegedClient.async(Unit, { it.setDisplayImePolicy(id, IME_POLICY_PHONE) })
    }

    // ------------------------------------------------------------ actions

    fun launchApp(app: AppEntry) {
        val display = glassesDisplay
        if (display == null || !active) {
            toast("Очки не подключены")
            return
        }
        prefs.noteAppLaunched(app.packageName)
        if (prefs.windowMode == WindowMode.SPACE && windows.hosting && app.packageName !in prefs.directApps) {
            val window = windows.launch(app, desktop.lookYaw, desktop.lookPitch) ?: return
            desktop.activate(window)
            if (!sceneFront) showScene()
            watchForSecureContent(window, app)
            return
        }
        if (prefs.windowMode == WindowMode.SPACE && app.packageName !in prefs.directApps && !directExplained) {
            // The user expects a window; say why there is none.
            directExplained = true
            showMessage("Окна появятся, когда запустится доступ. Пока приложение откроется поверх рабочего стола.")
        }
        sceneHost?.yieldToApps()
        startOnDisplay(app.launchIntent(), display.displayId, preferPrivileged = true)
    }

    /** That there are no windows without the helper was said in this session. */
    private var directExplained = false

    /** Starts [app] on the glasses' display itself, above the scene. */
    private fun launchDirectly(app: AppEntry, explain: Boolean) {
        val display = glassesDisplay ?: return
        if (explain) {
            showMessage("«${app.label}» не разрешает показывать себя в окне. Открыто поверх рабочего стола.")
        }
        sceneHost?.yieldToApps()
        startOnDisplay(app.launchIntent(), display.displayId, preferPrivileged = true)
    }

    /**
     * Apps that set FLAG_SECURE are drawn black on a virtual display. Shortly after [window]
     * started [app], its display is checked for such a window; if there is one, the window is
     * closed, the app is opened directly instead and remembered for next time.
     */
    private fun watchForSecureContent(window: VdWindow, app: AppEntry) {
        val pkg = app.packageName
        for (delay in SECURE_CHECK_DELAYS_MS) {
            handler.postDelayed({
                val id = window.displayId
                if (active && !window.released && window.packageName == pkg && id >= 0 && PrivilegedClient.isReady) {
                    PrivilegedClient.async("", { it.exec(com.unrealvision.core.display.SecureWindows.COMMAND) }) { dump ->
                        if (window.released || window.packageName != pkg || pkg in prefs.directApps) return@async
                        if (pkg !in com.unrealvision.core.display.SecureWindows.securePackages(dump, id)) return@async
                        Log.i(TAG, "$pkg shows secure content; opening it directly")
                        prefs.directApps = prefs.directApps + pkg
                        windows.close(window)
                        launchDirectly(app, explain = true)
                    }
                }
            }, delay)
        }
    }

    /**
     * Starts an activity on a display. The shell user may do so from the background and on any
     * display; without it the start comes from whichever of our activities is visible.
     */
    private fun startOnDisplay(intent: Intent, displayId: Int, preferPrivileged: Boolean) {
        if (preferPrivileged && PrivilegedClient.isReady) {
            PrivilegedClient.async(false, { it.startActivityOnDisplay(intent, displayId) }) { started ->
                if (!started) startDirectly(intent, displayId)
            }
        } else {
            startDirectly(intent, displayId)
        }
    }

    private fun startDirectly(intent: Intent, displayId: Int) {
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()
        val starter: Context = (scene?.context as? Activity)?.takeIf { sceneFront } ?: phoneActivity.get() ?: app
        try {
            starter.startActivity(intent, options)
        } catch (t: Throwable) {
            Log.w(TAG, "direct start failed: $t")
            if (PrivilegedClient.isReady) {
                PrivilegedClient.async(false, { it.startActivityOnDisplay(intent, displayId) }) { started ->
                    if (!started) toast("Не удалось запустить на экране очков")
                }
            } else {
                toast("Телефон не разрешил запуск на экране очков. Настройте встроенный доступ.")
            }
        }
    }

    fun goHome() {
        if (!active) return
        if (!sceneFront || scene == null) {
            desktop.showHome(true)
            showScene()
            return
        }
        desktop.showHome(!desktop.homeShown)
    }

    fun goBack() {
        if (!active) return
        if (sceneFront) {
            when {
                desktop.panelShown -> desktop.hidePanel()
                desktop.overviewShown -> desktop.toggleOverview()
                desktop.homeShown -> desktop.showHome(false)
                else -> windows.focused?.displayId?.takeIf { it >= 0 }?.let { injectKey(it, KeyEvent.KEYCODE_BACK) }
            }
            return
        }
        val display = glassesDisplay ?: return
        if (PrivilegedClient.isReady) {
            injectKey(display.displayId, KeyEvent.KEYCODE_BACK)
        } else {
            VisionAccessibilityService.instance?.back()
        }
    }

    /**
     * Goes to the next ([direction] +1) or previous (-1) window by last use, or back to the app that
     * was used before this one.
     */
    fun switchApp(direction: Int = 1) {
        if (!active) return
        if (sceneFront && windows.windows.size >= 2) {
            desktop.step(direction)
            return
        }
        val previous = prefs.recentApps.getOrNull(1)?.let { AppRepository.find(it) }
        if (previous != null) {
            launchApp(previous)
        } else if (!sceneFront || !desktop.homeShown) {
            // Nothing to switch to yet: Home is where the next app comes from.
            goHome()
        }
    }

    /** Shows Home (leaving an app that runs directly on the glasses for it). */
    fun showHome() {
        if (!active) return
        desktop.showHome(true)
        if (!sceneFront || scene == null) showScene()
        notifyChanged()
    }

    /** All windows at once, or the list of recent apps while there is nothing to choose from. */
    fun showAppSwitcher() {
        if (!active) return
        if (sceneFront && scene != null && windows.windows.size > 1) desktop.toggleOverview() else desktop.openHome(HomeView.Tab.RUNNING)
    }

    /** Closing an app means stopping it, which needs the helper. */
    val canCloseApps: Boolean get() = PrivilegedClient.isReady

    /** Closes [packageName]: its windows go, and the app itself is stopped. */
    fun closeApp(packageName: String) {
        for (window in ArrayList(windows.windows)) if (window.packageName == packageName) windows.close(window)
        PrivilegedClient.async(Unit, { it.forceStopPackage(packageName) })
        prefs.recentApps = prefs.recentApps.filter { it != packageName }
        notifyChanged()
    }

    /** Keys can only be sent to other apps through the privileged service. */
    val canSendKeys: Boolean get() = PrivilegedClient.isReady

    fun sendKey(keyCode: Int) {
        remoteKeysTarget()?.let {
            it.key(keyCode)
            return
        }
        val displayId = keyTargetDisplay() ?: return
        injectKey(displayId, keyCode)
    }

    /** Keys and text for a computer's window, which go over the network instead of into Android. */
    interface RemoteKeys {
        fun key(keyCode: Int)
        fun text(value: String)
    }

    /** Set while a computer is connected. */
    var remoteKeys: RemoteKeys? = null

    /** A computer's window has the focus: keys go to the computer. */
    private fun remoteKeysTarget(): RemoteKeys? =
        remoteKeys?.takeIf { sceneFront && windows.focused?.remote == true }

    /** The computer's own pointer is drawn; ours is hidden over its window. */
    var remotePointerShown = false

    /** Pastes the clipboard into the focused app, optionally followed by Enter. */
    fun pasteClipboard(pressEnter: Boolean) {
        remoteKeysTarget()?.let { target ->
            val clipboard = app.getSystemService(android.content.ClipboardManager::class.java)
            val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(app)?.toString()
            if (!text.isNullOrEmpty()) target.text(text)
            if (pressEnter) target.key(KeyEvent.KEYCODE_ENTER)
            return
        }
        handler.postDelayed({
            sendKey(KeyEvent.KEYCODE_PASTE)
            if (pressEnter) handler.postDelayed({ sendKey(KeyEvent.KEYCODE_ENTER) }, PASTE_ENTER_DELAY_MS)
        }, PASTE_DELAY_MS)
    }

    private fun keyTargetDisplay(): Int? {
        if (sceneFront) return windows.focused?.displayId?.takeIf { it >= 0 }
        return glassesDisplay?.displayId
    }

    private fun injectKey(displayId: Int, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        fun event(action: Int) = KeyEvent(
            now, now, action, keyCode, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD,
        )
        PrivilegedClient.async(Unit, {
            // Keys only arrive on the display that has the focus.
            it.focusDisplay(displayId)
            it.injectKey(event(KeyEvent.ACTION_DOWN), displayId)
            it.injectKey(event(KeyEvent.ACTION_UP), displayId)
        })
    }

    fun centerCursor() {
        engine.center()
        engine.wake()
    }

    /**
     * Volume keys seen by the accessibility service. Returns true when the key was used up.
     *
     * Volume up is the pointer's button: a press is a click, holding it drags. Volume down goes
     * back, or home when held. Both together, in either order, put the screen and the cursor
     * straight ahead.
     *
     * A key is only taken while there is a picture on the glasses to use it on; otherwise it
     * goes on changing the volume. Its release always goes the way its press went.
     */
    fun onHardwareKey(event: KeyEvent): Boolean {
        if (!::app.isInitialized) return false
        val volumeUp = when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> true
            KeyEvent.KEYCODE_VOLUME_DOWN -> false
            else -> return false
        }
        val taken = if (volumeUp) volumeUpTaken else volumeDownTaken
        when (event.action) {
            KeyEvent.ACTION_DOWN -> {
                // A key that is held down repeats: more of what its first press was.
                if (event.repeatCount > 0) return taken
                val take = active && glassesDisplay != null && prefs.volumeKeysAsButtons
                if (volumeUp) volumeUpTaken = take else volumeDownTaken = take
                if (!take) return false
                if (volumeUp) onVolumeUpPressed() else onVolumeDownPressed()
                return true
            }
            KeyEvent.ACTION_UP -> {
                if (!taken) return false
                if (volumeUp) {
                    volumeUpTaken = false
                    if (volumeUpHeld) {
                        volumeUpHeld = false
                        engine.primaryUp()
                    }
                } else {
                    volumeDownTaken = false
                    handler.removeCallbacks(volumeDownHold)
                    if (!volumeDownUsed) {
                        handsFree.onOtherInput()
                        goBack()
                    }
                    volumeDownUsed = true
                }
                return true
            }
        }
        return taken
    }

    private fun onVolumeUpPressed() {
        if (volumeDownTaken) {
            // The other key of the pair is down already: this is the two together, not a click.
            handler.removeCallbacks(volumeDownHold)
            if (!volumeDownUsed) {
                volumeDownUsed = true
                recenterView()
                haptic(true)
            }
            return
        }
        if (headPointing && !headAwake) {
            // A resting head pointer is only woken: the cursor shows where the head points, and
            // the next press clicks there.
            wakeHead(SystemClock.uptimeMillis())
            haptic(false)
            return
        }
        volumeUpHeld = true
        engine.primaryDown()
    }

    private fun onVolumeDownPressed() {
        handler.removeCallbacks(volumeDownHold)
        if (volumeUpTaken) {
            volumeDownUsed = true
            if (volumeUpHeld) {
                // Whatever the first key took hold of is let go without a click.
                volumeUpHeld = false
                engine.cancelGestures()
            }
            recenterView()
            haptic(true)
        } else {
            volumeDownUsed = false
            handler.postDelayed(volumeDownHold, VOLUME_HOLD_MS)
        }
    }

    /** Forgets keys that are down: whoever reported them is gone, and so is their release. */
    private fun releaseVolumeKeys() {
        handler.removeCallbacks(volumeDownHold)
        if (volumeUpHeld) engine.primaryUp()
        volumeUpHeld = false
        volumeDownUsed = true
        volumeUpTaken = false
        volumeDownTaken = false
    }

    // ------------------------------------------------------------ phone screen

    fun toggleScreenOff() = setScreenOff(!screenOff)

    /**
     * Darkens the phone while the glasses keep showing. With the helper the panel itself is powered
     * down; otherwise the controller turns into a black, minimum-brightness screen.
     */
    fun setScreenOff(off: Boolean) {
        if (off == screenOff) return
        if (off && (!active || glassesDisplay == null)) {
            toast("Сначала подключите очки и запустите вывод")
            return
        }
        screenOff = off
        handler.removeCallbacks(panelRestore)
        if (off) {
            if (PrivilegedClient.isReady) {
                softBlackout = false
                PrivilegedClient.async(false, { it.setPhonePanelPower(false) }) { poweredOff ->
                    if (!poweredOff && screenOff) {
                        softBlackout = true
                        notifyChanged()
                    }
                }
            } else {
                softBlackout = true
            }
        } else {
            softBlackout = false
            PrivilegedClient.async(false, { it.setPhonePanelPower(true) })
        }
        engine.blocked = off && !prefs.touchpadWhileScreenOff
        updateAirMouse()
        notifyChanged()
    }

    /**
     * The device went to sleep. Android powers the panel up by itself at wake-up, so it is only
     * handed back here: forcing it on now would light the screen of a sleeping phone.
     */
    fun onDeviceSleep() {
        if (!screenOff) return
        screenOff = false
        softBlackout = false
        engine.blocked = false
        updateAirMouse()
        handler.removeCallbacks(panelRestore)
        PrivilegedClient.async(Unit, { it.forgetPhonePanelOff() })
        notifyChanged()
    }

    // ------------------------------------------------------------ status

    fun statusLine(): String {
        if (glassesDisplay == null) return "Очки не подключены"
        val parts = ArrayList<String>()
        parts += usb.productName?.takeIf { usb.isConnected } ?: "Внешний дисплей"
        parts += "${displaySize.width}×${displaySize.height}"
        parts += "${displayRefreshRate.roundToInt()} Гц"
        parts += when (PrivilegedClient.state) {
            PrivilegedClient.State.READY -> "доступ ✓"
            PrivilegedClient.State.STARTING -> "доступ…"
            else -> "без доступа"
        }
        if (prefs.stabilization != Stabilization.OFF || headPointing) {
            parts += if (headTracked) "гироскоп очков ✓" else "нет гироскопа очков"
        }
        return parts.joinToString(" · ")
    }

    /** How other apps on the glasses can be controlled right now, for the setup screen. */
    val canControlApps: Boolean get() = PrivilegedClient.isReady || VisionAccessibilityService.instance != null

    fun showMessage(text: String) {
        scene?.showMessage(text)
        toast(text)
    }

    private fun toast(text: String) {
        try {
            Toast.makeText(phoneActivity.get() ?: app, text, Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            Log.w(TAG, "toast failed: $t")
        }
    }

    // ------------------------------------------------------------ CursorEngine.Host

    override val cursorBounds: IRect
        get() = when {
            glassesDisplay == null -> IRect(0, 0, 0, 0)
            // On the desktop the pointer goes where [Desktop.constrain] lets it, beyond the canvas too.
            sceneFront && scene != null -> windows.sceneSize.let { IRect(-it.width, -it.height, 2 * it.width, 2 * it.height) }
            else -> windows.physicalViewport
        }

    override fun pointerTarget(): PointerTarget? {
        val display = glassesDisplay ?: return null
        val current = scene
        if (sceneFront && current != null) {
            // In the air there is nothing to point at.
            if (!desktop.pointing && !engine.pressed) return null
            if (sceneTargetOwner !== current) {
                sceneTargetOwner = current
                sceneTarget = MotionEventTarget(current)
            }
            return sceneTarget?.also { it.style = prefs.pointerStyle }
        }
        if (PrivilegedClient.isReady) {
            if (nativeTarget == null || nativeTargetDisplay != display.displayId) {
                nativeTargetDisplay = display.displayId
                nativeTarget = MotionEventTarget(NativeDispatcher(display.displayId))
            }
            return nativeTarget?.also { it.style = prefs.pointerStyle }
        }
        val service = VisionAccessibilityService.instance ?: return null
        val key = service to display.displayId
        if (gestureTargetKey != key) {
            gestureTargetKey = key
            gestureTarget = service.gestureTarget(display.displayId) { windows.physicalViewport }
        }
        return gestureTarget
    }

    override fun onCursorChanged() = updateCursor()

    override fun onCursorPlaced() = handsFree.onCursorPlaced()

    override val cursorInUse: Boolean get() = handsFree.dwellPending

    override fun interceptPress(x: Float, y: Float): Boolean = handsFree.interceptPress(x, y) || desktop.press()

    override fun onBack() {
        handsFree.onOtherInput()
        goBack()
    }

    override fun onHome() {
        handsFree.onOtherInput()
        goHome()
    }

    override fun onThreeFingerHold() = toggleScreenOff()

    override fun onShowHome() {
        handsFree.onOtherInput()
        showHome()
    }

    override fun onAppSwitcher() {
        handsFree.onOtherInput()
        showAppSwitcher()
    }

    override fun onSwitchApp(direction: Int) {
        handsFree.onOtherInput()
        switchApp(direction)
    }

    override fun haptic(strong: Boolean) {
        if (!prefs.haptics) return
        try {
            val vibrator = app.getSystemService(Vibrator::class.java) ?: return
            val effect = if (strong) VibrationEffect.EFFECT_HEAVY_CLICK else VibrationEffect.EFFECT_TICK
            vibrator.vibrate(VibrationEffect.createPredefined(effect))
        } catch (t: Throwable) {
            // No vibrator, or it is not allowed right now.
        }
    }

    private fun cursorSize(): Int = (CURSOR_DP * appliedUiDensity.coerceAtLeast(0.75f) * prefs.cursorScale).toInt()

    private fun updateCursor() {
        desktop.onPointerMoved()
        val size = cursorSize()
        val current = scene
        val live = active && glassesDisplay != null
        handsFree.configure(
            // The dock sits at the edge of what is in view by default, not of a larger scene.
            if (sceneFront && current != null) windows.homeArea else cursorBounds,
            appliedUiDensity.coerceAtLeast(0.75f),
            dockShown = live && dockWanted(),
            dwellOn = live && headPointing && prefs.dwellScope != DwellScope.OFF,
            dwellMs = prefs.dwellMs,
            dwellEverywhere = prefs.dwellScope == DwellScope.EVERYWHERE,
        )
        val dockDirty = handsFree.onCursorMoved()
        val progress = handsFree.progress
        if (sceneFront && current != null) {
            // Over a computer's window its own pointer shows where the cursor is.
            val overRemote = remotePointerShown && desktop.pointing && windows.desk.windowAt(engine.x, engine.y)
                ?.let { it.remote && windows.desk.contentRect(it).contains(engine.x, engine.y) } == true
            current.updateCursor(engine.x, engine.y, engine.visible && !overRemote, engine.pressed, size, progress)
            overlay?.update(0f, 0f, false, false, size, 0f)
            showDockOn(current, dockDirty)
            return
        }
        current?.updateCursor(0f, 0f, false, false, size, 0f)
        val above = if (live) ensureOverlay() else null
        above?.update(engine.x, engine.y, engine.visible, engine.pressed, size, progress)
        showDockOn(above, dockDirty)
    }

    /** Draws the dock on [surface] (the scene, the overlay or nothing) and takes it off the last one. */
    private fun showDockOn(surface: Any?, dirty: Boolean) {
        val previous = dockSurface
        if (previous !== surface) {
            (previous as? GlassesScene)?.showDock(null, emptySet())
            (previous as? OverlayCursor)?.showDock(null, emptySet())
            dockSurface = surface
        } else if (!dirty) {
            return
        }
        val active = handsFree.activeActions
        (surface as? GlassesScene)?.showDock(handsFree.dock, active)
        (surface as? OverlayCursor)?.showDock(handsFree.dock, active)
    }

    /** The overlay that carries the cursor (and the refresh-rate request) above other apps. */
    private fun ensureOverlay(): OverlayCursor? {
        overlay?.let { return it }
        val display = glassesDisplay ?: return null
        // This runs on every cursor move: after a failure, wait a little before trying again.
        val now = SystemClock.uptimeMillis()
        if (now < overlayRetryAt) return null
        overlayRetryAt = now + OVERLAY_RETRY_MS
        val service = VisionAccessibilityService.instance
        val created = try {
            when {
                service != null -> OverlayCursor(service, display, trusted = true)
                Settings.canDrawOverlays(app) -> OverlayCursor(app, display, trusted = false)
                else -> return null
            }
        } catch (t: Throwable) {
            Log.w(TAG, "cursor overlay unavailable: $t")
            return null
        }
        if (!created.attach()) return null
        overlayRetryAt = 0L
        overlay = created
        applyAndroidRefreshRate()
        return created
    }

    private fun removeOverlay() {
        if (dockSurface === overlay) dockSurface = null
        overlay?.remove()
        overlay = null
    }

    // ------------------------------------------------------------ WindowController.Listener

    override fun onWindowsChanged() {
        keeper.changed()
        desktop.onWindowsChanged()
    }

    override fun onWindowFocused(window: VdWindow?) {
        handler.removeCallbacks(focusLater)
        handler.postDelayed(focusLater, FOCUS_DELAY_MS)
    }

    /** What is typed goes to the display Android has in focus: that of the window in use, or the scene's own. */
    private val focusLater = Runnable {
        if (!active || !sceneFront || !PrivilegedClient.isReady) return@Runnable
        val id = windows.focused?.displayId?.takeIf { it >= 0 && !desktop.homeShown } ?: glassesDisplay?.displayId ?: return@Runnable
        PrivilegedClient.async(false, { it.focusDisplay(id) })
    }

    override fun onWindowContentResized(window: VdWindow) {
        scene?.onWindowContentResized(window)
    }

    override fun onWindowSettled(window: VdWindow) = keeper.onSettled(window)

    override fun onWindowClosed(window: VdWindow) = keeper.onClosed(window)

    override fun onWindowError(message: String) = showMessage(message)

    // ------------------------------------------------------------ NrealAirUsb.Listener

    override fun onGlassesChanged() {
        if (!usb.isConnected) {
            pendingGlassesMode = null
            rejectedGlassesMode = null
        }
        if (active) {
            if (usb.isConnected) applyGlassesTiming()
            // Also when the link dropped: head tracking then falls back to the phone's gyroscope.
            airMouse.applySettings()
        }
        notifyChanged()
    }

    override fun onGlassesButton(event: ButtonEvent) {
        Log.i(TAG, "glasses button $event")
        if (!active || prefs.glassesButtons != GlassesButtons.CONTROL) return
        when (event.virtual) {
            com.unrealvision.core.glasses.NrealProtocol.BUTTON_BRIGHTNESS_UP -> {
                handsFree.onOtherInput()
                if (headPointing && !headAwake) {
                    wakeHead(SystemClock.uptimeMillis())
                } else {
                    haptic(false)
                    engine.wake()
                    engine.click()
                }
            }
            com.unrealvision.core.glasses.NrealProtocol.BUTTON_BRIGHTNESS_DOWN -> {
                handsFree.onOtherInput()
                haptic(false)
                goBack()
            }
        }
    }

    /** Sends pointer events to an app that runs directly on the glasses' display. */
    private class NativeDispatcher(private val displayId: Int) : EventDispatcher {
        override fun gripBounds(x: Float, y: Float): IRect = windows.physicalViewport

        override fun dispatch(event: MotionEvent) {
            PrivilegedClient.call(Unit) { it.injectMotion(event, displayId) }
        }
    }

    private const val CURSOR_DP = 22f
    private const val GRAVITY = 9.80665f

    /** When an app started in a window is checked for a picture it forbids capturing. */
    private val SECURE_CHECK_DELAYS_MS = longArrayOf(1500L, 4000L, 9000L)

    private const val SCENE_START_TIMEOUT_MS = 2500L
    private const val SCENE_RECOVER_DELAY_MS = 300L
    private const val SCENE_BEHIND_DELAY_MS = 300L
    private const val SCENE_RECOVER_WINDOW_MS = 10_000L
    private const val MAX_SCENE_RECOVERIES = 3
    private const val OVERLAY_RETRY_MS = 2000L

    /** Values of WindowManager's display IME policy. */
    private const val IME_POLICY_LOCAL = 0
    private const val IME_POLICY_PHONE = 1
    private const val PANEL_RESTORE_DELAY_MS = 6000L

    /** After the session was ended the glasses' display comes and goes once more by itself. */
    private const val STOP_QUIET_MS = 10_000L
    private const val PLUG_WAIT_MS = 10_000L

    /** How long the apps of a stopped session are kept, asleep, for the next one. */
    private const val PARK_SECONDS = 30 * 60

    /** Half of the view and a bit, radians: what counts as being looked at. */
    private const val IN_VIEW = 0.45
    private const val FAR_AWAY = 9.0

    /** While windows are gone through quickly only the last one is given the keyboard. */
    private const val FOCUS_DELAY_MS = 50L
    private const val PASTE_DELAY_MS = 400L
    private const val PASTE_ENTER_DELAY_MS = 200L

    private const val DEFAULT_FRAME_SECONDS = 1.0 / 60

    /** Gaps in the glasses' sensor stream shorter than this do not count as losing the head. */
    private const val HEAD_LOST_MS = 2500L
    private const val PROXIMITY_NEAR_CM = 5f
    private const val VOLUME_HOLD_MS = 600L

    /** Part of the picture's height one press of a dock scroll button moves the content by. */
    private const val DOCK_SCROLL_FRACTION = 0.35f

    /** Pointing further than this share of the picture's height counts as using the pointer. */
    private const val HEAD_MOVE_FRACTION = 0.03f
    private const val TRAIL_SIZE = 64
    private const val MOUSE_WHEEL_FRACTION = 0.12f
    private const val MOUSE_GAIN = 1.25f
}
