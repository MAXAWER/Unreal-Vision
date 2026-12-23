package com.unrealvision.ui

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.Spring
import com.unrealvision.ui.Design as D

/**
 * Cards of one size in rows. A ring in the accent lies around the [chosen] one; when another is
 * chosen it glides over there on a spring. [columns] says how many stand side by side in a width
 * given in dp.
 */
@SuppressLint("ViewConstructor")
open class CardGrid(private val ui: Ui, space: Int = D.INSET, private val columns: (Int) -> Int) : ViewGroup(ui.context), Motion.Moving {
    private val gap = ui.dp(space)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.style = Paint.Style.STROKE
        it.strokeWidth = ui.dp(RING).toFloat()
        it.color = ui.p.ACCENT
    }
    private val ring = RectF()
    private val x = Spring(0.0)
    private val y = Spring(0.0)
    private val there = Spring(0.0)
    private var across = 1

    /** Which card the ring is around; -1: none. */
    var chosen = -1
        set(value) {
            if (field == value) return
            // From nowhere it does not come flying: it appears where it belongs.
            val before = field
            field = value
            aim(jump = before < 0 && there.value < 0.05)
        }

    init {
        clipChildren = false
        clipToPadding = false
    }

    private fun aim(jump: Boolean) {
        getChildAt(chosen)?.let {
            if (jump) {
                x.snap(it.left.toDouble())
                y.snap(it.top.toDouble())
            }
        }
        if (Motion.still || !isLaidOut || !isShown) {
            getChildAt(chosen)?.let {
                x.snap(it.left.toDouble())
                y.snap(it.top.toDouble())
            }
            there.snap(if (chosen < 0) 0.0 else 1.0)
            invalidate()
        } else {
            Motion.start(this)
        }
    }

    override fun step(dt: Double): Boolean {
        val feel = Feel.PLACE
        val to = if (chosen < 0) 0.0 else 1.0
        there.step(to, dt, Feel.FADE.response, Feel.FADE.damping)
        var rests = there.rests(to, 0.005)
        getChildAt(chosen)?.let {
            x.step(it.left.toDouble(), dt, feel.response, 0.74)
            y.step(it.top.toDouble(), dt, feel.response, 0.74)
            rests = rests && x.rests(it.left.toDouble(), 0.2) && y.rests(it.top.toDouble(), 0.2)
        }
        invalidate()
        return !rests && isAttachedToWindow
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // In a row that is pushed sideways they are as wide as they are meant to be.
        val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) suggestedMinimumWidth else MeasureSpec.getSize(widthMeasureSpec)
        across = columns((width / ui.density).toInt()).coerceIn(1, childCount.coerceAtLeast(1))
        val cell = MeasureSpec.makeMeasureSpec((width - gap * (across - 1)) / across, MeasureSpec.EXACTLY)
        var high = 0
        for (i in 0 until childCount) {
            getChildAt(i).measure(cell, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            high = maxOf(high, getChildAt(i).measuredHeight)
        }
        for (i in 0 until childCount) getChildAt(i).measure(cell, MeasureSpec.makeMeasureSpec(high, MeasureSpec.EXACTLY))
        val rows = (childCount + across - 1) / across
        setMeasuredDimension(width, rows * high + (rows - 1).coerceAtLeast(0) * gap)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val card = getChildAt(i)
            val left = i % across * (card.measuredWidth + gap)
            val top = i / across * (card.measuredHeight + gap)
            card.layout(left, top, left + card.measuredWidth, top + card.measuredHeight)
        }
        if (changed) aim(jump = true)
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        val card = getChildAt(0) ?: return
        val now = there.value.toFloat().coerceIn(0f, 1f)
        if (now < 0.01f) return
        val inset = paint.strokeWidth / 2
        ring.set(x.value.toFloat(), y.value.toFloat(), x.value.toFloat() + card.width, y.value.toFloat() + card.height)
        ring.inset(inset, inset)
        paint.alpha = (255 * now).toInt()
        val r = ui.dp(D.PLATE) - inset
        canvas.drawRoundRect(ring, r, r, paint)
    }

    private companion object {
        const val RING = 2.5f
    }
}

/** One of a few looks to choose from: [sketch] shows it, [hint] says more about it once it is chosen. */
class Look<T>(val value: T, val name: String, val hint: String = "", val sketch: (Ui) -> SketchView)

