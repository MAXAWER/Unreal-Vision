package com.unrealvision.ui

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.R
import com.unrealvision.ui.Design as D
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Settings laid out in rows on cards, top to bottom. Rows added one after another share a card;
 * a heading, a note or a [gap] ends it. Every control reads its value anew in [refresh], and none
 * is ever built again: a press or a spring goes on whatever changes meanwhile.
 */
class Form(private val ui: Ui, val column: LinearLayout = ui.column()) {
    private val updaters = ArrayList<() -> Unit>()
    private var card: LinearLayout? = null

    /** What stands last keeps its own distance from what comes next. */
    private var spaced = true

    /** The row to come belongs to the one above it: no line between them. */
    private var joined = false

    /** What the last [trouble] was called: a control without a name of its own is read out by it. */
    private var about = ""

    init {
        // What is pressed grows a little, and the drop above a slider stands over its line.
        column.clipChildren = false
    }

    fun refresh() {
        for (update in updaters) update()
    }

    /** Empties the form, to be filled again. */
    fun clear() {
        column.removeAllViews()
        updaters.clear()
        card = null
        spaced = true
    }

    /** Runs [update] now and with every [refresh]. */
    fun live(update: () -> Unit) {
        updaters += update
        update()
    }

    // ------------------------------------------------------------ words between the cards

    /** The name of a part of a long page. */
    fun section(text: String) {
        card = null
        val first = column.childCount == 0
        column.addView(ui.label(text, ui.headSize, bold = true), ui.lp(Ui.MATCH, left = D.TINY, top = if (first) 0 else D.SECTION, bottom = D.INSET))
        spaced = true
    }

    /** The name of what follows: pictures, or cards. */
    fun label(text: String) {
        card = null
        val view = ui.label(text, ui.rowSize, bold = true)
        view.isAccessibilityHeading = true
        column.addView(view, ui.lp(Ui.MATCH, left = D.TINY, top = if (spaced) 0 else D.GUTTER, bottom = D.COMPACT))
        spaced = true
    }

    fun heading(text: String) {
        val first = column.childCount == 0
        card = null
        column.addView(ui.label(text, ui.noteSize, ui.p.TEXT_DIM, bold = true), ui.lp(Ui.MATCH, left = D.TINY, top = if (first) 0 else D.GUTTER, bottom = D.GAP))
        spaced = true
    }

    /** Ends the card, so that the next row starts another. */
    fun gap() {
        card = null
    }

    fun note(text: String) = note { text }

    /** A line below what it is about, that may change with it. Empty it takes no room. */
    fun note(text: () -> String) {
        card = null
        val view = ui.label("", ui.noteSize, ui.p.TEXT_DIM)
        column.addView(view, ui.lp(Ui.MATCH, left = D.TINY, right = D.TINY, top = D.COMPACT))
        live {
            val now = bound(text())
            setText(view, now)
            view.visibility = if (now.isEmpty()) View.GONE else View.VISIBLE
        }
    }

    /** Anything else, across the whole width and on no card. */
    fun add(view: View, params: LinearLayout.LayoutParams = ui.lp(Ui.MATCH)) {
        card = null
        if (!spaced) params.topMargin += ui.dp(D.INSET)
        column.addView(view, params)
        spaced = false
    }

    // ------------------------------------------------------------ rows

    /** Puts [view] on the current card, set apart from the row above by a hairline that starts at [indent]. */
    private fun <V : View> put(view: V, indent: Int = D.SPACE, rule: Boolean = true): V {
        val on = card ?: ui.column().also {
            it.background = ui.card()
            it.clipToOutline = true
            it.clipChildren = false
            column.addView(it, ui.lp(Ui.MATCH, top = if (spaced) 0 else D.INSET))
            card = it
            spaced = false
        }
        if (rule && !joined && on.childCount > 0) on.addView(ui.rule(), LinearLayout.LayoutParams(Ui.MATCH, 1).also { it.leftMargin = ui.dp(indent) })
        joined = false
        on.addView(view, ui.lp(Ui.MATCH))
        return view
    }

    /** An empty row on the current card. */
    fun row(vertical: Boolean, indent: Int = D.SPACE, rule: Boolean = true): LinearLayout {
        val row = if (vertical) ui.column() else ui.row()
        ui.pad(row, D.SPACE, if (vertical) D.INSET else D.TINY)
        row.minimumHeight = ui.dp(ROW)
        row.clipChildren = false
        row.clipToPadding = false
        return put(row, indent, rule)
    }

