package com.unrealvision.scene

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import com.unrealvision.Prefs
import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import com.unrealvision.core.alignDown
import com.unrealvision.core.desk.Desk
import com.unrealvision.core.desk.DeskMetrics
import com.unrealvision.core.desk.DeskPointer
import com.unrealvision.core.desk.DeskWindow
import com.unrealvision.core.desk.ShellState
import com.unrealvision.core.desk.Workspace
import com.unrealvision.core.layout.SpaceLayout
import com.unrealvision.core.tracking.ScreenProjection
import com.unrealvision.core.workspace.TaskChoice
import com.unrealvision.core.workspace.TaskLine
import com.unrealvision.core.workspace.WindowPhase
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.privileged.PrivilegedService
import com.unrealvision.ui.AppEntry

/** One app window: where it stands, and the virtual display (or a computer's screen) it shows. */
class VdWindow(key: Int) : DeskWindow(key) {
    /** Id of the virtual display, or -1 while there is none (yet, or any more). */
    var displayId = -1
    var released = false

    /** Released only because the session ended: its display stays with the helper, for the next one. */
    var left = false

    /** Resolution and density of the virtual display. */
    var contentWidth = 0
    var contentHeight = 0
    var dpi = 0

    var title = ""
    var packageName: String? = null

    /** The activity it was opened with, as `package/class`, to open it again. */
    var component: String? = null

    var surface: Surface? = null

    /** The task that runs in it, as last seen; -1 unknown. */
    var taskId = -1

    /** Whether its app draws, or the window only keeps the place and the last picture. */
    var phase = WindowPhase.STARTING

    /** What to start on the display once it is there. */
    var pendingIntent: Intent? = null

    /** An app that is in use on the phone's own screen is left there. */
    var polite = false

    /** Its display is being made. */
    var creating = false

    /** Its app was running in it when the helper went, and lies on the phone's screen now. */
    var fell = false

    /** The window's display belongs to the virtual device that carries the glasses' sensors. */
    @Volatile var headSensors = false

    /** A computer's screen streamed over the network, not a virtual display of this phone. */
    var remote: Boolean
        get() = fixedPicture
        set(value) {
            fixedPicture = value
        }

    /** Counts the displays it had: an answer about an earlier one is told by it. */
    var life = 0
}

/**
 * The windows of the desktop and the virtual displays behind them. Where everything stands is
 * decided by [desk]; this carries it out: creates, sizes and releases displays, starts apps on
 * them, and tells the others what changed. It outlives the scene that draws it, so the desktop
 * survives the glasses re-connecting.
 */
class WindowController(private val prefs: Prefs) {

    /** Where the picture and the input of a computer's window go. */
    interface RemoteHost {
        /** The window's picture can go to [surface] now (null: not any more). */
        fun onRemoteSurface(window: VdWindow, surface: Surface?)

        /** The user closed the window. */
        fun onRemoteClosed(window: VdWindow)

        /** Pointer input over the picture, in the stream's own pixels. */
        fun onRemotePointer(window: VdWindow, event: android.view.MotionEvent)
    }

    var remoteHost: RemoteHost? = null

    interface Listener {
        /** The windows, their frames or the one in use changed. */
        fun onWindowsChanged()

        /** Another window is the one in use now. */
        fun onWindowFocused(window: VdWindow?)

        /** The window's resolution changed; its buffer must be resized before this returns. */
        fun onWindowContentResized(window: VdWindow)

        /** The app of [window] draws, or it became clear that it will not. */
        fun onWindowSettled(window: VdWindow)

        /** The user closed [window]. */
        fun onWindowClosed(window: VdWindow)

        fun onWindowError(message: String)
    }

    var listener: Listener? = null

    /** The rules and places. Change it through [change], so that what follows from it happens. */
    val desk = Desk<VdWindow>()

    /** All windows, the ones put away too, from the bottom to the top. */
    val windows: List<VdWindow> get() = desk.windows
    val focused: VdWindow? get() = desk.focused

    /** The planes as they stand now. */
    val space: SpaceLayout get() = desk.layout

    private val handler = Handler(Looper.getMainLooper())
    private var nextKey = 1

    /** Apps can be shown in windows (rather than only directly on the glasses). */
    val hosting: Boolean get() = PrivilegedClient.isReady

