package com.unrealvision.session

import android.app.Activity
import android.app.ActivityOptions
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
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
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import com.unrealvision.ControlMode
import com.unrealvision.DockMode
import com.unrealvision.DwellScope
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
import com.unrealvision.core.glasses.LinkGuard
import com.unrealvision.core.input.HeadTilt
import com.unrealvision.core.input.PointerArbiter
import com.unrealvision.core.input.PointerButton
import com.unrealvision.core.layout.SceneLayout
import com.unrealvision.core.notice.Notice
import com.unrealvision.core.workspace.WindowPhase
import com.unrealvision.glasses.NrealAirUsb
import com.unrealvision.input.AirMouseController
import com.unrealvision.input.CursorEngine
import com.unrealvision.input.EventDispatcher
import com.unrealvision.input.MotionEventTarget
import com.unrealvision.input.PointerTarget
import com.unrealvision.phone.SetupActivity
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
    DisplayManager.DisplayListener, PhonePanel.Host {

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

    /** The phone's own screen while a session runs. */
    lateinit var panel: PhonePanel
        private set

    /** Mice, keyboards, gamepads and the glasses' buttons. */
    lateinit var devices: InputDevices
        private set
    lateinit var voice: Voice
        private set
    private lateinit var follower: HeadFollower
    private lateinit var head: HeadPointer
    private lateinit var keys: KeySender
    private lateinit var commands: Commands
    private val arbiter = PointerArbiter()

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

    /** The phone's screen is meant to be dark. */
    val screenOff: Boolean get() = panel.dark

    /** The controller itself has to be black, because the panel cannot be powered off. */
    val softBlackout: Boolean get() = panel.fakedDark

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

    private var appliedDensity: String? = null
    private var appliedKeyboardOnPhone: Boolean? = null
    private var appliedUiDensity = 0f
    private var sceneCheck: Runnable? = null
    private var usbPermissionAsked = false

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
    val pocketLocked: Boolean get() = panel.pocketLocked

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
        commands = Commands(app, prefs, windows, desktop, engine, commandsHost)
        panel = PhonePanel(app, prefs, this)
        keys = KeySender(app)
        devices = InputDevices(app, prefs, arbiter, commands, inputHost)
        head = HeadPointer(prefs, engine, arbiter, headHost)
        voice = Voice(app, prefs, commands, voiceHost)
        follower = HeadFollower(app, prefs, space, followerHost)
        handsFree = HandsFree(engine, handsFreeActions)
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

        (app as Application).registerActivityLifecycleCallbacks(phonePages)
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
        if (fresh) SessionLog.add("запуск: ${situation()}")
        if (fresh) {
            active = true
            link.forgive()
            prefs.sessionWanted = true
            keeper.begin()
            VisionService.start(app)
            // After a reboot the helper process has to be started again; rate limited inside.
            PrivilegedClient.ensureStarted()
        }
        refreshDisplay()
        if (usb.isPresent) {
            // The end of the last session may still be closing it: then it is opened again after that.
            if (usb.hasPermission()) usb.connect() else if (PrivilegedClient.isReady) allowGlassesUsb() else askForUsb()
        }
        if (fresh) {
            applyGlassesTiming()
            applyNativeDensity()
            applyNativeImePolicy()
            desktop.pointAtFront()
        }
        syncHelpers()
        followFocus()
        voice.prepare()
        // Only a missing scene is (re)created here: a running app on the glasses stays in front.
        if (scene == null) {
            showScene()
        } else if (fresh) {
            // Android brought it back before the session, or it has yet to go after the last one.
            keeper.putBack()
            keeper.onHelper()
        }
        notifyChanged()
    }

    private fun askForUsb() {
        if (usbPermissionAsked) return
        usbPermissionAsked = true
        usb.requestPermission()
    }

    /** False while the app comes up: glasses that were there already did not just arrive. */
    private var ready = false
    private var pluggedUntil = 0L
    private var stoppedAt = -STOP_QUIET_MS

    /** Android says the glasses were plugged in; their display follows within seconds. */
    fun onGlassesPlugged() {
        SessionLog.add("кабель очков вставлен")
        pluggedUntil = SystemClock.uptimeMillis() + PLUG_WAIT_MS
        autoStart()
    }

    /** The glasses were plugged in while nothing ran. */
    private fun autoStart() {
        // Any other monitor or a cast must not be taken for them.
        if (active || glassesDisplay == null || !usb.isPresent || !prefs.autoStart || link.unsteady) return
        // Going back from 3D to 2D as a session ends looks like plugging them in again.
        if (SystemClock.uptimeMillis() - stoppedAt < STOP_QUIET_MS) return
        Log.i(TAG, "glasses plugged in, starting by itself")
        start()
    }

    /** Goes on where a session was cut off, not ended: the process died, or the phone restarted. */
    fun resumeIfWanted() {
        if (active || !prefs.sessionWanted || link.unsteady) return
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
            offerScreens()
        }

        override fun standsAlone(packageName: String): Boolean = packageName !in prefs.directApps && AppRepository.find(packageName) != null

        override fun onStray(packageName: String, task: Int) {
            val app = AppRepository.find(packageName) ?: return
            windows.launch(app, desktop.lookYaw, desktop.lookPitch, task)?.let { desktop.activate(it) }
        }

        override fun say(text: String) = showMessage(text, null, asked = true)
    }

    /** The very first time the desktop asks how many screens there shall be. */
    private fun offerScreens() {
        if (prefs.screensOffered || !windows.hosting || !sceneFront || windows.windows.isNotEmpty()) return
        prefs.screensOffered = true
        desktop.openHome(HomeView.Tab.SCREENS)
    }

    /** Keeps how the windows look and where they are, before their pictures go away. */
    private fun keepDesktop() {
        // Where things stand comes first: it matters more, and the pictures take their time.
        keeper.flush()
        for (window in windows.windows) keeper.keepPicture(window)
    }

    /** The desktop goes away for a while: the user is done, but nothing is thrown away. */
    fun stop() {
        if (!active) return
        keepDesktop()
        prefs.sessionWanted = false
        stoppedAt = SystemClock.uptimeMillis()
        keeper.end()
        active = false
        handler.removeCallbacks(sceneRecover)
        cancelSceneCheck()
        head.release()
        voice.release()
        keys.stop()
        keysFollow = -1
        handsFree.release()
        opening = null
        if (externalImmersive != null) PcLink.disconnect()
        // Kept, it would lie over the desktop of the next session and want 3D again at every start.
        com.unrealvision.vr.VrPlayback.close()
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
        // Left in 3D they would show the phone's own picture torn in two.
        if (usb.displayMode?.sideBySide == true || pendingGlassesMode?.sideBySide == true) usb.setDisplayMode(GlassesDisplayMode.pick(false, prefs.refreshRate))
        usb.disconnect()
        VisionService.stop(app)
        notifyChanged()
    }

    /** The phone-side activity that is currently visible; used to start other activities. */
    fun setPhoneActivity(activity: Activity?) {
        phoneActivity = WeakReference(activity)
        if (!::app.isInitialized) return
        // The touchpad lit up or went away.
        devices.sync(active && glassesDisplay != null)
        updateAirMouse()
    }

    /** From a page that is not in front Android drops a start without a word, so one that goes is forgotten. */
    private val phonePages = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityPaused(activity: Activity) {
            if (phoneActivity.get() === activity) setPhoneActivity(null)
        }

        override fun onActivityCreated(activity: Activity, state: Bundle?) {}

        override fun onActivityStarted(activity: Activity) {}

        override fun onActivityResumed(activity: Activity) {}

        override fun onActivityStopped(activity: Activity) {}

        override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) {}

        override fun onActivityDestroyed(activity: Activity) {}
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
                if (active && link.unsteady) {
                    // Whatever takes it away: better the phone's own picture than none.
                    SessionLog.add("картинка пропадает раз за разом, приложение отступает")
                    stop()
                    toast("Картинка в очках пропадает. Unreal Vision остановлен, начните сами.")
                }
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
        if (newDisplay || resized) {
            windows.setDisplaySize(eyeSize)
            syncUiDensity()
            windows.relayout()
            syncSpace()
        }

        if (newDisplay) {
            link.came(SystemClock.elapsedRealtime())
            SessionLog.add(
                "картинка в очках есть: «${found.name}» ${found.displayId}, $displaySize при $displayRefreshRate Гц, умеет " +
                    found.supportedModes.joinToString { "${it.physicalWidth}x${it.physicalHeight}@${it.refreshRate.roundToInt()}" },
            )
            clearSystemMode()
            engine.cancelGestures()
            removeOverlay()
            overlayRetryAt = 0L
            appliedDensity = null
            desktop.pointAtFront()
            if (!active && (ready || SystemClock.uptimeMillis() < pluggedUntil)) handler.post { autoStart() }
            if (active) {
                if (usb.hasPermission()) usb.connect() else if (PrivilegedClient.isReady) allowGlassesUsb()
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

    /** The glasses were unplugged, not only on their way to another mode: what played is over. */
    private val endFilm = Runnable {
        if (glassesDisplay == null && com.unrealvision.vr.VrPlayback.active) {
            SessionLog.add("очков давно нет, видео закрыто")
            com.unrealvision.vr.VrPlayback.close()
        }
    }

    private fun onGlassesGone() {
        handler.removeCallbacks(endFilm)
        handler.postDelayed(endFilm, FILM_WAITS_MS)
        val lived = link.lost(SystemClock.elapsedRealtime())
        SessionLog.add("картинка в очках пропала через ${lived / 1000} с, сеанс ${if (active) "идёт" else "не идёт"}, очки в ${usb.displayMode}")
        keepDesktop()
        engine.cancelGestures()
        removeOverlay()
        cancelSceneCheck()
        voice.release()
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
        // Switching to 3D takes the display away for a moment: then it is not the phone that refuses.
        val display = glassesDisplay ?: return
        Log.w(TAG, "activity could not be shown on the glasses; falling back to a presentation")
        presentationFallback = true
        cancelSceneCheck()
        if (active && scene == null) showPresentation(display)
    }

    private fun showPresentation(display: Display) {
        try {
            GlassesPresentation(phoneActivity.get() ?: app, display).show()
        } catch (t: Throwable) {
            Log.e(TAG, "presentation failed", t)
            toast("Очки не показали картинку. Выньте кабель и вставьте снова.")
        }
    }

    private fun bringSceneToFront() {
        val display = glassesDisplay ?: return
        if (sceneHost?.bringToFront() == true) return
        startGlassesActivity(display)
    }

    fun attachScene(created: GlassesScene, host: SceneHost) {
        if (!active && !prefs.sessionWanted) {
            // The session was ended while Android was still bringing it up.
            host.close()
            return
        }
        SessionLog.add("рабочий стол показан: ${host.javaClass.simpleName}")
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
        if (externalViewScene === old) {
            externalView = null
            externalViewScene = null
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
        // The activity that came to the front took the keys along; the window in use gets them back.
        if (front) followFocus(always = true)
        if (front) offerScreens()
        updateCursor()
        notifyChanged()
    }

    // ------------------------------------------------------------ modes and settings

    private fun applySettings() {
        engine.applySettings()
        airMouse.applySettings()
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
        syncHelpers()
        if (active) voice.prepare()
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
            appliedDensity = null
            keysFollow = -1
        }
        if (active) {
            applyGlassesTiming()
            applyNativeDensity()
            applyNativeImePolicy()
            syncHelpers()
            keeper.putBack()
            keeper.onHelper()
            offerScreens()
            followFocus(always = true)
        } else {
            // The phone may still be dark from a session that ended while there was no helper.
            panel.sync()
            if (PrivilegedClient.isReady) resumeIfWanted()
        }
        if (PrivilegedClient.isReady) {
            allowGlassesUsb()
            clearSystemMode()
            PrivilegedClient.async("", { it.exec(com.unrealvision.privileged.ServerMain.CRASH_COMMAND) }) { why ->
                if (why.isNotBlank()) SessionLog.add("СБОЙ служебного процесса, поток ${why.trim()}")
            }
        }
        notifyChanged()
    }

    /** With the helper there is no need for Android's question about the glasses' USB. */
    private fun allowGlassesUsb() {
        val device = usb.findDevice() ?: return
        if (usb.hasPermission()) return
        PrivilegedClient.async(false, { it.allowUsb(device) }) { allowed ->
            Log.i(TAG, "USB access through the helper: $allowed")
            if (!active) return@async
            if (allowed) usb.connect() else askForUsb()
        }
    }

    fun onUsbPermissionResult() {
        if (!::app.isInitialized) return
        if (usb.hasPermission()) usb.connect()
        notifyChanged()
    }

    private fun updateAirMouse() {
        val live = active && glassesDisplay != null
        // A phone that is put away or dark is not being pointed with.
        val waved = prefs.controlMode == ControlMode.AIR_MOUSE && !pocketLocked && !engine.blocked
        airMouse.headOnly = !waved
        airMouse.phoneLocked = !waved
        if (live && (waved || head.needed)) airMouse.start() else airMouse.stop()
        // Without a working sensor behind them these modes would leave nothing to move the
        // cursor with, so the touchpad stays a touchpad until there is one.
        engine.pointedElsewhere = when (prefs.controlMode) {
            ControlMode.TOUCHPAD -> false
            ControlMode.AIR_MOUSE -> waved && airMouse.isRunning
            ControlMode.HEAD -> headTracked
        }
    }

    /** True when the head is meant to point but the glasses' sensor is not heard. */
    val headPointerWaiting: Boolean get() = active && prefs.controlMode == ControlMode.HEAD && !headTracked

    /** What leads the pointer now; null while nothing does. */
    val pointedBy: PointerArbiter.Source?
        get() = when {
            !active -> null
            head.pointing -> PointerArbiter.Source.HEAD
            else -> arbiter.last.takeIf { it != PointerArbiter.Source.HEAD }
        }

    /** How following the head with the phone's camera is going, in the user's words; null when there is nothing to say. */
    val headState: String? get() = if (::app.isInitialized) follower.text else null

    private val followerHost = object : HeadFollower.Host {
        override val sessionRunning: Boolean get() = active

        override val desktopInSpace: Boolean
            get() = sceneFront && stabilizationWanted && headTracked && !vrActive && externalImmersive == null

        override val onTheMove: Boolean get() = pocketLocked || space.walking

        override fun onFollowingChanged() = notifyChanged()
    }

    /** Everything that follows from the session running, or not, with the glasses attached. */
    private fun syncHelpers() {
        panel.sync()
        devices.sync(active && glassesDisplay != null)
        updateAirMouse()
        syncSpace()
        follower.sync()
        syncNotices()
    }

    // ------------------------------------------------------------ the desktop in space

    /** Whether the desktop should hang in space right now, provided the head's pose is known. */
    private val stabilizationWanted: Boolean get() = prefs.stabilization != Stabilization.OFF

    /** Brings head tracking in line with the settings and the state of things. */
    private fun syncSpace() {
        val live = active && glassesDisplay != null
        syncHeadSink(live)
        val listen = live && (stabilizationWanted || head.needed || vrActive || space.headSink != null)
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
        override val headPointing: Boolean get() = head.pointing

        override fun showScene() = VisionSession.showScene()

        override fun onDesktopChanged() {
            syncStereo()
            if (prefs.headSensorsForApps) syncHeadSink(active && glassesDisplay != null)
            if (stereoTimingWanted != sideBySide) applyGlassesTiming()
            // Home came or went: it has a field to type into, too.
            followFocus()
            for (listener in ArrayList(listeners)) listener()
        }

        override fun onWindowWanted(window: VdWindow) = keeper.wake(window)

        override fun say(text: String) = showMessage(text, null, asked = true)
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
            head.release()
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
            follower.sync()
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
        // The head points at a place on the desktop; without that it moves the cursor along.
        val follow = head.frame(now)
        val gaze = follow && sceneFront && space.gazeValid
        airMouse.muted = if (airMouse.headOnly) gaze || !follow else head.pointing
        if (gaze) desktop.gaze(space.gazePlane, space.gazeX, space.gazeY)
        if (handsFree.frame(now)) updateCursor()
    }

    /** Puts the desktop straight ahead again, and the cursor in the middle of what is in front. */
    fun recenterView() {
        if (!::app.isInitialized) return
        space.recenterVr()
        if (sceneFront) desktop.recenter() else centerCursor()
        engine.wake()
    }

    // ------------------------------------------------------------ the head as pointer

    private val headPose = com.unrealvision.core.tracking.Quat()

    private val headHost = object : HeadPointer.Host {
        override val tracked: Boolean get() = headTracked
        override val walking: Boolean get() = space.walking

        override fun headRates(out: DoubleArray) = space.headRates(out)

        override val roll: Float
            get() {
                space.tracker.predict(0.0, headPose)
                return HeadTilt.of(headPose)
            }

        override val viewHeight: Int get() = windows.physicalViewport.height
        override val pointerBusy: Boolean get() = handsFree.dwellPending

        override fun back() = goBack()

        override fun haptic() = VisionSession.haptic(false)

        override fun onOtherInput() = handsFree.onOtherInput()

        override fun listen(on: Boolean) = if (on) voice.start() else voice.stop()

        override fun onHeadPointerChanged() {
            desktop.configure()
            updateCursor()
            notifyChanged()
        }
    }

    override fun onTouchpadPointing() = arbiter.moved(PointerArbiter.Source.TOUCHPAD, SystemClock.uptimeMillis())

    // ------------------------------------------------------------ mice, keyboards, gamepads, voice

    private val commandsHost = object : Commands.Host {
        override val running: Boolean get() = active

        override fun onOtherInput() = handsFree.onOtherInput()

        override fun listen(on: Boolean) = if (on) voice.start() else voice.stop()

        override fun key(keyCode: Int, meta: Int) {
            keyTargetDisplay()?.let { keys.key(it, keyCode, meta) }
        }

        override fun switchLayout(back: Boolean) {
            keyTargetDisplay()?.let { keys.switchLayout(it, back) }
        }

        override fun say(text: String) {
            scene?.showMessage(text, asked = true)
        }
    }

    private val inputHost = object : InputDevices.Host {
        override val remoteFocused: Boolean get() = remoteKeysTarget() != null

        override fun remoteKey(keyCode: Int, down: Boolean): Boolean = remoteKeys?.press(keyCode, down) == true

        override val touchpadLit: Boolean
            get() = phoneActivity.get() is com.unrealvision.phone.ControllerActivity &&
                prefs.controlMode != ControlMode.HEAD && !screenOff && !pocketLocked

        override val viewWidth: Int get() = windows.physicalViewport.width

        override val pointerInSight: Boolean
            get() = !sceneFront || !space.stabilizing || space.visible(windows.space, windows.pointer.plane)

        override fun fetchPointer() = desktop.fetchPointer()

        override fun pointedBy(source: PointerArbiter.Source) = engine.pointedBy(source)

        override fun wakePointer(): Boolean = head.wakeIfResting()

        override fun dropPress() = engine.cancelGestures()

        override fun haptic(strong: Boolean) = VisionSession.haptic(strong)

        override fun onGlassesButtonsAct(act: Boolean) {
            usb.buttonsAsControls = act
        }

        override fun onAccessibilityChanged() {
            gestureTarget = null
            gestureTargetKey = null
            // Recreate the overlay so it becomes (or stops being) a trusted accessibility overlay.
            removeOverlay()
            overlayRetryAt = 0L
            updateCursor()
            notifyChanged()
        }

        override fun onDevicesChanged() {
            updateCursor()
            notifyChanged()
        }
    }

    private val voiceHost = object : Voice.Host {
        override fun onListening(heard: String) {
            scene?.showMessage(heard.ifEmpty { "Слушаю…" }, asked = true)
        }

        override fun onListened(said: String, used: Boolean) {
            scene?.showMessage(if (said.isEmpty()) "Не расслышал" else if (used) said else "Не понял: «$said»", asked = true)
        }

        override fun showMessage(text: String) = VisionSession.showMessage(text)

        override fun launch(app: AppEntry) = launchApp(app)

        override fun type(text: String): Boolean {
            remoteKeysTarget()?.let {
                it.text(text)
                return true
            }
            return keyTargetDisplay()?.let { keys.type(it, text) } ?: false
        }
    }

    // ------------------------------------------------------------ where the keyboard types

    private var keysFollow = -1

    /** What is typed goes to the window in use. [always]: something else may have taken the focus. */
    private fun followFocus(always: Boolean = false) {
        // Without the helper nobody can be told; it is made up for when the helper is there.
        if (!PrivilegedClient.isReady) keysFollow = -1
        val display = keyTargetDisplay().takeIf { active && PrivilegedClient.isReady } ?: return
        if (display == keysFollow && !always) return
        keysFollow = display
        keys.follow(display)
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

    // ------------------------------------------------------------ control without hands

    private fun dockWanted(): Boolean = when (prefs.dockMode) {
        DockMode.ALWAYS -> true
        DockMode.OFF -> false
        DockMode.AUTO -> head.pointing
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

    // ------------------------------------------------------------ refresh rate and density

    private val link = LinkGuard()
    private var wishedRate = -1
    private var wishedStereo = false

    private fun applyGlassesTiming() {
        if (!active) return
        val stereo = stereoTimingWanted || vrActive && com.unrealvision.vr.VrPlayback.format.isStereo || externalStereo
        if (stereo != wishedStereo || prefs.refreshRate != wishedRate) {
            wishedStereo = stereo
            wishedRate = prefs.refreshRate
            link.wish()
        }
        if (stereoTimingWanted && !usb.isConnected && !stereoUsbExplained) {
            stereoUsbExplained = true
            showMessage("Нет связи с очками. Выньте кабель и вставьте снова.")
        }
        val wanted = if (usb.isConnected) GlassesDisplayMode.wanted(usb.displayMode, stereo, prefs.refreshRate) else null
        // A mode the glasses turned down is not asked for again until another one was wanted.
        if (wanted != null && wanted != rejectedGlassesMode) rejectedGlassesMode = null
        val now = SystemClock.elapsedRealtime()
        if (wanted != null && wanted != pendingGlassesMode && wanted != rejectedGlassesMode && link.mayAsk(wanted, now)) {
            SessionLog.add("прошу очки: ${usb.displayMode} -> $wanted")
            link.ask(wanted, now)
            pendingGlassesMode = wanted
            usb.setDisplayMode(wanted) { accepted ->
                if (pendingGlassesMode == wanted) pendingGlassesMode = null
                if (!accepted && usb.isConnected) {
                    rejectedGlassesMode = wanted
                    SessionLog.add("очки не приняли ${wanted.width}×${wanted.height} при ${wanted.refreshRate} Гц")
                    if (stereoTimingWanted) showMessage("Очки не включают 3D. Картинка осталась обычной.")
                }
                // Something else may have been chosen while this request was on its way.
                applyGlassesTiming()
            }
        }
        applyAndroidRefreshRate()
    }

    private var stereoUsbExplained = false

    /** Asks Android for the rate the user chose, by our own windows only: that ends with them. */
    private fun applyAndroidRefreshRate() {
        val display = glassesDisplay ?: return
        if (!active) return
        val modes = display.supportedModes.map { ModeInfo(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
        val pick = if (prefs.refreshRate == 0) 0 else ModePicker.pick(modes, prefs.refreshRate)?.id ?: 0
        sceneHost?.setPreferredDisplayMode(pick)
        overlay?.setPreferredDisplayMode(pick)
    }

    /**
     * Earlier versions wrote a rate for the glasses into Android, which keeps it for good and goes
     * by it without this app as well.
     */
    private fun clearSystemMode() {
        val id = glassesDisplay?.displayId ?: return
        if (prefs.systemModeCleared || !PrivilegedClient.isReady || Build.VERSION.SDK_INT < 33) return
        prefs.systemModeCleared = true
        PrivilegedClient.async("", { it.exec("cmd display get-user-preferred-display-mode $id; cmd display clear-user-preferred-display-mode $id") }) {
            SessionLog.add("режим очков в Android был: ${it.trim()}; стёрт")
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
        if (prefs.densityOverridden) {
            prefs.densityOverridden = false
            commands += "wm density reset -d $id"
        }
        appliedDensity = null
        if (commands.isNotEmpty()) PrivilegedClient.async("", { it.exec(commands.joinToString("; ")) })
        // An external display shows the keyboard on the phone unless it was told otherwise.
        if (!prefs.keyboardOnPhone) PrivilegedClient.async(Unit, { it.setDisplayImePolicy(id, IME_POLICY_PHONE) })
    }

    // ------------------------------------------------------------ actions

    fun launchApp(app: AppEntry) {
        val display = glassesDisplay
        if (display == null || !active) {
            toast("Сначала подключите очки.")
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
            showMessage("Для окон нужен доступ.", "Настроить") { startOnPhone(SetupActivity::class.java) }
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
            showMessage("«${app.label}» защищает картинку, поэтому открыто на весь экран очков.", null, asked = true)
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
                    if (!started) showMessage("Приложение не открылось.", "Ещё раз", asked = true) { startOnDisplay(intent, displayId, preferPrivileged = true) }
                }
            } else {
                showMessage("Чтобы открывать приложения, нужен доступ.", "Настроить", asked = true) { startOnPhone(SetupActivity::class.java) }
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
        if (vrActive) {
            // The film lies over everything: Home would come up behind it.
            com.unrealvision.vr.VrPlayback.close()
            desktop.showHome(true)
        } else {
            desktop.showHome(!desktop.homeShown)
        }
    }

    fun goBack() {
        if (!active) return
        if (vrActive) {
            com.unrealvision.vr.VrPlayback.close()
            return
        }
        if (sceneFront) {
            when {
                desktop.panelShown -> desktop.hidePanel()
                desktop.overviewShown -> desktop.toggleOverview()
                desktop.homeShown -> if (scene?.backInHome() != true) desktop.showHome(false)
                else -> windows.focused?.displayId?.takeIf { it >= 0 }?.let { keys.key(it, KeyEvent.KEYCODE_BACK) }
            }
            return
        }
        val display = glassesDisplay ?: return
        if (PrivilegedClient.isReady) {
            keys.key(display.displayId, KeyEvent.KEYCODE_BACK)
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
        keyTargetDisplay()?.let { keys.key(it, keyCode) }
    }

    /** Text that is typed on the phone, as it is typed: [erase] characters go, then [add] comes. */
    fun edit(erase: Int, add: String) {
        remoteKeysTarget()?.let { target ->
            repeat(erase) { target.key(KeyEvent.KEYCODE_DEL) }
            if (add.isNotEmpty()) target.text(add)
            return
        }
        keyTargetDisplay()?.let { keys.edit(it, erase, add, ownFocus = it != glassesDisplay?.displayId) }
    }

    /** Keys and text for a computer's window, which go over the network instead of into Android. */
    interface RemoteKeys {
        fun key(keyCode: Int)

        /** One half of a key: false when a computer has no such key. */
        fun press(keyCode: Int, down: Boolean): Boolean
        fun text(value: String)
    }

    /** Set while a computer is connected. */
    var remoteKeys: RemoteKeys? = null

    /** A computer's window has the focus: keys go to the computer. */
    private fun remoteKeysTarget(): RemoteKeys? =
        remoteKeys?.takeIf { sceneFront && !desktop.homeShown && windows.focused?.remote == true }

    /** The computer's own pointer is drawn; ours is hidden over its window. */
    var remotePointerShown = false

    private fun keyTargetDisplay(): Int? {
        // Home is ours, and so is the field in it that apps are looked for with.
        if (sceneFront && !desktop.homeShown) return windows.focused?.displayId?.takeIf { it >= 0 }
        return glassesDisplay?.displayId
    }

    fun centerCursor() {
        engine.center()
        engine.wake()
    }

    // ------------------------------------------------------------ the phone's notifications

    /** A notification whose app has to be opened first: its package, its key and itself. */
    private var opening: Triple<String, String, android.app.Notification>? = null

    private fun syncNotices() {
        Notices.show = if (active && scene != null && prefs.notices) ::showNotice else null
    }

    private fun showNotice(notice: Notice, notification: android.app.Notification) {
        val current = scene ?: return
        if (!sceneFront) return
        val app = AppRepository.find(notice.packageName)
        val from = app?.label ?: notice.title
        if (notice.call) {
            current.showNotice(app?.icon, from, "Звонок: ${notice.title}", "Телефон") { setScreenOff(false) }
            return
        }
        val title = if (notice.secret) from else notice.title.ifEmpty { from }
        val text = if (notice.secret) "Новое уведомление" else notice.text
        current.showNotice(app?.icon, title, text, "Открыть") { openNotice(notice, notification) }
    }

    private fun openNotice(notice: Notice, notification: android.app.Notification) {
        val window = windows.windows.firstOrNull { it.packageName == notice.packageName }
        val app = AppRepository.find(notice.packageName)
        when {
            window != null && window.displayId >= 0 -> {
                desktop.activate(window)
                Notices.open(this.app, notice.key, notification, window.displayId)
            }
            app != null && windows.hosting && prefs.windowMode == WindowMode.SPACE && app.packageName !in prefs.directApps -> {
                // Its window first; what the notification is about is opened in it.
                opening = Triple(notice.packageName, notice.key, notification)
                launchApp(app)
                if (windows.windows.none { it.packageName == notice.packageName }) opening = null
            }
            else -> Notices.open(this.app, notice.key, notification, glassesDisplay?.displayId ?: -1)
        }
    }

    // ------------------------------------------------------------ the phone's screen

    fun toggleScreenOff() = panel.toggle()

    fun setScreenOff(off: Boolean) = panel.setDark(off)

    override val sessionRunning: Boolean get() = active

    override val glassesThere: Boolean get() = glassesDisplay != null

    override val glassesRate: Float get() = displayRefreshRate

    override fun onTouchesBlocked(blocked: Boolean) {
        engine.blocked = blocked
    }

    override fun onPanelChanged() {
        devices.sync(active && glassesDisplay != null)
        updateAirMouse()
        notifyChanged()
    }

    // ------------------------------------------------------------ messages

    override fun showMessage(text: String) = showMessage(text, null)

    /**
     * Says [text] on the glasses, with a button called [actionTitle] that does [action], and on the
     * phone. What was said within the last minute is left out unless the user [asked] for it by
     * something he did.
     */
    fun showMessage(text: String, actionTitle: String?, asked: Boolean = false, action: () -> Unit = {}) {
        if (scene?.showMessage(text, actionTitle, asked, action) != false) toast(text)
    }

    /** Opens one of our own pages on the phone's screen. */
    private fun startOnPhone(page: Class<out Activity>) {
        setScreenOff(false)
        val options = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle()
        try {
            (phoneActivity.get() ?: app).startActivity(Intent(app, page).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options)
        } catch (t: Throwable) {
            Log.w(TAG, "could not open $page: $t")
        }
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
            return sceneTarget
        }
        if (PrivilegedClient.isReady) {
            if (nativeTarget == null || nativeTargetDisplay != display.displayId) {
                nativeTargetDisplay = display.displayId
                nativeTarget = MotionEventTarget(NativeDispatcher(display.displayId))
            }
            return nativeTarget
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

    /** The apps have menus of their own for the second button; what is ours has the window's. */
    override fun interceptOther(x: Float, y: Float, button: PointerButton): Boolean {
        if (handsFree.dock.covers(x, y)) return true
        return sceneFront && scene != null && desktop.pressOther(button)
    }

    /** The cursor is on the picture of a computer's window. */
    private val overRemote: Boolean
        get() = sceneFront && desktop.pointing && !desktop.homeShown &&
            windows.desk.windowAt(engine.x, engine.y)?.let { it.remote && windows.desk.contentRect(it).contains(engine.x, engine.y) } == true

    override val mouseOnly: Boolean get() = overRemote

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
            dwellOn = live && head.pointing && prefs.dwellScope != DwellScope.OFF,
            dwellMs = prefs.dwellMs,
            dwellEverywhere = prefs.dwellScope == DwellScope.EVERYWHERE,
        )
        val dockDirty = handsFree.onCursorMoved()
        val progress = handsFree.progress
        if (sceneFront && current != null) {
            // Over a computer's window its own pointer shows where the cursor is.
            current.updateCursor(engine.x, engine.y, engine.visible && !(remotePointerShown && overRemote), engine.pressed, size, progress)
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
        followFocus()
    }

    override fun onWindowFocused(window: VdWindow?) = followFocus()

    override fun onWindowContentResized(window: VdWindow) {
        scene?.onWindowContentResized(window)
    }

    override fun onWindowSettled(window: VdWindow) {
        keeper.onSettled(window)
        // An app that starts takes the keyboard along to its own window, also when another is in use.
        if (window.phase == WindowPhase.LIVE) followFocus(always = true)
        val (name, key, notification) = opening ?: return
        if (window.packageName != name || window.phase == WindowPhase.STARTING) return
        opening = null
        if (window.phase == WindowPhase.LIVE) Notices.open(app, key, notification, window.displayId)
    }

    override fun onWindowClosed(window: VdWindow) {
        if (opening?.first == window.packageName) opening = null
        keeper.onClosed(window)
    }

    /** It answers the opening of an app, every time. */
    override fun onWindowError(message: String) = showMessage(message, null, asked = true)

    // ------------------------------------------------------------ NrealAirUsb.Listener

    private var linkSaid = ""

    /** How things stand, for the journal. */
    fun situation(): String = "сеанс ${if (active) "идёт" else "не идёт"}, картинка: ${glassesDisplay?.let { "${it.displayId} $displaySize@$displayRefreshRate" } ?: "нет"}, " +
        "USB: есть ${usb.isPresent}, право ${usb.hasPermission()}, связь ${usb.isConnected}, прошивка ${usb.firmware}, видео ${if (com.unrealvision.vr.VrPlayback.active) com.unrealvision.vr.VrPlayback.format.toString() else "нет"}, режим ${usb.displayMode}, " +
        "доступ ${PrivilegedClient.state}, окна ${windows.windows.map { it.packageName + ":" + it.phase }}, сцена ${sceneHost?.javaClass?.simpleName}"

    override fun onGlassesChanged() {
        val now = "очки по USB: связь ${usb.isConnected}, режим ${usb.displayMode}"
        if (now != linkSaid) SessionLog.add(now)
        linkSaid = now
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

    override fun onGlassesButton(event: ButtonEvent) = devices.onGlassesButton(event)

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
    /** After the session was ended the glasses' display comes and goes once more by itself. */
    private const val STOP_QUIET_MS = 10_000L
    private const val PLUG_WAIT_MS = 10_000L

    /** So long a film waits for the glasses to come back. */
    private const val FILM_WAITS_MS = 60_000L

    /** How long the apps of a stopped session are kept, asleep, for the next one. */
    private const val PARK_SECONDS = 30 * 60

    /** Half of the view and a bit, radians: what counts as being looked at. */
    private const val IN_VIEW = 0.45
    private const val FAR_AWAY = 9.0

    private const val DEFAULT_FRAME_SECONDS = 1.0 / 60

    /** Gaps in the glasses' sensor stream shorter than this do not count as losing the head. */
    private const val HEAD_LOST_MS = 2500L

    /** Part of the picture's height one press of a dock scroll button moves the content by. */
    private const val DOCK_SCROLL_FRACTION = 0.35f
}
