package com.unrealvision.scene

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.SurfaceTexture
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.unrealvision.R
import com.unrealvision.core.layout.SceneLayout
import com.unrealvision.core.workspace.WindowPhase
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui

/**
 * Draws one [VdWindow]: the picture of its virtual display, with a title bar above it on a screen
 * and a handle below it where it stands by itself. Pointer events over the picture are forwarded
 * to the display.
 */
@SuppressLint("ViewConstructor")
class VdWindowView(
    context: Context,
    private val ui: Ui,
    val window: VdWindow,
    private val controller: WindowController,
) : FrameLayout(context) {
    /** Everything that belongs to the window itself, cut to its rounded outline. */
    private val body = FrameLayout(context)
    private val content = VdSurfaceView(context, window, controller)
    private val title = TitleBar(context, ui, window)
    private val handle = HandleBar(
        context, ui,
        left = listOf(
            HandleBar.Button(R.drawable.uv_close, "Закрыть") { controller.close(window) },
            HandleBar.Button(R.drawable.uv_minus, "Свернуть") { VisionSession.desktop.minimize(window) },
        ),
        right = listOf(
            HandleBar.Button(R.drawable.uv_corners, "Во весь экран") { VisionSession.desktop.toggleFill(window) },
            HandleBar.Button(R.drawable.uv_more, "Меню окна") { VisionSession.desktop.openWindowMenu(window) },
        ),
        doubleClick = { VisionSession.desktop.toggleFill(window) },
        hold = { VisionSession.desktop.holdWindow(window, it) },
    )

    /** The window's name while all are shown at once. */
    private val label = ui.row(Gravity.CENTER)
    private val labelIcon = ImageView(context)
    private val labelText = ui.singleLine(ui.label("", 30f, bold = true))
    private val edges = ArrayList<Edge>()

    /** What it shows while its app does not draw: how it looked last, and what is going on. */
    private var cover: WindowCover? = null
    private var corners = 0f
    private var border = 0

    /** A computer's mouse pointer, drawn from the shape and position the computer sends. */
    private val remoteCursor = ImageView(context)
    private var remoteHotX = 0
    private var remoteHotY = 0
    private var remoteX = 0
    private var remoteY = 0
    private var remoteVisible = false

    init {
        clipChildren = false
        body.clipToOutline = true
        body.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, corners)
        }
        body.addView(content, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        remoteCursor.visibility = View.GONE
        remoteCursor.scaleType = ImageView.ScaleType.FIT_XY
        body.addView(remoteCursor, LayoutParams(0, 0))
        body.addView(title, LayoutParams(LayoutParams.MATCH_PARENT, 0, Gravity.TOP))
        for (grip in arrayOf(Grip.LEFT, Grip.RIGHT, Grip.TOP, Grip.BOTTOM, Grip.LEFT_CORNER, Grip.CORNER)) {
            val edge = Edge(context, ui, grip)
            edge.setOnTouchListener(Holding { VisionSession.desktop.holdWindow(window, grip) })
            val thin = ui.dp(EDGE)
            val corner = ui.dp(EDGE * 3)
            body.addView(
                edge,
                when (grip) {
                    Grip.LEFT -> LayoutParams(thin, LayoutParams.MATCH_PARENT, Gravity.START)
                    Grip.RIGHT -> LayoutParams(thin, LayoutParams.MATCH_PARENT, Gravity.END)
                    Grip.TOP -> LayoutParams(LayoutParams.MATCH_PARENT, thin, Gravity.TOP)
                    Grip.BOTTOM -> LayoutParams(LayoutParams.MATCH_PARENT, thin, Gravity.BOTTOM)
                    Grip.LEFT_CORNER -> LayoutParams(corner, corner, Gravity.BOTTOM or Gravity.START)
                    else -> LayoutParams(corner, corner, Gravity.BOTTOM or Gravity.END)
                },
            )
            edges += edge
        }
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(handle, LayoutParams(LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM))
        label.addView(labelIcon, ui.lp(D.APP_ICON, D.APP_ICON))
        labelText.ellipsize = TextUtils.TruncateAt.END
        label.addView(labelText, ui.lp(left = D.INSET))
        addView(label, LayoutParams(LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM))
        sync()
    }

    /** What the pointer can press at ([x], [y]) of this view, outside of the picture. */
    fun controlAt(x: Float, y: Float): View? {
        if (controller.shell.overview) return null
        if (handle.visibility == View.VISIBLE && y >= handle.top) return handle.partAt(x)
        for (edge in edges.asReversed()) {
            if (edge.visibility == View.VISIBLE && x >= edge.left && x < edge.right && y >= edge.top && y < edge.bottom) return edge
        }
        if (title.visibility == View.VISIBLE && y < title.bottom) return title.partAt(x)
        return cover?.controlAt(x, y - content.top)
    }

    // ------------------------------------------------------------ in step with the desktop

    /** Brings the view in line with where the window stands and what becomes of it. */
    fun sync() {
        val desk = controller.desk
        val metrics = desk.metrics
        val overview = controller.shell.overview
        val titled = window.titled
        val below = if (overview) metrics.label else if (titled) 0 else metrics.handle
        val above = if (titled) metrics.title else 0
        margins(body, 0, below)
        margins(content, above, 0)
        // A little over the picture, whose own edge is ragged when it is seen at an angle.
        height(title, metrics.title + SEAM)
        height(handle, metrics.handle)
        height(label, metrics.label)
        show(title, titled)
        show(handle, !titled && !overview)
        show(label, overview)

        val focused = controller.focused === window && !overview
        if (titled) title.sync(window, focused)
        handle.sync(focused, resizable = !window.fixedPicture && !window.fills)
        if (overview) {
            if (labelText.text.toString() != window.title) labelText.text = window.title
            window.packageName?.let { AppRepository.find(it)?.icon }?.let { labelIcon.setImageBitmap(it) } ?: labelIcon.setImageDrawable(ui.glyph(R.drawable.uv_window))
        }
        val dim = if (overview && window.minimized) 0.55f else 1f
        if (body.alpha != dim) body.alpha = dim
        for (edge in edges) show(edge, !overview && titled && !window.lifted && movable(edge.grip))

        val radius = ui.dp(if (!titled) (if (window.fills) D.CUT else D.PLATE) else if (window.fills) D.PLATE else D.CUT).toFloat()
        if (radius != corners) {
            corners = radius
            body.invalidateOutline()
        }
        // Windows that overlap are told apart by a hairline, the one in use by a brighter one; the
        // one Alt+Tab has come to by a frame that cannot be missed.
        val chosen = overview && VisionSession.desktop.choice === window
        val line = if (chosen) ui.p.ACCENT else if (!titled || window.fills) 0 else if (focused) 0x59FFFFFF else 0x26FFFFFF
        if (line != border) {
            border = line
            body.foreground = if (line == 0) null else ui.rounded(0, radius / ui.density, line, if (chosen) CHOSEN_DP else D.HAIR)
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
        content.syncBufferSize()
        syncCover(above)
        if (window.remote) placeRemoteCursor()
    }

    fun syncBufferSize() = content.syncBufferSize()

    private fun margins(view: View, top: Int, bottom: Int) {
        val params = view.layoutParams as LayoutParams
        if (params.topMargin == top && params.bottomMargin == bottom) return
        params.topMargin = top
        params.bottomMargin = bottom
        view.layoutParams = params
    }

    private fun height(view: View, height: Int) {
        val params = view.layoutParams
        if (params.height == height) return
        params.height = height
        view.layoutParams = params
    }

    private fun show(view: View, on: Boolean) {
        val wanted = if (on) View.VISIBLE else View.GONE
        if (view.visibility != wanted) view.visibility = wanted
    }

    /** Whether the window can be pulled at [grip]: a loose one anywhere, one that fills a part of its screen at the lines it shares. */
    private fun movable(grip: Grip): Boolean {
        val zone = window.zone ?: return grip != Grip.TOP && window.screen != 0 && !window.fixedPicture
        return when (grip) {
            Grip.LEFT -> zone.left > 0f
            Grip.RIGHT -> zone.right < 1f
            Grip.TOP -> zone.top > 0f
            Grip.BOTTOM -> zone.bottom < 1f
            else -> false
        }
    }

    private fun syncCover(above: Int) {
        val present = cover
        if (window.remote || window.phase == WindowPhase.LIVE) {
            cover = null
            present?.animate()?.alpha(0f)?.setDuration(D.REVEAL)?.withEndAction { body.removeView(present) }?.start()
            return
        }
        val shown = present ?: WindowCover(context, ui, window).also {
            cover = it
            body.addView(it, 1, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        margins(shown, above, 0)
        shown.sync()
    }

    /** How the window looks now, small; null when that is as it was at the last time, or without a picture. */
    fun picture(): android.graphics.Bitmap? {
        if (window.contentWidth <= 0 || !content.isAvailable || !content.drawn) return null
        val width = minOf(PICTURE_WIDTH, window.contentWidth)
        val picture = content.getBitmap(width, (width * window.contentHeight / window.contentWidth).coerceAtLeast(1))
        content.drawn = false
        return picture
    }

    /** With all windows shown at once a click picks one instead of reaching into it. */
    override fun onInterceptTouchEvent(event: MotionEvent): Boolean = controller.shell.overview

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!controller.shell.overview) return super.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP) VisionSession.desktop.activate(window)
        return true
    }

    // ------------------------------------------------------------ a computer's pointer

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
    }

    private companion object {
        const val PICTURE_WIDTH = 640
        const val SEAM = 2

        /** The frame of the window that is being chosen, dp. */
        const val CHOSEN_DP = 4f

        /** How thick the edges are that a window can be pulled at, dp. */
        const val EDGE = 5
    }
}

