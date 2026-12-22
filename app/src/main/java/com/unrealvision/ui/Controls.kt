package com.unrealvision.ui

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
    fun lively(view: View, hover: Float = Design.HOVER_SCALE, press: Float = Design.PRESS_SCALE) =
        Squish(view, hover.toDouble(), press.toDouble()).follow()
}

/** A place between 0 and some whole number that slides on a spring and keeps its speed when sent elsewhere. */
internal class Glide(private val view: View, private val moved: (Float) -> Unit) : Motion.Moving {
    private val spring = com.unrealvision.core.motion.Spring(0.0)
    private var target = 0.0

    /** Units a second, for a thumb that bulges while it flies. */
    val speed: Float get() = spring.velocity.toFloat()

    fun to(place: Float, jump: Boolean) {
        target = place.toDouble()
        if (jump || Motion.still) {
            spring.snap(target)
            moved(place)
        } else {
            Motion.start(this)
        }
    }

    override fun step(dt: Double): Boolean {
        val feel = com.unrealvision.core.motion.Feel.SLIDE
        spring.step(target, dt, feel.response, feel.damping)
        val rests = spring.rests(target, 0.001) || !view.isAttachedToWindow
        if (rests) spring.snap(target)
        moved(spring.value.toFloat())
        return !rests
    }
}

/** An on/off switch. */
@SuppressLint("ViewConstructor")
class Toggle(private val ui: Ui, initial: Boolean, private val change: (Boolean) -> Unit) : View(ui.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private var position = if (initial) 1f else 0f
    private val glide = Glide(this) {
        position = it
        invalidate()
    }

    var isOn = initial
        private set

    init {
        isFocusable = true
        minimumHeight = ui.dp(Design.HIT)
        glide.to(position, jump = true)
        setOnClickListener {
            ui.feedback(this)
            change(!isOn)
        }
    }

    fun set(on: Boolean) {
        if (on == isOn) return
        isOn = on
        glide.to(if (on) 1f else 0f, jump = !isShown || !isLaidOut)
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
        // In flight the knob is drawn out a little along its way.
        val stretch = (kotlin.math.abs(glide.speed) * 0.02f).coerceAtMost(0.22f) * knob
        val room = width - knob - stretch - 2 * inset
        val x = inset + room * position.coerceIn(0f, 1f)
        paint.color = Palette.WHITE
        canvas.drawRoundRect(x, top + inset, x + knob + stretch, top + inset + knob, knob / 2, knob / 2, paint)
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
    private val glide = Glide(this) {
        thumb = it
        invalidate()
    }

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
        glide.to(index.toFloat(), jump = first || index < 0 || !isShown)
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