    /** One eye's picture of the glasses. */
    var displaySize = Size(1920, 1080)
        private set

    /** Density of the interface on the glasses, which also sizes the windows' bars. */
    var uiDensity = 1.8f

    /** The layout was replaced: whoever keeps canvas positions has to move them along. */
    var onSpaceChanged: ((SpaceLayout, SpaceLayout) -> Unit)? = null

    /** Where the pointer is on the desktop. */
    val pointer = DeskPointer(desk)

    /** What the shell shows. Assigning lays the desktop out anew. */
    var shell: ShellState
        get() = desk.shell
        set(value) {
            if (value == desk.shell) return
            change(commit = false) {
                shell = value
                layOut()
            }
        }

    /** Size of the canvas everything is laid out on. */
    val sceneSize: Size get() = space.canvas

    /** One eye's picture, in display pixels: what an app shown directly fills. */
    val physicalViewport: IRect get() = IRect(0, 0, displaySize.width, displaySize.height)

    val viewport: IRect get() = sceneSize.let { IRect(0, 0, it.width, it.height) }

    fun planeRect(index: Int): IRect = space.rect(index.coerceIn(0, space.count - 1))

    /** The plane the shell's piece [key] is on. */
    fun shellPlane(key: Int): Int = space.indexOf(key)

    /** The part of the canvas the cursor is in: hands-free buttons and scrolling go by it. */
    val homeArea: IRect
        get() {
            val at = space.planes.getOrNull(pointer.plane)?.key ?: Desk.HOME
            if (at >= Desk.SCREENS || at == Desk.HOME) return planeRect(pointer.plane)
            return focused?.takeIf { !shell.home && it.slot >= 0 }?.let { planeRect(it.slot) } ?: planeRect(0)
        }

    // ------------------------------------------------------------ changing the desktop

    /**
     * Does [edit] to the desktop and everything that follows from it: frames, displays, the
     * keyboard's window, whoever listens. Without [commit] pictures are only stretched for now, as
     * while something is being pulled; [settle] makes them sharp.
     */
    fun <T> change(commit: Boolean = true, edit: Desk<VdWindow>.() -> T): T {
        val before = desk.layout
        val used = desk.focused
        val resting = windows.filter { it.minimized }.toSet()
        val result = desk.edit()
        val after = desk.layout
        if (after !== before) onSpaceChanged?.invoke(before, after)
        for (window in windows) if (window.minimized != window in resting) onMinimized(window)
        if (commit) settle()
        if (desk.focused !== used) listener?.onWindowFocused(desk.focused)
        listener?.onWindowsChanged()
        return result
    }

    /** Lays everything out anew after a setting, the picture's size or the interface changed. */
    fun relayout() = change {
        metrics = measure()
        layOut()
    }

    /** What the settings and the glasses' picture say about sizes. */
    fun measure() = DeskMetrics(
        view = displaySize,
        focal = ScreenProjection.focalLength(displaySize.width, displaySize.height, prefs.glassesFov.toFloat()),
        seen = prefs.windowSize.coerceIn(Prefs.MIN_WINDOW_SIZE, Prefs.MAX_WINDOW_SIZE).toDouble(),
        gap = Math.toRadians(prefs.spaceGap.coerceIn(0, 15).toDouble()),
        handle = (HANDLE_DP * uiDensity).toInt().alignDown(2),
        label = (LABEL_DP * uiDensity).toInt().alignDown(2),
        title = (TITLE_DP * uiDensity).toInt().alignDown(2),
        zoneGap = (ZONE_GAP_DP * uiDensity).toInt().alignDown(2),
        margin = (MARGIN_DP * uiDensity).toInt(),
        snap = SNAP_EDGE_DP * uiDensity,
        window = Size(prefs.spaceWindowWidth, prefs.spaceWindowHeight),
    )

    private val commitContents = Runnable { commit() }

    /** Sizes the displays to their windows, once things have come to rest for a moment. */
    fun settle() {
        handler.removeCallbacks(commitContents)
        handler.postDelayed(commitContents, COMMIT_DELAY_MS)
    }

    private fun commit() {
        for (window in windows) {
            // What cannot be seen is sized when it is shown again.
            if (window.remote || window.minimized) continue
            val size = desk.contentSize(window)
            setContent(window, size.width, size.height, prefs.spaceWindowDpi)
        }
    }