/** The bar on top of a window on a screen: what it is, and the usual three buttons. Dragged, it takes the window along. */
@SuppressLint("ViewConstructor")
private class TitleBar(context: Context, private val ui: Ui, window: VdWindow) : LinearLayout(context) {
    private val icon = ImageView(context)
    private val name = ui.singleLine(ui.label("", D.SMALL, Palette.TEXT_DIM, bold = true))
    private val fill = button(R.drawable.uv_resize, "Развернуть", HOVER) { VisionSession.desktop.toggleFill(window) }
    private val buttons = listOf(
        button(R.drawable.uv_minus, "Свернуть", HOVER) { VisionSession.desktop.minimize(window) },
        fill,
        button(R.drawable.uv_close, "Закрыть", CLOSE) { VisionSession.windows.close(window) },
    )
    private var filled: Boolean? = null
    private var bright: Boolean? = null

    init {
        gravity = Gravity.CENTER_VERTICAL
        isClickable = true
        contentDescription = "Переместить окно"
        icon.scaleType = ImageView.ScaleType.FIT_CENTER
        addView(icon, ui.lp(ICON, ICON, left = D.INSET))
        addView(name, ui.lp(0, Ui.WRAP, 1f, left = D.GAP, right = D.GAP))
        for (button in buttons) addView(button, ui.lp(BUTTON, Ui.MATCH))
        setOnTouchListener(Holding({ VisionSession.desktop.toggleFill(window) }) { VisionSession.desktop.holdWindow(window, Grip.MOVE) })
    }