    /** A choice between a few things: side by side where they can be read, else in a list that opens. */
    fun <T> choice(title: String, options: List<Pair<String, T>>, get: () -> T, hint: String = "", set: (T) -> Unit) {
        val names = options.map { it.first }
        fun chosen() = get().let { now -> options.indexOfFirst { it.second == now } }
        if (options.size <= 4 && Segments.fit(ui, names, width)) {
            val row = row(vertical = true, rule = title.isNotEmpty())
            if (title.isNotEmpty()) row.addView(words(ui, title, hint), ui.lp(Ui.MATCH, bottom = D.TINY))
            val control = Segments(ui, names) { set(options[it].second) }
            row.addView(control, ui.lp(Ui.MATCH))
            live { control.select(chosen()) }
        } else {
            val list = put(ChoiceList(ui, title.ifEmpty { "Выбрано" }, names, hint) { set(options[it].second) })
            live { list.show(chosen()) }
        }
    }

    /** A choice between numbers that are known by a word. What was set otherwise shows as the nearest. */
    fun near(title: String, options: List<Pair<String, Number>>, get: () -> Number, hint: String = "", set: (Number) -> Unit) =
        choice(title, options, { get().toDouble().let { now -> options.minBy { abs(it.second.toDouble() - now) }.second } }, hint, set)