    /** Records the size of one eye's picture; the caller follows up with [relayout]. */
    fun setDisplaySize(size: Size) {
        displaySize = size
    }

    // ------------------------------------------------------------ windows

    /**
     * Opens [app] in a window of its own, or brings the one it has forward; a new one goes where
     * the user looks ([look] radians right of the front, [lookPitch] up). [task] is where the app
     * already runs, when it came up in the window of another.
     */
    fun launch(app: AppEntry, look: Double, lookPitch: Double, task: Int = -1): VdWindow? {
        if (!hosting) return null
        val existing = windows.firstOrNull { it.packageName == app.packageName }
        if (existing == null && windows.size >= MAX_WINDOWS) {
            listener?.onWindowError("Окон уже $MAX_WINDOWS. Закройте одно, и «${app.label}» откроется.")
            return null
        }
        val window = existing ?: VdWindow(nextKey++)
        window.title = app.label
        window.packageName = app.packageName
        window.component = app.component.flattenToString()
        window.upright = app.upright
        window.pendingIntent = app.launchIntent()
        if (task >= 0) window.taskId = task
        if (existing != null) {
            change {
                if (window.minimized) setMinimized(window, false)
                focus(window)
            }
        } else {
            change(commit = false) {
                open(window, look, lookPitch)
                // More than can be looked at at once: the one used longest ago steps back into the dock.
                if (windows.count { !it.minimized } > MAX_SHOWN) idlest()?.let { setMinimized(it, true) }
            }
        }
        open(window, polite = false)
        return window
    }

    /**
     * Gets [window]'s app going in it, making its display first if there is none. [polite]: an app
     * that is being used on the phone's own screen stays there.
     */
    fun open(window: VdWindow, polite: Boolean) {
        if (window.remote || window.released || !hosting) return
        val intent = window.pendingIntent ?: window.component?.let(::launchIntent) ?: return
        window.polite = polite
        if (window.phase != WindowPhase.LIVE) settle(window, WindowPhase.STARTING)
        if (window.displayId >= 0) {
            window.pendingIntent = null
            bring(window, intent, polite)
        } else {
            window.pendingIntent = intent
            if (!window.creating) createDisplay(window)
        }
    }

    /** What became of a window whose app was asked to start. */
    fun settle(window: VdWindow, phase: WindowPhase) {
        if (window.phase == phase) return
        window.phase = phase
        listener?.onWindowSettled(window)
        listener?.onWindowsChanged()
    }

    /** Sizes a new window's display and asks the helper for it. */
    private fun createDisplay(window: VdWindow) {
        val size = desk.contentSize(window)
        setContent(window, size.width, size.height, prefs.spaceWindowDpi)
        window.creating = true
        val life = ++window.life
        val name = DISPLAY_NAME_PREFIX + window.key
        val width = window.contentWidth
        val height = window.contentHeight
        val dpi = window.dpi
        val surface = window.surface.takeIf { !window.minimized }
        // A few windows run at the glasses' full rate; more than that would only make heat.
        val rate = if (windows.count { it !== window && it.displayId >= 0 } < FULL_RATE_WINDOWS) pictureRate() else minOf(pictureRate(), 60)
        val closeApps = prefs.closeAppsWithWindow
        val sensors = prefs.headSensorsForApps
        PrivilegedClient.async(
            -1,
            { service ->
                if (!sensors) return@async service.createVirtualDisplay(name, width, height, dpi, surface, rate.toFloat(), closeApps)
                // The glasses' sensors for the app, if the system lets us; a plain window otherwise.
                val id = try {
                    service.createSensorDisplay(name, width, height, dpi, surface, rate.toFloat(), closeApps)
                } catch (t: Throwable) {
                    -1
                }
                window.headSensors = id >= 0
                if (id >= 0) id else {
                    sensorFailure = try { service.sensorStatus() } catch (t: Throwable) { t.toString() }
                    service.createVirtualDisplay(name, width, height, dpi, surface, rate.toFloat(), closeApps)
                }
            },
        ) { id ->
            sensorFailure?.let { reason ->
                sensorFailure = null
                Log.w(TAG, "head sensors for apps: $reason")
                listener?.onWindowError("Поворот головы в «${window.title}» не работает. Окно открыто как обычно.")
            }
            // Closed in the meantime, or asked for once more by a helper that has gone since.
            if (window.released || window.life != life) {
                if (id >= 0 && !window.left) PrivilegedClient.async(Unit, { it.closeVirtualDisplay(id, false) })
                return@async
            }
            window.creating = false
            if (id < 0) {
                if (PrivilegedClient.isReady) settle(window, WindowPhase.FAILED)
                return@async
            }
            window.displayId = id
            onDisplayReady(window, width, height, dpi, surface)
        }
    }

