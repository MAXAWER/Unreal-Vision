package com.unrealvision.shell

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.GestureVelocity
import com.unrealvision.core.motion.Spring
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Fonts
import com.unrealvision.ui.Motion
import com.unrealvision.ui.Ui
import kotlin.math.abs

/**
 * A thick slider for the glasses, to be grabbed anywhere: filled up to its value, a symbol at its
 * start and beside it a [word] that says what it is or where it stands. Pulled beyond an end it
 * gives a little.
 */
@SuppressLint("ViewConstructor")
class LevelSlider(
    private val ui: Ui,
    icon: Int,
    private val title: String,
    /** Places it comes to rest at, each marked with a dot. */
    private val stops: FloatArray = FloatArray(0),
    /** Told where it was pulled to and whether it was let go there; answers where it comes to rest. */
    private val change: (Float, Boolean) -> Float,
) : View(ui.context), Motion.Moving {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val letters = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private val lit = Path()
    private val symbol = ui.glyph(icon, ui.p.TEXT, D.ICON + 2)

    /** Where the fill ends as it is seen, how far it is pulled out, and how far it has risen to the pointer. */
    private val fill = Spring(0.0)
    private val stretch = Spring(0.0)
    private val rise = Spring(0.0)
    private var pulled = 0.0
    private var held = false

    /** 0..1. */
    var value = 0f
        private set

    var word: String = title
        set(next) {
            if (field == next) return
            field = next
            contentDescription = if (next == title) title else "$title: $next"
            invalidate()
        }

    /** What it would change cannot be reached now. */
    var known = true
        set(next) {
            if (field == next) return
            field = next
            isEnabled = next
            alpha = if (next) 1f else UNKNOWN
        }

    init {
        isFocusable = true
        isClickable = true
        contentDescription = title
        letters.typeface = Fonts.get(600, D.SMALL)
        letters.textSize = ui.sp(D.SMALL)
    }

    /** Shows [next], unless it is held: the hand knows better. */
    fun show(next: Float) {
        if (held) return
        value = next.coerceIn(0f, 1f)
        if (fill.value == value.toDouble()) return
        if (isShown && isAttachedToWindow) Motion.start(this) else step(LONG)
    }

    override fun step(dt: Double): Boolean {
        val fast = if (held) Feel.PRESS else Feel.SLIDE
        fill.step(value.toDouble(), dt, fast.response, fast.damping)
        stretch.step(pulled, dt, if (held) Feel.PRESS.response else Feel.RELEASE.response, if (held) 1.0 else Feel.RELEASE.damping)
        val up = if (held) 1.0 else if (isHovered) 0.5 else 0.0
        rise.step(up, dt, Feel.HOVER.response, Feel.HOVER.damping)
        val rests = Motion.still || !isAttachedToWindow || fill.rests(value.toDouble(), 0.0005) && stretch.rests(pulled, 0.05) && rise.rests(up, 0.002)
        if (rests) {
            fill.snap(value.toDouble())
            stretch.snap(pulled)
            rise.snap(up)
        }
        // Pulled at one end it is held by the other.
        pivotX = if (stretch.value < 0) width.toFloat() else 0f
        scaleX = if (width > 0) (1 + abs(stretch.value) / width).toFloat() else 1f
        scaleY = (1 + RISE * rise.value - THIN * abs(stretch.value) / ui.dp(PULL)).toFloat()
        invalidate()
        return !rests
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        if (isAttachedToWindow) Motion.start(this)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), ui.dp(THICK))

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        shape.reset()
        shape.addRoundRect(0f, 0f, w.toFloat(), h.toFloat(), h / 2f, h / 2f, Path.Direction.CW)
        pivotY = h / 2f
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val r = h / 2
        // Even at nothing there is a drop of fill, the symbol's place.
        val edge = h + (width - h) * fill.value.toFloat()
        val save = canvas.save()
        canvas.clipPath(shape)
        paint.color = ui.p.FILL
        canvas.drawRect(0f, 0f, width.toFloat(), h, paint)
        for (stop in stops) dot(canvas, stop, ui.p.TEXT_FAINT)
        write(canvas, ui.p.TEXT)
        lit.reset()
        lit.addRoundRect(0f, 0f, edge, h, r, r, Path.Direction.CW)
        paint.color = LIT
        canvas.drawPath(lit, paint)
        // What the fill has reached is written dark on it.
        canvas.clipPath(lit)
        for (stop in stops) dot(canvas, stop, LIT_DOT)
        write(canvas, ON_LIT)
        canvas.restoreToCount(save)
        symbol.setTint(ON_LIT)
        val size = symbol.bounds.width()
        canvas.translate((h - size) / 2, (h - size) / 2)
        symbol.draw(canvas)
        canvas.translate(-(h - size) / 2, -(h - size) / 2)
    }

    private fun dot(canvas: Canvas, stop: Float, color: Int) {
        paint.color = color
        canvas.drawCircle(height / 2f + (width - height) * stop, height - ui.dp(9f).toFloat(), ui.dp(1.5f).toFloat(), paint)
    }

    private fun write(canvas: Canvas, color: Int) {
        letters.color = color
        canvas.drawText(word, height + ui.dp(D.DENSE).toFloat(), height / 2f - (letters.ascent() + letters.descent()) / 2, letters)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!known) return true
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                held = true
                parent?.requestDisallowInterceptTouchEvent(true)
                isPressed = true
                pull(event.x, false)
            }
            MotionEvent.ACTION_MOVE -> if (held) pull(event.x, false)
            MotionEvent.ACTION_UP -> if (held) letGo { pull(event.x, true) }
            MotionEvent.ACTION_CANCEL -> if (held) letGo { value = change(value, true) }
        }
        return true
    }

    private inline fun letGo(last: () -> Unit) {
        last()
        held = false
        pulled = 0.0
        isPressed = false
        Motion.start(this)
    }

    /** The end of the fill's rounding comes to the finger at [x]. */
    private fun pull(x: Float, done: Boolean) {
        val h = height.toFloat()
        val room = (width - h).coerceAtLeast(1f)
        val at = (x - h / 2) / room
        val over = if (at < 0) at * room else if (at > 1) (at - 1) * room else 0f
        pulled = GestureVelocity.rubber(over.toDouble(), ui.dp(PULL).toDouble())
        value = change(at.coerceIn(0f, 1f), done).coerceIn(0f, 1f)
        Motion.start(this)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val by = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 0.1f
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -0.1f
            else -> return super.performAccessibilityAction(action, arguments)
        }
        value = change((value + by).coerceIn(0f, 1f), true).coerceIn(0f, 1f)
        Motion.start(this)
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.SeekBar"
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0f, 100f, value * 100)
    }

    companion object {
        const val THICK = 56

        /** How far it can be pulled out, dp, and what it does meanwhile. */
        private const val PULL = 6
        private const val THIN = 0.05
        private const val RISE = 0.04
        private const val UNKNOWN = 0.4f
        private const val LONG = 10.0
        private const val LIT_DOT = 0x590F1014
    }
}
