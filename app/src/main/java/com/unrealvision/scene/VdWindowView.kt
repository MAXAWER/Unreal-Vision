package com.unrealvision.scene

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.SurfaceTexture
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.R
import com.unrealvision.WindowMode
import com.unrealvision.core.layout.SceneLayout
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui

/**
 * Draws one [VdWindow]: an optional title bar, the picture of its virtual display, and (for
 * floating windows) a resize grip. Pointer events over the picture are forwarded to the display.
 */
@SuppressLint("ViewConstructor")
class VdWindowView(
    context: Context,
    private val ui: Ui,
    val window: VdWindow,
    private val controller: WindowController,
) : FrameLayout(context) {

    private val content = VdSurfaceView(context, window, controller)
    private var titleBar: LinearLayout? = null
    private var titleLabel: TextView? = null
    private var maximizeButton: TextView? = null
    private var grip: View? = null
    private var builtForMode: WindowMode? = null
    private var builtBarHeight = -1
    private var builtMove = false
    private var focusedLook: Boolean? = null

    /** A computer's mouse pointer, drawn from the shape and position the computer sends. */
    private val remoteCursor = android.widget.ImageView(context)
    private var remoteHotX = 0
    private var remoteHotY = 0
    private var remoteX = 0
    private var remoteY = 0
    private var remoteVisible = false

    // The spatial desktop: what a window is held by, below it.
    private val handle = SpaceHandle(context, ui, window)
    private var builtSpace = false

    /** What the pointer can press at ([x], [y]) of this view, outside of the picture. */
    fun controlAt(x: Float, y: Float): View? =
        if (builtSpace && y >= content.bottom) handle.partAt(x, y - handle.top) else null

    init {
        clipChildren = true
        addView(content)
        remoteCursor.visibility = View.GONE
        remoteCursor.scaleType = android.widget.ImageView.ScaleType.FIT_XY
        addView(remoteCursor, LayoutParams(0, 0))
        sync()
    }

    /** The computer's pointer looks like [bitmap], its hot spot at ([hotX], [hotY]). */
    fun setRemoteCursorShape(bitmap: android.graphics.Bitmap?, hotX: Int, hotY: Int) {
        remoteCursor.setImageBitmap(bitmap)
        remoteHotX = hotX
        remoteHotY = hotY
        placeRemoteCursor()
    }

    /** The computer's pointer is at ([x], [y]) of its picture. */
    fun setRemoteCursorPosition(x: Int, y: Int, visible: Boolean) {
        remoteX = x
        remoteY = y
        remoteVisible = visible
        placeRemoteCursor()
    }

    private fun placeRemoteCursor() {
        val drawable = remoteCursor.drawable
        if (!window.remote || !remoteVisible || drawable == null || window.contentWidth <= 0 || content.width <= 0) {
            remoteCursor.visibility = View.GONE
            return
        }
        val scale = content.width.toFloat() / window.contentWidth
        val width = (drawable.intrinsicWidth * scale).toInt().coerceAtLeast(1)
        val height = (drawable.intrinsicHeight * scale).toInt().coerceAtLeast(1)
        val params = remoteCursor.layoutParams as LayoutParams
        if (params.width != width || params.height != height) {
            params.width = width
            params.height = height
            remoteCursor.layoutParams = params
        }
        remoteCursor.translationX = content.left + (remoteX - remoteHotX) * scale
        remoteCursor.translationY = content.top + (remoteY - remoteHotY) * scale
        remoteCursor.visibility = View.VISIBLE
        remoteCursor.bringToFront()
    }

    /** Brings the view in line with the window's state and the controller's mode. */
    fun sync() {
        if (controller.spatial != builtSpace) buildSpace(controller.spatial)
        if (builtSpace) {
            syncSpace()
            return
        }
        val barHeight = controller.titleBarHeight
        val floatingNow = controller.mode == WindowMode.DESKTOPS && window.state == WindowState.FLOATING
        val move = controller.mode == WindowMode.DESKTOPS && controller.desktopCount > 1
        if (builtForMode != controller.mode || builtBarHeight != barHeight || builtMove != move) {
            builtMove = move
            buildChrome(barHeight)
        }
        // Never replace a title bar in the middle of its own drag.
        grip?.visibility = if (controller.mode == WindowMode.FLOATING || floatingNow) View.VISIBLE else View.GONE
        titleLabel?.let { if (it.text.toString() != window.title) it.text = window.title }
        maximizeButton?.let { button ->
            val restored = if (controller.mode == WindowMode.DESKTOPS) window.state == WindowState.MAXIMIZED
                else window.restoreBounds != null
            if (button.tag != restored) {
                button.tag = restored
                button.text = ""
                val id = if (restored) R.drawable.uv_restore else R.drawable.uv_resize
                button.setCompoundDrawables(ui.glyph(id), null, null, null)
                button.setPadding(ui.dp((D.HIT - D.ICON) / 2), 0, 0, 0)
            }
        }
        val params = layoutParams as? LayoutParams ?: LayoutParams(0, 0)
        val bounds = window.bounds
        if (params.width != bounds.width || params.height != bounds.height ||
            params.leftMargin != bounds.left || params.topMargin != bounds.top
        ) {
            params.width = bounds.width
            params.height = bounds.height
            params.leftMargin = bounds.left
            params.topMargin = bounds.top
            params.gravity = Gravity.TOP or Gravity.START
            layoutParams = params
        }

        val focused = controller.focused === window && barHeight > 0
        if (focusedLook != focused) {
            focusedLook = focused
            titleBar?.setBackgroundColor(if (focused) Palette.TITLE_FOCUSED else Palette.TITLE)
            titleLabel?.setTextColor(if (focused) Palette.TEXT else Palette.TEXT_DIM)
        }
        content.syncBufferSize()
    }

    fun syncBufferSize() = content.syncBufferSize()

    private fun buildSpace(on: Boolean) {
        builtSpace = on
        clipChildren = !on
        content.clipToOutline = on
        content.outlineProvider = if (!on) null else object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) =
                outline.setRoundRect(0, 0, view.width, view.height, ui.dp(if (window.spaceRestore != null) D.CUT else D.PLATE).toFloat())
        }
        if (on) {
            titleBar?.let { removeView(it) }
            grip?.let { removeView(it) }
            titleBar = null
            titleLabel = null
            maximizeButton = null
            grip = null
            builtForMode = null
            addView(handle, LayoutParams(LayoutParams.MATCH_PARENT, controller.spaceBar, Gravity.BOTTOM))
        } else {
            removeView(handle)
        }
    }

    private fun syncSpace() {
        val inner = content.layoutParams as LayoutParams
        if (inner.topMargin != 0 || inner.bottomMargin != controller.spaceBar) {
            inner.width = LayoutParams.MATCH_PARENT
            inner.height = LayoutParams.MATCH_PARENT
            inner.topMargin = 0
            inner.bottomMargin = controller.spaceBar
            content.layoutParams = inner
        }
        val bounds = window.bounds
        val params = layoutParams as? LayoutParams ?: LayoutParams(0, 0)
        if (params.width != bounds.width || params.height != bounds.height || params.leftMargin != bounds.left || params.topMargin != bounds.top) {
            params.width = bounds.width
            params.height = bounds.height
            params.leftMargin = bounds.left
            params.topMargin = bounds.top
            params.gravity = Gravity.TOP or Gravity.START
            layoutParams = params
        }
        handle.sync(focused = controller.focused === window, plain = controller.overview)
        content.invalidateOutline()
        content.syncBufferSize()
        if (window.remote) placeRemoteCursor()
    }

    /** With all windows shown at once a click picks one instead of reaching into it. */
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = controller.spatial && controller.overview

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!controller.spatial || !controller.overview) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP) VisionSession.activateWindow(window)
        return true
    }

    private fun buildChrome(barHeight: Int) {
        builtForMode = controller.mode
        builtBarHeight = barHeight
        focusedLook = null
        titleBar?.let { removeView(it) }
        grip?.let { removeView(it) }
        titleBar = null
        titleLabel = null
        maximizeButton = null
        grip = null

        val contentParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        contentParams.topMargin = barHeight
        content.layoutParams = contentParams
        if (barHeight <= 0) return

        val floating = controller.mode == WindowMode.FLOATING
        val desktops = controller.mode == WindowMode.DESKTOPS
        val bar = ui.row()
        bar.setBackgroundColor(Palette.TITLE)
        bar.setPadding(ui.dp(D.COMPACT), 0, 0, 0)
        val title = ui.singleLine(ui.label(window.title, D.CAPTION, Palette.TEXT_DIM, bold = true))
        bar.addView(title, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val buttons = ui.row()
        val buttonSize = LinearLayout.LayoutParams(barHeight, barHeight)
        if (desktops) {
            // As on a desktop: halves, whole screen, the next screen, close.
            buttons.addView(barButton("◧") { controller.setWindowState(window, WindowState.LEFT) }, buttonSize)
            buttons.addView(barButton("◨") { controller.setWindowState(window, WindowState.RIGHT) }, LinearLayout.LayoutParams(buttonSize))
            val maximize = barButton("▢") {
                controller.setWindowState(window, if (window.state == WindowState.MAXIMIZED) WindowState.FLOATING else WindowState.MAXIMIZED)
            }
            buttons.addView(maximize, LinearLayout.LayoutParams(buttonSize))
            maximizeButton = maximize
            if (controller.desktopCount > 1) {
                buttons.addView(barButton("⇆") { VisionSession.moveWindowToNextScreen(window) }, LinearLayout.LayoutParams(buttonSize))
            }
        }
        if (floating) {
            val maximize = barButton("▢") { controller.toggleMaximize(window) }
            buttons.addView(maximize, LinearLayout.LayoutParams(barHeight, barHeight))
            maximizeButton = maximize
        }
        buttons.addView(barButton("✕") { controller.close(window) }, LinearLayout.LayoutParams(barHeight, barHeight))
        val strip = ui.rail(buttons)
        bar.addView(strip, ui.lp(Ui.WRAP, Ui.MATCH))
        bar.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val limit = (bar.width - ui.dp(D.HIT)).coerceAtLeast(ui.dp(D.HIT))
            val targetWidth = minOf(buttons.childCount * barHeight, limit)
            if (strip.layoutParams.width != targetWidth) strip.layoutParams = strip.layoutParams.apply { width = targetWidth }
        }
        bar.setOnTouchListener(TitleDrag())
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, barHeight))
        titleBar = bar
        titleLabel = title

        if (floating || desktops) {
            val handle = ResizeGrip(context)
            val size = ui.dp(D.HIT)
            val params = LayoutParams(size, size)
            params.gravity = Gravity.BOTTOM or Gravity.END
            addView(handle, params)
            grip = handle
        }
    }

    private fun barButton(symbol: String, onClick: () -> Unit): TextView {
        val view = ui.label(symbol, D.CAPTION, Palette.TEXT)
        view.gravity = Gravity.CENTER
        val icon = when (symbol) {
            "◧" -> R.drawable.uv_left
            "◨" -> R.drawable.uv_right
            "⇆" -> R.drawable.uv_transfer
            "✕" -> R.drawable.uv_close
            else -> null
        }
        if (icon != null) {
            view.text = ""
            view.setCompoundDrawables(ui.glyph(icon), null, null, null)
            view.setPadding(ui.dp((D.HIT - D.ICON) / 2), 0, 0, 0)
        }
        view.contentDescription = when (symbol) {
            "◧" -> "Слева"
            "◨" -> "Справа"
            "⇆" -> "На следующий экран"
            "✕" -> "Закрыть"
            else -> "Развернуть или восстановить"
        }
        view.background = ui.pressable(0, Palette.STROKE, 0f)
        view.isClickable = true
        view.setOnClickListener { onClick() }
        return view
    }

    /**
     * Dragging the title bar moves a floating window; touching it focuses the window. With several
     * screens the window follows the pointer from screen to screen, comes loose when it filled
     * its screen, and snaps to a half or the whole screen when let go at an edge; a double tap
     * fills the screen or lets go of it.
     */
    private inner class TitleDrag : OnTouchListener {
        private var lastX = 0f
        private var lastY = 0f
        private var downX = 0f
        private var downY = 0f
        private var grabX = 0f
        private var grabY = 0f
        private var dragging = false
        private var lastTapAt = 0L

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            val desktops = controller.mode == WindowMode.DESKTOPS
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.rawX
                    lastY = event.rawY
                    downX = event.rawX
                    downY = event.rawY
                    grabX = event.x
                    grabY = event.y
                    dragging = false
                    controller.focus(window)
                }
                MotionEvent.ACTION_MOVE -> if (desktops) {
                    if (!dragging && kotlin.math.hypot(event.rawX - downX, event.rawY - downY) > ui.dp(D.OFFSET)) dragging = true
                    if (dragging) {
                        val width = window.bounds.width
                        controller.dragWindow(window, event.rawX, event.rawY, grabX, grabY)
                        grabX = controller.grabAfterDrag(window, grabX, width)
                    }
                } else {
                    val dx = (event.rawX - lastX).toInt()
                    val dy = (event.rawY - lastY).toInt()
                    if (dx != 0 || dy != 0) {
                        lastX += dx
                        lastY += dy
                        controller.moveBy(window, dx, dy)
                    }
                }
                MotionEvent.ACTION_UP -> if (desktops) {
                    if (dragging) {
                        controller.finishWindowDrag(window, event.rawX, event.rawY)
                    } else {
                        val now = event.eventTime
                        if (now - lastTapAt < DOUBLE_TAP_MS) {
                            controller.setWindowState(
                                window,
                                if (window.state == WindowState.MAXIMIZED) WindowState.FLOATING else WindowState.MAXIMIZED,
                            )
                            lastTapAt = 0L
                        } else {
                            lastTapAt = now
                        }
                    }
                    dragging = false
                }
                MotionEvent.ACTION_CANCEL -> if (desktops && dragging) {
                    controller.finishWindowDrag(window, lastX, lastY)
                    dragging = false
                }
            }
            return true
        }
    }

    private companion object {
        const val DOUBLE_TAP_MS = 350L
    }

    /** The corner handle of a floating window. */
    private inner class ResizeGrip(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val triangle = Path()
        private var lastX = 0f
        private var lastY = 0f

        init {
            paint.color = Palette.ACCENT
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            triangle.reset()
            triangle.moveTo(w.toFloat(), h * 0.55f)
            triangle.lineTo(w.toFloat(), h.toFloat())
            triangle.lineTo(w * 0.55f, h.toFloat())
            triangle.close()
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawPath(triangle, paint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.rawX
                    lastY = event.rawY
                    controller.focus(window)
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - lastX).toInt()
                    val dy = (event.rawY - lastY).toInt()
                    if (dx != 0 || dy != 0) {
                        lastX += dx
                        lastY += dy
                        controller.resizeBy(window, dx, dy)
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> controller.finishResize()
            }
            return true
        }
    }
}