    private fun button(symbol: Int, title: String, hover: Int, run: () -> Unit): View {
        val view = ImageView(context)
        view.scaleType = ImageView.ScaleType.CENTER
        view.setImageDrawable(ui.glyph(symbol, Palette.TEXT, 12))
        view.background = ui.pressable(0, hover, 0f)
        view.contentDescription = title
        view.isFocusable = true
        view.setOnClickListener { run() }
        return view
    }

    fun partAt(x: Float): View = buttons.firstOrNull { x >= it.left && x < it.right } ?: this

    fun sync(window: VdWindow, focused: Boolean) {
        if (name.text.toString() != window.title) name.text = window.title
        val picture = window.packageName?.let { AppRepository.find(it)?.icon }
        if (picture != null) icon.setImageBitmap(picture) else icon.setImageDrawable(ui.glyph(if (window.remote) R.drawable.uv_computer else R.drawable.uv_window))
        if (filled != window.fills) {
            filled = window.fills
            (fill as ImageView).setImageDrawable(ui.glyph(if (window.fills) R.drawable.uv_restore else R.drawable.uv_resize, Palette.TEXT, 12))
            fill.contentDescription = if (window.fills) "Вернуть размер" else "Развернуть"
        }
        if (bright != focused) {
            bright = focused
            setBackgroundColor(if (focused) Palette.TITLE_FOCUSED else Palette.TITLE)
            name.setTextColor(if (focused) Palette.TEXT else Palette.TEXT_DIM)
            icon.alpha = if (focused) 1f else 0.6f
        }
    }