    /** [window] has a display of [width] × [height] drawing on [surface]: catches up with what changed meanwhile. */
    private fun onDisplayReady(window: VdWindow, width: Int, height: Int, dpi: Int, surface: Surface?) {
        if (window.contentWidth != width || window.contentHeight != height || window.dpi != dpi) {
            applyContent(window)
        } else if (window.surface.takeIf { !window.minimized } !== surface) {
            pushSurface(window)
        }
        applyImePolicy(window)
        window.pendingIntent?.let { bring(window, it, window.polite) }
        window.pendingIntent = null
        if (window === focused) listener?.onWindowFocused(window)
        listener?.onWindowsChanged()
    }

    /** The app is already there, or its task is brought with what it was doing, or it is started: in that order. */
    private fun bring(window: VdWindow, intent: Intent, polite: Boolean) {
        val id = window.displayId
        val pkg = window.packageName ?: return
        val task = window.taskId
        val ours = windows.mapNotNull { w -> w.displayId.takeIf { it >= 0 } }.toSet()
        PrivilegedClient.async(-1 to false, { service ->
            val tasks = service.listTasks().mapNotNull { TaskLine.decode(it) }
            when (val choice = TaskChoice.of(pkg, task, id, tasks, ours, polite)) {
                is TaskChoice.Keep -> choice.task to true
                is TaskChoice.InUse -> IN_USE to true
                is TaskChoice.Bring ->
                    if (service.bringTask(choice.task, id)) choice.task to true else -1 to service.startActivityOnDisplay(intent, id)
                TaskChoice.Start -> -1 to service.startActivityOnDisplay(intent, id)
            }
        }) { (found, ok) ->
            if (window.released || window.displayId != id) return@async
            when {
                found == IN_USE -> settle(window, WindowPhase.ELSEWHERE)
                ok -> if (found >= 0) window.taskId = found
                else -> settle(window, WindowPhase.FAILED)
            }
        }
    }

    /** Makes [window] the one in use; it comes to the top. */
    fun focus(window: VdWindow) {
        if (focused === window && windows.lastOrNull() === window) return
        change(commit = false) { focus(window) }
    }

    fun close(window: VdWindow) {
        if (window !in windows) return
        listener?.onWindowClosed(window)
        release(window)
        change { remove(window) }
    }

    fun closeAll() {
        for (window in windows) {
            listener?.onWindowClosed(window)
            release(window)
        }
        change { clear() }
    }

    private fun release(window: VdWindow) {
        window.released = true
        if (window.remote) {
            remoteHost?.onRemoteClosed(window)
            return
        }
        val id = window.displayId
        window.displayId = -1
        val closeApp = prefs.closeAppsWithWindow
        if (id >= 0) PrivilegedClient.async(Unit, { it.closeVirtualDisplay(id, closeApp) })
    }

    /** Lets go of the windows but leaves their displays and apps to the helper. */
    fun leaveAll() {
        for (window in windows) {
            window.released = true
            window.left = true
            if (window.remote) remoteHost?.onRemoteClosed(window)
        }
        change { clear() }
    }

    /** Put away, an app rests after a moment: its display draws on nothing. Taken out again it goes on. */
    private fun onMinimized(window: VdWindow) {
        if (window.remote) return
        if (!window.minimized) pushSurface(window)
        else handler.postDelayed({ if (window.minimized && !window.released) pushSurface(window) }, REST_DELAY_MS)
    }

    /**
     * The helper is gone and took every virtual display with it. The windows keep their places,
     * asleep; their apps went to the phone's screen and are fetched when it is back. One that was in
     * use there all along, or had closed by itself, still waits to be asked for.
     */
    fun onPrivilegesLost() {
        var changed = false
        for (window in windows) {
            if (window.remote || (window.displayId < 0 && !window.creating)) continue
            window.displayId = -1
            window.headSensors = false
            window.creating = false
            window.life++
            if (window.phase == WindowPhase.LIVE || window.phase == WindowPhase.STARTING) {
                window.fell = true
                window.phase = WindowPhase.ASLEEP
            }
            changed = true
        }
        if (changed) listener?.onWindowsChanged()
    }