/** A row of drawn pictures with their names, of which one is chosen. */
@SuppressLint("ViewConstructor")
class PictureCards(private val ui: Ui, looks: List<Look<*>>, high: Int, pick: (Int) -> Unit) : CardGrid(ui, space(ui), { width ->
    // Names of one word must not be cut; where they would be, the cards stand in twos.
    val pen = name(ui, "").paint
    val need = looks.maxOf { look -> look.name.split(' ').maxOf { pen.measureText(it) } } / ui.density + 2 * PAD_SIDE + 1
    if (width >= looks.size * need + (looks.size - 1) * space(ui)) looks.size else (looks.size + 1) / 2
}) {
    private val sketches = ArrayList<SketchView>()

    init {
        looks.forEachIndexed { index, look ->
            val card = ui.column()
            card.gravity = Gravity.CENTER_HORIZONTAL
            card.background = ui.card()
            ui.pad(card, PAD_SIDE, D.COMPACT)
            val sketch = look.sketch(ui)
            sketches += sketch
            card.addView(sketch, ui.lp(Ui.MATCH, high, left = D.TINY, right = D.TINY))
            card.addView(name(ui, look.name), ui.lp(Ui.MATCH, top = D.GAP))
            card.contentDescription = look.name
            ui.action(card) { pick(index) }
            Touch.lively(card, hover = 1.02f, press = 0.96f)
            addView(card)
        }
    }

    fun choose(index: Int) {
        chosen = index
        for (i in 0 until childCount) {
            getChildAt(i).isSelected = i == index
            sketches[i].lit(i == index)
        }
    }

    private companion object {
        const val PAD_SIDE = 2

        /** Set a little tighter than other text, so that four fit into the width of a phone. */
        fun name(ui: Ui, text: String) = ui.label(text, ui.noteSize, bold = true).also {
            it.typeface = Fonts.get(550, ui.noteSize)
            it.gravity = Gravity.CENTER
            it.letterSpacing = -0.025f
        }

        /** Four of them in the width of a phone stand a little closer. */
        fun space(ui: Ui) = if (ui.phone) D.GAP else D.INSET
    }
}

/**
 * A way of controlling: its symbol, its name and how it stands. A green dot says that it is
 * connected; the symbol of one that is not is grey.
 */
@SuppressLint("ViewConstructor")
class StateCard(private val ui: Ui, private val icon: Int, private val name: String, open: () -> Unit) : LinearLayout(ui.context) {
    private val symbol = ui.emblem(icon)
    private val state = ui.label("", ui.noteSize, ui.p.TEXT_DIM)
    private val dot = View(ui.context)
    private val dotThere = Appear(dot)
    private var present: Boolean? = null

    init {
        orientation = VERTICAL
        background = ui.card()
        ui.pad(this, D.SPACE, D.OFFSET)
        val head = ui.row(Gravity.TOP)
        head.addView(symbol, ui.lp(D.ICON_SMALL, D.ICON_SMALL))
        head.addView(View(ui.context), ui.lp(0, 1, 1f))
        dot.background = ui.rounded(ui.p.OK, D.CAPSULE)
        head.addView(dot, ui.lp(DOT, DOT))
        addView(head, ui.lp(Ui.MATCH))
        addView(ui.label(name, ui.rowSize, bold = true), ui.lp(Ui.MATCH, top = D.INSET))
        state.maxLines = 2
        state.ellipsize = TextUtils.TruncateAt.END
        addView(state, ui.lp(Ui.MATCH, top = D.TINY))
        contentDescription = name
        ui.action(this, open)
        Touch.lively(this, hover = 1.02f, press = 0.97f)
    }

    /** [here]: it can be used now; null for what is always there. */
    fun show(text: String, here: Boolean?) {
        if (state.text.toString() != text) {
            state.text = text
            stateDescription = text
        }
        dotThere.on(here == true)
        val usable = here != false
        if (present == usable) return
        present = usable
        val tint = if (usable) ui.p.ACCENT else ui.p.TEXT_DIM
        symbol.background = ui.rounded((tint and 0xFFFFFF) or 0x24000000, 12f)
        symbol.setImageDrawable(ui.glyph(icon, tint, 20))
    }

    private companion object {
        const val DOT = 9
    }
}
