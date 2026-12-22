package com.unrealvision.ui

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.StateListAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** The way things answer the pointer: they come a little closer under it and give under a press. */
object Touch {
    fun lively(view: View, hover: Float = Design.HOVER_SCALE, press: Float = Design.PRESS_SCALE) {
        fun to(scale: Float, time: Long) = AnimatorSet().apply {
            playTogether(
                ObjectAnimator.ofFloat(view, View.SCALE_X, scale),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, scale),
            )
            duration = time
            interpolator = if (scale == press) Design.easing else Design.settle
        }
        view.stateListAnimator = StateListAnimator().apply {
            addState(intArrayOf(android.R.attr.state_pressed), to(press, Design.FEEDBACK))
            addState(intArrayOf(android.R.attr.state_hovered), to(hover, Design.SETTLE))
            addState(intArrayOf(), to(1f, Design.SETTLE))
        }
    }
}

/** An on/off switch. */
@SuppressLint("ViewConstructor")
class Toggle(private val ui: Ui, initial: Boolean, private val change: (Boolean) -> Unit) : View(ui.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private var position = if (initial) 1f else 0f
    private var mover: ValueAnimator? = null

    var isOn = initial
        private set

    init {
        isFocusable = true
        minimumHeight = ui.dp(Design.HIT)
        setOnClickListener {
            ui.feedback(this)
            change(!isOn)
        }
    }

    fun set(on: Boolean) {
        if (on == isOn) return
        isOn = on
        mover?.cancel()
        val target = if (on) 1f else 0f
        if (!isShown || !isLaidOut || !ValueAnimator.areAnimatorsEnabled()) {
            position = target
            invalidate()
            return
        }
        mover = ValueAnimator.ofFloat(position, target).apply {
            duration = 260L
            interpolator = Design.settle
            addUpdateListener {
                position = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(ui.dp(Design.SWITCH), ui.dp(Design.HIT))

    override fun onDraw(canvas: Canvas) {
        val track = ui.dp(31f).toFloat()
        val top = (height - track) / 2
        box.set(0f, top, width.toFloat(), top + track)
        paint.color = blend(ui.p.FILL_PRESSED, ui.p.OK, position.coerceIn(0f, 1f))
        canvas.drawRoundRect(box, track / 2, track / 2, paint)
        val inset = ui.dp(2f).toFloat()
        val knob = track - 2 * inset
        val x = inset + (width - knob - 2 * inset) * position
        paint.color = Palette.WHITE
        canvas.drawOval(x, top + inset, x + knob, top + inset + knob, paint)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Switch"
        info.isCheckable = true
        info.isChecked = isOn
    }

    companion object {
        fun blend(a: Int, b: Int, t: Float): Int {
            fun c(shift: Int) = ((a ushr shift and 0xFF) + ((b ushr shift and 0xFF) - (a ushr shift and 0xFF)) * t).roundToInt()
            return (c(24) shl 24) or (c(16) shl 16) or (c(8) shl 8) or c(0)
        }
    }
}

/**
 * A slider that is filled up to its value, with an optional symbol at its start. Thick enough to
 * be grabbed anywhere, also with a head pointer.
 */
@SuppressLint("ViewConstructor")
class Slider(
    private val ui: Ui,
    private val icon: Int,
    private val thickness: Float,
    private val change: (Float, Boolean) -> Unit,
) : View(ui.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val clip = android.graphics.Path()
    private var dragging = false
    private var startX = 0f
    private val slop = android.view.ViewConfiguration.get(ui.context).scaledTouchSlop
    private val symbol = if (icon != 0) ui.glyph(icon, Palette.WHITE, Design.ICON) else null

    /** 0..1. */
    var value = 0f
        set(next) {
            val fitted = next.coerceIn(0f, 1f)
            if (dragging || field == fitted) return
            field = fitted
            invalidate()
        }

    init {
        isFocusable = true
        isClickable = true
        Touch.lively(this, hover = 1.015f, press = 1.025f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(
            MeasureSpec.getSize(widthMeasureSpec),
            ui.dp(thickness).coerceAtLeast(if (thickness < Design.HIT) ui.dp(Design.HIT) else 0),
        )

    override fun onDraw(canvas: Canvas) {
        val h = ui.dp(thickness).toFloat()
        val top = (height - h) / 2
        val r = h / 2
        box.set(0f, top, width.toFloat(), top + h)
        clip.reset()
        clip.addRoundRect(box, r, r, android.graphics.Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clip)
        paint.color = ui.p.FILL
        canvas.drawRect(box, paint)
        // Never thinner than its rounded end, so that a low value still reads as a drop of fill.
        val edge = if (symbol != null) h + (width - h) * value else maxOf(width * value, if (value > 0) h else 0f)
        paint.color = if (ui.p === Palette.glass) 0xF2FFFFFF.toInt() else ui.p.KEY
        canvas.drawRoundRect(0f, top, edge, top + h, r, r, paint)
        canvas.restoreToCount(save)
        symbol?.let {
            val size = it.bounds.width()
            it.setTint(if (ui.p === Palette.glass) 0xFF3A3B42.toInt() else Palette.WHITE)
            canvas.translate((h - size) / 2, top + (h - size) / 2)
            it.draw(canvas)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            // Not taken before the finger goes sideways: the page under it may be meant to scroll.
            MotionEvent.ACTION_DOWN -> {
                startX = event.x
                isPressed = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && kotlin.math.abs(event.x - startX) > slop) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) move(event.x, false)
            }
            MotionEvent.ACTION_UP -> {
                move(event.x, true)
                dragging = false
                isPressed = false
            }
            MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                if (dragging) {
                    dragging = false
                    change(value, true)
                }
            }
        }
        return true
    }

    private fun move(x: Float, done: Boolean) {
        val start = if (symbol != null) ui.dp(thickness).toFloat() else 0f
        val next = ((x - start) / (width - start).coerceAtLeast(1f)).coerceIn(0f, 1f)
        if (next != value) {
            val held = dragging
            dragging = false
            value = next
            dragging = held
        }
        change(next, done)
    }

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
        val by = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> 0.1f
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -0.1f
            else -> return super.performAccessibilityAction(action, arguments)
        }
        value = value + by
        change(value, true)
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.SeekBar"
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0f, 100f, value * 100)
    }
}