/**
 * The strip under a window of the spatial desktop: a bar to take the window by and carry it
 * around, a button to close it, one for its menu, and the corner to pull it larger.
 */
@SuppressLint("ViewConstructor")
private class SpaceHandle(context: Context, private val ui: Ui, private val window: VdWindow) : FrameLayout(context) {
    private val grab = GrabBar(context, ui)
    private val close = ui.icon(R.drawable.uv_close, "Закрыть") { VisionSession.windows.close(window) }
    private val more = ui.icon(R.drawable.uv_more, "Меню окна") { VisionSession.openWindowMenu(window) }
    private val corner = Corner(context, ui)

    /** The window's title, large enough to read while all windows are shown small. */
    private val name = ui.singleLine(ui.label("", 23f, bold = true))

    init {
        val size = ui.dp(SIZE)
        for ((button, icon) in listOf(close to R.drawable.uv_close, more to R.drawable.uv_more)) {
            button.minimumWidth = 0
            button.minimumHeight = 0
            button.setImageDrawable(ui.glyph(icon, ui.p.TEXT, 12))
            button.background = ui.pressable(0xD9393A40.toInt(), 0xFF6A6B73.toInt(), D.CAPSULE)
        }
        addView(grab, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        clipChildren = false
        val beside = ui.dp(BAR / 2 + 26)
        addView(close, LayoutParams(size, size, Gravity.CENTER).also { it.rightMargin = beside })
        addView(more, LayoutParams(size, size, Gravity.CENTER).also { it.leftMargin = beside })
        name.gravity = Gravity.CENTER
        name.translationY = ui.dp(9).toFloat()
        addView(name, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(corner, LayoutParams(ui.dp(40), LayoutParams.MATCH_PARENT, Gravity.END))
        grab.setOnTouchListener(Hold(resize = false))
        corner.setOnTouchListener(Hold(resize = true))
    }

    fun partAt(x: Float, y: Float): View {
        for (part in arrayOf<View>(close, more, corner)) {
            if (part.visibility == View.VISIBLE && x >= part.left - ui.dp(4) && x < part.right + ui.dp(4)) return part
        }
        return grab
    }

    fun sync(focused: Boolean, plain: Boolean) {
        val shown = if (plain) View.INVISIBLE else View.VISIBLE
        for (part in arrayOf<View>(close, more, grab)) if (part.visibility != shown) part.visibility = shown
        corner.visibility = if (plain || window.remote || window.spaceRestore != null) View.INVISIBLE else View.VISIBLE
        name.visibility = if (plain) View.VISIBLE else View.GONE
        if (plain && name.text.toString() != window.title) name.text = window.title
        val strength = if (focused) 1f else 0.55f
        for (part in arrayOf<View>(close, more, grab, corner)) if (part.alpha != strength) part.alpha = strength
    }

    /** While it is held the window itself moves (or grows) under the pointer. */
    private inner class Hold(private val resize: Boolean) : OnTouchListener {
        private var lastTap = 0L

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    VisionSession.windows.focus(window)
                    VisionSession.holdWindow(window, resize)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    val moved = VisionSession.dropWindow()
                    if (moved || resize || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        lastTap = 0L
                    } else if (event.eventTime - lastTap < 350L) {
                        lastTap = 0L
                        VisionSession.toggleFill(window)
                    } else {
                        lastTap = event.eventTime
                    }
                }
            }
            return true
        }
    }

    private class GrabBar(context: Context, private val ui: Ui) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            isClickable = true
            isFocusable = true
            contentDescription = "Переместить окно"
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val live = isHovered || isPressed
            val w = ui.dp(if (live) BAR + 12 else BAR) / 2f
            val h = ui.dp(if (live) 7f else 5f) / 2f
            paint.color = if (isPressed) 0xFFFFFFFF.toInt() else if (live) 0xF2FFFFFF.toInt() else 0xB8D4D5DC.toInt()
            canvas.drawRoundRect(width / 2f - w, height / 2f - h, width / 2f + w, height / 2f + h, h, h, paint)
        }
    }

    private class Corner(context: Context, private val ui: Ui) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            isClickable = true
            isFocusable = true
            contentDescription = "Изменить размер"
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val live = isHovered || isPressed
            paint.color = if (live) 0xFFFFFFFF.toInt() else 0xB8D4D5DC.toInt()
            paint.strokeWidth = ui.dp(if (live) 5f else 4f).toFloat()
            // A piece of an arc around the window's own corner, just outside of it.
            val corner = ui.dp(D.PLATE).toFloat()
            val r = corner + ui.dp(7f)
            canvas.drawArc(width - corner - r, -corner - r, width - corner + r, -corner + r, 47f, 34f, false, paint)
        }
    }

    private companion object {
        const val SIZE = 22
        const val BAR = 112
    }
}

