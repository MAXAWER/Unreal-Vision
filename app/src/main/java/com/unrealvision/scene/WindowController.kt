package com.unrealvision.scene

import android.content.Intent
import android.view.Surface
import com.unrealvision.Prefs
import com.unrealvision.WindowMode
import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import com.unrealvision.core.alignDown
import com.unrealvision.core.clamp
import com.unrealvision.core.layout.PlaneLayout
import com.unrealvision.core.layout.SceneLayout
import com.unrealvision.core.layout.ScreenLayout
import com.unrealvision.core.layout.SpaceArranger
import com.unrealvision.core.layout.SpaceLayout
import com.unrealvision.core.layout.SpacePlane
import com.unrealvision.core.tracking.ScreenProjection
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.privileged.PrivilegedService
import com.unrealvision.ui.AppEntry

/** How a window of the multi-display mode sits on its screen. */
enum class WindowState { MAXIMIZED, LEFT, RIGHT, FLOATING }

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

    /** Split screen: 0 = left pane, 1 = right pane. Multi-display: the screen the window is on. */
    var slot = 0

    /** Multi-display: how the window sits on its screen. */
    var state = WindowState.MAXIMIZED

    /** Multi-display: the frame of the window while it floats, kept for when it floats again. */
    var floatBounds: IRect? = null

    /** Floating: the frame to return to when un-maximising. */
    var restoreBounds: IRect? = null

    /**
     * Floating: where the window was while the scene was larger than the display, and how far
     * the scene reached beyond the display then. When the scene shrinks for a while (the head
     * was not tracked) and comes back, so does the window.
     */
    var spaceBounds: IRect? = null
    var spaceMarginX = 0
    var spaceMarginY = 0

    var surface: Surface? = null
    var pendingIntent: Intent? = null

    /** The window's display belongs to the virtual device that carries the glasses' sensors. */
    @Volatile var headSensors = false

    // The spatial desktop: the picture's own size, where it was put (null: in the row, wherever
    // that has it), and how much larger than its pixels it is seen.
    var spaceWidth = 0
    var spaceHeight = 0
    var spaceYaw: Double? = null
    var spacePitch: Double? = null
    var spaceZoom = 1.0

    /** The size to go back to when the window no longer fills the view. */
    var spaceRestore: Size? = null

    /** Its place in the row, by the order windows were opened in. */
    var spaceOrder = 0

    /** A computer's screen streamed over the network, not a virtual display of this phone. */
    var remote = false
}

