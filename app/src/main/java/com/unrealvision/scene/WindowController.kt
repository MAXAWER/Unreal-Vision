package com.unrealvision.scene

import android.content.Intent
import android.view.Surface
import com.unrealvision.Prefs
import com.unrealvision.WindowMode
import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import com.unrealvision.core.alignDown
import com.unrealvision.core.layout.SceneLayout
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.privileged.PrivilegedService
import com.unrealvision.ui.AppEntry

/** One app window on the glasses: a virtual display plus where its picture is drawn. */
class VdWindow(val key: Int) {
    /** Id of the virtual display, or -1 while it is being created. */
    var displayId = -1
    var released = false

    /** Outer frame in display pixels, title bar included. */
    var bounds = IRect(0, 0, 0, 0)

    /** Resolution and density of the virtual display. */
    var contentWidth = 0
    var contentHeight = 0
    var dpi = 0

    var title = ""
    var packageName: String? = null

    /** Split screen: 0 = left pane, 1 = right pane. */
    var slot = 0

    /** Floating: the frame to return to when un-maximising. */
    var restoreBounds: IRect? = null

    var surface: Surface? = null
    var pendingIntent: Intent? = null
}

/**
 * Keeps the set of app windows for the virtual-display modes and decides where each one goes.
 * The windows outlive the scene that draws them, so they survive the glasses re-connecting.
 */
class WindowController(private val prefs: Prefs) {

    interface Listener {
        /** The list of windows, their frames or the focus changed. */
        fun onWindowsChanged()

        /** The window's resolution changed; its buffer must be resized before this returns. */
        fun onWindowContentResized(window: VdWindow)

        fun onWindowError(message: String)
    }

    var listener: Listener? = null

    val windows = ArrayList<VdWindow>()
    var focused: VdWindow? = null
        private set
    var mode: WindowMode = WindowMode.NATIVE
        private set
    var displaySize = Size(1920, 1080)
        private set

    /** Density of the launcher interface, which also sizes the window title bars. */
    var uiDensity = 1.8f

    /** Split ratio while the divider is being dragged; null otherwise. */
    private var liveSplitRatio: Int? = null
    private var nextKey = 1

    val isSideBySide: Boolean get() = SceneLayout.isSideBySide(displaySize)

    /** The part of the frame one eye's picture lives in. */
    val viewport: IRect
        get() = if (mode == WindowMode.MONO && isSideBySide) {
            SceneLayout.eyeViewport(displaySize, prefs.monoEye)
        } else {
            SceneLayout.fullViewport(displaySize)
        }

    /** The viewport after the user's "screen size" and "screen position" settings. */
    val workspace: IRect
        get() = when (mode) {
            WindowMode.NATIVE, WindowMode.MONO -> viewport
            else -> SceneLayout.workspace(viewport, prefs.screenScale, prefs.screenOffsetX, prefs.screenOffsetY)
        }

    val titleBarHeight: Int
        get() = if (mode == WindowMode.FLOATING || mode == WindowMode.SPLIT) (TITLE_BAR_DP * uiDensity).toInt() else 0

    val splitGap: Int get() = (SPLIT_GAP_DP * uiDensity).toInt().alignDown(2)

    val splitRatio: Int get() = liveSplitRatio ?: prefs.splitRatio

    // ------------------------------------------------------------ mode and geometry

    /** Records the glasses' frame size; the caller follows up with [relayout]. */
    fun setDisplaySize(size: Size) {
        displaySize = size
    }

    fun setMode(newMode: WindowMode) {
        if (newMode == mode) return
        mode = newMode
        val capacity = when (newMode) {
            WindowMode.NATIVE -> 0
            WindowMode.VIRTUAL, WindowMode.MONO -> 1
            WindowMode.SPLIT -> 2
            WindowMode.FLOATING -> MAX_FLOATING
        }
        val ordered = listOfNotNull(focused) + windows.filter { it !== focused }
        for (extra in ordered.drop(capacity)) release(extra)
        windows.forEachIndexed { index, window ->
            window.slot = index.coerceAtMost(1)
            window.restoreBounds = null
            if (newMode == WindowMode.FLOATING) {
                window.bounds = SceneLayout.cascade(workspace, index, prefs.floatWidth, prefs.floatHeight + titleBarHeight)
            }
        }
        relayout()
    }

