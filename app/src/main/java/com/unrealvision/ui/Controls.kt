package com.unrealvision.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.GestureVelocity
import com.unrealvision.core.motion.Spring
import kotlin.math.abs
import kotlin.math.roundToInt

/** The way things answer the pointer: they come a little closer under it and give under a press. */
object Touch {
    fun lively(view: View, hover: Float = Design.HOVER_SCALE, press: Float = Design.PRESS_SCALE) =
        Squish(view, hover.toDouble(), press.toDouble()).follow()
}

/** A place between 0 and some whole number that slides on a spring and keeps its speed when sent elsewhere. */
internal class Glide(private val view: View, private val feel: Feel = Feel.SLIDE, private val moved: (Float) -> Unit) : Motion.Moving {
    private val spring = Spring(0.0)
    private var target = 0.0

    /** Units a second, for a thumb that bulges while it flies. */
    val speed: Float get() = spring.velocity.toFloat()

    val place: Float get() = spring.value.toFloat()

    fun to(place: Float, jump: Boolean) {
        target = place.toDouble()
        if (jump || Motion.still) {
            spring.snap(target)
            moved(place)
        } else {
            Motion.start(this)
        }
    }

    /** Held at [place] by a finger. */
    fun hold(place: Float) {
        target = place.toDouble()
        spring.snap(target)
        moved(place)
    }

    /** Let go by the finger at [speed], to come to rest at [place]. */
    fun fling(place: Float, speed: Float) {
        spring.velocity = speed.toDouble()
        to(place, jump = false)
    }

    override fun step(dt: Double): Boolean {
        spring.step(target, dt, feel.response, feel.damping)
        val rests = spring.rests(target, 0.001) || !view.isAttachedToWindow
        if (rests) spring.snap(target)
        moved(spring.value.toFloat())
        return !rests
    }
}

/**
 * A finger that moves something sideways. It has it only once it is clear that the page is not
 * meant to scroll; from then on the page keeps still.
 */
private class SideDrag(private val view: View) {
    private val slop = ViewConfiguration.get(view.context).scaledTouchSlop
    private val velocity = GestureVelocity()
    private var from = 0f

    var active = false
        private set

    fun down(event: MotionEvent) {
        active = false
        from = event.x
        velocity.reset()
        velocity.add(event.eventTime, event.x.toDouble())
    }

    /** True while the finger has what it moves. */
    fun move(event: MotionEvent): Boolean {
        velocity.add(event.eventTime, event.x.toDouble())
        if (!active && abs(event.x - from) > slop) {
            active = true
            view.parent?.requestDisallowInterceptTouchEvent(true)
        }
        return active
    }

    /** Lets go; the pixels a second it had then. */
    fun up(event: MotionEvent): Float {
        active = false
        return velocity.velocity(event.eventTime).toFloat()
    }
}

