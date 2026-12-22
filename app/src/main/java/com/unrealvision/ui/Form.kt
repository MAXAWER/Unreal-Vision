package com.unrealvision.ui

import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.R
import com.unrealvision.core.layout.Anchor
import com.unrealvision.ui.Design as D
import kotlin.math.roundToInt

/**
 * Settings laid out in rows on cards, top to bottom. Rows added one after another share a card;
 * a heading, a note or a [gap] ends it. Every control reads its value anew in [refresh].
 */
class Form(private val ui: Ui, val column: LinearLayout = ui.column()) {
    private val updaters = ArrayList<() -> Unit>()
    private var card: LinearLayout? = null

    fun refresh() {
        for (update in updaters) update()
    }

    /** Empties the form, to be filled again. */
    fun clear() {
        column.removeAllViews()
        updaters.clear()
        card = null
    }

    /** Runs [update] now and with every [refresh]. */
    fun live(update: () -> Unit) {
        updaters += update
        update()
    }

    fun title(text: String) {
        // On the phone the header of the screen already says it.
        if (!ui.phone) column.addView(ui.label(text, 26f, bold = true), ui.lp(Ui.MATCH, bottom = D.SPACE))
    }

    fun section(text: String) {
        card = null
        val first = column.childCount == 0
        column.addView(ui.label(text, D.HEAD, bold = true), ui.lp(Ui.MATCH, left = D.TINY, top = if (first) 0 else D.SECTION, bottom = D.INSET))
    }

    fun heading(text: String) {
        card = null
        column.addView(ui.label(text, D.CAPTION, ui.p.TEXT_DIM, bold = true), ui.lp(Ui.MATCH, left = D.SPACE, top = D.GAP, bottom = D.GAP))
    }

    /** Ends the card, so that the next row starts another. */
    fun gap() {
        if (card == null) return
        card = null
        column.addView(View(ui.context), ui.lp(Ui.MATCH, D.SPACE))
    }

    fun note(text: String) {
        card = null
        column.addView(ui.label(text, D.CAPTION, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, left = D.SPACE, right = D.SPACE, top = D.GAP, bottom = D.GUTTER))
    }

    /** Anything else, across the whole width and on no card. */
    fun add(view: View, params: LinearLayout.LayoutParams = ui.lp(Ui.MATCH, bottom = D.SPACE)) {
        card = null
        column.addView(view, params)
    }

    /** A row on the current card, set apart from the one above by a hairline that starts at [indent]. */
    fun row(vertical: Boolean, indent: Int = D.SPACE): LinearLayout {
        val on = card ?: ui.column().also {
            it.background = ui.rounded(ui.p.CARD, D.PLATE)
            it.clipToOutline = true
            column.addView(it, ui.lp(Ui.MATCH))
            card = it
        }
        if (on.childCount > 0) on.addView(ui.rule(), LinearLayout.LayoutParams(Ui.MATCH, 1).also { it.leftMargin = ui.dp(indent) })
        val row = if (vertical) ui.column() else ui.row()
        ui.pad(row, D.SPACE, if (vertical) D.INSET else D.TINY)
        row.minimumHeight = ui.dp(D.ACTION)
        on.addView(row, ui.lp(Ui.MATCH))
        return row
    }

    fun <T> choice(title: String, options: List<Pair<String, T>>, get: () -> T, set: (T) -> Unit) {
        val row = row(vertical = true)
        row.addView(ui.label(title, D.BODY))
        // Few short choices are one control; more of them wrap as separate ones.
        val roomy = if (ui.phone) 26 else 44
        val grid = options.first().second is Anchor
        if (options.size in 2..6 && options.sumOf { it.first.length } + 2 * (options.size - 3) <= roomy && !grid) {
            val control = Segments(ui, options.map { it.first }) { set(options[it].second) }
            row.addView(control, ui.lp(Ui.MATCH, top = D.COMPACT))
            live { control.select(options.indexOfFirst { it.second == get() }) }
            return
        }
        val chips = ui.flow(if (grid) 3 else Int.MAX_VALUE, equal = grid)
        val views = options.map { option ->
            ui.chip(option.first, false, D.CAPTION) { set(option.second) }.also {
                ui.pad(it, D.OFFSET, D.GAP)
                it.minimumHeight = ui.dp(D.ICON_SMALL)
            }
        }
        for (view in views) chips.addView(view)
        row.addView(chips, ui.lp(Ui.MATCH, top = D.COMPACT, bottom = D.TINY))
        live {
            val now = get()
            views.forEachIndexed { index, view -> ui.setChipSelected(view, options[index].second == now) }
        }
    }