/**
 * Shows the output of a virtual display and passes pointer input back to it, translated from
 * view coordinates to the display's own pixels.
 */
@SuppressLint("ViewConstructor")
private class VdSurfaceView(
    context: Context,
    private val window: VdWindow,
    private val controller: WindowController,
) : TextureView(context), TextureView.SurfaceTextureListener {

    private var surface: Surface? = null
    private var bufferWidth = 0
    private var bufferHeight = 0
    private val properties = Array(MAX_POINTERS) { MotionEvent.PointerProperties() }
    private val coords = Array(MAX_POINTERS) { MotionEvent.PointerCoords() }

    init {
        surfaceTextureListener = this
        isOpaque = true
    }

    /** The buffer always has the display's resolution; the view scales it to its own size. */
    fun syncBufferSize() {
        val texture = surfaceTexture ?: return
        val width = window.contentWidth
        val height = window.contentHeight
        if (width <= 0 || height <= 0 || (width == bufferWidth && height == bufferHeight)) return
        bufferWidth = width
        bufferHeight = height
        texture.setDefaultBufferSize(width, height)
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        bufferWidth = 0
        syncBufferSize()
        val created = Surface(texture)
        surface = created
        controller.attachSurface(window, created)
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) {
        // TextureView resets the buffer to the view size whenever the view is resized.
        bufferWidth = 0
        syncBufferSize()
    }

    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        surface?.let {
            controller.detachSurface(window, it)
            it.release()
        }
        surface = null
        return true
    }

    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {}

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) controller.focus(window)
        forward(event)
        return true
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        forward(event)
        return true
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        forward(event)
        return true
    }

    private fun forward(event: MotionEvent) {
        if (window.remote) {
            forwardRemote(event)
            return
        }
        val displayId = window.displayId
        if (displayId < 0 || width <= 0 || height <= 0) return
        val count = event.pointerCount.coerceAtMost(MAX_POINTERS)
        for (i in 0 until count) {
            event.getPointerProperties(i, properties[i])
            event.getPointerCoords(i, coords[i])
            coords[i].x = SceneLayout.toContentX(coords[i].x, width, window.contentWidth)
            coords[i].y = SceneLayout.toContentY(coords[i].y, height, window.contentHeight)
        }
        // A fresh event in the display's own coordinates: an injected event's transform is not
        // honoured on every Android version.
        val copy = MotionEvent.obtain(
            event.downTime, event.eventTime, event.action, count, properties, coords,
            event.metaState, event.buttonState, 1f, 1f, event.deviceId, 0, event.source, 0,
        )
        try {
            PrivilegedClient.call(Unit) { it.injectMotion(copy, displayId) }
        } finally {
            copy.recycle()
        }
    }

    /** A computer's window: the event goes over the network, in the stream's pixels. */
    private fun forwardRemote(event: MotionEvent) {
        if (width <= 0 || height <= 0) return
        val copy = MotionEvent.obtain(event)
        copy.setLocation(
            SceneLayout.toContentX(event.x, width, window.contentWidth),
            SceneLayout.toContentY(event.y, height, window.contentHeight),
        )
        try {
            controller.remoteHost?.onRemotePointer(window, copy)
        } finally {
            copy.recycle()
        }
    }

    private companion object {
        const val MAX_POINTERS = 4
    }
}