    /**
     * Takes over the displays the helper kept while this app was away ([lines], see
     * listVirtualDisplays). Returns the ids of those that belong to no window any more.
     */
    fun adopt(lines: List<String>, tasks: List<TaskLine>): List<Int> {
        val orphans = ArrayList<Int>()
        for (line in lines) {
            val parts = line.split('\t')
            val id = parts.getOrNull(0)?.toIntOrNull() ?: continue
            if (windows.any { it.displayId == id }) continue
            val key = parts.getOrNull(1)?.removePrefix(DISPLAY_NAME_PREFIX)?.toIntOrNull()
            val window = windows.firstOrNull { it.key == key && it.displayId < 0 && !it.remote && !it.creating }
            if (window == null) {
                orphans += id
                continue
            }
            window.displayId = id
            window.life++
            val size = desk.contentSize(window)
            setContent(window, size.width, size.height, prefs.spaceWindowDpi)
            applyContent(window)
            applyImePolicy(window)
            tasks.firstOrNull { it.display == id && it.packageName == window.packageName }?.let {
                window.taskId = it.id
                window.phase = WindowPhase.LIVE
            }
        }
        listener?.onWindowsChanged()
        return orphans
    }

    private fun launchIntent(component: String): Intent? = android.content.ComponentName.unflattenFromString(component)?.let {
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(it)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
    }

    // ------------------------------------------------------------ after a restart

    /** Everything that stands on the desktop, to be remembered. */
    fun snapshot(boot: Int): Workspace {
        val kept = windows.filter { !it.remote && it.component != null }
        return Workspace(desk.screens, kept.map { desk.save(it, it.component!!, it.title, it.taskId) }, kept.indexOf(focused), desk.frontYaw, boot)
    }

    /**
     * Puts the screens of [workspace] and its windows where they were, on an empty desktop. The
     * windows are asleep: their apps are brought back by [open].
     */
    fun putBack(workspace: Workspace) {
        nextKey = maxOf(nextKey, (workspace.windows.maxOfOrNull { it.key } ?: 0) + 1)
        change {
            restore(workspace)
            var used: VdWindow? = null
            workspace.windows.take(MAX_WINDOWS).forEachIndexed { index, saved ->
                if (windows.any { it.packageName == saved.packageName }) return@forEachIndexed
                // One that was opened before the desktop was back may have the key by now.
                val window = VdWindow(if (saved.key > 0 && windows.none { it.key == saved.key }) saved.key else nextKey++)
                window.title = saved.title
                window.packageName = saved.packageName
                window.component = saved.app
                window.taskId = saved.task
                window.phase = WindowPhase.ASLEEP
                place(window, saved)
                if (index == workspace.focused) used = window
            }
            used?.let { focus(it) }
            layOut()
        }
    }

    // ------------------------------------------------------------ surfaces and settings

    /** Why the last sensor display could not be made, to be told once. */
    @Volatile private var sensorFailure: String? = null

    /** Some window carries the glasses' sensors, which then have to be fed. */
    val anyHeadSensors: Boolean get() = windows.any { it.headSensors }

    fun attachSurface(window: VdWindow, surface: Surface) {
        window.surface = surface
        if (window.remote) remoteHost?.onRemoteSurface(window, surface) else pushSurface(window)
    }

    fun detachSurface(window: VdWindow, surface: Surface) {
        if (window.surface !== surface) return
        window.surface = null
        if (window.remote) remoteHost?.onRemoteSurface(window, null) else pushSurface(window)
    }

    /**
     * Opens a window for a computer's screen of [width] × [height] titled [title], in the place a
     * new app would get; returns it, or null while windows are not possible.
     */
    fun openRemote(title: String, width: Int, height: Int, look: Double = 0.0): VdWindow? {
        if (!hosting) return null
        windows.firstOrNull { it.remote }?.let { existing ->
            existing.title = title
            setRemoteSize(existing, width, height)
            focus(existing)
            return existing
        }
        val window = VdWindow(nextKey++)
        window.remote = true
        window.phase = WindowPhase.LIVE
        window.title = title
        window.dpi = prefs.spaceWindowDpi
        sizeRemote(window, width, height)
        change { open(window, look) }
        return window
    }

