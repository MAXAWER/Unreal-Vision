package com.unrealvision.phone

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.text.LineBreaker
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import com.unrealvision.ControlMode
import com.unrealvision.core.input.TouchpadGestureDetector
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.Spring
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Fonts
import com.unrealvision.ui.Glass
import com.unrealvision.ui.Motion
import com.unrealvision.ui.Ui

/**
 * The phone's screen as a touchpad. Raw touches are converted to density independent units and
 * handed to the gesture detector, whose intents drive the cursor on the glasses. A soft disc
 * follows each finger, a little behind it; more light than that nobody needs under the lenses.
 */
@SuppressLint("ViewConstructor")
class TouchpadView(private val ui: Ui) : View(ui.context), Motion.Moving {
    private val detector = TouchpadGestureDetector(VisionSession.engine)
    private val density = ui.density
    private val xs = FloatArray(MAX_POINTERS)
    private val ys = FloatArray(MAX_POINTERS)
    private val trails = Array(MAX_TRAILS) { Trail() }

    private val body = Paint(Paint.ANTI_ALIAS_FLAG).also { it.color = BODY }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.style = Paint.Style.STROKE
        it.strokeWidth = density
        it.color = EDGE
    }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val frame = RectF()
    private var hintLayout: StaticLayout? = null

    /** Where one finger's disc is, on springs that follow the finger, and how much of it there is. */
    private class Trail {
        val x = Spring(0.0)
        val y = Spring(0.0)
        val there = Spring(0.0)
        val held = Spring(0.0)
        var toX = 0.0
        var toY = 0.0
        var down = false
    }

    /** One line in the middle of the pad on what to do; empty for those who know. */
    var hint: String = ""
        set(value) {
            if (field == value) return
            field = value
            hintLayout = null
            contentDescription = "Тачпад. $value"
            invalidate()
        }

    /** How much of the hint is to be seen; the rest of the pad is dark enough as it is. */
    var presence = 1f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    /** A dark pad draws nothing at all, so an OLED panel stays unlit. */
    var dark: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            forgetFingers()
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
                forgetFingers()
                removeCallbacks(ticker)
                detector.cancel()
                steady(0)
            } else {
                // A touch that began under lock is not picked up halfway.
                awaitDown = true
            }
            invalidate()
        }
    private var awaitDown = false

    private val ticker = object : Runnable {
        override fun run() {
            val held = detector.isHolding
            detector.onTime(SystemClock.uptimeMillis())
            steady(fingers)
            // The disc draws together under a finger that does not move.
            if (detector.isHolding != held && !dark) Motion.start(this@TouchpadView)
            if (detector.needsTicks) postOnAnimation(this)
        }
    }

    init {
        textPaint.color = HINT
        textPaint.textSize = ui.sp(D.SMALL)
        textPaint.typeface = Fonts.get(400, D.SMALL)
        glow.shader = RadialGradient(
            0f, 0f, ui.dp(DISC / 2).toFloat(), intArrayOf(0x2EFFFFFF, 0x24FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.62f, 1f), Shader.TileMode.CLAMP,
        )
        contentDescription = "Тачпад"
        applySettings()
    }

    /** Picks up gesture related settings (tap-drag, air mouse scrolling). */
    fun applySettings() {
        VisionSession.engine.configure(detector.config)
    }

    private var fingers = 0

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
        fingers = when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> 0
            MotionEvent.ACTION_POINTER_UP -> count - 1
            else -> count
        }
        // Before the gesture is told of it: a tap is to land where the pointer was when it began.
        if (event.actionMasked == MotionEvent.ACTION_DOWN) steady(fingers)
        detector.onTouch(event.eventTime, action, index, count, xs, ys)
        steady(fingers)
        if (!dark) follow(event, count, index)
        removeCallbacks(ticker)
        if (detector.needsTicks) postOnAnimation(ticker)
        return true
    }

    /**
     * While the phone is waved as a pointer, a finger on it holds the pointer still: a tap hits what
     * was aimed at. Held until it presses, it lets go again, to drag; a second finger holds it still
     * for as long as it takes to take the phone differently.
     */
    private fun steady(count: Int) {
        val still = VisionSession.prefs.controlMode == ControlMode.AIR_MOUSE && (count > 1 || count == 1 && !detector.isHolding)
        if (VisionSession.airMouse.paused != still) VisionSession.airMouse.paused = still
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(ticker)
        detector.cancel()
        steady(0)
        super.onDetachedFromWindow()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        hintLayout = null
        // Edge swipes are measured against the pad, in the same units as the touches.
        detector.config.padWidth = w / density
        detector.config.padHeight = h / density
        detector.config.edgeZone = EDGE_ZONE_DP
        val inset = ui.dp(D.GAP).toFloat()
        frame.set(inset, 0f, w - inset, h.toFloat())
        frame.inset(density / 2, density / 2)
        Glass.smoothRect(shape, frame, ui.dp(D.END).toFloat())
    }

    // ------------------------------------------------------------ the discs under the fingers

    private fun follow(event: MotionEvent, count: Int, lifted: Int) {
        val ends = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        for (trail in trails) trail.down = false
        for (i in 0 until count) {
            val id = event.getPointerId(i)
            if (id >= MAX_TRAILS || ends || event.actionMasked == MotionEvent.ACTION_POINTER_UP && i == lifted) continue
            val trail = trails[id]
            trail.down = true
            trail.toX = event.getX(i).toDouble()
            trail.toY = event.getY(i).toDouble()
            if (trail.there.value < 0.05) {
                // A new touch is not to be reached from where the last one was.
                trail.x.snap(trail.toX)
                trail.y.snap(trail.toY)
            }
        }
        Motion.start(this)
    }

    private fun forgetFingers() {
        fingers = 0
        for (trail in trails) {
            trail.down = false
            trail.there.snap(0.0)
        }
    }

    override fun step(dt: Double): Boolean {
        var moving = false
        for (trail in trails) {
            trail.x.step(trail.toX, dt, LAG, 0.82)
            trail.y.step(trail.toY, dt, LAG, 0.82)
            val there = if (trail.down) 1.0 else 0.0
            trail.there.step(there, dt, if (trail.down) Feel.PRESS.response else Feel.FADE.response * 1.4)
            val held = if (trail.down && detector.isHolding) 1.0 else 0.0
            trail.held.step(held, dt, Feel.HOVER.response, Feel.HOVER.damping)
            val rests = trail.there.rests(there, 0.004) &&
                (!trail.down || trail.held.rests(held, 0.004) && trail.x.rests(trail.toX, 0.3) && trail.y.rests(trail.toY, 0.3))
            if (!rests) moving = true
        }
        invalidate()
        return moving && isAttachedToWindow && !dark
    }

    override fun onDraw(canvas: Canvas) {
        if (dark) return
        canvas.drawPath(shape, body)
        canvas.drawPath(shape, edge)
        if (hint.isNotEmpty() && presence > 0f) drawHint(canvas)
        for (trail in trails) {
            val there = trail.there.value.toFloat()
            if (there < 0.01f) continue
            // Pressed down it draws together and grows brighter.
            val held = trail.held.value.toFloat()
            val size = (0.86f + 0.14f * there) * (1f - 0.24f * held)
            val save = canvas.save()
            canvas.translate(trail.x.value.toFloat(), trail.y.value.toFloat())
            canvas.scale(size, size)
            glow.alpha = (255 * there.coerceIn(0f, 1f) * (0.72f + 0.28f * held)).toInt()
            canvas.drawCircle(0f, 0f, ui.dp(DISC / 2).toFloat(), glow)
            canvas.restoreToCount(save)
        }
    }

    private fun drawHint(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        // Where a swipe from the edge begins: back at the sides, home at the bottom.
        mark.color = HINT
        mark.alpha = (0x40 * presence).toInt()
        val thick = density * 1.5f
        val span = ui.dp(D.GUTTER).toFloat()
        val side = frame.left + ui.dp(D.INSET)
        canvas.drawRoundRect(side - thick, cy - span, side + thick, cy + span, thick, thick, mark)
        canvas.drawRoundRect(width - side - thick, cy - span, width - side + thick, cy + span, thick, thick, mark)
        val low = frame.bottom - ui.dp(D.INSET)
        canvas.drawRoundRect(cx - span * 1.4f, low - thick, cx + span * 1.4f, low + thick, thick, thick, mark)

        val textWidth = width - ui.dp(D.END * 3)
        if (textWidth <= 0) return
        val layout = hintLayout ?: StaticLayout.Builder.obtain(hint, 0, hint.length, textPaint, textWidth)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(density * D.TINY, 1f)
            .setBreakStrategy(LineBreaker.BREAK_STRATEGY_BALANCED)
            .build().also { hintLayout = it }
        textPaint.alpha = ((HINT ushr 24) * presence).toInt()
        canvas.save()
        canvas.translate((width - textWidth) / 2f, cy - layout.height / 2f)
        layout.draw(canvas)
        canvas.restore()
    }

    private companion object {
        const val MAX_POINTERS = 10
        const val MAX_TRAILS = 5

        /** Distance from the pad's edge within which a swipe counts as coming from the edge. */
        const val EDGE_ZONE_DP = 28f

        /** How far the disc is behind the finger, seconds, and how large it is, dp. */
        const val LAG = 0.11
        const val DISC = 84f
        const val BODY = 0xFF0C0C0F.toInt()
        const val EDGE = 0x17FFFFFF
        const val HINT = 0x80FFFFFF.toInt()
    }
}
