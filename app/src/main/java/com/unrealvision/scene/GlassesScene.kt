package com.unrealvision.scene

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.unrealvision.WindowMode
import com.unrealvision.core.IRect
import com.unrealvision.input.Dock
import com.unrealvision.input.DockAction
import com.unrealvision.input.EventDispatcher
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.LauncherView
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui

/**
 * Everything drawn on the glasses by this app: the app windows, the launcher and the cursor, on
 * a black (see-through) background.
 *
 * Normally the scene covers the display and shares its pixel grid. While it hangs in space it
 * may be larger than the display and is drawn through a perspective matrix that follows the
 * head; the cursor and all input then live in the scene's own pixels, which that matrix leaves
 * untouched.
 */
@SuppressLint("ViewConstructor")
class GlassesScene(context: Context) : FrameLayout(context), EventDispatcher {
    private val controller = VisionSession.windows
    private val placeholderLayer = FrameLayout(context)
    private val placeholders = ArrayList<TextView>()
    private val windowLayer = FrameLayout(context)
    private val divider = View(context)
    private val launcherHost = FrameLayout(context)
    private val message = TextView(context)
    private val dockView = DockView(context)
    private val cursor = CursorView(context)
    private val views = HashMap<VdWindow, VdWindowView>()

    private var ui = Ui(context, 1f)
    private var launcher: LauncherView? = null
    private var builtDensity = 0f
    private val location = IntArray(2)
    private val hideMessage = Runnable { message.visibility = View.GONE }

    /** Where this view's parent starts on the display; the cursor's coordinates count from there. */
    private var originX = 0f
    private var originY = 0f
    private val warp = Matrix()
    private var warped = false
    private val lastWarp = FloatArray(9)
    private var lastInSight = true

    // Desktops: each drawn through a matrix of its own. Null matrices: the one in front fills the display.
    private var desktopWarps: Array<FloatArray>? = null
    private var desktopVisible: BooleanArray? = null
    private var cursorDesktop = 0
    private var childrenWarped = false
    private val planeMatrix = Matrix()
    private val flatValues = FloatArray(9)