    /** A choice of which each part needs a sentence. */
    fun <T> options(options: List<Triple<String, String, T>>, get: () -> T, set: (T) -> Unit) {
        val marks = options.map { (title, hint, value) ->
            val row = row(vertical = false)
            row.addView(words(ui, title, hint, ALONE), ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
            val mark = ImageView(ui.context)
            mark.setImageDrawable(ui.glyph(R.drawable.uv_check, ui.p.ACCENT, 20))
            row.addView(mark)
            row.contentDescription = "$title. $hint"
            pressed(row) { set(value) }
            row to Appear(mark)
        }
        live {
            val now = get()
            marks.forEachIndexed { index, (row, mark) ->
                mark.on(options[index].third == now)
                row.isSelected = options[index].third == now
            }
        }
    }

    /** A choice by pictures; what is said about the chosen one stands below them. */
    fun <T> pictures(looks: List<Look<T>>, high: Int, get: () -> T, set: (T) -> Unit) {
        fun chosen() = get().let { now -> looks.indexOfFirst { it.value == now } }
        val cards = PictureCards(ui, looks, high) { set(looks[it].value) }
        add(cards)
        live { cards.choose(chosen()) }
        if (looks.any { it.hint.isNotEmpty() }) note { looks.getOrNull(chosen())?.hint.orEmpty() }
    }

    fun readout(title: String, value: () -> String) {
        val row = row(vertical = false)
        row.addView(ui.label(title, ui.rowSize), ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
        val shown = ui.label("", ui.rowSize, ui.p.TEXT_DIM)
        shown.gravity = Gravity.END
        row.addView(shown, ui.lp(0, Ui.WRAP, 1f))
        live { setText(shown, value()) }
    }

    /**
     * A number on a slider. What it changes can be costly, so it is set when the slider rests.
     * While it is not [ready] there is nothing to set, and [why] stands in place of the number; one
     * without a [title] is not there at all then.
     */
    fun slider(
        title: String, range: IntRange, step: Int, format: (Int) -> String, get: () -> Int, hint: String = "", icon: Int = 0,
        ready: () -> Boolean = { true }, why: String = "", set: (Int) -> Unit,
    ) {
        val row = row(vertical = true, rule = title.isNotEmpty())
        val shown = ui.label("", ui.rowSize, ui.p.TEXT_DIM)
        if (title.isNotEmpty()) {
            val head = ui.row()
            head.addView(words(ui, title, hint), ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
            head.addView(shown)
            row.addView(head, ui.lp(Ui.MATCH, bottom = if (ui.phone) 0 else D.COMPACT))
        }
        val span = (range.last - range.first).toFloat()
        fun value(fraction: Float) = (range.first + (span * fraction / step).roundToInt() * step).coerceIn(range.first, range.last)
        val control = Slider(ui, icon) { fraction, done ->
            val value = value(fraction)
            setText(shown, format(value))
            if (done && value != get()) set(value)
        }
        control.says = { format(value(it)) }
        control.contentDescription = title.ifEmpty { about }
        row.addView(control, ui.lp(Ui.MATCH))
        live {
            val value = get()
            val now = ready()
            if (control.isEnabled != now) control.isEnabled = now
            if (title.isEmpty()) {
                control.visibility = if (now) View.VISIBLE else View.GONE
                row.minimumHeight = if (now) ui.dp(ROW) else 0
                ui.pad(row, D.SPACE, if (now) D.INSET else D.DENSE)
            }
            if (!control.isHeld) setText(shown, if (now) format(value) else why)
            control.value = (value - range.first) / span
        }
    }

    /** A few steps from [least] to [most], which need no names of their own. */
    fun <T> steps(title: String, values: List<T>, least: String, most: String, get: () -> T, set: (T) -> Unit) {
        val row = row(vertical = true)
        row.addView(ui.label(title, ui.rowSize), ui.lp(Ui.MATCH, bottom = if (ui.phone) 0 else D.COMPACT))
        val last = values.size - 1
        val control = Slider(ui, 0) { fraction, done -> if (done) set(values[(fraction * last).roundToInt()]) }
        control.stops = values.size
        control.contentDescription = title
        row.addView(control, ui.lp(Ui.MATCH))
        val ends = ui.row()
        ends.addView(ui.label(least, ui.noteSize, ui.p.TEXT_DIM), ui.lp(0, Ui.WRAP, 1f))
        ends.addView(ui.label(most, ui.noteSize, ui.p.TEXT_DIM))
        row.addView(ends, ui.lp(Ui.MATCH, top = if (ui.phone) 0 else D.GAP))
        live { control.value = values.indexOf(get()).coerceAtLeast(0) / last.toFloat() }
    }

    fun toggle(title: String, get: () -> Boolean, hint: String = "", set: (Boolean) -> Unit) = toggle(title, get, { hint }, set)

    fun toggle(title: String, get: () -> Boolean, hint: () -> String, set: (Boolean) -> Unit) {
        val row = row(vertical = false)
        val said = words(ui, title, hint(), ALONE)
        row.addView(said, ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
        val control = Toggle(ui, get()) { set(it) }
        // The whole row answers, not just the switch, and is read out as one thing.
        control.isFocusable = false
        control.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        row.addView(control)
        pressed(row) { set(!get()) }
        live {
            val on = get()
            control.set(on)
            row.stateDescription = if (on) "Включено" else "Выключено"
            (said.getChildAt(1) as? TextView)?.let { setText(it, bound(hint())) }
        }
    }

    /** Leads somewhere; [value] says what is chosen there. */
    fun link(title: String, value: () -> String = { "" }, icon: Int = 0, hint: String = "", run: () -> Unit) {
        val row = row(vertical = false, indent = if (icon == 0) D.SPACE else D.SPACE + D.ICON_SMALL + D.OFFSET)
        if (icon != 0) {
            row.minimumHeight = ui.dp(ROW + D.TINY)
            row.addView(ui.emblem(icon), ui.lp(D.ICON_SMALL, D.ICON_SMALL, right = D.OFFSET))
        }
        val shown = ui.label("", if (icon == 0) ui.rowSize else D.SMALL, ui.p.TEXT_DIM)
        shown.gravity = Gravity.END
        shown.maxLines = 2
        ui.pad(shown, 0, ALONE)
        shown.ellipsize = android.text.TextUtils.TruncateAt.END
        val split = Split(ui, words(ui, title, hint, ALONE), shown)
        row.addView(split, ui.lp(0, Ui.WRAP, 1f))
        val arrow = ImageView(ui.context)
        arrow.setImageDrawable(ui.glyph(R.drawable.uv_forward, ui.p.TEXT_FAINT, 14))
        row.addView(arrow, ui.lp(left = D.GAP))
        row.contentDescription = if (hint.isEmpty()) title else "$title. $hint"
        pressed(row, run)
        live {
            val now = value()
            setText(shown, now)
            row.stateDescription = now
        }
    }

    fun action(title: String, danger: Boolean = false, run: () -> Unit) {
        val row = row(vertical = false)
        row.addView(ui.label(title, ui.rowSize, if (danger) ui.p.DANGER else ui.accentWords), ui.lp(0, Ui.WRAP, 1f))
        pressed(row, run)
    }

    /** Asks once more, right there, before it does what it says. */
    fun question(title: String, text: String, yes: String, run: () -> Unit) {
        put(Question(ui, title, text, yes, run))
    }

    /** Something on a list that can be taken off it. */
    fun removable(name: String, remove: () -> Unit) {
        val row = row(vertical = false)
        row.addView(ui.label(name, ui.rowSize), ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
        val button = ui.label("Убрать", D.SMALL, ui.accentWords, bold = true)
        button.gravity = Gravity.CENTER_VERTICAL
        button.minimumHeight = ui.dp(ui.target)
        button.setPadding(ui.dp(D.SPACE), 0, 0, 0)
        ui.action(button, remove)
        button.contentDescription = "Убрать: $name"
        row.addView(button)
    }

    /** Keys and what they do. */
    fun keys(caps: List<String>, meaning: String) {
        val row = ui.row()
        ui.pad(row, D.SPACE, D.TINY)
        row.minimumHeight = ui.dp(KEYS)
        row.addView(ui.label(meaning, ui.rowSize), ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
        row.addView(KeyCaps(ui, caps))
        put(row)
    }

    /** Something that went wrong, in the user's words; the row after it is what helps. */
    fun trouble(title: String, text: () -> String) {
        gap()
        about = title
        val row = row(vertical = true)
        row.addView(ui.label(title, ui.rowSize, bold = true), ui.lp(Ui.MATCH))
        val said = ui.label("", D.SMALL, ui.p.TEXT_DIM)
        row.addView(said, ui.lp(Ui.MATCH, top = D.TINY))
        row.setPadding(row.paddingLeft, ui.dp(D.OFFSET), row.paddingRight, ui.dp(D.TINY))
        row.minimumHeight = 0
        joined = true
        live { setText(said, bound(text())) }
    }

    /** A line to read: a symbol of its state, what it is and what is to be known about it. */
    fun info(icon: Int, tint: Int, title: String, text: String) {
        val row = row(vertical = false, indent = 58)
        ui.pad(row, D.SPACE, D.INSET)
        row.gravity = Gravity.TOP
        val mark = ImageView(ui.context)
        mark.setImageDrawable(ui.glyph(icon, tint, 24))
        row.addView(mark, ui.lp(28, 24))
        row.addView(words(ui, title, text, bold = true), ui.lp(0, Ui.WRAP, 1f, left = D.OFFSET))
    }

    /** Plain words on the card. */
    fun words(text: String, color: Int = ui.p.TEXT_DIM, size: Float = ui.noteSize): TextView {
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

    private fun pressed(row: LinearLayout, run: () -> Unit) {
        row.background = ui.pressable(0, ui.p.FILL, 0f)
        ui.action(row, run)
    }

    private fun setText(view: TextView, text: String) {
        if (view.text.toString() != text) view.text = text
    }

    /** What a row can hold, in dp. */
    private val width: Int
        get() = if (ui.phone) minOf(ui.context.resources.configuration.screenWidthDp - 2 * D.GUTTER, D.READING) - 2 * D.SPACE else ON_GLASSES

    companion object {
        /** The height of a row with one line. */
        const val ROW = 56
        private const val KEYS = 46

        /** The room above and below the words in a row that has nothing but them and a control. */
        const val ALONE = 8

        /** The page of the settings on the glasses, less the padding of a row. */
        private const val ON_GLASSES = 520

        /** [text] with its dashes held to the word before them: no line begins with one. */
        fun bound(text: String): String = text.replace(" — ", "\u00A0— ")

        /** The name of a row and, smaller below it, what there is to know about it. */
        fun words(ui: Ui, title: String, hint: String, above: Int = 0, bold: Boolean = false): LinearLayout = ui.column().also {
            ui.pad(it, 0, above)
            it.addView(ui.label(title, ui.rowSize, bold = bold), ui.lp(Ui.MATCH))
            if (hint.isNotEmpty()) it.addView(ui.label(bound(hint), ui.noteSize, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, top = D.TINY))
        }
    }
}

/**
 * A name and its value on one line. The value gets what it needs, but never so much that the name
 * would be left with less than half.
 */
@SuppressLint("ViewConstructor")
private class Split(ui: Ui, name: View, private val value: TextView) : LinearLayout(ui.context) {
    init {
        gravity = Gravity.CENTER_VERTICAL
        addView(name, ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
        addView(value)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val most = MeasureSpec.getSize(widthMeasureSpec) / 2
        if (value.maxWidth != most) value.maxWidth = most
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}
