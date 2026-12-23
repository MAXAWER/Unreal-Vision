package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.Spring
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Fonts
import com.unrealvision.ui.Glass
import com.unrealvision.ui.Motion
import com.unrealvision.ui.Toggle
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui
import kotlin.math.ceil

/**
 * Home's tabs, a strip of symbols. Under the pointer it opens sideways and shows their names; a
 * light behind the open tab moves along when another one is chosen.
 */
@SuppressLint("ViewConstructor")
class TabBar(context: Context, private val ui: Ui, private val tabs: List<HomeView.Tab>, pick: (HomeView.Tab) -> Unit) : ViewGroup(context), Motion.Moving {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val letters = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glass = ui.glass(ROUND, 0.4f).also { (it as? Glass)?.owner = this }
    private val pad = ui.dp(D.DENSE)
    private val cell = ui.dp(D.ACTION)
    private val gap = ui.dp(D.TINY)
    private val wide: Int
    private val spread = Spring(0.0)
    private val place = Spring(0.0)
    private var chosen = 0
    private var open = false
    private val close = Runnable { turn(false) }

    init {
        setWillNotDraw(false)
        clipChildren = false
        letters.typeface = Fonts.get(600, D.BODY)
        letters.textSize = ui.sp(D.BODY)
        wide = cell + ceil(tabs.maxOf { letters.measureText(it.title) }).toInt() + ui.dp(D.GUTTER)
        for (tab in tabs) addView(Button(tab) { pick(tab) })
        getChildAt(chosen).isSelected = true
    }

    /** As wide as it is while closed: what stands beside it leaves this much room. */
    val narrow: Int get() = cell + 2 * pad

    fun select(tab: HomeView.Tab) {
        val index = tabs.indexOf(tab)
        if (index == chosen) return
        chosen = index
        for (i in 0 until childCount) getChildAt(i).isSelected = i == index
        run()
    }

    private fun turn(on: Boolean) {
        removeCallbacks(close)
        if (open == on) return
        open = on
        requestLayout()
        run()
    }

    private fun run() = if (isShown && isAttachedToWindow) Motion.start(this) else step(LONG).let {}

    override fun step(dt: Double): Boolean {
        val out = if (open) 1.0 else 0.0
        spread.step(out, dt, Feel.PLACE.response, Feel.PLACE.damping)
        place.step(chosen.toDouble(), dt, Feel.SLIDE.response, Feel.SLIDE.damping)
        val rests = Motion.still || !isAttachedToWindow || spread.rests(out, 0.001) && place.rests(chosen.toDouble(), 0.001)
        if (rests) {
            spread.snap(out)
            place.snap(chosen.toDouble())
        }
        invalidate()
        return !rests
    }

    private val seenWidth: Float get() = narrow + (wide - cell) * spread.value.toFloat().coerceAtLeast(0f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val across = MeasureSpec.makeMeasureSpec(if (open) wide else cell, MeasureSpec.EXACTLY)
        val along = MeasureSpec.makeMeasureSpec(cell, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(across, along)
        // It keeps room to open into; what is not covered by its glass lets the pointer through.
        setMeasuredDimension(wide + 2 * pad, tabs.size * cell + (tabs.size - 1) * gap + 2 * pad)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val view = getChildAt(i)
            val top = pad + i * (cell + gap)
            view.layout(pad, top, pad + view.measuredWidth, top + cell)
            view.pivotX = cell / 2f
            view.pivotY = cell / 2f
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean =
        (event.actionMasked != MotionEvent.ACTION_DOWN || event.x < seenWidth) && super.dispatchTouchEvent(event)

    /** A click on the glass between the symbols is not one on what is behind it. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean = true

    override fun onDraw(canvas: Canvas) {
        glass.setBounds(0, 0, seenWidth.toInt(), height)
        glass.draw(canvas)
        val right = seenWidth - pad
        val top = pad + place.value.toFloat() * (cell + gap)
        paint.color = ui.p.FILL_PRESSED
        canvas.drawRoundRect(pad.toFloat(), top, right, top + cell, cell / 2f, cell / 2f, paint)
        val shown = spread.value.toFloat().coerceIn(0f, 1f)
        if (shown == 0f) return
        val save = canvas.save()
        canvas.clipRect(0f, 0f, right, height.toFloat())
        tabs.forEachIndexed { index, tab ->
            letters.color = if (index == chosen || getChildAt(index).isHovered) ui.p.TEXT else ui.p.TEXT_DIM
            letters.alpha = (letters.alpha * shown).toInt()
            val middle = pad + index * (cell + gap) + cell / 2f
            canvas.drawText(tab.title, pad + cell + ui.dp(D.TINY) * shown, middle - (letters.ascent() + letters.descent()) / 2, letters)
        }
        canvas.restoreToCount(save)
    }

    /** A symbol; opened, it can be pressed along its whole name. */
    private inner class Button(private val tab: HomeView.Tab, click: () -> Unit) : View(context) {
        private val symbol = ui.glyph(tab.icon, ui.p.TEXT, D.ICON + 2)

        init {
            contentDescription = tab.title
            ui.action(this, click)
            Touch.lively(this, hover = 1.08f, press = 0.9f)
        }

        override fun onHoverChanged(hovered: Boolean) {
            super.onHoverChanged(hovered)
            // On the way from one to the next it is on neither for a moment.
            if (hovered) turn(true) else this@TabBar.postDelayed(close, D.FEEDBACK)
            this@TabBar.invalidate()
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            symbol.setTint(if (isSelected || isHovered) ui.p.TEXT else Toggle.blend(ui.p.TEXT_DIM, ui.p.TEXT, 0.2f))
            val at = (cell - symbol.bounds.width()) / 2f
            canvas.translate(at, at)
            symbol.draw(canvas)
            canvas.translate(-at, -at)
        }
    }

    private companion object {
        const val ROUND = 32f
        const val LONG = 10.0
    }
}
