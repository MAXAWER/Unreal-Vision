package com.unrealvision.ui

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import com.unrealvision.R
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.Spring
import com.unrealvision.ui.Design as D

/** Shows its content as much as it is open: it grows out of the line above it and makes room for itself. */
@SuppressLint("ViewConstructor")
class Unfold(ui: Ui, content: View) : ViewGroup(ui.context), Motion.Moving {
    private val open = Spring(0.0)
    private var target = 0.0

    /** Told how far it is open, for an arrow that turns with it. */
    var onMove: ((Float) -> Unit)? = null

    val isOpen: Boolean get() = target > 0.5

    init {
        addView(content)
        content.visibility = INVISIBLE
    }

    fun open(on: Boolean) {
        target = if (on) 1.0 else 0.0
        if (Motion.still || !isAttachedToWindow || !isShown) {
            open.snap(target)
            moved()
        } else {
            Motion.start(this)
        }
    }

    override fun step(dt: Double): Boolean {
        // Opening it swings a little, closing it does not: there is nothing below nothing.
        open.step(target, dt, Feel.PLACE.response, if (isOpen) Feel.PLACE.damping else 1.0)
        val rests = open.rests(target, 0.002) || !isAttachedToWindow
        if (rests) open.snap(target)
        moved()
        return !rests
    }

    private fun moved() {
        val now = open.value.toFloat()
        getChildAt(0).visibility = if (now > 0.01f) VISIBLE else INVISIBLE
        getChildAt(0).alpha = ((now - 0.2f) / 0.6f).coerceIn(0f, 1f)
        onMove?.invoke(now)
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val content = getChildAt(0)
        content.measure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (content.measuredHeight * open.value).toInt().coerceAtLeast(0))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val content = getChildAt(0)
        content.layout(0, 0, content.measuredWidth, content.measuredHeight)
    }

    override fun dispatchDraw(canvas: Canvas) {
        canvas.clipRect(0, 0, width, height)
        super.dispatchDraw(canvas)
    }
}

/** A line that says what is chosen; the other choices open out of it, more than fit side by side. */
@SuppressLint("ViewConstructor")
class ChoiceList(private val ui: Ui, title: String, private val names: List<String>, hint: String, pick: (Int) -> Unit) : LinearLayout(ui.context) {
    private val now = ui.label("", ui.rowSize, ui.p.TEXT_DIM)
    private val arrow = ImageView(ui.context)
    private val marks = ArrayList<Appear>()
    private val list = ui.column()
    private val body = Unfold(ui, list)
    private val head = ui.row()

    init {
        orientation = VERTICAL
        ui.pad(head, D.SPACE, D.TINY)
        head.minimumHeight = ui.dp(Form.ROW)
        head.addView(Form.words(ui, title, hint, Form.ALONE), ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
        head.addView(now)
        arrow.setImageDrawable(ui.glyph(R.drawable.uv_down, ui.p.TEXT_FAINT, 14))
        head.addView(arrow, ui.lp(left = D.GAP))
        head.contentDescription = title
        head.background = ui.pressable(0, ui.p.FILL, 0f)
        ui.action(head) { body.open(!body.isOpen) }
        addView(head, ui.lp(Ui.MATCH))
        names.forEachIndexed { index, name ->
            val row = ui.row()
            ui.pad(row, D.SPACE, 0)
            row.minimumHeight = ui.dp(ui.target)
            row.addView(ui.label(name, ui.rowSize), ui.lp(0, Ui.WRAP, 1f, left = D.SPACE))
            val mark = ImageView(ui.context)
            mark.setImageDrawable(ui.glyph(R.drawable.uv_check, ui.p.ACCENT, 18))
            marks += Appear(mark)
            row.addView(mark)
            row.contentDescription = name
            row.background = ui.pressable(0, ui.p.FILL, 0f)
            ui.action(row) {
                pick(index)
                body.open(false)
            }
            list.addView(row, ui.lp(Ui.MATCH))
        }
        body.onMove = { arrow.rotation = 180f * it }
        addView(body, ui.lp(Ui.MATCH))
    }

    fun show(index: Int) {
        val name = names.getOrNull(index).orEmpty()
        if (now.text.toString() != name) {
            now.text = name
            head.stateDescription = name
        }
        marks.forEachIndexed { i, mark -> mark.on(i == index) }
        for (i in 0 until list.childCount) list.getChildAt(i).isSelected = i == index
    }
}

/** A line that asks back once before it does what cannot be undone by the same line. */
@SuppressLint("ViewConstructor")
class Question(ui: Ui, title: String, text: String, yes: String, run: () -> Unit) : LinearLayout(ui.context) {
    init {
        orientation = VERTICAL
        val body = ui.column()
        val unfold = Unfold(ui, body)
        val head = ui.row()
        ui.pad(head, D.SPACE, D.DENSE)
        head.minimumHeight = ui.dp(Form.ROW)
        head.addView(ui.label(title, ui.rowSize, ui.p.DANGER), ui.lp(0, Ui.WRAP, 1f))
        head.background = ui.pressable(0, ui.p.FILL, 0f)
        head.contentDescription = title
        ui.action(head) { unfold.open(!unfold.isOpen) }
        addView(head, ui.lp(Ui.MATCH))

        ui.pad(body, D.SPACE, 0)
        body.addView(ui.label(Form.bound(text), ui.noteSize, ui.p.TEXT_DIM), ui.lp(Ui.MATCH))
        val answers = ui.row()
        val leave = ui.button("Оставить", size = D.BODY) { unfold.open(false) }
        val go = ui.button(yes, size = D.BODY) {
            unfold.open(false)
            run()
        }
        go.setTextColor(ui.p.DANGER)
        for ((index, answer) in listOf(leave, go).withIndex()) {
            answer.minimumHeight = ui.dp(ui.target)
            answers.addView(answer, ui.lp(0, Ui.WRAP, 1f, left = if (index == 0) 0 else D.GAP))
        }
        body.addView(answers, ui.lp(Ui.MATCH, top = D.INSET, bottom = D.SPACE))
        addView(unfold, ui.lp(Ui.MATCH))
    }
}

/** The names of keys pressed together, as they look on a keyboard or a gamepad. */
@SuppressLint("ViewConstructor")
class KeyCaps(ui: Ui, names: List<String>) : LinearLayout(ui.context) {
    init {
        gravity = Gravity.CENTER_VERTICAL
        for ((index, name) in names.withIndex()) {
            val cap = ui.singleLine(ui.label(name, ui.noteSize, bold = true))
            cap.gravity = Gravity.CENTER
            cap.background = ui.rounded(ui.p.FILL, 8f, ui.p.STROKE)
            ui.pad(cap, D.GAP, 0)
            cap.minimumWidth = ui.dp(CAP)
            addView(cap, ui.lp(Ui.WRAP, CAP, left = if (index == 0) 0 else D.TINY))
        }
    }

    private companion object {
        const val CAP = 30
    }
}