/** A few choices side by side in one capsule; the chosen one is raised and slides to its place. */
@SuppressLint("ViewConstructor")
class Segments(private val ui: Ui, private val titles: List<String>, private val pick: (Int) -> Unit) : LinearLayout(ui.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labels = ArrayList<TextView>()
    private var thumb = -1f
    private var mover: ValueAnimator? = null

    var selected = -1
        private set

    init {
        orientation = HORIZONTAL
        setPadding(ui.dp(2), ui.dp(2), ui.dp(2), ui.dp(2))
        setWillNotDraw(false)
        titles.forEachIndexed { index, title ->
            val label = ui.singleLine(ui.label(title, Design.CAPTION, bold = true))
            label.gravity = android.view.Gravity.CENTER
            ui.pad(label, Design.DENSE, Design.GAP)
            ui.action(label) { pick(index) }
            label.minimumHeight = ui.dp(Design.ICON_SMALL)
            label.minimumWidth = 0
            labels += label
            addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    fun select(index: Int) {
        if (index == selected) return
        val first = selected < 0
        selected = index
        labels.forEachIndexed { i, label ->
            label.isSelected = i == index
            label.setTextColor(if (i == index) ui.p.TEXT else ui.p.TEXT_DIM)
        }
        mover?.cancel()
        if (first || index < 0 || !isShown || !ValueAnimator.areAnimatorsEnabled()) {
            thumb = index.toFloat()
            invalidate()
            return
        }
        mover = ValueAnimator.ofFloat(thumb, index.toFloat()).apply {
            duration = Design.SETTLE
            interpolator = Design.settle
            addUpdateListener {
                thumb = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val r = ui.dp(Design.CUT).toFloat()
        paint.color = ui.p.FILL
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, paint)
        if (thumb < 0 || labels.isEmpty()) return
        val pad = paddingLeft.toFloat()
        val cell = (width - 2 * pad) / labels.size
        val inner = r - pad
        paint.color = ui.p.RAISED
        canvas.drawRoundRect(pad + cell * thumb, pad, pad + cell * (thumb + 1), height - pad, inner, inner, paint)
    }
}

/** The dots under a row of pages. */
class PageDots(context: Context, private val ui: Ui) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var pages = 1
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
            invalidate()
        }
    var position = 0f
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(ui.dp(16) * pages, ui.dp(16))

    override fun onDraw(canvas: Canvas) {
        if (pages < 2) return
        val step = ui.dp(16).toFloat()
        for (i in 0 until pages) {
            val near = (1f - kotlin.math.abs(position - i)).coerceIn(0f, 1f)
            paint.color = Toggle.blend(ui.p.TEXT_FAINT, ui.p.TEXT, near)
            canvas.drawCircle(step * (i + 0.5f), height / 2f, ui.dp(3f) * (1f + 0.2f * near), paint)
        }
    }
}