    init {
        setBackgroundColor(Palette.BLACK)
        addView(placeholderLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(windowLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        divider.visibility = View.GONE
        divider.setOnTouchListener(DividerDrag())
        addView(divider, LayoutParams(0, 0))

        // The scrim dims the windows behind the launcher; a click on it puts the launcher away.
        launcherHost.setBackgroundColor(0xC0000000.toInt())
        launcherHost.setOnClickListener { if (VisionSession.canHideLauncher) VisionSession.setLauncherVisible(false) }
        addView(launcherHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        message.visibility = View.GONE
        addView(message, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        addView(dockView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        cursor.visibility = View.INVISIBLE
        addView(cursor, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        rebuild()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applySceneSize()
    }

    /** Gives the scene the size the controller wants: the display's, or larger and centred on it. */
    private fun applySceneSize() {
        val params = layoutParams as? LayoutParams ?: return
        val size = controller.sceneSize
        val oversized = size != controller.displaySize
        val width = if (oversized) size.width else LayoutParams.MATCH_PARENT
        val height = if (oversized) size.height else LayoutParams.MATCH_PARENT
        if (params.width == width && params.height == height && params.gravity == Gravity.CENTER) return
        params.width = width
        params.height = height
        params.gravity = Gravity.CENTER
        layoutParams = params
    }

    /** Rebuilds what depends on the mode, the display size or the interface scale. */
    fun rebuild() {
        applySceneSize()
        // The launcher and messages stay in the part of the scene that is in view by default.
        val viewport = controller.homeArea
        val density = controller.uiDensity
        if (density != builtDensity || launcher == null) {
            builtDensity = density
            ui = Ui(context, density)
            // Views built for another density are replaced; their windows live on in the controller.
            for (view in views.values) windowLayer.removeView(view)
            views.clear()
            launcherHost.removeAllViews()
            val created = LauncherView(context, ui)
            launcherHost.addView(created)
            launcher = created

            message.setTextColor(Palette.TEXT)
            message.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 15f * density)
            message.background = ui.rounded(Palette.CARD, 14f, Palette.ACCENT)
            message.setPadding(ui.dp(18), ui.dp(10), ui.dp(18), ui.dp(10))
            divider.background = ui.rounded(Palette.STROKE, 4f)
            placeholderLayer.removeAllViews()
            placeholders.clear()
        }

        val margin = ui.dp(20)
        val launcherParams = LayoutParams(viewport.width - 2 * margin, viewport.height - 2 * margin)
        launcherParams.gravity = Gravity.TOP or Gravity.START
        launcherParams.leftMargin = viewport.left + margin
        launcherParams.topMargin = viewport.top + margin
        launcher?.layoutParams = launcherParams

        val messageParams = message.layoutParams as LayoutParams
        messageParams.gravity = Gravity.TOP or Gravity.START
        messageParams.leftMargin = viewport.left + ui.dp(40)
        messageParams.topMargin = viewport.top + ui.dp(30)
        message.layoutParams = messageParams
        message.maxWidth = viewport.width - ui.dp(80)

        onWindowsChanged()
    }

    /** Brings the window views in line with the controller: which exist, where, in what order. */
    fun onWindowsChanged() {
        val current = controller.windows
        val iterator = views.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in current) {
                windowLayer.removeView(entry.value)
                iterator.remove()
            }
        }
        for (window in current) {
            val view = views[window] ?: VdWindowView(context, ui, window, controller).also {
                views[window] = it
                windowLayer.addView(it)
            }
            view.sync()
        }
        val ordered = current.indices.all { windowLayer.getChildAt(it) === views[current[it]] }
        if (!ordered) for (window in current) views[window]?.bringToFront()
        syncPlaceholders()

        val dividerBounds = controller.dividerBounds()
        if (dividerBounds == null) {
            divider.visibility = View.GONE
        } else {
            val params = divider.layoutParams as LayoutParams
            params.gravity = Gravity.TOP or Gravity.START
            params.width = dividerBounds.width
            params.height = dividerBounds.height / 3
            params.leftMargin = dividerBounds.left
            params.topMargin = dividerBounds.top + dividerBounds.height / 3
            divider.layoutParams = params
            divider.visibility = View.VISIBLE
        }
        syncLauncher()
        applyDesktopWarps()
    }

    /** Empty desktops show what they are and open the launcher when clicked. */
    private fun syncPlaceholders() {
        val desktops = controller.mode == WindowMode.DESKTOPS && !controller.isSideBySide
        val count = if (desktops) controller.desktopCount else 0
        while (placeholders.size < count) {
            val index = placeholders.size
            val view = TextView(context)
            view.gravity = Gravity.CENTER
            view.setTextColor(Palette.TEXT_DIM)
            view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 18f * builtDensity)
            view.text = "Стол ${index + 1}\nпусто — нажмите, чтобы открыть приложение"
            view.background = ui.rounded(0xFF101317.toInt(), 18f, Palette.STROKE)
            view.setOnClickListener { VisionSession.onEmptyDesktopClicked(index) }
            placeholderLayer.addView(view, LayoutParams(0, 0))
            placeholders += view
        }
        for ((index, view) in placeholders.withIndex()) {
            val shown = index < count && controller.windowOnDesktop(index) == null
            view.visibility = if (shown) View.VISIBLE else View.GONE
            if (!shown) continue
            val rect = controller.desktopRect(index)
            val params = view.layoutParams as LayoutParams
            if (params.leftMargin != rect.left || params.topMargin != rect.top || params.width != rect.width || params.height != rect.height) {
                params.gravity = Gravity.TOP or Gravity.START
                params.leftMargin = rect.left
                params.topMargin = rect.top
                params.width = rect.width
                params.height = rect.height
                view.layoutParams = params
            }
        }
    }

    fun onWindowContentResized(window: VdWindow) {
        views[window]?.syncBufferSize()
    }

    /** Shows or hides the launcher according to the session and refreshes its contents. */
    fun syncLauncher() {
        val visible = VisionSession.launcherVisible
        launcherHost.visibility = if (visible) View.VISIBLE else View.GONE
        if (visible) launcher?.refresh()
    }

    fun showMessage(text: String) {
        message.text = text
        message.visibility = View.VISIBLE
        removeCallbacks(hideMessage)
        postDelayed(hideMessage, MESSAGE_DURATION_MS)
    }

    fun updateCursor(x: Float, y: Float, visible: Boolean, pressed: Boolean, size: Int, progress: Float) {
        if (!visible) {
            if (cursor.visibility == View.VISIBLE) cursor.visibility = View.INVISIBLE
            return
        }
        cursor.setSize(size)
        cursor.setPressed(pressed, redraw = true)
        cursor.setProgress(progress)
        cursor.translationX = x - originX - cursor.hotSpotInset
        cursor.translationY = y - originY - cursor.hotSpotInset
        if (cursor.visibility != View.VISIBLE) cursor.visibility = View.VISIBLE
    }

    /** Shows [dock] (or nothing, with null), with the [active] actions drawn as switched on. */
    fun showDock(dock: Dock?, active: Set<DockAction>) {
        dockView.dock = dock
        dockView.active = active
        dockView.originX = -originX
        dockView.originY = -originY
        dockView.invalidate()
    }

    /**
     * Draws the scene through [sceneToDisplay], a row-major 3×3 matrix from scene pixels to
     * display pixels, or hides it while it is out of sight. Null goes back to drawing plainly.
     * Only drawing is affected: input keeps using the scene's own pixels.
     */
    fun setWarp(sceneToDisplay: FloatArray?, inSight: Boolean, visiblePart: android.graphics.Rect? = null) {
        if (sceneToDisplay == null) {
            if (!warped) return
            warped = false
            setAnimationMatrix(null)
            clipBounds = null
            alpha = 1f
            return
        }
        warped = true
        sceneToDisplay.copyInto(lastWarp)
        lastInSight = inSight
        // The part of the scene that is too far round to be drawn is left out.
        if (visiblePart == null) {
            if (clipBounds != null) clipBounds = null
        } else if (clipBounds != visiblePart) {
            clipBounds = visiblePart
        }
        if (!inSight) {
            if (alpha != 0f) alpha = 0f
            return
        }
        warp.setValues(sceneToDisplay)
        warp.postTranslate(-location[0].toFloat(), -location[1].toFloat())
        setAnimationMatrix(warp)
        if (alpha != 1f) alpha = 1f
    }

    /**
     * Desktops mode: draws desktop i through [matrices] [i] (scene pixels to display pixels) while
     * [visible] [i], and the cursor on desktop [cursorOn]. Null matrices draw the desktop in front
     * flat on the display and nothing else, as when the head is not tracked.
     */
    fun setDesktopWarps(matrices: Array<FloatArray>?, visible: BooleanArray?, cursorOn: Int) {
        desktopWarps = matrices
        desktopVisible = visible
        cursorDesktop = cursorOn
        applyDesktopWarps()
    }

    private fun applyDesktopWarps() {
        val desktops = controller.mode == WindowMode.DESKTOPS && !controller.isSideBySide
        if (!desktops) {
            if (childrenWarped) clearChildWarps()
            return
        }
        childrenWarped = true
        if (warped) setWarp(null, true)
        val active = controller.activeDesktop
        for (view in views.values) applyPlane(view, view.window.slot, active)
        for ((index, view) in placeholders.withIndex()) if (view.visibility == View.VISIBLE) applyPlane(view, index, active)
        applyPlane(launcherHost, active, active)
        launcherHost.clipBounds = controller.desktopRect(active).let { android.graphics.Rect(it.left, it.top, it.right, it.bottom) }
        applyPlane(message, active, active)
        applyPlane(dockView, active, active)
        applyPlane(cursor, if (desktopWarps == null) active else cursorDesktop, active)
    }

    /** Draws [view], laid out in scene pixels, through the matrix of desktop [index]. */
    private fun applyPlane(view: View, index: Int, active: Int) {
        val warps = desktopWarps
        val values: FloatArray
        val shown: Boolean
        if (warps == null || index !in warps.indices) {
            // Flat: the desktop in front fills the display, the others are not seen.
            val rect = controller.desktopRect(active)
            flatValues[0] = 1f; flatValues[1] = 0f; flatValues[2] = -rect.left.toFloat()
            flatValues[3] = 0f; flatValues[4] = 1f; flatValues[5] = -rect.top.toFloat()
            flatValues[6] = 0f; flatValues[7] = 0f; flatValues[8] = 1f
            values = flatValues
            shown = index == active
        } else {
            values = warps[index]
            shown = desktopVisible?.getOrNull(index) != false
        }
        if (!shown) {
            if (view.alpha != 0f) view.alpha = 0f
            return
        }
        val childX = view.left.toFloat()
        val childY = view.top.toFloat()
        planeMatrix.setValues(values)
        planeMatrix.preTranslate(childX, childY)
        planeMatrix.postTranslate(-childX - location[0], -childY - location[1])
        view.setAnimationMatrix(planeMatrix)
        if (view.alpha != 1f) view.alpha = 1f
    }

    private fun clearChildWarps() {
        childrenWarped = false
        for (view in views.values) resetPlane(view)
        for (view in placeholders) resetPlane(view)
        resetPlane(launcherHost)
        launcherHost.clipBounds = null
        resetPlane(message)
        resetPlane(dockView)
        resetPlane(cursor)
    }

    private fun resetPlane(view: View) {
        view.setAnimationMatrix(null)
        view.alpha = 1f
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        getLocationOnScreen(location)
        originX = (location[0] - left).toFloat()
        originY = (location[1] - top).toFloat()
        dockView.originX = -originX
        dockView.originY = -originY
        // The matrices subtract where the scene is; it may have moved with this layout.
        if (warped) setWarp(lastWarp.copyOf(), lastInSight, clipBounds)
        if (childrenWarped || controller.mode == WindowMode.DESKTOPS) applyDesktopWarps()
    }

    // ------------------------------------------------------------ EventDispatcher

    override fun gripBounds(x: Float, y: Float): IRect {
        if (!VisionSession.launcherVisible) {
            controller.windowAt(x, y)?.let { window ->
                val bounds = window.bounds
                return IRect(bounds.left, bounds.top + controller.titleBarHeight, bounds.right, bounds.bottom)
            }
        }
        return controller.viewport
    }

    override fun dispatch(event: MotionEvent) {
        if (!isAttachedToWindow) return
        event.offsetLocation(-originX, -originY)
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_EXIT,
            MotionEvent.ACTION_SCROLL, MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE,
            -> dispatchGenericMotionEvent(event)
            else -> dispatchTouchEvent(event)
        }
    }

    /** Dragging the bar between the two split panes changes their ratio. */
    private inner class DividerDrag : OnTouchListener {
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            if (controller.mode != WindowMode.SPLIT) return false
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> controller.dragDividerTo(event.rawX.toInt())
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> controller.finishDividerDrag()
            }
            return true
        }
    }

    private companion object {
        const val MESSAGE_DURATION_MS = 4000L
    }
}