    /**
     * Recomputes every window's frame. With [commit] the virtual displays are resized to match;
     * without it only the frames move (used while dragging, where the picture is stretched).
     */
    fun relayout(commit: Boolean = true) {
        val area = workspace
        val chrome = titleBarHeight
        when (mode) {
            WindowMode.NATIVE -> {}
            WindowMode.VIRTUAL -> windows.firstOrNull()?.let { window ->
                window.bounds = SceneLayout.fitAspect(area, prefs.virtualWidth, prefs.virtualHeight)
                if (commit) setContent(window, prefs.virtualWidth, prefs.virtualHeight, prefs.virtualDpi)
            }
            WindowMode.FLOATING -> for (window in windows) {
                window.bounds = SceneLayout.move(window.bounds, 0, 0, area)
                if (commit) setContent(window, window.bounds.width, window.bounds.height - chrome, prefs.floatDpi)
            }
            WindowMode.SPLIT -> {
                val panes = SceneLayout.split(area, splitRatio, splitGap)
                for (window in windows) {
                    window.bounds = if (window.slot == 0) panes.first else panes.second
                    if (commit) setContent(window, window.bounds.width, window.bounds.height - chrome, prefs.splitDpi)
                }
            }
            WindowMode.MONO -> windows.firstOrNull()?.let { window ->
                val margin = (MONO_MARGIN_DP * uiDensity).toInt()
                window.bounds = SceneLayout.anchored(viewport, prefs.monoWidth, prefs.monoHeight, prefs.monoAnchor, margin)
                if (commit) setContent(window, prefs.monoWidth, prefs.monoHeight, prefs.monoDpi)
            }
        }
        listener?.onWindowsChanged()
    }

    /** Where the split divider sits, or null when there is nothing to divide. */
    fun dividerBounds(): IRect? {
        if (mode != WindowMode.SPLIT) return null
        val area = workspace
        val panes = SceneLayout.split(area, splitRatio, splitGap)
        return IRect(panes.first.right, area.top, panes.second.left, area.bottom)
    }

    fun dragDividerTo(x: Int) {
        liveSplitRatio = SceneLayout.splitRatioAt(workspace, x)
        relayout(commit = false)
    }

    fun finishDividerDrag() {
        val ratio = liveSplitRatio ?: return
        liveSplitRatio = null
        if (prefs.splitRatio == ratio) relayout() else prefs.splitRatio = ratio
    }

    // ------------------------------------------------------------ windows

    /** Opens [app] in the window the current mode calls for, creating one if needed. */
    fun launch(app: AppEntry) {
        if (!mode.needsPrivileges) return
        val window = pickWindow(app.packageName) ?: return
        window.title = app.label
        window.packageName = app.packageName
        val intent = app.launchIntent()
        if (window.displayId >= 0) start(window, intent) else window.pendingIntent = intent
        focus(window)
    }

    private fun pickWindow(packageName: String): VdWindow? {
        windows.firstOrNull { it.packageName == packageName }?.let { return it }
        return when (mode) {
            WindowMode.NATIVE -> null
            WindowMode.VIRTUAL, WindowMode.MONO -> windows.firstOrNull() ?: createWindow(0)
            WindowMode.SPLIT -> when {
                windows.size < 2 -> createWindow(if (windows.any { it.slot == 0 }) 1 else 0)
                else -> focused ?: windows.first()
            }
            WindowMode.FLOATING -> if (windows.size < MAX_FLOATING) createWindow(0) else focused ?: windows.last()
        }
    }

    private fun createWindow(slot: Int): VdWindow {
        val window = VdWindow(nextKey++)
        window.slot = slot
        if (mode == WindowMode.FLOATING) {
            window.bounds =
                SceneLayout.cascade(workspace, windows.size, prefs.floatWidth, prefs.floatHeight + titleBarHeight)
        }
        windows += window
        focused = window
        relayout()
        createDisplay(window)
        return window
    }

    private fun createDisplay(window: VdWindow) {
        val name = DISPLAY_NAME_PREFIX + window.key
        val width = window.contentWidth
        val height = window.contentHeight
        val dpi = window.dpi
        val surface = window.surface
        val refreshRate = prefs.refreshRate.toFloat()
        val destroyContent = prefs.closeAppsWithWindow
        PrivilegedClient.async(
            -1,
            { it.createVirtualDisplay(name, width, height, dpi, surface, refreshRate, destroyContent) },
        ) { id ->
            when {
                window.released -> if (id >= 0) PrivilegedClient.async(Unit, { it.releaseVirtualDisplay(id) })
                id < 0 -> {
                    windows.remove(window)
                    if (focused === window) focused = windows.lastOrNull()
                    listener?.onWindowsChanged()
                    listener?.onWindowError("Не удалось создать виртуальный дисплей")
                }
                else -> {
                    window.displayId = id
                    // Catch up with whatever changed while the display was being created.
                    if (window.contentWidth != width || window.contentHeight != height || window.dpi != dpi) {
                        applyContent(window)
                    } else if (window.surface !== surface) {
                        pushSurface(window)
                    }
                    applyImePolicy(window)
                    window.pendingIntent?.let { start(window, it) }
                    window.pendingIntent = null
                    listener?.onWindowsChanged()
                }
            }
        }
    }