    private fun sizeRemote(window: VdWindow, width: Int, height: Int) {
        window.contentWidth = width.alignDown(2)
        window.contentHeight = height.alignDown(2)
        window.width = window.contentWidth
        window.height = window.contentHeight
        window.zoom = minOf(1.0, prefs.spaceWindowWidth / window.contentWidth.coerceAtLeast(1).toDouble())
    }

    /** The computer sends another picture size. */
    fun setRemoteSize(window: VdWindow, width: Int, height: Int) {
        if (!window.remote || (window.contentWidth == width && window.contentHeight == height)) return
        sizeRemote(window, width, height)
        listener?.onWindowContentResized(window)
        change { layOut() }
    }

    fun applyImePolicyToAll() {
        for (window in windows) if (window.displayId >= 0) applyImePolicy(window)
    }

    private fun setContent(window: VdWindow, width: Int, height: Int, dpi: Int) {
        // A computer's picture keeps the computer's resolution; the window only scales it.
        if (window.remote) return
        val w = width.coerceAtLeast(MIN_CONTENT_EDGE).alignDown(2)
        val h = height.coerceAtLeast(MIN_CONTENT_EDGE).alignDown(2)
        val d = dpi.coerceIn(MIN_DPI, MAX_DPI)
        if (window.contentWidth == w && window.contentHeight == h && window.dpi == d) return
        window.contentWidth = w
        window.contentHeight = h
        window.dpi = d
        listener?.onWindowContentResized(window)
        if (window.displayId >= 0) applyContent(window)
    }

    /**
     * Resizes the virtual display and hands it its surface again: the compositor only looks at a
     * surface's size at that moment, and would otherwise keep scaling to the old one.
     */
    private fun applyContent(window: VdWindow) {
        val id = window.displayId
        val width = window.contentWidth
        val height = window.contentHeight
        val dpi = window.dpi
        val surface = window.surface.takeIf { !window.minimized }
        PrivilegedClient.async(Unit, {
            it.resizeVirtualDisplay(id, width, height, dpi)
            if (surface != null) it.setVirtualDisplaySurface(id, surface)
        })
    }

    private fun pushSurface(window: VdWindow) {
        val id = window.displayId
        if (id < 0) return
        val surface = window.surface.takeIf { !window.minimized }
        PrivilegedClient.async(Unit, { it.setVirtualDisplaySurface(id, surface) })
    }

    private fun applyImePolicy(window: VdWindow) {
        val id = window.displayId
        val policy = if (prefs.keyboardOnPhone) {
            PrivilegedService.IME_POLICY_FALLBACK_DISPLAY
        } else {
            PrivilegedService.IME_POLICY_LOCAL
        }
        PrivilegedClient.async(Unit, { it.setDisplayImePolicy(id, policy) })
    }

    /** The rate the user chose, else the one the glasses run at. */
    private fun pictureRate(): Int =
        if (prefs.refreshRate != 0) prefs.refreshRate else com.unrealvision.session.VisionSession.displayRefreshRate.let(Math::round).coerceIn(60, 120)

    companion object {
        private const val TAG = "UnrealVision"

        /** Virtual displays created by this app carry this name prefix, so they can be told apart. */
        const val DISPLAY_NAME_PREFIX = "UnrealVision#"

        /** Windows there may be in all, and how many of them are shown at once. */
        const val MAX_WINDOWS = 20
        const val MAX_SHOWN = 9
        private const val FULL_RATE_WINDOWS = 3

        /** Changes that follow each other within this time resize an app only once. */
        private const val COMMIT_DELAY_MS = 250L

        /** How long an app that was put away goes on before it rests. */
        private const val REST_DELAY_MS = 3000L
        private const val IN_USE = -2

        private const val HANDLE_DP = 30f
        private const val LABEL_DP = 64f
        private const val TITLE_DP = 32f
        private const val ZONE_GAP_DP = 6f
        private const val MARGIN_DP = 12f
        private const val SNAP_EDGE_DP = 18f
        private const val MIN_CONTENT_EDGE = 200
        private const val MIN_DPI = 80
        private const val MAX_DPI = 640
    }
}
