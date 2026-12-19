package com.unrealvision.session

import android.app.Activity
import android.app.ActivityOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.util.DisplayMetrics
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Toast
import com.unrealvision.ControlMode
import com.unrealvision.Prefs
import com.unrealvision.WindowMode
import com.unrealvision.a11y.VisionAccessibilityService
import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import com.unrealvision.core.display.ModeInfo
import com.unrealvision.core.display.ModePicker
import com.unrealvision.core.glasses.ButtonEvent
import com.unrealvision.core.glasses.GlassesDisplayMode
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

    /** Whether the launcher is shown over the windows (virtual-display modes). */
    var launcherVisible = true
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
    }

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun notifyChanged() {
        for (listener in ArrayList(listeners)) listener()
        scene?.syncLauncher()
    }

    // ------------------------------------------------------------ lifecycle

    /** Starts the session, or makes sure a running one is still showing on the glasses. */
    fun start() {
        val fresh = !active
        if (fresh) {
            active = true
            VisionService.start(app)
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
            applyMode()
            applyGlassesTiming()
            applyNativeDensity()
            applyNativeImePolicy()
            engine.center()
        }
        updateAirMouse()
        // Only a missing scene is (re)created here: a running app on the glasses stays in front.
        if (scene == null) showScene()
        notifyChanged()
    }

    fun stop() {
        if (!active) return
        setScreenOff(false)
        active = false
        handler.removeCallbacks(panelRestore)
        handler.removeCallbacks(sceneRecover)
        cancelSceneCheck()
        airMouse.stop()
        engine.cancelGestures()
        engine.hide()
        windows.closeAll()
        PrivilegedClient.async(Unit, { it.releaseAllVirtualDisplays() })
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
                updateAirMouse()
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
            windows.setDisplaySize(displaySize)
            syncUiDensity()
            windows.relayout()
        }

        if (newDisplay) {
            Log.i(TAG, "glasses display ${found.displayId}: $displaySize @ $displayRefreshRate Hz")
            engine.cancelGestures()
            removeOverlay()
            overlayRetryAt = 0L
            appliedUserMode = null
            appliedDensity = null
            engine.center()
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
        updateAirMouse()
        updateCursor()
        notifyChanged()
    }

    private fun onGlassesGone() {
        Log.i(TAG, "glasses display gone")
        engine.cancelGestures()
        removeOverlay()
        cancelSceneCheck()
        // Switching the glasses between 2D and 3D drops the display for a moment; only give the
        // phone its screen back when it stays away.
        if (screenOff) handler.postDelayed(panelRestore, PANEL_RESTORE_DELAY_MS)
    }

    private fun syncUiDensity() {
        val height = windows.viewport.height.coerceAtLeast(1)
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
        startOnDisplay(intent, display.displayId, preferPrivileged = false)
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
        created.syncLauncher()
        updateCursor()
        notifyChanged()
    }

    fun detachScene(old: GlassesScene) {
        val current = scene === old
        if (current) {
            engine.cancelGestures()
            scene = null
            sceneHost = null
            sceneFront = false
        }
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
        if (scene !== reporter || sceneFront == front) return
        engine.cancelGestures()
        sceneFront = front
        if (front) scene?.syncLauncher()
        updateCursor()
        notifyChanged()
    }

    // ------------------------------------------------------------ modes and settings

    /** The mode actually in use: the chosen one, or direct output while Shizuku is unavailable. */
    val effectiveMode: WindowMode
        get() = if (prefs.windowMode.needsPrivileges && !PrivilegedClient.isReady) WindowMode.NATIVE else prefs.windowMode

    /** Switches the window mode. Returns false when the mode's requirements are not met. */
    fun setMode(mode: WindowMode): Boolean {
        if (mode.needsPrivileges && !PrivilegedClient.isReady) {
            showMessage("Этот режим использует виртуальные дисплеи — нужен запущенный Shizuku с выданным доступом.")
            return false
        }
        if (prefs.windowMode == mode) applyMode() else prefs.windowMode = mode
        return true
    }

    private fun applyMode() {
        val mode = effectiveMode
        if (windows.mode == mode) return
        engine.cancelGestures()
        windows.setMode(mode)
        launcherVisible = true
        syncUiDensity()
        windows.relayout()
        applyGlassesTiming()
        engine.clampToBounds()
        scene?.rebuild()
        if (mode == WindowMode.MONO && active && !usb.isConnected) {
            showMessage("Нет доступа к очкам по USB: переключите их в 3D-режим кнопкой, иначе окно увидят оба глаза.")
        }
    }

    private fun applySettings() {
        engine.applySettings()
        airMouse.applySettings()
        sceneTarget?.style = prefs.pointerStyle
        nativeTarget?.style = prefs.pointerStyle
        applyMode()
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
        updateAirMouse()
        engine.clampToBounds()
        if (densityBefore != appliedUiDensity) scene?.rebuild()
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
                showMessage("Shizuku отключился. Экран телефона включится после двойного нажатия кнопки питания.")
            }
        }
        if (active) {
            applyMode()
            applyGlassesTiming()
            applyNativeDensity()
            applyNativeImePolicy()
        }
        notifyChanged()
    }

    fun onAccessibilityChanged() {
        if (!::app.isInitialized) return
        gestureTarget = null
        gestureTargetKey = null
        // Recreate the overlay so it becomes (or stops being) a trusted accessibility overlay.
        removeOverlay()
        overlayRetryAt = 0L
        updateCursor()
        notifyChanged()
    }

    fun onUsbPermissionResult() {
        if (!::app.isInitialized) return
        if (usb.hasPermission()) usb.connect()
        notifyChanged()
    }

    private fun updateAirMouse() {
        if (active && prefs.controlMode == ControlMode.AIR_MOUSE && glassesDisplay != null) airMouse.start() else airMouse.stop()
    }

    // ------------------------------------------------------------ refresh rate and density

    private fun applyGlassesTiming() {
        if (!active) return
        val wanted = GlassesDisplayMode.pick(windows.mode == WindowMode.MONO, prefs.refreshRate)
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
        if (windows.mode.needsPrivileges) {
            windows.launch(app)
            setLauncherVisible(false)
            if (!sceneFront) showScene()
            return
        }
        sceneHost?.yieldToApps()
        startOnDisplay(app.launchIntent(), display.displayId, preferPrivileged = true)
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
                toast("Телефон не разрешил запуск на экране очков. Попробуйте с Shizuku.")
            }
        }
    }

    /** True when there is something behind the launcher to go back to. */
    val canHideLauncher: Boolean get() = windows.mode.needsPrivileges && windows.windows.isNotEmpty()

    fun setLauncherVisible(visible: Boolean) {
        val next = visible || !canHideLauncher
        if (launcherVisible == next) return
        engine.cancelGestures()
        launcherVisible = next
        scene?.syncLauncher()
        notifyChanged()
    }

    fun goHome() {
        if (!active) return
        if (!sceneFront || scene == null) {
            launcherVisible = true
            showScene()
            return
        }
        setLauncherVisible(!launcherVisible)
    }

    fun goBack() {
        if (!active) return
        if (sceneFront) {
            if (!windows.mode.needsPrivileges) return
            if (launcherVisible) {
                setLauncherVisible(false)
            } else {
                windows.focused?.displayId?.takeIf { it >= 0 }?.let { injectKey(it, KeyEvent.KEYCODE_BACK) }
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

    /** Keys can only be sent to other apps through the privileged service. */
    val canSendKeys: Boolean get() = PrivilegedClient.isReady

    fun sendKey(keyCode: Int) {
        val displayId = keyTargetDisplay() ?: return
        injectKey(displayId, keyCode)
    }

    /** Pastes the clipboard into the focused app, optionally followed by Enter. */
    fun pasteClipboard(pressEnter: Boolean) {
        handler.postDelayed({
            sendKey(KeyEvent.KEYCODE_PASTE)
            if (pressEnter) handler.postDelayed({ sendKey(KeyEvent.KEYCODE_ENTER) }, PASTE_ENTER_DELAY_MS)
        }, PASTE_DELAY_MS)
    }

    private fun keyTargetDisplay(): Int? {
        if (sceneFront && windows.mode.needsPrivileges) return windows.focused?.displayId?.takeIf { it >= 0 }
        return glassesDisplay?.displayId
    }

    private fun injectKey(displayId: Int, keyCode: Int) {
        val now = SystemClock.uptimeMillis()
        fun event(action: Int) = KeyEvent(
            now, now, action, keyCode, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD,
        )
        PrivilegedClient.call(Unit) {
            // Keys only arrive on the display that has the focus.
            it.focusDisplay(displayId)
            it.injectKey(event(KeyEvent.ACTION_DOWN), displayId)
            it.injectKey(event(KeyEvent.ACTION_UP), displayId)
        }
    }

    fun centerCursor() {
        engine.center()
        engine.wake()
    }

    /** Volume keys seen by the accessibility service. Returns true when the key was used up. */
    fun onHardwareKey(event: KeyEvent): Boolean {
        if (!::app.isInitialized || !active || !prefs.volumeKeysAsButtons) return false
        when (event.keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) engine.primaryDown()
                if (event.action == KeyEvent.ACTION_UP) engine.primaryUp()
                return true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> {
                if (event.action == KeyEvent.ACTION_UP) goBack()
                return true
            }
        }
        return false
    }

    // ------------------------------------------------------------ phone screen

    fun toggleScreenOff() = setScreenOff(!screenOff)

    /**
     * Darkens the phone while the glasses keep showing. With Shizuku the panel itself is powered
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
            PrivilegedClient.State.READY -> "Shizuku ✓"
            PrivilegedClient.State.CONNECTING -> "Shizuku…"
            else -> "без Shizuku"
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
        get() = if (glassesDisplay == null) IRect(0, 0, 0, 0) else windows.viewport

    override fun pointerTarget(): PointerTarget? {
        val display = glassesDisplay ?: return null
        val current = scene
        if (sceneFront && current != null) {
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
            gestureTarget = service.gestureTarget(display.displayId) { windows.viewport }
        }
        return gestureTarget
    }

    override fun onCursorChanged() = updateCursor()

    override fun onBack() = goBack()

    override fun onHome() = goHome()

    override fun onThreeFingerHold() = toggleScreenOff()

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
        val size = cursorSize()
        val current = scene
        if (sceneFront && current != null) {
            current.updateCursor(engine.x, engine.y, engine.visible, engine.pressed, size)
            overlay?.update(0f, 0f, false, false, size)
            return
        }
        current?.updateCursor(0f, 0f, false, false, size)
        if (!active || glassesDisplay == null) return
        ensureOverlay()?.update(engine.x, engine.y, engine.visible, engine.pressed, size)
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
        overlay?.remove()
        overlay = null
    }

    // ------------------------------------------------------------ WindowController.Listener

    override fun onWindowsChanged() {
        if (windows.windows.isEmpty()) launcherVisible = true
        scene?.onWindowsChanged()
        for (listener in ArrayList(listeners)) listener()
    }

    override fun onWindowContentResized(window: VdWindow) {
        scene?.onWindowContentResized(window)
    }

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
    }

    /** Sends pointer events to an app that runs directly on the glasses' display. */
    private class NativeDispatcher(private val displayId: Int) : EventDispatcher {
        override fun gripBounds(x: Float, y: Float): IRect = windows.viewport

        override fun dispatch(event: MotionEvent) {
            PrivilegedClient.call(Unit) { it.injectMotion(event, displayId) }
        }
    }

    private const val CURSOR_DP = 22f
    private const val SCENE_START_TIMEOUT_MS = 2500L
    private const val SCENE_RECOVER_DELAY_MS = 300L
    private const val SCENE_RECOVER_WINDOW_MS = 10_000L
    private const val MAX_SCENE_RECOVERIES = 3
    private const val OVERLAY_RETRY_MS = 2000L

    /** Values of WindowManager's display IME policy. */
    private const val IME_POLICY_LOCAL = 0
    private const val IME_POLICY_PHONE = 1
    private const val PANEL_RESTORE_DELAY_MS = 6000L
    private const val PASTE_DELAY_MS = 400L
    private const val PASTE_ENTER_DELAY_MS = 200L
}
