package com.unrealvision.scene

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.unrealvision.PinnedEye
import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import com.unrealvision.core.desk.Desk
import com.unrealvision.core.input.PointerArbiter
import com.unrealvision.core.layout.SpaceFrame
import com.unrealvision.core.layout.SpaceLayout
import com.unrealvision.core.layout.Stereo3d
import com.unrealvision.core.layout.Video3d
import com.unrealvision.core.shell.MessageGate
import com.unrealvision.input.Dock
import com.unrealvision.input.DockAction
import com.unrealvision.input.EventDispatcher
import com.unrealvision.session.VisionSession
import com.unrealvision.shell.ControlPanel
import com.unrealvision.shell.DockBar
import com.unrealvision.shell.HomeView
import com.unrealvision.shell.MessageCapsule
import com.unrealvision.shell.SceneryView
import com.unrealvision.shell.ScreenMenu
import com.unrealvision.shell.WindowMenu
import com.unrealvision.ui.Backdrop
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Focusing
import com.unrealvision.ui.GlassStage
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui

/**
 * Everything drawn on the glasses by this app: the surroundings, the screens and windows of the
 * desktop, the shell and the cursor, on a black (see-through) background.
 *
 * All of it is laid out side by side on one flat canvas, where touches and the cursor live. What
 * is seen is painted once per eye, each screen, free window and piece of the shell through the
 * matrix of its own plane in space. Those matrices change with every movement of the head; the
 * views and the canvas stay as they are.
 */
@SuppressLint("ViewConstructor")
class GlassesScene(context: Context) : FrameLayout(context), EventDispatcher, GlassStage {
    private val controller = VisionSession.windows
    private val desk = controller.desk

    /** A place for views that are painted one by one, not all together. */
    private class Layer(context: Context) : FrameLayout(context) {
        init {
            clipChildren = false
            clipToPadding = false
        }

        fun paint(canvas: Canvas, view: View) {
            drawChild(canvas, view, drawingTime)
        }
    }

    private val sceneryView = SceneryView(context)
    private val screenLayer = Layer(context)
    private val screens = ArrayList<ScreenView>()
    private val windowLayer = Layer(context)
    private val views = HashMap<VdWindow, VdWindowView>()

    /** The part of a screen a carried window would fill if it were let go now. */
    private val snapView = View(context)
    private var snapScreen = 0

    /** The window in the pointer's hand, while there is one. */
    private var carried: VdWindow? = null

    private val homeHost = FrameLayout(context)
    private val panelHost = FrameLayout(context)
    private val dockHost = FrameLayout(context)
    private val messageHost = FrameLayout(context)
    private var message: MessageCapsule? = null
    private val gate = MessageGate()
    private val dockView = DockView(context)
    private val cursor = CursorView(context)

    private var ui = Ui(context, 1f)
    private var builtDensity = 0f

    /** What opens above the dock is never larger than the room there. */
    private var panelUi = ui
    private var home: HomeView? = null
    private var homeDensity = 0f
    private var dockBar: DockBar? = null
    private var controls: ControlPanel? = null
    private var windowMenu: WindowMenu? = null
    private var screenMenu: ScreenMenu? = null
    private var hovered: View? = null
    private val hideMessage: Runnable = Runnable {
        // Not from under the pointer that is about to press its button.
        if (controller.pointer.key == Desk.TOAST) waitWithMessage(MESSAGE_WAIT_MS) else controller.shell = controller.shell.copy(toast = false)
    }

    override val backdrop: Backdrop? = if (Build.VERSION.SDK_INT >= 31 && !Backdrop.off) Backdrop(this, this) else null

    /** The open panel's contents come into focus as it appears. */
    private val arrival = Focusing()

    /** Where this view starts on the display. */
    private val location = IntArray(2)

    // What is painted.
    private var picture: SpaceFrame? = null