    fun readout(title: String, value: () -> String) {
        val row = row(vertical = false)
        row.addView(ui.label(title, D.BODY), ui.lp(0, Ui.WRAP, 1f))
        val shown = ui.label("", D.BODY, ui.p.TEXT_DIM)
        row.addView(shown)
        live { setText(shown, value()) }
    }

    /** A number on a slider. What it changes can be costly, so it is set when the slider rests. */
    fun slider(title: String, range: IntRange, step: Int, format: (Int) -> String, get: () -> Int, set: (Int) -> Unit) {
        val row = row(vertical = true)
        val head = ui.row()
        head.addView(ui.label(title, D.BODY), ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
        val shown = ui.label("", D.BODY, ui.p.TEXT_DIM)
        head.addView(shown)
        row.addView(head, ui.lp(Ui.MATCH))
        val span = (range.last - range.first).toFloat()
        val control = Slider(ui, 0, if (ui.phone) 28f else 20f) { fraction, done ->
            val value = (range.first + (span * fraction / step).roundToInt() * step).coerceIn(range.first, range.last)
            setText(shown, format(value))
            if (done && value != get()) set(value)
        }
        control.contentDescription = title
        row.addView(control, ui.lp(Ui.MATCH, top = D.FINE))
        live {
            val value = get()
            setText(shown, format(value))
            control.value = (value - range.first) / span
        }
    }

    fun toggle(title: String, get: () -> Boolean, set: (Boolean) -> Unit) {
        val row = row(vertical = false)
        row.addView(ui.label(title, D.BODY), ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
        val control = Toggle(ui, get()) { set(it) }
        control.contentDescription = title
        row.addView(control)
        // The whole row answers, not just the switch.
        ui.action(row) { set(!get()) }
        live { control.set(get()) }
    }

    fun action(title: String, danger: Boolean = false, run: () -> Unit) {
        val row = row(vertical = false)
        row.addView(ui.label(title, D.BODY, if (danger) ui.p.DANGER else ui.p.ACCENT), ui.lp(0, Ui.WRAP, 1f))
        row.gravity = Gravity.CENTER_VERTICAL
        row.background = ui.pressable(0, ui.p.FILL, 0f)
        ui.action(row, run)
    }

    /** A line to read: a symbol of its state, what it is and what is to be known about it. */
    fun info(icon: Int, tint: Int, title: String, text: String) {
        val row = row(vertical = false, indent = 58)
        ui.pad(row, D.SPACE, D.INSET)
        row.gravity = Gravity.TOP
        val mark = ImageView(ui.context)
        mark.setImageDrawable(ui.glyph(icon, tint, 24))
        row.addView(mark, ui.lp(28, 24))
        val words = ui.column()
        words.addView(ui.label(title, D.BODY, bold = true))
        if (text.isNotEmpty()) words.addView(ui.label(text, D.CAPTION, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, top = D.FINE))
        row.addView(words, ui.lp(0, Ui.WRAP, 1f, left = D.OFFSET))
    }

    /** Plain words on the card. */
    fun words(text: String, color: Int = ui.p.TEXT_DIM, size: Float = D.CAPTION): TextView {
        val row = row(vertical = true)
        row.gravity = Gravity.CENTER_VERTICAL
        return ui.label(text, size, color).also { row.addView(it, ui.lp(Ui.MATCH)) }
    }

    fun input(field: EditText) {
        val row = row(vertical = false)
        field.background = null
        ui.pad(field, 0, D.GAP)
        row.addView(field, ui.lp(Ui.MATCH))
    }

    private fun setText(view: TextView, text: String) {
        if (view.text.toString() != text) view.text = text
    }
}
