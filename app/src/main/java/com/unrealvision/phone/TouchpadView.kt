package com.unrealvision.phone

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import com.unrealvision.core.input.TouchpadGestureDetector
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Ui

/**
 * The phone's screen as a touchpad. Raw touches are converted to density independent units and
 * handed to the gesture detector, whose intents drive the cursor on the glasses.
 */
class TouchpadView(context: Context) : View(context) {
    private val detector = TouchpadGestureDetector(VisionSession.engine)
    private val density = resources.displayMetrics.density
    private val xs = FloatArray(MAX_POINTERS)
    private val ys = FloatArray(MAX_POINTERS)

    private val ui = Ui.forPhone(context)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dots = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ui.p.GRID
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
    }
    private var points = FloatArray(0)
    private var contacts = 0
    private val border = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val frame = RectF()
    private var hintLayout: StaticLayout? = null

    /** Explains the gestures; drawn in the middle of the pad. */
    var hint: String = ""
        set(value) {
            if (field == value) return
            field = value
            hintLayout = null
            contentDescription = value
            invalidate()
        }

    /** A dark pad draws nothing at all, so an OLED panel stays unlit. */
    var dark: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            contacts = 0
            invalidate()
        }

    /**
     * Touches are dropped while true: the phone is in a pocket, and whatever presses against the
     * glass there is not a finger with an intention.
     */
    var locked: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            if (value) {
                contacts = 0
                removeCallbacks(ticker)
                detector.cancel()
            } else {
                // A touch that began under lock is not picked up halfway.
                awaitDown = true
            }
            invalidate()
        }
    private var awaitDown = false

    private val ticker = object : Runnable {
        override fun run() {
            detector.onTime(SystemClock.uptimeMillis())
            if (detector.needsTicks) postOnAnimation(this)
        }
    }

    init {
        border.style = Paint.Style.STROKE
        border.strokeWidth = D.PEN * density
        border.color = ui.p.STROKE
        border.strokeCap = Paint.Cap.ROUND
        textPaint.color = ui.p.TEXT_DIM
        textPaint.textSize = ui.sp(D.SMALL)
        applySettings()
    }

    /** Picks up gesture related settings (tap-drag, air mouse scrolling). */
    fun applySettings() {
        VisionSession.engine.configure(detector.config)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (locked) return true
        if (awaitDown) {
            if (event.actionMasked != MotionEvent.ACTION_DOWN) return true
            awaitDown = false
        }
        val action = when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> TouchpadGestureDetector.Action.DOWN
            MotionEvent.ACTION_POINTER_DOWN -> TouchpadGestureDetector.Action.POINTER_DOWN
            MotionEvent.ACTION_MOVE -> TouchpadGestureDetector.Action.MOVE
            MotionEvent.ACTION_POINTER_UP -> TouchpadGestureDetector.Action.POINTER_UP
            MotionEvent.ACTION_UP -> TouchpadGestureDetector.Action.UP
            MotionEvent.ACTION_CANCEL -> TouchpadGestureDetector.Action.CANCEL
            else -> return true
        }
        val count = event.pointerCount.coerceAtMost(MAX_POINTERS)
        for (i in 0 until count) {
            xs[i] = event.getX(i) / density
            ys[i] = event.getY(i) / density
        }
        val index = event.actionIndex.coerceAtMost(count - 1)
        detector.onTouch(event.eventTime, action, index, count, xs, ys)
        if (!dark) {
            contacts = when (event.actionMasked) {
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 0
                MotionEvent.ACTION_POINTER_UP -> {
                    xs[index] = xs[count - 1]
                    ys[index] = ys[count - 1]
                    count - 1
                }
                else -> count
            }
            postInvalidateOnAnimation()
        }
        removeCallbacks(ticker)
        if (detector.needsTicks) postOnAnimation(ticker)
        return true
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        detector.cancel()
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        hintLayout = null
        val spacing = ui.dp(D.GUTTER).coerceAtLeast(1)
        val cols = (w / spacing - 2).coerceAtLeast(0)
        val rows = (h / spacing - 2).coerceAtLeast(0)
        points = FloatArray(cols * rows * 2)
        var n = 0
        for (row in 0 until rows) for (col in 0 until cols) {
            points[n++] = w * 0.5f + (col - (cols - 1) * 0.5f) * spacing
            points[n++] = h * 0.5f + (row - (rows - 1) * 0.5f) * spacing
        }
        // Edge swipes are measured against the pad, in the same units as the touches.
        detector.config.padWidth = w / density
        detector.config.padHeight = h / density
        detector.config.edgeZone = EDGE_ZONE_DP
    }

    override fun onDraw(canvas: Canvas) {
        if (dark) return
        val edge = ui.dp(D.INSET).toFloat()
        val inset = ui.dp(D.GAP).toFloat()
        val radius = ui.dp(D.PLATE).toFloat()
        val cx = width * 0.5f
        val cy = height * 0.5f
        frame.set(edge, inset, width - edge, height - inset)
        fill.color = ui.p.CARD
        canvas.drawRoundRect(frame, radius, radius, fill)
        canvas.drawPoints(points, dots)
        border.strokeWidth = density
        border.color = ui.p.STROKE
        canvas.drawRoundRect(frame, radius, radius, border)
        border.strokeWidth = density * 3
        border.color = ui.p.ACCENT
        val span = minOf(height * 0.09f, ui.dp(D.END).toFloat())
        canvas.drawLine(edge + inset, cy - span, edge + inset, cy + span, border)
        canvas.drawLine(width - edge - inset, cy - span, width - edge - inset, cy + span, border)
        canvas.drawLine(cx - span, height - 2 * inset, cx + span, height - 2 * inset, border)
        if (contacts > 0) {
            fill.color = ui.p.CARD_PRESSED
            for (i in 0 until contacts) {
                canvas.drawCircle(xs[i] * density, ys[i] * density, radius, fill)
                canvas.drawCircle(xs[i] * density, ys[i] * density, radius, border)
            }
            return
        }
        val textWidth = width - ui.dp(D.END * 2)
        if (textWidth <= 0 || hint.isEmpty()) return
        val layout = hintLayout ?: run {
            val summary = if (locked) hint else hint.substringBefore('\n')
            StaticLayout.Builder.obtain(summary, 0, summary.length, textPaint, textWidth)
                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(density * D.TINY, 1f)
                .build().also { hintLayout = it }
        }
        val room = height > layout.height + ui.dp(D.HIT * 3)
        val center = if (room) cy - ui.dp(D.GUTTER) else cy
        border.strokeWidth = density * 2
        val r = minOf(radius, height * 0.15f)
        canvas.drawCircle(cx, center, r, border)
        if (locked) {
            val a = r * 0.38f
            canvas.drawRect(cx - a, center, cx + a, center + a, border)
            canvas.drawArc(cx - a / 2, center - a, cx + a / 2, center + a, 180f, 180f, false, border)
        } else {
            canvas.drawLine(cx - r / 3, center, cx + r / 3, center, border)
            canvas.drawLine(cx, center - r / 3, cx, center + r / 3, border)
        }
        if (room) {
            canvas.save()
            canvas.translate((width - textWidth) / 2f, center + r + ui.dp(D.GUTTER))
            layout.draw(canvas)
            canvas.restore()
        }
    }

    private companion object {
        const val MAX_POINTERS = 10

        /** Distance from the pad's edge within which a swipe counts as coming from the edge. */
        const val EDGE_ZONE_DP = 28f
    }
}