    /** The plane the hands-free dock and the cursor were on at the last frame. */
    private var pointedPlane = -1
    private val planeMatrix = Matrix()
    private val placeMatrix = Matrix()
    private var video = Video3d.OFF
    private var videoSwapped = false
    private val videoRect = RectF()
    private val videoPart = RectF()
    private val videoMatrix = Matrix()
    private val videoShape = Path()
    private var cursorX = 0f
    private var cursorY = 0f

    init {
        setBackgroundColor(Palette.BLACK)
        clipChildren = false
        addView(sceneryView, LayoutParams(1, 1))
        addView(screenLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(windowLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        snapView.alpha = 0f
        addView(snapView, LayoutParams(1, 1))
        for (host in arrayOf(homeHost, panelHost, dockHost, messageHost)) {
            host.clipChildren = false
            addView(host, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        // A click beside what is on Home puts it away.
        homeHost.setOnClickListener { VisionSession.desktop.showHome(false) }
        addView(dockView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        cursor.visibility = View.INVISIBLE
        addView(cursor, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
        rebuild()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applySceneSize()
        if (Build.VERSION.SDK_INT >= 31) backdrop?.attach()
    }

    override fun onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT >= 31) backdrop?.detach()
        super.onDetachedFromWindow()
    }

    /** The parent that arranges the two eyes' pictures. */
    val stereoFrame: StereoFrame? get() = parent as? StereoFrame

    /** Gives the scene the size of the canvas; its parent centres it. */
    private fun applySceneSize() {
        val params = layoutParams as? LayoutParams ?: return
        val size = controller.sceneSize
        if (params.width == size.width && params.height == size.height && params.gravity == Gravity.CENTER) return
        params.width = size.width
        params.height = size.height
        params.gravity = Gravity.CENTER
        layoutParams = params
    }

    /** Rebuilds what depends on the display's size or the interface's scale. */
    fun rebuild() {
        val density = controller.uiDensity
        val fresh = density != builtDensity || home == null
        if (fresh) {
            builtDensity = density
            ui = Ui(context, density)
            val view = controller.displaySize
            panelUi = Ui(context, minOf(density, view.width / PANEL_WIDTH, (view.height - PANEL_BELOW * density) / PANEL_HEIGHT).coerceAtLeast(0.25f))
            if (Build.VERSION.SDK_INT >= 31) backdrop?.density = density
            // Views built for another density are replaced; their windows live on in the controller.
            windowLayer.removeAllViews()
            views.clear()
            screenLayer.removeAllViews()
            screens.clear()
            dockHost.removeAllViews()
            panelHost.removeAllViews()
            dockBar = null
            controls = null
            windowMenu = null
            screenMenu = null
            messageHost.removeAllViews()
            message = MessageCapsule(context, ui).also { messageHost.addView(it, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)) }
            snapView.background = ui.rounded(SNAP_FILL, D.CUT, SNAP_EDGE, 2.5f)
        }
        val room = controller.planeRect(controller.shellPlane(Desk.HOME))
        // On a small picture there must still be room for a few rows of apps.
        val scale = minOf(density, room.width / D.OPTICAL_WIDTH, room.height / D.OPTICAL_HEIGHT).coerceAtLeast(0.25f)
        if (home == null || homeDensity != scale) {
            homeDensity = scale
            homeHost.removeAllViews()
            home = HomeView(context, Ui(context, scale)).also { homeHost.addView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)) }
        }
        syncShell()
        onWindowsChanged()
        if (fresh && controller.shell.toast) {
            // The new capsule does not know what the old one said.
            removeCallbacks(hideMessage)
            controller.shell = controller.shell.copy(toast = false)
        }
    }

    // ------------------------------------------------------------ the shell

    /** Creates, fills and measures the dock and the open panel; their sizes make their planes. */
    fun syncShell() {
        sceneryView.show(VisionSession.prefs.scenery)
        val shell = controller.shell
        val dock = dockBar ?: DockBar(context, ui).also {
            dockBar = it
            dockHost.addView(it, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        dock.sync(controller.windows, controller.focused, shell.home)
        if (shell.panel) {
            val desktop = VisionSession.desktop
            val menuFor = desktop.menuWindow
            val screen = desktop.menuScreen
            val panel: View = when {
                menuFor != null -> (windowMenu ?: WindowMenu(context, panelUi).also { windowMenu = it }).also { it.show(menuFor) }
                screen != 0 -> (screenMenu ?: ScreenMenu(context, panelUi).also { screenMenu = it }).also { it.show(screen) }
                else -> (controls ?: ControlPanel(context, panelUi).also { controls = it }).also { it.refresh() }
            }
            if (panelHost.getChildAt(0) !== panel) {
                panelHost.removeAllViews()
                panelHost.addView(panel, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            }
        }
        controller.shell = shell.copy(
            dockSize = measured(dockHost, shell.dockSize),
            panelSize = if (panelHost.childCount > 0) measured(panelHost, shell.panelSize) else shell.panelSize,
        )
    }

    /** The size [view] wants on a display-wide canvas. */
    private fun measured(view: View, before: Size): Size {
        val any = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val wide = MeasureSpec.makeMeasureSpec(controller.displaySize.width, MeasureSpec.AT_MOST)
        view.measure(wide, any)
        if (view.measuredWidth <= 0 || view.measuredHeight <= 0) return before
        return Size((view.measuredWidth + 1) / 2 * 2, (view.measuredHeight + 1) / 2 * 2)
    }

    /** Lays the shell's pieces out where their planes are on the canvas. */
    private fun placeShell() {
        val layout = controller.space
        fun put(view: View, key: Int, fill: Boolean = false) {
            val index = layout.indexOf(key)
            if (index >= 0) place(view, layout.rect(index), wrap = !fill)
        }
        put(dockHost, Desk.DOCK)
        put(panelHost, Desk.PANEL)
        put(messageHost, Desk.TOAST)
        put(homeHost, Desk.HOME, fill = true)
        place(sceneryView, IRect(0, 0, controller.displaySize.width, controller.displaySize.height))
        applySceneSize()
    }

    private fun place(view: View, rect: IRect, wrap: Boolean = false) {
        val params = view.layoutParams as LayoutParams
        val width = if (wrap) LayoutParams.WRAP_CONTENT else rect.width
        val height = if (wrap) LayoutParams.WRAP_CONTENT else rect.height
        if (params.leftMargin == rect.left && params.topMargin == rect.top && params.width == width && params.height == height) return
        params.gravity = Gravity.TOP or Gravity.START
        params.leftMargin = rect.left
        params.topMargin = rect.top
        params.width = width
        params.height = height
        view.layoutParams = params
    }

    /** Goes back within Home; false when Home itself is what to leave. */
    fun backInHome(): Boolean = home?.back() == true

    /** What Home shows may have changed. */
    fun syncHome() {
        if (controller.shell.home) home?.refresh() else home?.putAway()
    }

    /**
     * Shows [text] for as long as it takes to read, with a button called [actionTitle] that does
     * [action]. What was said within the last minute is not said again, unless the user has [asked]
     * for it by something he did; returns whether it was shown.
     */
    fun showMessage(text: String, actionTitle: String? = null, asked: Boolean = false, action: () -> Unit = {}): Boolean {
        val capsule = message ?: return false
        if (!gate.admits(text, SystemClock.uptimeMillis(), asked)) return false
        capsule.show(text, actionTitle, controller.displaySize.width / 2, action = close(action))
        present(MessageGate.readingTime(text, actionTitle != null), acts = actionTitle != null)
        return true
    }

    private fun waitWithMessage(ms: Long) {
        removeCallbacks(hideMessage)
        postDelayed(hideMessage, ms)
    }

    /** The message covers, or almost covers, what the pointer points at. */
    private fun underMessage(): Boolean {
        val layout = controller.space
        val index = layout.indexOf(Desk.TOAST)
        if (index < 0 || !controller.pointer.over) return false
        val (x, y) = layout.pointAt(index, controller.pointer.heading) ?: return false
        val rect = layout.rect(index)
        val near = ui.dp(D.GUTTER)
        return x > rect.left - near && x < rect.right + near && y > rect.top - near && y < rect.bottom + near
    }

    /** One of the phone's notifications: [icon] of its app, who and what, and [open] behind [action]. */
    fun showNotice(icon: android.graphics.Bitmap?, title: String, text: String, action: String, open: () -> Unit) {
        val capsule = message ?: return
        capsule.show(text, action, controller.displaySize.width / 2, icon, title, close(open))
        present(MessageGate.readingTime("$title $text", true), acts = true)
    }

    /** [action], with the message out of the way. */
    private fun close(action: () -> Unit): () -> Unit = {
        removeCallbacks(hideMessage)
        controller.shell = controller.shell.copy(toast = false)
        action()
    }

    /** Lays the capsule out as it is filled now and shows it for [ms]. */
    private fun present(ms: Long, acts: Boolean) {
        val size = measured(messageHost, controller.shell.toastSize)
        controller.shell = controller.shell.copy(toast = true, toastActs = acts, toastLow = false, toastSize = size)
        // Never over what the pointer is on; above the dock there is room unless a panel is open.
        if (underMessage() && !controller.shell.panel) controller.shell = controller.shell.copy(toastLow = true)
        waitWithMessage(ms)
    }

    // ------------------------------------------------------------ screens and windows

    /** Brings the views in line with the desktop: which exist, where, in what order. */
    fun onWindowsChanged() {
        val stack = desk.stack
        val iterator = views.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in stack) {
                windowLayer.removeView(entry.value)
                iterator.remove()
            }
        }
        for (window in stack) {
            val view = views[window] ?: VdWindowView(context, ui, window, controller).also {
                views[window] = it
                windowLayer.addView(it)
            }
            view.sync()
        }
        val ordered = stack.indices.all { windowLayer.getChildAt(it) === views[stack[it]] }
        if (!ordered) for (window in stack) views[window]?.bringToFront()
        syncScreens()
        placeShell()
        syncHome()
        invalidate()
    }

    private fun syncScreens() {
        val all = if (controller.shell.overview) emptyList() else desk.screens
        while (screens.size > all.size) screenLayer.removeView(screens.removeAt(screens.size - 1))
        while (screens.size < all.size) {
            val view = ScreenView(context, ui, controller)
            screenLayer.addView(view, LayoutParams(0, 0))
            screens += view
        }
        for ((index, screen) in all.withIndex()) {
            val view = screens[index]
            val plane = desk.planeOf(screen)
            if (plane < 0) continue
            view.sync(screen)
            place(view, controller.planeRect(plane))
        }
    }

    /** Shows what [window] in the pointer's hand would fill if it were let go now: [target], null for nothing. */
    fun showSnap(window: VdWindow?, target: Desk.Target?) {
        carried = window
        val zone = target?.zone
        if (zone == null) {
            if (snapScreen != 0) snapView.animate().alpha(0f).setDuration(D.FEEDBACK).withEndAction { snapScreen = 0 }.start()
            return
        }
        place(snapView, zone.of(desk.screenRect(target.screen), desk.metrics.zoneGap))
        val fresh = snapScreen != target.screen.id || snapView.alpha < 1f
        snapScreen = target.screen.id
        if (fresh) snapView.animate().alpha(1f).setDuration(D.FEEDBACK).start()
        invalidate()
    }

    /** A computer's window: its mouse pointer's shape. */
    fun setRemoteCursorShape(window: VdWindow, bitmap: android.graphics.Bitmap?, hotX: Int, hotY: Int) {
        views[window]?.setRemoteCursorShape(bitmap, hotX, hotY)
    }

    /** A computer's window: where its mouse pointer is, in its picture's pixels. */
    fun setRemoteCursorPosition(window: VdWindow, x: Int, y: Int, visible: Boolean) {
        views[window]?.setRemoteCursorPosition(x, y, visible)
    }

    fun onWindowContentResized(window: VdWindow) {
        views[window]?.syncBufferSize()
    }

    /** How [window] looks now, small; null without another picture than the last one asked for. */
    fun pictureOf(window: VdWindow) = views[window]?.picture()

    // ------------------------------------------------------------ painting

    /**
     * Paints [frame] from now on. While it stays the same (a picture that stands still before the
     * eyes, or no head to follow) nothing is painted: what goes on inside a window or a pane asks
     * for that by itself.
     */
    fun show(frame: SpaceFrame) {
        val layout = frame.layout ?: return
        // What is about to be snapped to fades by itself, and is only painted while there is something of it.
        var anew = frame.changed() || picture !== frame || snapScreen != 0 || pointedPlane != controller.pointer.plane
        picture = frame
        pointedPlane = controller.pointer.plane
        fun fade(view: View, alpha: Float) {
            if (view.alpha == alpha) return
            view.alpha = alpha
            anew = true
        }
        fun solid(view: View, key: Int) {
            val index = layout.indexOf(key)
            fade(view, if (index >= 0) frame.alpha[index] else 0f)
        }
        for (view in screens) solid(view, Desk.SCREENS + view.screenId)
        for ((window, view) in views) {
            fade(view, if (window.slot in 0 until layout.count) frame.alpha[window.slot] else 0f)
        }
        solid(homeHost, Desk.HOME)
        solid(panelHost, Desk.PANEL)
        solid(dockHost, Desk.DOCK)
        solid(messageHost, Desk.TOAST)
        arrival.show(panelHost.getChildAt(0), panelHost.alpha)
        val space = VisionSession.space
        sceneryView.look(space.lookYaw + layout.frontYaw * SCENERY_TURN, space.lookPitch, layout.focal)
        if (Build.VERSION.SDK_INT >= 31) backdrop?.look(space.lookYaw, space.lookPitch, layout.focal)
        if (anew) invalidate()
    }

    /** The window in use shows a [format] 3D video: each eye gets its part of it, [swapped] or not. */
    fun setVideo(format: Video3d, swapped: Boolean) {
        if (video == format && videoSwapped == swapped) return
        video = format
        videoSwapped = swapped
        invalidate()
    }

    /** The views in here are only painted by [dispatchDraw], so whatever changes in one has it run again. */
    override fun onDescendantInvalidated(child: View, target: View) {
        super.onDescendantInvalidated(child, target)
        invalidate()
    }

    override fun dispatchDraw(canvas: Canvas) {
        val frame = picture ?: return
        val eye = controller.displaySize
        for (index in 0 until if (frame.stereo) 2 else 1) {
            val save = canvas.save()
            // From here on in the pixels of this eye's picture.
            canvas.translate(-location[0].toFloat() + index * eye.width, -location[1].toFloat())
            canvas.clipRect(0, 0, eye.width, eye.height)
            paint(canvas, frame, frame.eye(index), index, WITH_ALL)
            canvas.restoreToCount(save)
        }
    }

    /**
     * Paints what [planes] say, in the pixels of the eye's picture, from the back to the front: the
     * surroundings, then [upTo] a certain layer of what stands before them.
     */
    private fun paint(canvas: Canvas, frame: SpaceFrame, planes: Array<FloatArray>, eye: Int, upTo: Int) {
        val layout = frame.layout ?: return
        if (shows(sceneryView)) drawChild(canvas, sceneryView, drawingTime)
        if (upTo < WITH_WINDOWS) return
        for (view in screens) through(canvas, planes, layout.indexOf(Desk.SCREENS + view.screenId), view) { screenLayer.paint(canvas, view) }
        for (i in 0 until windowLayer.childCount) {
            val view = windowLayer.getChildAt(i) as VdWindowView
            val window = view.window
            if (window.slot >= layout.count || !meantFor(window, eye, frame.stereo)) continue
            // Where the window in hand would land is shown right behind it.
            if (window === carried) paintSnap(canvas, planes, layout)
            through(canvas, planes, window.slot, view) {
                windowLayer.paint(canvas, view)
                if (video != Video3d.OFF && window === controller.focused) paintVideo(canvas, view, eye)
            }
        }
        if (carried == null) paintSnap(canvas, planes, layout)
        if (upTo < WITH_HOME) return
        shell(canvas, planes, layout, homeHost, Desk.HOME)
        if (upTo < WITH_ALL) return
        shell(canvas, planes, layout, panelHost, Desk.PANEL)
        shell(canvas, planes, layout, dockHost, Desk.DOCK)
        shell(canvas, planes, layout, messageHost, Desk.TOAST)
        val on = controller.pointer.plane
        if (on !in 0 until layout.count) return
        through(canvas, planes, on, dockView) { drawChild(canvas, dockView, drawingTime) }
        paintCursor(canvas, planes[on])
    }

    private fun paintSnap(canvas: Canvas, planes: Array<FloatArray>, layout: SpaceLayout) {
        if (snapScreen != 0) through(canvas, planes, layout.indexOf(Desk.SCREENS + snapScreen), snapView) { drawChild(canvas, snapView, drawingTime) }
    }

    private fun shell(canvas: Canvas, planes: Array<FloatArray>, layout: SpaceLayout, view: View, key: Int) =
        through(canvas, planes, layout.indexOf(key), view) { drawChild(canvas, view, drawingTime) }

    private inline fun through(canvas: Canvas, planes: Array<FloatArray>, index: Int, view: View, draw: () -> Unit) {
        if (index !in planes.indices || !shows(view)) return
        val save = canvas.save()
        planeMatrix.setValues(planes[index])
        canvas.concat(planeMatrix)
        draw()
        canvas.restoreToCount(save)
    }

    private fun shows(view: View) = view.visibility == View.VISIBLE && view.alpha > 0f

    /** A window pinned to the view may be there for one eye only. */
    private fun meantFor(window: VdWindow, eye: Int, stereo: Boolean): Boolean {
        if (!window.pinned || !stereo || eye < 0) return true
        return when (VisionSession.prefs.pinnedEye) {
            PinnedEye.BOTH -> true
            PinnedEye.LEFT -> eye == Stereo3d.LEFT
            PinnedEye.RIGHT -> eye == Stereo3d.RIGHT
        }
    }

    /** The window again over itself, only this [eye]'s part of its picture, stretched over all of it. */
    private fun paintVideo(canvas: Canvas, view: VdWindowView, eye: Int) {
        val rect = desk.contentRect(view.window)
        videoRect.set(rect.left.toFloat(), rect.top.toFloat(), rect.right.toFloat(), rect.bottom.toFloat())
        val part = Stereo3d.sourceRect(video, eye.coerceAtLeast(0), videoSwapped)
        videoPart.set(
            videoRect.left + part[0] * videoRect.width(), videoRect.top + part[1] * videoRect.height(),
            videoRect.left + part[2] * videoRect.width(), videoRect.top + part[3] * videoRect.height(),
        )
        videoMatrix.setRectToRect(videoPart, videoRect, Matrix.ScaleToFit.FILL)
        val corners = ui.dp(D.CUT).toFloat()
        videoShape.reset()
        videoShape.addRoundRect(videoRect, corners, corners, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(videoShape)
        canvas.concat(videoMatrix)
        windowLayer.paint(canvas, view)
        canvas.restoreToCount(save)
    }

    /** The cursor lies on its plane but is always drawn squarely and equally large. */
    private fun paintCursor(canvas: Canvas, m: FloatArray) {
        if (cursor.visibility != View.VISIBLE) return
        val depth = m[6] * cursorX + m[7] * cursorY + m[8]
        if (depth < 0.05f) return
        val x = (m[0] * cursorX + m[1] * cursorY + m[2]) / depth
        val y = (m[3] * cursorX + m[4] * cursorY + m[5]) / depth
        val save = canvas.save()
        canvas.translate(x - cursor.hotSpotInset, y - cursor.hotSpotInset)
        drawChild(canvas, cursor, drawingTime)
        canvas.restoreToCount(save)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        getLocationOnScreen(location)
        invalidate()
    }

    // ------------------------------------------------------------ what is behind the glass

    /**
     * 0: the surroundings alone, for the screens; 1: with the windows, for the shell; 2: with
     * Home as well, for what opens over it.
     */
    override fun levelBehind(child: View): Int = when (child) {
        screenLayer -> 0
        homeHost, dockHost, dockView -> 1
        panelHost, messageHost -> if (shows(homeHost)) 2 else 1
        else -> -1
    }

    override fun drawBehind(canvas: Canvas, level: Int) {
        val frame = picture ?: return
        val save = canvas.save()
        canvas.translate(-location[0].toFloat(), -location[1].toFloat())
        paint(canvas, frame, frame.middle, -1, level)
        canvas.restoreToCount(save)
    }

    /** The matrix [view] is painted through, as a movement of the view against where it is laid out. */
    override fun planeOf(view: View): Matrix? {
        val frame = picture ?: return null
        val layout = frame.layout ?: return null
        val index = when (view) {
            is ScreenView -> layout.indexOf(Desk.SCREENS + view.screenId)
            is VdWindowView -> view.window.slot
            homeHost -> layout.indexOf(Desk.HOME)
            panelHost -> layout.indexOf(Desk.PANEL)
            dockHost -> layout.indexOf(Desk.DOCK)
            messageHost -> layout.indexOf(Desk.TOAST)
            dockView -> controller.pointer.plane
            else -> return null
        }
        if (index !in 0 until layout.count) return null
        placeMatrix.setValues(frame.middle[index])
        placeMatrix.preTranslate(view.left.toFloat(), view.top.toFloat())
        placeMatrix.postTranslate(-view.left.toFloat() - location[0], -view.top.toFloat() - location[1])
        return placeMatrix
    }

    override fun visibleArea(out: RectF) {
        val view = controller.displaySize
        val left = -location[0].toFloat()
        val top = -location[1].toFloat()
        out.set(left, top, left + view.width, top + view.height)
    }

    // ------------------------------------------------------------ the cursor

    fun updateCursor(x: Float, y: Float, visible: Boolean, pressed: Boolean, size: Int, progress: Float) {
        trackHover(x, y, visible && controller.pointer.over)
        val shown = if (visible) View.VISIBLE else View.INVISIBLE
        if (cursor.visibility != shown) {
            cursor.visibility = shown
            invalidate()
        }
        if (!visible) return
        cursor.setSize(size)
        cursor.arrowShape = VisionSession.prefs.cursorArrow
        cursor.setPressed(pressed, redraw = true)
        cursor.setOver(hovered != null)
        cursor.setProgress(progress)
        if (x == cursorX && y == cursorY) return
        cursorX = x
        cursorY = y
        if (controller.shell.panel) controls?.onPointer()
        // Only to be read, a message makes way for a hand; one with a button waits for the pointer, and the head may only be reading.
        if (controller.shell.toast && !controller.shell.toastActs && VisionSession.pointedBy != PointerArbiter.Source.HEAD && underMessage()) hideMessage.run()
        invalidate()
    }

    /** Shows [dock] (or nothing, with null), with the [active] actions drawn as switched on. */
    fun showDock(dock: Dock?, active: Set<DockAction>) {
        dockView.dock = dock
        dockView.active = active
        dockView.invalidate()
    }

    /**
     * Tells the shell's own controls that the cursor is over them. Apps only hear of it from a
     * mouse; the dock, Home and the panels always answer.
     */
    private fun trackHover(x: Float, y: Float, visible: Boolean) {
        dockBar?.let {
            val overDock = visible && controller.pointer.key == Desk.DOCK
            it.onPointer(if (overDock) x - dockHost.left else Float.NaN, y - dockHost.top)
        }
        val target = if (visible) hoverTarget(x, y) else null
        if (target === hovered) return
        hovered?.let { it.isHovered = false }
        hovered = target
        target?.isHovered = true
        dockBar?.onPointer(target)
    }

    private fun hoverTarget(x: Float, y: Float): View? {
        fun inside(view: View) = view.alpha > 0f && x >= view.left && x < view.right && y >= view.top && y < view.bottom
        when (controller.pointer.key) {
            Desk.TOAST -> return deepest(messageHost, x - messageHost.left, y - messageHost.top)
            Desk.DOCK -> return deepest(dockHost, x - dockHost.left, y - dockHost.top)
            Desk.PANEL -> return deepest(panelHost, x - panelHost.left, y - panelHost.top)
            Desk.HOME -> return deepest(homeHost, x - homeHost.left, y - homeHost.top)
        }
        desk.windowAt(x, y)?.let { window ->
            val view = views[window] ?: return null
            return view.controlAt(x - view.left, y - view.top)
        }
        val screen = screens.firstOrNull { inside(it) } ?: return null
        return screen.controlAt(x - screen.left, y - screen.top)
    }

    /** The innermost thing at ([x], [y]) of [group] that can be pressed. */
    private fun deepest(group: ViewGroup, x: Float, y: Float): View? {
        val px = x + group.scrollX
        val py = y + group.scrollY
        for (i in group.childCount - 1 downTo 0) {
            val child = group.getChildAt(i)
            if (child.visibility != View.VISIBLE || child.alpha == 0f) continue
            if (px < child.left || px >= child.right || py < child.top || py >= child.bottom) continue
            if (child is ViewGroup) deepest(child, px - child.left, py - child.top)?.let { return it }
            if (child.isClickable && child.isFocusable && child.isEnabled) return child
        }
        return null
    }

    // ------------------------------------------------------------ EventDispatcher

    override fun gripBounds(x: Float, y: Float): IRect {
        // A finger that scrolls stays on what it was put down on.
        val key = controller.pointer.key
        if (key >= Desk.SCREENS && !controller.shell.overview) desk.windowAt(x, y)?.let { return desk.contentRect(it) }
        val plane = controller.space.screenAt(x, y)
        return if (plane >= 0) controller.planeRect(plane) else controller.viewport
    }

    /** Takes an event in the canvas' own pixels. */
    override fun dispatch(event: MotionEvent) {
        if (!isAttachedToWindow) return
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_EXIT,
            MotionEvent.ACTION_SCROLL, MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE,
            -> dispatchGenericMotionEvent(event)
            else -> dispatchTouchEvent(event)
        }
    }

    private companion object {
        /** How much longer a message stays while the pointer is on it. */
        const val MESSAGE_WAIT_MS = 1500L

        /** The surroundings are far away: they turn less than the desktop does. */
        const val SCENERY_TURN = 0.35

        // The widest and the highest of the panels, and what the dock takes below them, dp.
        const val PANEL_WIDTH = 880f
        const val PANEL_HEIGHT = 510f
        const val PANEL_BELOW = 90f

        /** Tinted, not white: it has to be seen before a white page as well as before the night. */
        const val SNAP_FILL = 0x4D6DB1FF
        const val SNAP_EDGE = 0xE66DB1FF.toInt()

        // How much of the scene is painted; the first three are the glass's levels.
        const val WITH_WINDOWS = 1
        const val WITH_HOME = 2
        const val WITH_ALL = 3
    }
}