    private fun start(window: VdWindow, intent: Intent) {
        val id = window.displayId
        PrivilegedClient.async(false, { it.startActivityOnDisplay(intent, id) }) { started ->
            if (!started) listener?.onWindowError("Не удалось запустить «${window.title}»")
        }
    }

    fun focus(window: VdWindow) {
        if (window !in windows) return
        val raise = mode == WindowMode.FLOATING && windows.last() !== window
        if (focused === window && !raise) return
        focused = window
        if (raise) {
            windows.remove(window)
            windows += window
        }
        listener?.onWindowsChanged()
    }

    fun close(window: VdWindow) {
        if (window !in windows) return
        release(window)
        relayout()
    }

    fun closeAll() {
        for (window in ArrayList(windows)) release(window)
        listener?.onWindowsChanged()
    }

    private fun release(window: VdWindow) {
        window.released = true
        windows.remove(window)
        if (focused === window) focused = windows.lastOrNull()
        val id = window.displayId
        if (id >= 0) PrivilegedClient.async(Unit, { it.releaseVirtualDisplay(id) })
    }

    /** The privileged service is gone and took every virtual display with it. */
    fun onPrivilegesLost() {
        if (windows.isEmpty()) return
        for (window in windows) window.released = true
        windows.clear()
        focused = null
        listener?.onWindowsChanged()
    }

    fun windowAt(x: Float, y: Float): VdWindow? = windows.lastOrNull { it.bounds.contains(x, y) }

    // ------------------------------------------------------------ floating windows

    fun moveBy(window: VdWindow, dx: Int, dy: Int) {
        if (mode != WindowMode.FLOATING) return
        window.restoreBounds = null
        window.bounds = SceneLayout.move(window.bounds, dx, dy, workspace)
        listener?.onWindowsChanged()
    }

    /** Stretches the frame while the resize grip is dragged; [finishResize] makes it sharp. */
    fun resizeBy(window: VdWindow, dx: Int, dy: Int) {
        if (mode != WindowMode.FLOATING) return
        window.restoreBounds = null
        window.bounds = SceneLayout.resize(window.bounds, dx, dy, workspace)
        listener?.onWindowsChanged()
    }

    fun finishResize() {
        relayout()
    }

    fun toggleMaximize(window: VdWindow) {
        if (mode != WindowMode.FLOATING) return
        val restore = window.restoreBounds
        if (restore != null) {
            window.bounds = restore
            window.restoreBounds = null
        } else {
            window.restoreBounds = window.bounds
            window.bounds = workspace
        }
        relayout()
    }

    // ------------------------------------------------------------ surfaces and settings

    fun attachSurface(window: VdWindow, surface: Surface) {
        window.surface = surface
        if (window.displayId >= 0) pushSurface(window)
    }

    fun detachSurface(window: VdWindow, surface: Surface) {
        if (window.surface !== surface) return
        window.surface = null
        if (window.displayId >= 0) pushSurface(window)
    }

    fun applyImePolicyToAll() {
        for (window in windows) if (window.displayId >= 0) applyImePolicy(window)
    }

    private fun setContent(window: VdWindow, width: Int, height: Int, dpi: Int) {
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
        val surface = window.surface
        PrivilegedClient.async(Unit, {
            it.resizeVirtualDisplay(id, width, height, dpi)
            if (surface != null) it.setVirtualDisplaySurface(id, surface)
        })
    }

    private fun pushSurface(window: VdWindow) {
        val id = window.displayId
        val surface = window.surface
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

    companion object {
        /** Virtual displays created by this app carry this name prefix, so they can be told apart. */
        const val DISPLAY_NAME_PREFIX = "UnrealVision#"
        const val MAX_FLOATING = 6
        private const val TITLE_BAR_DP = 30f
        private const val SPLIT_GAP_DP = 8f
        private const val MONO_MARGIN_DP = 12f
        private const val MIN_CONTENT_EDGE = 200
        private const val MIN_DPI = 80
        private const val MAX_DPI = 640
    }
}