    private companion object {
        const val ICON = 18
        const val BUTTON = 44
        const val HOVER = 0x2EFFFFFF
        const val CLOSE = 0xFFD8443B.toInt()
    }
}

/** An edge a window can be pulled at; it lights up under the pointer. */
@SuppressLint("ViewConstructor")
private class Edge(context: Context, private val ui: Ui, val grip: Grip) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Изменить размер"
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (!isHovered && !isPressed) return
        paint.color = if (isPressed) 0xFFFFFFFF.toInt() else 0xB3FFFFFF.toInt()
        val line = ui.dp(2.5f).toFloat()
        val w = width.toFloat()
        val h = height.toFloat()
        when (grip) {
            Grip.LEFT -> canvas.drawRect(0f, 0f, line, h, paint)
            Grip.RIGHT -> canvas.drawRect(w - line, 0f, w, h, paint)
            Grip.TOP -> canvas.drawRect(0f, 0f, w, line, paint)
            Grip.BOTTOM -> canvas.drawRect(0f, h - line, w, h, paint)
            Grip.LEFT_CORNER, Grip.CORNER -> {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = line
                paint.strokeCap = Paint.Cap.ROUND
                val r = ui.dp(D.CUT).toFloat() - line / 2
                if (grip == Grip.CORNER) canvas.drawArc(w - line / 2 - 2 * r, h - line / 2 - 2 * r, w - line / 2, h - line / 2, 0f, 90f, false, paint)
                else canvas.drawArc(line / 2, h - line / 2 - 2 * r, line / 2 + 2 * r, h - line / 2, 90f, 90f, false, paint)
                paint.style = Paint.Style.FILL
            }
            Grip.MOVE -> Unit
        }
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

    /** The app has drawn since this was last set to false. */
    var drawn = false
    private var lookedAt = 0L

    /** While an app is being started: has it drawn anything but black yet? */
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
        drawn = true
        if (window.phase != WindowPhase.STARTING) return
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lookedAt < LOOK_MS) return
        lookedAt = now
        post {
            val small = (if (isAvailable) getBitmap(LOOK_SIZE, LOOK_SIZE) else null) ?: return@post
            val pixels = IntArray(LOOK_SIZE * LOOK_SIZE)
            small.getPixels(pixels, 0, LOOK_SIZE, 0, 0, LOOK_SIZE, LOOK_SIZE)
            small.recycle()
            if (pixels.any { it and 0xFFFFFF != 0 }) controller.settle(window, WindowPhase.LIVE)
        }
    }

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
        const val LOOK_MS = 150L
        const val LOOK_SIZE = 16
    }
}
