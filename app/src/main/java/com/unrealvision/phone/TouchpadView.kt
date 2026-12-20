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
import com.unrealvision.ui.Palette

/**
 * The phone's screen as a touchpad. Raw touches are converted to density independent units and
 * handed to the gesture detector, whose intents drive the cursor on the glasses.
 */
class TouchpadView(context: Context) : View(context) {
    private val detector = TouchpadGestureDetector(VisionSession.engine)
    private val density = resources.displayMetrics.density
    private val xs = FloatArray(MAX_POINTERS)
    private val ys = FloatArray(MAX_POINTERS)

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
            invalidate()
        }

    /** A dark pad draws nothing at all, so an OLED panel stays unlit. */
    var dark: Boolean = false
        set(value) {
            if (field == value) return
            field = value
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
        border.strokeWidth = 1.5f * density
        border.color = Palette.STROKE
        textPaint.color = Palette.TEXT_DIM
        textPaint.textSize = 14f * density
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
        // Edge swipes are measured against the pad, in the same units as the touches.
        detector.config.padWidth = w / density
        detector.config.padHeight = h / density
        detector.config.edgeZone = EDGE_ZONE_DP
    }

    override fun onDraw(canvas: Canvas) {
        if (dark) return
        val inset = 10f * density
        frame.set(inset, inset, width - inset, height - inset)
        canvas.drawRoundRect(frame, 22f * density, 22f * density, border)
        // Where the edge swipes start: short marks on the sides and at the bottom.
        val mark = 3f * density
        val markLength = height * 0.18f
        canvas.drawLine(inset + mark, height / 2f - markLength / 2f, inset + mark, height / 2f + markLength / 2f, border)
        canvas.drawLine(width - inset - mark, height / 2f - markLength / 2f, width - inset - mark, height / 2f + markLength / 2f, border)
        canvas.drawLine(width / 2f - width * 0.09f, height - inset - mark, width / 2f + width * 0.09f, height - inset - mark, border)
        if (hint.isEmpty()) return
        val textWidth = (width - 6 * inset).toInt()
        if (textWidth <= 0) return
        val layout = hintLayout ?: StaticLayout.Builder.obtain(hint, 0, hint.length, textPaint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(6f * density, 1f)
            .build()
            .also { hintLayout = it }
        canvas.save()
        canvas.translate(3 * inset, (height - layout.height) / 2f)
        layout.draw(canvas)
        canvas.restore()
    }

    private companion object {
        const val MAX_POINTERS = 10

        /** Distance from the pad's edge within which a swipe counts as coming from the edge. */
        const val EDGE_ZONE_DP = 28f
    }
}