/**
 * Keeps the set of app windows for the virtual-display modes and decides where each one goes.
 * The windows outlive the scene that draws them, so they survive the glasses re-connecting.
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

    /** How far the scene reached beyond the display on each side when it was last laid out. */
    private var laidOutMarginX = 0
    private var laidOutMarginY = 0
    private var nextKey = 1

    val isSideBySide: Boolean get() = SceneLayout.isSideBySide(displaySize)

    /**
     * Set by the session while the scene hangs in space: only then can a scene larger than the
     * display be looked at, by turning the head.
     */
    var oversizeAllowed = false

    /** True in the modes whose whole picture is drawn by the scene, on one undivided frame. */
    val canHangInSpace: Boolean
        get() = !isSideBySide && (
            mode == WindowMode.VIRTUAL || mode == WindowMode.FLOATING || mode == WindowMode.SPLIT ||
                mode == WindowMode.DESKTOPS || mode == WindowMode.SPACE
            )

    /** Size of the scene in percent of the display: above 100 only while that can be seen. */
    val sceneScale: Int
        get() = if (oversizeAllowed && canHangInSpace && mode != WindowMode.DESKTOPS && mode != WindowMode.SPACE) {
            prefs.screenScale.clamp(100, MAX_SCENE_SCALE)
        } else {
            100
        }

    /** Size of the scene the windows live in; the display shows all of it, or a part. */
    val sceneSize: Size
        get() {
            if (mode == WindowMode.DESKTOPS && !isSideBySide) return screens.canvas
            if (spatial) return space.canvas
            val scale = sceneScale
            if (scale == 100) return displaySize
            return Size((displaySize.width * scale / 100).alignDown(2), (displaySize.height * scale / 100).alignDown(2))
        }

    // ------------------------------------------------------------ the spatial desktop

    /** Every window stands on its own around the user. */
    val spatial: Boolean get() = mode == WindowMode.SPACE && !isSideBySide

    /** Things stand on planes of their own: windows of the spatial desktop, or several screens. */
    val planar: Boolean get() = spatial || (mode == WindowMode.DESKTOPS && !isSideBySide)

    /** The planes of either kind. */
    val planes: PlaneLayout get() = if (spatial) space else screens

    /** What the shell shows; set by the session, followed by [relayout]. */
    var homeShown = true
    var panelShown = false
    var overview = false

    /** Sizes of the shell's own pieces, in pixels, as their views measured them. */
    var dockSize = Size(720, 104)
    var panelSize = Size(620, 700)
    var toastSize = Size(600, 80)
    var toastShown = false

    /** The dock steps back while a window fills the view, until the pointer looks for it. */
    var dockHidden = false

    /** Which direction of the space lies straight ahead. */
    var frontYaw = 0.0

    /** How far the shell's planes follow the head around the space. */
    var shellYaw = 0.0
        set(value) {
            field = value
            spaceNow?.shellYaw = value
        }

    private var spaceNow: SpaceLayout? = null

    /** The planes as they stand now. */
    val space: SpaceLayout get() = spaceNow ?: buildSpace().also { spaceNow = it }

    /** The layout was replaced: whoever keeps canvas positions has to move them along. */
    var onSpaceChanged: ((SpaceLayout, SpaceLayout) -> Unit)? = null

    /** The windows from left to right. */
    val row: List<VdWindow> get() = windows.sortedBy { it.spaceOrder }

    private val displayFocal: Double
        get() = ScreenProjection.focalLength(displaySize.width, displaySize.height, prefs.glassesFov.toFloat())

    /** Height of the strip under a window that it is held by. */
    val spaceBar: Int get() = (SPACE_BAR_DP * uiDensity).toInt().alignDown(2)

    private fun buildSpace(): SpaceLayout {
        val focal = displayFocal
        val view = displaySize
        val margin = SHELL_MARGIN_DP * uiDensity
        val dockZone = dockSize.height + 2 * margin
        // Everything that shares the view with the dock is centred in what the dock leaves.
        val lift = kotlin.math.atan(dockZone / 2 / focal)
        val planes = ArrayList<SpacePlane>()
        planes += SpacePlane(
            HOME, Size(view.width, (view.height - dockZone).toInt().alignDown(2)), 0.0, lift, attached = true,
            reachable = homeShown, alpha = if (homeShown) 1f else 0f,
        )
        val dockPitch = -kotlin.math.atan((view.height / 2.0 - margin - dockSize.height / 2.0) / focal)
        planes += SpacePlane(
            DOCK, dockSize, 0.0, if (dockHidden) dockPitch - lift else dockPitch, attached = true,
            alpha = if (dockHidden) 0f else 1f,
        )
        val panelY = view.height / 2.0 - dockZone - panelSize.height / 2.0
        planes += SpacePlane(
            PANEL, panelSize, 0.0, -kotlin.math.atan(panelY / focal), attached = true,
            reachable = panelShown, alpha = if (panelShown) 1f else 0f, scale = if (panelShown) 1.0 else 0.94,
        )
        planes += SpacePlane(
            TOAST, toastSize, 0.0, kotlin.math.atan((view.height / 2.0 - margin - toastSize.height / 2.0) / focal),
            attached = true, reachable = false, alpha = if (toastShown) 1f else 0f,
        )
        val ordered = row
        val seen = prefs.screenSizeFactor
        val sizes = ordered.map { Size(it.spaceWidth, it.spaceHeight + spaceBar) }
        val open = !homeShown && !overview
        val small = if (overview && !homeShown) {
            SpaceArranger.overview(sizes, view.width - 4.0 * margin, view.height - dockZone - 2.0 * margin, focal)
        } else {
            null
        }
        val yaws = SpaceArranger.row(
            ordered.map { SpaceArranger.angle(it.spaceWidth * it.spaceZoom * seen, focal) },
            Math.toRadians(prefs.spaceGap.coerceIn(0, 15).toDouble()),
        )
        ordered.forEachIndexed { index, window ->
            val place = small?.get(index)
            planes += if (place != null) {
                SpacePlane(WINDOWS + window.key, sizes[index], place.yaw, place.pitch + lift, place.scale, attached = true)
            } else {
                val fills = window.spaceRestore != null
                SpacePlane(
                    WINDOWS + window.key, sizes[index], window.spaceYaw ?: yaws[index],
                    window.spacePitch ?: if (fills) -kotlin.math.atan(spaceBar / 2.0 / focal) else lift,
                    window.spaceZoom * seen * if (homeShown) 0.92 else 1.0,
                    reachable = open, alpha = if (homeShown) 0f else 1f,
                )
            }
        }
        return SpaceLayout(planes, focal, view, frontYaw).also { it.shellYaw = shellYaw }
    }

    /** Where window [window] is among the planes. */
    fun planeOf(window: VdWindow): Int = space.indexOf(WINDOWS + window.key)

    /** The window on plane [index], if that is a window's. */
    fun windowOnPlane(index: Int): VdWindow? {
        val key = space.planes.getOrNull(index)?.key ?: return null
        return windows.firstOrNull { WINDOWS + it.key == key }
    }

    /** The plane the shell's piece [key] is on. */
    fun shellPlane(key: Int): Int = space.indexOf(key)

    /** Computes the planes anew after something about them changed. */
    fun rebuildSpace() {
        val before = spaceNow
        val next = buildSpace()
        spaceNow = next
        for (window in windows) window.slot = next.indexOf(WINDOWS + window.key).coerceAtLeast(0)
        if (activeDesktop >= next.count) activeDesktop = next.count - 1
        if (before != null) onSpaceChanged?.invoke(before, next)
    }

    /** Fixes every window where it is now, so that moving one leaves the others alone. */
    private fun freezeRow() {
        val layout = space
        for (window in windows) {
            if (window.spaceYaw != null) continue
            val plane = layout.planes.getOrNull(layout.indexOf(WINDOWS + window.key)) ?: continue
            window.spaceYaw = plane.yaw
            window.spacePitch = plane.pitch
        }
    }

    /** Puts the windows back in a row, side by side. */
    fun tidySpace() {
        for (window in windows) {
            window.spaceYaw = null
            window.spacePitch = null
        }
        relayout()
    }

    /** Moves [window] by ([dx], [dy]) pixels as seen. */
    fun moveInSpace(window: VdWindow, dx: Float, dy: Float) {
        if (window !in windows || !spatial) return
        freezeRow()
        val scale = window.spaceZoom * prefs.screenSizeFactor / displayFocal
        window.spaceYaw = ((window.spaceYaw ?: 0.0) + dx * scale).coerceIn(-MAX_YAW, MAX_YAW)
        window.spacePitch = ((window.spacePitch ?: 0.0) - dy * scale).coerceIn(-MAX_PITCH, MAX_PITCH)
        relayout(commit = false)
    }

    /** Pulls [window]'s lower right corner by ([dx], [dy]) pixels; the upper left one stays. */
    fun resizeInSpace(window: VdWindow, dx: Float, dy: Float) {
        if (window !in windows || !spatial) return
        freezeRow()
        val width = (window.spaceWidth + dx.toInt()).coerceIn(MIN_SPACE_WIDTH, MAX_SPACE_WIDTH)
        val height = (window.spaceHeight + dy.toInt()).coerceIn(MIN_SPACE_HEIGHT, MAX_SPACE_HEIGHT)
        val scale = window.spaceZoom * prefs.screenSizeFactor / displayFocal / 2
        window.spaceYaw = (window.spaceYaw ?: 0.0) + (width - window.spaceWidth) * scale
        window.spacePitch = (window.spacePitch ?: 0.0) - (height - window.spaceHeight) * scale
        window.spaceWidth = width
        window.spaceHeight = height
        window.spaceRestore = null
        relayout(commit = false)
    }

    /** Gives [window] a picture of [width] × [height], seen [zoom] times larger. */
    fun setSpaceSize(window: VdWindow, width: Int, height: Int, zoom: Double = 1.0) {
        if (window !in windows || !spatial) return
        window.spaceRestore = null
        if (!window.remote) {
            window.spaceWidth = width.coerceIn(MIN_SPACE_WIDTH, MAX_SPACE_WIDTH).alignDown(2)
            window.spaceHeight = height.coerceIn(MIN_SPACE_HEIGHT, MAX_SPACE_HEIGHT).alignDown(2)
        }
        window.spaceZoom = zoom
        relayout()
    }

    /** [window] fills the view, or goes back to the size it had. */
    fun toggleFill(window: VdWindow) {
        if (window !in windows || !spatial) return
        val restore = window.spaceRestore
        if (restore != null) {
            window.spaceRestore = null
            window.spaceWidth = restore.width
            window.spaceHeight = restore.height
            window.spaceZoom = 1.0
            window.spacePitch = null
        } else {
            val before = Size(window.spaceWidth, window.spaceHeight)
            if (window.remote) {
                window.spaceZoom = minOf(displaySize.width / window.spaceWidth.toDouble(), displaySize.height / window.spaceHeight.toDouble())
            } else {
                window.spaceZoom = 1.0
                window.spaceWidth = displaySize.width.alignDown(2)
                window.spaceHeight = displaySize.height.alignDown(2)
            }
            window.spacePitch = null
            window.spaceRestore = before
        }
        relayout()
    }

    /** The picture's part of [window]'s frame. */
    fun contentRect(window: VdWindow): IRect = window.bounds.let {
        if (spatial) IRect(it.left, it.top, it.right, it.bottom - spaceBar)
        else IRect(it.left, it.top + titleBarHeight, it.right, it.bottom)
    }

    // ------------------------------------------------------------ multi-display

    val desktopCount: Int
        get() = if (spatial) space.count else prefs.desktopCount.coerceIn(1, ScreenLayout.MAX_SCREENS)

    /** Angle between neighbouring screens. */
    val screenGapAngle: Double get() = Math.toRadians(prefs.desktopGap.coerceIn(0, 15).toDouble())

    /**
     * How far away the scene's pixels lie, in pixels, for laying screens out by angle: the
     * glasses' focal length, shortened for a screen chosen larger than their picture.
     */
    val focal: Double
        get() = com.unrealvision.core.tracking.ViewGeometry.sceneFocal(
            ScreenProjection.focalLength(displaySize.width, displaySize.height, prefs.glassesFov.toFloat()),
            prefs.screenSizeFactor,
        )

    /** Where the screens lie on the scene, and where they stand in space. */
    val screens: ScreenLayout
        get() {
            val view = physicalViewport.let { Size(it.width, it.height) }
            // On a flat wall the gap is the same in pixels as it is in angle on an arc.
            val gap = (focal * kotlin.math.tan(screenGapAngle)).toInt().coerceAtLeast(MIN_SCREEN_GAP).alignDown(2)
            val key = "${prefs.desktopCount}|${prefs.desktopScreensText}|${prefs.desktopArrangement}|$view|$gap"
            cachedScreens?.let { if (key == cachedScreensKey) return it }
            val layout = ScreenLayout(prefs.desktopScreens, prefs.desktopArrangement, view, gap)
            cachedScreens = layout
            cachedScreensKey = key
            return layout
        }
    /** Why the last sensor display could not be made, to be told once. */
    @Volatile private var sensorFailure: String? = null

    /** Some window carries the glasses' sensors, which then have to be fed. */
    val anyHeadSensors: Boolean get() = windows.any { it.headSensors }

    private var cachedScreens: ScreenLayout? = null
    private var cachedScreensKey = ""

    /** The screen in front: the one the cursor is on. */
    var activeDesktop: Int = prefs.desktopCurrent.coerceIn(0, ScreenLayout.MAX_SCREENS - 1)
        set(value) {
            val next = value.coerceIn(0, desktopCount - 1)
            if (field == next) return
            field = next
            if (!spatial) prefs.desktopCurrent = next
        }

    /** The screen the launcher is shown on. */
    var launcherScreen: Int = 0
        set(value) {
            field = value.coerceIn(0, desktopCount - 1)
        }

    /** The screen that stands straight ahead after centring. */
    val primaryScreen: Int
        get() = if (spatial) 0 else prefs.desktopPrimary.takeIf { it in 0 until desktopCount } ?: ((desktopCount - 1) / 2)

    /** Height of the taskbar at the bottom of every screen; 0 without one. */
    val taskbarHeight: Int
        get() = if (mode == WindowMode.DESKTOPS && prefs.desktopTaskbar) (TASKBAR_DP * uiDensity).toInt() else 0

    fun desktopRect(index: Int): IRect = planes.rect(index.coerceIn(0, desktopCount - 1))

    /** Screen [index] without its taskbar: where its windows go. */
    fun usableRect(index: Int): IRect =
        if (spatial) desktopRect(index) else screens.usable(index.coerceIn(0, desktopCount - 1), taskbarHeight)

    fun windowsOn(index: Int): List<VdWindow> = windows.filter { it.slot == index }

    /** The frame a window of [state] gets on screen [index]. */
    private fun frameFor(window: VdWindow, index: Int): IRect {
        val area = usableRect(index)
        val half = area.width / 2
        val gap = splitGap / 2
        return when (window.state) {
            WindowState.MAXIMIZED -> area
            WindowState.LEFT -> IRect(area.left, area.top, area.left + half - gap, area.bottom)
            WindowState.RIGHT -> IRect(area.left + half + gap, area.top, area.right, area.bottom)
            WindowState.FLOATING -> {
                val start = window.floatBounds ?: SceneLayout.cascade(
                    area, windowsOn(index).indexOf(window).coerceAtLeast(0),
                    minOf(area.width * 2 / 3, prefs.floatWidth.coerceAtLeast(SceneLayout.MIN_WINDOW_EDGE)),
                    minOf(area.height * 2 / 3, prefs.floatHeight + titleBarHeight),
                )
                fitInside(start, area)
            }
        }
    }

    /** [rect] moved (and if need be shrunk) so that it lies wholly inside [area]. */
    private fun fitInside(rect: IRect, area: IRect): IRect {
        val width = rect.width.coerceIn(SceneLayout.MIN_WINDOW_EDGE.coerceAtMost(area.width), area.width)
        val height = rect.height.coerceIn(SceneLayout.MIN_WINDOW_EDGE.coerceAtMost(area.height), area.height)
        val left = rect.left.coerceIn(area.left, area.right - width)
        val top = rect.top.coerceIn(area.top, area.bottom - height)
        return IRect.ofSize(left, top, width, height)
    }

    /** Multi-display: puts [window] in [state] on its screen. */
    fun setWindowState(window: VdWindow, state: WindowState) {
        if (window !in windows || mode != WindowMode.DESKTOPS) return
        if (window.state == WindowState.FLOATING) window.floatBounds = window.bounds
        window.state = state
        focus(window)
        relayout()
    }

    /** Multi-display: moves [window] to screen [index], keeping how it sits there. */
    fun moveToScreen(window: VdWindow, index: Int) {
        if (window !in windows || mode != WindowMode.DESKTOPS) return
        val target = index.mod(desktopCount)
        if (window.state == WindowState.FLOATING) {
            val from = desktopRect(window.slot)
            val to = desktopRect(target)
            window.floatBounds = window.bounds.offset(to.left - from.left, to.top - from.top)
        }
        window.slot = target
        focus(window)
        relayout()
    }

    /**
     * Multi-display: drags [window] by its title bar so that the bar stays under the pointer at
     * ([x], [y]), [grabX] / [grabY] from the window's corner. A window that fills its screen or a
     * half comes loose first, as on a desktop; it goes to whichever screen the pointer is on.
     */
    fun dragWindow(window: VdWindow, x: Float, y: Float, grabX: Float, grabY: Float) {
        if (window !in windows || mode != WindowMode.DESKTOPS) return
        val layout = screens
        val screen = layout.screenAt(x, y).takeIf { it >= 0 } ?: window.slot
        var grabLeft = grabX
        if (window.state != WindowState.FLOATING) {
            // Torn off: a smaller window, held at the same share of its width.
            val area = usableRect(screen)
            val width = minOf(area.width * 2 / 3, window.bounds.width)
            val height = minOf(area.height * 2 / 3, window.bounds.height)
            grabLeft = if (window.bounds.width > 0) grabX * width / window.bounds.width else grabX
            window.state = WindowState.FLOATING
            window.bounds = IRect.ofSize(window.bounds.left, window.bounds.top, width, height)
        }
        window.slot = screen
        val moved = IRect.ofSize((x - grabLeft).toInt(), (y - grabY).toInt(), window.bounds.width, window.bounds.height)
        window.bounds = fitInside(moved, usableRect(screen))
        window.floatBounds = window.bounds
        listener?.onWindowsChanged()
    }

    /** Where the [dragWindow] grab point lies after tearing off, for the next move. */
    fun grabAfterDrag(window: VdWindow, grabX: Float, oldWidth: Int): Float =
        if (oldWidth > 0 && window.bounds.width != oldWidth) grabX * window.bounds.width / oldWidth else grabX

    /**
     * Multi-display: a drag of [window] ended with the pointer at ([x], [y]). Let go at the left
     * or right edge of a screen it fills that half, at the top edge the whole screen; anywhere
     * else it stays where it is. The picture is then made sharp at its new size.
     */
    fun finishWindowDrag(window: VdWindow, x: Float, y: Float) {
        if (window !in windows || mode != WindowMode.DESKTOPS) return
        val rect = desktopRect(window.slot)
        val edge = (SNAP_EDGE_DP * uiDensity)
        window.state = when {
            y < rect.top + edge -> WindowState.MAXIMIZED
            x < rect.left + edge -> WindowState.LEFT
            x >= rect.right - edge -> WindowState.RIGHT
            else -> WindowState.FLOATING
        }
        relayout()
    }

    /** The part of the display's frame one eye's picture lives in. */
    val physicalViewport: IRect
        get() = if (mode == WindowMode.MONO && isSideBySide) {
            SceneLayout.eyeViewport(displaySize, prefs.monoEye)
        } else {
            SceneLayout.fullViewport(displaySize)
        }

    /**
     * The area everything is laid out in, in scene pixels: the same as [physicalViewport] unless
     * the scene is larger than the display.
     */
    val viewport: IRect
        get() = if (sceneSize == displaySize) physicalViewport else SceneLayout.fullViewport(sceneSize)

    /** The display-sized middle of the viewport: what is in view while the head faces the scene. */
    val homeArea: IRect
        get() {
            if (spatial) {
                val at = space.planes.getOrNull(activeDesktop)?.key ?: HOME
                if (at >= WINDOWS || at == HOME) return desktopRect(activeDesktop)
                return focused?.takeIf { !homeShown }?.bounds ?: desktopRect(0)
            }
            if (planar) return usableRect(activeDesktop)
            val area = viewport
            val physical = physicalViewport
            if (area.width <= physical.width && area.height <= physical.height) return area
            return IRect.ofSize(
                area.left + (area.width - physical.width) / 2,
                area.top + (area.height - physical.height) / 2,
                physical.width,
                physical.height,
            )
        }

    /** Where the launcher goes: in view by default, or on its screen. */
    val launcherArea: IRect
        get() = if (spatial) desktopRect(0) else if (planar) usableRect(launcherScreen) else homeArea

    /** The viewport after the user's "screen size" and "screen position" settings. */
    val workspace: IRect
        get() = when (mode) {
            WindowMode.NATIVE, WindowMode.MONO, WindowMode.DESKTOPS, WindowMode.SPACE -> viewport
            else -> SceneLayout.workspace(viewport, prefs.screenScale, prefs.screenOffsetX, prefs.screenOffsetY)
        }

    val titleBarHeight: Int
        get() = when (mode) {
            WindowMode.FLOATING, WindowMode.SPLIT, WindowMode.DESKTOPS -> (TITLE_BAR_DP * uiDensity).toInt()
            else -> 0
        }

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
            WindowMode.DESKTOPS, WindowMode.SPACE -> MAX_DESKTOP_WINDOWS
        }
        val ordered = listOfNotNull(focused) + windows.filter { it !== focused }
        for (extra in ordered.drop(capacity)) release(extra)
        if (newMode == WindowMode.DESKTOPS) {
            // The focused app goes on the screen in front, the others on the next ones, each filling it.
            val front = primaryScreen
            ordered.take(capacity).forEachIndexed { index, window ->
                window.slot = (front + index) % desktopCount
                window.state = WindowState.MAXIMIZED
                window.floatBounds = null
            }
            activeDesktop = front
            launcherScreen = front
        }
        if (newMode == WindowMode.SPACE) {
            frontYaw = 0.0
            shellYaw = 0.0
            for (window in windows) fitForSpace(window)
        }
        windows.forEachIndexed { index, window ->
            if (newMode != WindowMode.DESKTOPS) window.slot = index.coerceAtMost(1)
            window.restoreBounds = null
            window.spaceBounds = null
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
        if (mode == WindowMode.SPACE) {
            relayoutSpace(commit)
            return
        }
        val area = workspace
        val chrome = titleBarHeight
        val scene = sceneSize
        val marginX = (scene.width - displaySize.width) / 2
        val marginY = (scene.height - displaySize.height) / 2
        if (marginX != laidOutMarginX || marginY != laidOutMarginY) {
            // The scene grew or shrank around its middle: free windows stay where they were seen.
            if (mode == WindowMode.FLOATING) {
                val dx = marginX - laidOutMarginX
                val dy = marginY - laidOutMarginY
                for (window in windows) {
                    val remembered = window.spaceBounds
                    if (remembered != null && marginX == window.spaceMarginX && marginY == window.spaceMarginY) {
                        // Back to the size it was seen at: back to where it was then.
                        window.bounds = remembered
                        window.spaceBounds = null
                    } else {
                        if (dx < 0 || dy < 0) {
                            // Shrinking may push it inwards; remember where it was.
                            window.spaceBounds = window.bounds
                            window.spaceMarginX = laidOutMarginX
                            window.spaceMarginY = laidOutMarginY
                        }
                        window.bounds = window.bounds.offset(dx, dy)
                    }
                    window.restoreBounds = window.restoreBounds?.offset(dx, dy)
                }
            }
            laidOutMarginX = marginX
            laidOutMarginY = marginY
        }
        when (mode) {
            WindowMode.NATIVE -> {}
            WindowMode.VIRTUAL -> windows.firstOrNull()?.let { window ->
                if (window.remote) {
                    window.bounds = SceneLayout.fitAspect(area, window.contentWidth, window.contentHeight)
                    return@let
                }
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
            WindowMode.DESKTOPS -> {
                val count = desktopCount
                if (activeDesktop >= count) activeDesktop = count - 1
                if (launcherScreen >= count) launcherScreen = count - 1
                for (window in windows) {
                    // Fewer screens than before: their windows go to the last one.
                    if (window.slot >= count) window.slot = count - 1
                    window.bounds = frameFor(window, window.slot)
                    if (window.state == WindowState.FLOATING) window.floatBounds = window.bounds
                    if (commit) setContent(window, window.bounds.width, window.bounds.height - chrome, prefs.virtualDpi)
                }
            }
            WindowMode.MONO -> windows.firstOrNull()?.let { window ->
                val margin = (MONO_MARGIN_DP * uiDensity).toInt()
                window.bounds = SceneLayout.anchored(viewport, prefs.monoWidth, prefs.monoHeight, prefs.monoAnchor, margin)
                if (commit) setContent(window, prefs.monoWidth, prefs.monoHeight, prefs.monoDpi)
            }
            WindowMode.SPACE -> {}
        }
        listener?.onWindowsChanged()
    }

    private fun relayoutSpace(commit: Boolean) {
        for (window in windows) if (window.spaceWidth <= 0 || window.spaceHeight <= 0) fitForSpace(window)
        rebuildSpace()
        val layout = space
        for (window in windows) {
            window.bounds = layout.rect(window.slot)
            if (commit) setContent(window, window.spaceWidth, window.spaceHeight, prefs.spaceWindowDpi)
        }
        listener?.onWindowsChanged()
    }

    /** Gives a window that comes to the spatial desktop its first size and its place at the end. */
    private fun fitForSpace(window: VdWindow) {
        if (window.spaceOrder == 0) window.spaceOrder = (windows.maxOfOrNull { it.spaceOrder } ?: 0) + 1
        if (window.remote) {
            window.spaceWidth = window.contentWidth
            window.spaceHeight = window.contentHeight
            window.spaceZoom = minOf(1.0, prefs.spaceWindowWidth / window.contentWidth.coerceAtLeast(1).toDouble())
        } else if (window.spaceWidth <= 0) {
            window.spaceWidth = prefs.spaceWindowWidth
            window.spaceHeight = prefs.spaceWindowHeight
        }
        // Where windows were put by hand, a new one goes beside the last.
        val placed = windows.filter { it !== window && it.spaceYaw != null }
        if (placed.isNotEmpty() && window.spaceYaw == null) {
            val focal = displayFocal
            fun half(w: VdWindow) = SpaceArranger.angle(w.spaceWidth * w.spaceZoom * prefs.screenSizeFactor, focal) / 2
            val last = placed.maxBy { it.spaceYaw!! + half(it) }
            window.spaceYaw = last.spaceYaw!! + half(last) + half(window) + Math.toRadians(prefs.spaceGap.toDouble())
        }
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
    fun launch(app: AppEntry): VdWindow? {
        if (!mode.needsPrivileges) return null
        val window = pickWindow(app.packageName) ?: return null
        window.title = app.label
        window.packageName = app.packageName
        val intent = app.launchIntent()
        if (window.displayId >= 0) start(window, intent) else window.pendingIntent = intent
        focus(window)
        return window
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
            // An app opens in a window of its own on the screen the launcher is on, filling it.
            WindowMode.DESKTOPS -> if (windows.size < MAX_DESKTOP_WINDOWS) createWindow(launcherScreen) else focused ?: windows.last()
            WindowMode.SPACE -> if (windows.size < MAX_DESKTOP_WINDOWS) createWindow(0) else focused ?: windows.last()
        }
    }

    private fun createWindow(slot: Int): VdWindow {
        val window = VdWindow(nextKey++)
        window.slot = slot
        if (mode == WindowMode.FLOATING) {
            window.bounds =
                SceneLayout.cascade(workspace, windows.size, prefs.floatWidth, prefs.floatHeight + titleBarHeight)
        }
        if (mode == WindowMode.SPACE) placeAfterFocused(window)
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
        val sensors = prefs.headSensorsForApps
        PrivilegedClient.async(
            -1,
            { service ->
                if (!sensors) return@async service.createVirtualDisplay(name, width, height, dpi, surface, refreshRate, destroyContent)
                // The glasses' sensors for the app, if the system lets us; a plain window otherwise.
                val id = try {
                    service.createSensorDisplay(name, width, height, dpi, surface, refreshRate, destroyContent)
                } catch (t: Throwable) {
                    -1
                }
                window.headSensors = id >= 0
                if (id >= 0) id else {
                    sensorFailure = try { service.sensorStatus() } catch (t: Throwable) { t.toString() }
                    service.createVirtualDisplay(name, width, height, dpi, surface, refreshRate, destroyContent)
                }
            },
        ) { id ->
            sensorFailure?.let { reason ->
                sensorFailure = null
                listener?.onWindowError("Датчики очков для приложений не заработали ($reason). Окно открыто без них.")
            }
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
        val raise = (mode == WindowMode.FLOATING || mode == WindowMode.DESKTOPS || mode == WindowMode.SPACE) && windows.last() !== window
        if (focused === window && !raise) return
        focused = window
        if (raise) {
            windows.remove(window)
            windows += window
        }
        listener?.onWindowsChanged()
    }

    /** Gives the focus to the window after the focused one, going round. */
    fun focusNext() {
        if (windows.size < 2) return
        // Floating windows are kept in stacking order, and focusing moves a window to the top:
        // taking the bottom one each time goes through all of them.
        val next = if (mode == WindowMode.FLOATING || mode == WindowMode.DESKTOPS || mode == WindowMode.SPACE) {
            windows.first()
        } else {
            windows[(windows.indexOf(focused) + 1).mod(windows.size)]
        }
        focus(next)
    }

    /** Gives the focus to the window before the focused one, going round. */
    fun focusPrevious() {
        if (windows.size < 2) return
        // The window under the focused one in stacking order, which focusing raises.
        val next = if (mode == WindowMode.FLOATING || mode == WindowMode.DESKTOPS || mode == WindowMode.SPACE) {
            windows[windows.size - 2]
        } else {
            windows[(windows.indexOf(focused) - 1).mod(windows.size)]
        }
        focus(next)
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
        if (window.remote) {
            remoteHost?.onRemoteClosed(window)
            return
        }
        val id = window.displayId
        if (id >= 0) PrivilegedClient.async(Unit, { it.releaseVirtualDisplay(id) })
    }

    /** The privileged service is gone and took every virtual display with it. */
    fun onPrivilegesLost() {
        if (windows.isEmpty()) return
        for (window in windows) {
            window.released = true
            if (window.remote) remoteHost?.onRemoteClosed(window)
        }
        windows.clear()
        focused = null
        listener?.onWindowsChanged()
    }

    fun windowAt(x: Float, y: Float): VdWindow? = windows.lastOrNull { it.bounds.contains(x, y) }

    // ------------------------------------------------------------ floating windows

    fun moveBy(window: VdWindow, dx: Int, dy: Int) {
        if (mode != WindowMode.FLOATING) return
        window.restoreBounds = null
        window.spaceBounds = null
        window.bounds = SceneLayout.move(window.bounds, dx, dy, workspace)
        listener?.onWindowsChanged()
    }

    /** Stretches the frame while the resize grip is dragged; [finishResize] makes it sharp. */
    fun resizeBy(window: VdWindow, dx: Int, dy: Int) {
        if (mode == WindowMode.DESKTOPS) {
            if (window.state != WindowState.FLOATING) return
            window.bounds = SceneLayout.resize(window.bounds, dx, dy, usableRect(window.slot))
            window.floatBounds = window.bounds
            listener?.onWindowsChanged()
            return
        }
        if (mode != WindowMode.FLOATING) return
        window.restoreBounds = null
        window.spaceBounds = null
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
        if (window.remote) remoteHost?.onRemoteSurface(window, surface)
        if (window.displayId >= 0) pushSurface(window)
    }

    fun detachSurface(window: VdWindow, surface: Surface) {
        if (window.surface !== surface) return
        window.surface = null
        if (window.remote) remoteHost?.onRemoteSurface(window, null)
        if (window.displayId >= 0) pushSurface(window)
    }

    /**
     * Opens a window for a computer's screen of [width] × [height] titled [title], in the place a
     * new app would get; returns it, or null in direct mode.
     */
    fun openRemote(title: String, width: Int, height: Int): VdWindow? {
        if (!mode.needsPrivileges) return null
        windows.firstOrNull { it.remote }?.let { existing ->
            existing.title = title
            setRemoteSize(existing, width, height)
            focus(existing)
            return existing
        }
        // One-window modes give their window up to the computer.
        if (mode == WindowMode.VIRTUAL || mode == WindowMode.MONO) windows.firstOrNull()?.let { release(it) }
        val window = VdWindow(nextKey++)
        window.remote = true
        window.title = title
        window.contentWidth = width.alignDown(2)
        window.contentHeight = height.alignDown(2)
        window.dpi = prefs.virtualDpi
        window.slot = if (mode == WindowMode.DESKTOPS) launcherScreen else 0
        if (mode == WindowMode.FLOATING) {
            window.bounds = SceneLayout.cascade(workspace, windows.size, prefs.floatWidth, prefs.floatHeight + titleBarHeight)
        }
        if (mode == WindowMode.SPACE) placeAfterFocused(window)
        windows += window
        focused = window
        relayout()
        return window
    }

    /** A new window goes into the row right after the one in use. */
    private fun placeAfterFocused(window: VdWindow) {
        val after = focused?.spaceOrder ?: row.lastOrNull()?.spaceOrder ?: 0
        for (other in windows) if (other.spaceOrder > after) other.spaceOrder++
        window.spaceOrder = after + 1
        fitForSpace(window)
    }

    /** The computer sends another picture size. */
    fun setRemoteSize(window: VdWindow, width: Int, height: Int) {
        if (!window.remote || (window.contentWidth == width && window.contentHeight == height)) return
        window.contentWidth = width.alignDown(2)
        window.contentHeight = height.alignDown(2)
        if (spatial) fitForSpace(window)
        listener?.onWindowContentResized(window)
        relayout()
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

        /** Virtual displays the multi-display mode may have at once, over all screens. */
        const val MAX_DESKTOP_WINDOWS = 8

        /** Largest scene, in percent of the display, that may be hung in space. */
        const val MAX_SCENE_SCALE = 250
        private const val TITLE_BAR_DP = com.unrealvision.ui.Design.BAR
        private const val TASKBAR_DP = com.unrealvision.ui.Design.TASKBAR
        private const val SNAP_EDGE_DP = 18f
        private const val MIN_SCREEN_GAP = 16
        private const val SPLIT_GAP_DP = 8f
        private const val MONO_MARGIN_DP = 12f
        private const val MIN_CONTENT_EDGE = 200

        // Keys of the shell's planes, and where those of windows begin.
        const val HOME = 1
        const val DOCK = 2
        const val PANEL = 3
        const val TOAST = 4
        const val WINDOWS = 100

        private const val SPACE_BAR_DP = 26f
        private const val SHELL_MARGIN_DP = 12f
        private const val MIN_SPACE_WIDTH = 480
        private const val MAX_SPACE_WIDTH = 3200
        private const val MIN_SPACE_HEIGHT = 360
        private const val MAX_SPACE_HEIGHT = 1800
        private val MAX_YAW = Math.toRadians(170.0)
        private val MAX_PITCH = Math.toRadians(60.0)
        private const val MIN_DPI = 80
        private const val MAX_DPI = 640
    }
}