/** An on/off switch: clicked, or its knob pulled over. */
@SuppressLint("ViewConstructor")
class Toggle(private val ui: Ui, initial: Boolean, private val change: (Boolean) -> Unit) : View(ui.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val drag = SideDrag(this)
    private var grabbed = 0f
    private var position = if (initial) 1f else 0f
    private val glide = Glide(this) {
        position = it
        invalidate()
    }

    var isOn = initial
        private set

    init {
        isFocusable = true
        isClickable = true
        minimumHeight = ui.dp(ui.target)
        glide.to(position, jump = true)
        setOnClickListener { ask() }
    }

    private fun ask() {
        ui.feedback(this)
        change(!isOn)
    }

    fun set(on: Boolean) {
        if (on == isOn) return
        isOn = on
        glide.to(if (on) 1f else 0f, jump = !isShown || !isLaidOut)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(ui.dp(Design.SWITCH), ui.dp(ui.target))

    private val track: Float get() = ui.dp(31f).toFloat()

    override fun onDraw(canvas: Canvas) {
        val track = track
        val top = (height - track) / 2
        box.set(0f, top, width.toFloat(), top + track)
        paint.color = blend(ui.p.FILL_PRESSED, ui.p.KEY, position.coerceIn(0f, 1f))
        canvas.drawRoundRect(box, track / 2, track / 2, paint)
        val inset = ui.dp(2f).toFloat()
        val knob = track - 2 * inset
        // In flight, and under the finger, the knob is drawn out a little along its way.
        val stretch = if (drag.active) 0.18f * knob else (abs(glide.speed) * 0.02f).coerceAtMost(0.22f) * knob
        val room = width - knob - stretch - 2 * inset
        val x = inset + room * position.coerceIn(0f, 1f)
        paint.color = if (ui.phone) Palette.WHITE else ui.p.RAISED
        canvas.drawRoundRect(x, top + inset, x + knob + stretch, top + inset + knob, knob / 2, knob / 2, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val room = (width - track).coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> drag.down(event)
            MotionEvent.ACTION_MOVE -> {
                val before = drag.active
                if (drag.move(event)) {
                    if (!before) {
                        grabbed = event.x - position * room
                        // It is no click any more, and no long press either.
                        cancel(event)
                    }
                    glide.hold(((event.x - grabbed) / room).coerceIn(0f, 1f))
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (drag.active) {
                val speed = drag.up(event) / room
                val on = position + GestureVelocity.glide(speed.toDouble()) > 0.5
                if (event.actionMasked == MotionEvent.ACTION_UP && on != isOn) ask()
                // Not everything asked for happens: the knob goes where the switch is now.
                glide.fling(if (isOn) 1f else 0f, speed)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun cancel(event: MotionEvent) {
        val end = MotionEvent.obtain(event)
        end.action = MotionEvent.ACTION_CANCEL
        super.onTouchEvent(end)
        end.recycle()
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
 * A slider. On the phone a thin line with a knob that grows under the finger and, with [says],
 * carries the value above it. On the glasses a bar of [thickness] that is filled up to its value,
 * with the symbol [icon] at its start: thick enough to be hit anywhere, also with a head pointer.
 */
@SuppressLint("ViewConstructor")
class Slider(
    private val ui: Ui,
    private val icon: Int,
    private val thickness: Float = THICK,
    private val change: (Float, Boolean) -> Unit,
) : View(ui.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shade = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val clip = Path()
    private val drag = SideDrag(this)
    private var grabbed = 0f
    private val symbol = if (icon != 0 && !ui.phone) ui.glyph(icon, ui.p.ON_RAISED, Design.ICON) else null

    /** Where the knob or the end of the bar is drawn, on its way to [value]. */
    private var shown = 0f
    private val glide = Glide(this) {
        shown = it
        invalidate()
    }

    /** 0 at rest, 1 under a finger. */
    private var held = 0f
    private val grip = Glide(this, Feel.HOVER) {
        held = it
        invalidate()
    }
    private var over = 0f
    private var word = ""

    val isHeld: Boolean get() = drag.active

    /** Rests only at this many places, evenly apart and marked on the line; 0: anywhere. */
    var stops = 0
        set(value) {
            field = value
            invalidate()
        }

    /** The value in words, for the bubble above the knob while a finger moves it. */
    var says: ((Float) -> String)? = null

    private var place = 0f

    /** 0..1. A finger that holds the knob is not contradicted. */
    var value: Float
        get() = place
        set(next) {
            val fitted = next.coerceIn(0f, 1f)
            if (drag.active || place == fitted) return
            place = fitted
            glide.to(fitted, jump = !isShown || !isLaidOut)
        }

    init {
        isFocusable = true
        isClickable = true
        if (ui.phone) shade.setShadowLayer(ui.dp(5f).toFloat(), 0f, ui.dp(1.5f).toFloat(), 0x40000000) else Touch.lively(this, hover = 1.015f, press = 1.02f)
        paint.typeface = Fonts.get(600, Design.SMALL)
        paint.textSize = ui.sp(Design.SMALL)
        paint.textAlign = Paint.Align.CENTER
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = setMeasuredDimension(
        MeasureSpec.getSize(widthMeasureSpec),
        if (ui.phone) ui.dp(ui.target) else ui.dp(thickness),
    )

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.4f
    }

    override fun onDraw(canvas: Canvas) = if (ui.phone) drawLine(canvas) else drawBar(canvas)

    private fun drawLine(canvas: Canvas) {
        val middle = height / 2f
        val half = ui.dp(3f).toFloat()
        val r = knob
        val x = r + (width - 2 * r) * shown + over
        val end = width + maxOf(over, 0f)
        paint.color = ui.p.FILL_PRESSED
        canvas.drawRoundRect(minOf(over, 0f), middle - half, end, middle + half, half, half, paint)
        paint.color = ui.p.KEY
        canvas.drawRoundRect(minOf(over, 0f), middle - half, x, middle + half, half, half, paint)
        if (stops > 1) for (i in 0 until stops) {
            val at = r + (width - 2 * r) * i / (stops - 1)
            paint.color = if (at < x) ui.p.INK else ui.p.TEXT_FAINT
            canvas.drawCircle(at, middle, half * 0.55f, paint)
        }
        shade.color = Palette.WHITE
        canvas.drawCircle(x, middle, r * (1 + GROWN * held), shade)
        val bubble = held.coerceIn(0f, 1f)
        if (bubble < 0.02f || word.isEmpty()) return
        // The value rises out of the knob, dark by day and light by night.
        val high = paint.textSize * 2.1f
        val wide = maxOf(paint.measureText(word) + ui.dp(24), high)
        val left = (x - wide / 2).coerceIn(0f, maxOf(0f, width - wide))
        val bottom = middle - r * (1 + GROWN) - ui.dp(6f)
        val save = canvas.save()
        canvas.scale(0.6f + 0.4f * held, 0.6f + 0.4f * held, x, bottom)
        paint.color = ui.p.TEXT
        paint.alpha = (255 * bubble).toInt()
        canvas.drawRoundRect(left, bottom - high, left + wide, bottom, high / 2, high / 2, paint)
        paint.color = if (ui.p === Palette.day) Palette.WHITE else Palette.day.TEXT
        paint.alpha = (255 * bubble).toInt()
        canvas.drawText(word, left + wide / 2, bottom - high / 2 - (paint.ascent() + paint.descent()) / 2, paint)
        canvas.restoreToCount(save)
        paint.alpha = 255
    }

    private fun drawBar(canvas: Canvas) {
        val h = ui.dp(thickness).toFloat()
        val r = h / 2
        val lead = if (symbol != null) h else 0f
        clip.reset()
        box.set(0f, 0f, width.toFloat(), h)
        clip.addRoundRect(box, r, r, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clip)
        paint.color = ui.p.FILL
        canvas.drawRect(box, paint)
        // Never thinner than its rounded end, so that a low value still reads as a drop of fill.
        val full = shown.coerceIn(0f, 1f)
        val edge = if (stops > 1) h + (width - h) * full else lead + (width - lead) * full
        paint.color = LIT
        canvas.drawRoundRect(0f, 0f, maxOf(edge, if (full > 0 || lead > 0 || stops > 1) h else 0f), h, r, r, paint)
        if (stops > 1) for (i in 0 until stops) {
            val at = r + (width - h) * i / (stops - 1)
            paint.color = if (at < edge) ui.p.ON_RAISED else ui.p.TEXT_FAINT
            canvas.drawCircle(at, r, ui.dp(2.5f).toFloat(), paint)
        }
        canvas.restoreToCount(save)
        symbol?.let {
            val size = it.bounds.width()
            canvas.translate((h - size) / 2, (h - size) / 2)
            it.draw(canvas)
        }
    }

    private val knob: Float get() = ui.dp(14f).toFloat()

    /** Where the value begins, and how many pixels it has. */
    private val start: Float get() = if (ui.phone) knob else if (stops > 1) ui.dp(thickness) / 2f else if (symbol != null) ui.dp(thickness).toFloat() else 0f
    private val room: Float get() = (width - start - if (ui.phone || stops > 1) start else 0f).coerceAtLeast(1f)

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                drag.down(event)
                isPressed = true
                // Taken by its knob it stays under the finger as it lies there.
                val off = event.x - start - room * shown
                grabbed = if (ui.phone && abs(off) < ui.dp(24)) off else 0f
                says?.let { word = it(value) }
                grip.to(1f, jump = false)
            }
            MotionEvent.ACTION_MOVE -> if (drag.move(event)) follow(event.x)
            MotionEvent.ACTION_UP -> {
                val moved = drag.active
                drag.up(event)
                settle(if (moved) place else (event.x - start) / room)
            }
            MotionEvent.ACTION_CANCEL -> {
                val moved = drag.active
                drag.up(event)
                if (moved) settle(place) else letGo()
            }
        }
        return true
    }

    private fun letGo() {
        isPressed = false
        over = 0f
        translationX = 0f
        grip.to(0f, jump = false)
    }

    private fun settle(at: Float) {
        place = rest(at.coerceIn(0f, 1f))
        glide.to(place, jump = false)
        letGo()
        change(place, true)
    }

    private fun follow(x: Float) {
        val wanted = (x - grabbed - start) / room
        val next = wanted.coerceIn(0f, 1f)
        // Beyond its end it follows a little, against more and more resistance.
        val beyond = GestureVelocity.rubber(((wanted - next) * room).toDouble(), ui.dp(6f).toDouble()).toFloat()
        if (ui.phone) over = beyond else translationX = beyond
        if (abs(next - shown) * room > ui.dp(24)) glide.to(next, jump = false) else glide.hold(next)
        if (stops > 1 && rest(next) != rest(place)) ui.feedback(this)
        place = next
        says?.let { word = it(rest(next)) }
        change(rest(next), false)
    }

    private fun rest(at: Float): Float = if (stops > 1) (at * (stops - 1)).roundToInt() / (stops - 1f) else at

    override fun performAccessibilityAction(action: Int, arguments: android.os.Bundle?): Boolean {
        val step = if (stops > 1) 1f / (stops - 1) else 0.1f
        val by = when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> step
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> -step
            else -> return super.performAccessibilityAction(action, arguments)
        }
        value += by
        change(value, true)
        return true
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.SeekBar"
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_PERCENT, 0f, 100f, value * 100)
        says?.let { info.text = it(value) }
    }

    companion object {
        /** On the glasses, in dp. */
        const val THICK = 44f

        /** The filled part on the glasses: bright, but not glaring. */
        private const val LIT = 0xFFD3D6DD.toInt()

        /** By how much the knob grows under a finger. */
        private const val GROWN = 0.22f
    }
}

/**
 * A few choices side by side in one capsule. The chosen one lies on a raised piece that slides to
 * its place, and that a finger can pull along.
 */
@SuppressLint("ViewConstructor")
class Segments(private val ui: Ui, titles: List<String>, private val pick: (Int) -> Unit) : LinearLayout(ui.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labels = ArrayList<TextView>()
    private val drag = SideDrag(this)
    private var grabbed = 0f
    private var thumb = -1f
    private val glide = Glide(this) {
        thumb = it
        tint()
        invalidate()
    }

    var selected = -1
        private set

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ui.dp(PAD), 0, ui.dp(PAD), 0)
        setWillNotDraw(false)
        for ((index, title) in titles.withIndex()) {
            val label = ui.singleLine(ui.label(title, Design.SMALL, ui.p.TEXT_DIM, bold = true))
            label.gravity = Gravity.CENTER
            ui.pad(label, Design.TINY, 0)
            ui.action(label) { pick(index) }
            label.minimumHeight = ui.dp(ui.target)
            label.minimumWidth = 0
            labels += label
            addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    fun select(index: Int) {
        if (index == selected) return
        val first = selected < 0
        selected = index
        labels.forEachIndexed { i, label -> label.isSelected = i == index }
        if (!drag.active) glide.to(index.toFloat(), jump = first || index < 0 || !isShown)
    }

    /** Each word takes the colour of what it lies on, also while the piece passes under it. */
    private fun tint() {
        for (i in labels.indices) {
            val on = if (thumb < 0) 0f else (1f - abs(thumb - i)).coerceIn(0f, 1f)
            labels[i].setTextColor(Toggle.blend(ui.p.TEXT_DIM, ui.p.ON_RAISED, on))
        }
    }

    private val cell: Float get() = (width - paddingLeft - paddingRight).toFloat() / labels.size

    override fun onDraw(canvas: Canvas) {
        // A little lower than what can be hit.
        val top = (height - ui.dp(HIGH)) / 2f
        val r = ui.dp(HIGH) / 2f
        paint.color = ui.p.FILL
        canvas.drawRoundRect(0f, top, width.toFloat(), height - top, r, r, paint)
        if (thumb < 0 || labels.isEmpty()) return
        val pad = paddingLeft.toFloat()
        val inner = r - pad
        val last = labels.size - 1
        val stretch = (abs(glide.speed) * 0.012f).coerceAtMost(0.12f) * cell / 2
        val left = pad + cell * thumb.coerceIn(0f, last.toFloat()) - stretch
        paint.color = ui.p.RAISED
        canvas.drawRoundRect(
            maxOf(left, pad), top + pad, minOf(left + cell + 2 * stretch, width - pad), height - top - pad, inner, inner, paint,
        )
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                drag.down(event)
                grabbed = event.x - thumb * cell
            }
            // Only the raised piece can be pulled; a swipe over the others means nothing.
            MotionEvent.ACTION_MOVE -> return selected >= 0 && grabbed in 0f..(paddingLeft * 2 + cell) && drag.move(event)
        }
        return false
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val last = (labels.size - 1).toFloat()
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (drag.move(event)) {
                val before = thumb.roundToInt()
                glide.hold(((event.x - grabbed) / cell).coerceIn(0f, last))
                if (thumb.roundToInt() != before) ui.feedback(this)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (drag.active) {
                val speed = drag.up(event) / cell
                val next = (thumb + GestureVelocity.glide(speed.toDouble()).toFloat()).coerceIn(0f, last).roundToInt()
                if (event.actionMasked == MotionEvent.ACTION_UP && next != selected) pick(next)
                glide.fling(selected.toFloat(), speed)
            }
        }
        return true
    }

    companion object {
        private const val PAD = 3
        private const val HIGH = 42

        /** Whether [titles] can be read side by side in [width] dp. */
        fun fit(ui: Ui, titles: List<String>, width: Int): Boolean {
            val pen = ui.label("", Design.SMALL, bold = true)
            val room = ui.dp(width - 2 * PAD) / titles.size - ui.dp(2 * Design.TINY + 2)
            return titles.all { pen.paint.measureText(it) <= room }
        }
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
            val near = (1f - abs(position - i)).coerceIn(0f, 1f)
            paint.color = Toggle.blend(ui.p.TEXT_FAINT, ui.p.TEXT, near)
            canvas.drawCircle(step * (i + 0.5f), height / 2f, ui.dp(3f) * (1f + 0.2f * near), paint)
        }
    }
}
