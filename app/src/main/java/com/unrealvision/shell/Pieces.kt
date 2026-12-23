package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Glide
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui
import kotlin.math.abs

/** What is chosen or switched on is light, but never as bright as a page: that would glare. */
internal const val LIT = 0xFFDFE2E9.toInt()
internal const val LIT_PRESSED = 0xFFC6CAD4.toInt()
internal const val ON_LIT = 0xFF17181C.toInt()

/** Sets what changed only, so that nothing is laid out for nothing. */
internal fun TextView.say(words: CharSequence) {
    if (text.toString() != words.toString()) text = words
}

internal fun View.show(on: Boolean, gone: Int = View.GONE) {
    val wanted = if (on) View.VISIBLE else gone
    if (visibility != wanted) visibility = wanted
}

/** Lets something that cannot be undone wait for a second click; [ask] is told while it does. */
internal class SecondClick(private val view: View, private val ask: (Boolean) -> Unit, private val run: () -> Unit) {
    private var waiting = false
    private val forget = Runnable { set(false) }

    fun click() {
        view.removeCallbacks(forget)
        if (waiting) {
            set(false)
            run()
        } else {
            set(true)
            view.postDelayed(forget, WAIT_MS)
        }
    }

    private fun set(next: Boolean) {
        waiting = next
        ask(next)
    }

    private companion object {
        const val WAIT_MS = 3_000L
    }
}

/** One of a few: names side by side in a capsule, the light under the chosen one slides from place to place. */
@SuppressLint("ViewConstructor")
class ChoiceBar(private val ui: Ui, titles: List<String>, pick: (Int) -> Unit) : LinearLayout(ui.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val names = ArrayList<TextView>()
    private var chosen = -1
    private var place = 0f
    private val glide = Glide(this) {
        place = it
        invalidate()
    }

    init {
        setWillNotDraw(false)
        titles.forEachIndexed { index, title ->
            val name = ui.singleLine(ui.label(title, D.SMALL, bold = true))
            name.gravity = Gravity.CENTER
            name.contentDescription = title
            ui.action(name) { pick(index) }
            names += name
            addView(name, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
    }

    fun select(index: Int) {
        if (index == chosen) return
        val first = chosen < 0
        chosen = index
        names.forEachIndexed { i, name ->
            name.isSelected = i == index
            name.setTextColor(if (i == index) ON_LIT else ui.p.TEXT)
        }
        glide.to(index.toFloat(), jump = first || !isShown)
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        paint.color = ui.p.FILL
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, paint)
        if (chosen < 0) return
        val edge = ui.dp(3f).toFloat()
        val cell = width / names.size.toFloat()
        // Drawn out along its way while it flies.
        val drawn = (abs(glide.speed) * 0.02f).coerceAtMost(0.08f) * cell
        paint.color = LIT
        val left = (cell * place + edge - drawn).coerceAtLeast(edge)
        val right = (cell * (place + 1) - edge + drawn).coerceAtMost(width - edge)
        canvas.drawRoundRect(left, edge, right, h - edge, h / 2 - edge, h / 2 - edge, paint)
    }
}

/** Does something once: a round button with its symbol, its name below. */
@SuppressLint("ViewConstructor")
class RoundButton(context: Context, private val ui: Ui, private val icon: Int, title: String, click: () -> Unit) : LinearLayout(context) {
    private val disc = ImageView(context)
    private val name = ui.label(title, D.SMALL, ui.p.TEXT)
    private var symbol = 0

    /** Asks whether it is meant: in the colour of a warning. */
    var warning = false
        set(value) {
            if (field == value) return
            field = value
            look()
        }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        disc.scaleType = ImageView.ScaleType.CENTER
        addView(disc, ui.lp(DISC, DISC))
        name.gravity = Gravity.CENTER
        name.maxLines = 2
        addView(name, ui.lp(Ui.MATCH, top = D.GAP))
        ui.action(this, click)
        Touch.lively(this, hover = 1.05f)
        look()
        show(icon, title)
    }

    /** [title] and symbol, which may tell what a click does now. */
    fun show(icon: Int, title: String) {
        name.say(title)
        contentDescription = title.replace('\n', ' ')
        if (symbol == icon) return
        symbol = icon
        disc.setImageDrawable(ui.glyph(icon, ui.p.TEXT, 24))
    }

    private fun look() {
        disc.background = if (warning) ui.rounded(WARNING, D.CAPSULE) else ui.pressable(ui.p.FILL, ui.p.FILL_PRESSED, D.CAPSULE)
        name.setTextColor(if (warning) ui.p.DANGER else ui.p.TEXT)
    }

    companion object {
        const val DISC = 56
        private const val WARNING = 0xFFD8443B.toInt()
    }
}

/** Has a state: a rounded square with a symbol, its name and a word for how it stands. */
@SuppressLint("ViewConstructor")
class StateTile(context: Context, private val ui: Ui, private val title: String, click: () -> Unit) : LinearLayout(context) {
    private val image = ImageView(context)
    private val name = ui.singleLine(ui.label(title, D.SMALL, bold = true))
    private val word = ui.singleLine(ui.label("", D.SMALL, Palette.TEXT_DIM_RAISED))
    private var symbol = 0
    private var on: Boolean? = null

    init {
        gravity = Gravity.CENTER_VERTICAL
        ui.pad(this, D.SPACE, 0)
        image.scaleType = ImageView.ScaleType.CENTER
        addView(image, ui.lp(26, 26))
        val words = ui.column()
        words.addView(name)
        words.addView(word, ui.lp(top = D.TINY))
        addView(words, ui.lp(0, Ui.WRAP, 1f, left = D.INSET))
        ui.action(this, click)
        Touch.lively(this, hover = 1.03f)
    }

    /** [lit]: it is switched on. */
    fun show(icon: Int, state: String, lit: Boolean = false) {
        word.say(state)
        contentDescription = "$title: $state"
        if (symbol == icon && on == lit) return
        symbol = icon
        on = lit
        isSelected = lit
        background = if (lit) ui.pressable(LIT, LIT_PRESSED, D.PLATE) else ui.pressable(ui.p.FILL, ui.p.FILL_PRESSED, D.PLATE)
        image.setImageDrawable(ui.glyph(icon, if (lit) ON_LIT else ui.p.TEXT, 24))
        name.setTextColor(if (lit) ON_LIT else ui.p.TEXT)
        word.setTextColor(if (lit) ON_LIT_DIM else Palette.TEXT_DIM_RAISED)
    }

    private companion object {
        const val ON_LIT_DIM = 0xFF44474F.toInt()
    }
}

/** Says why there is nothing to see, and offers what would change that. */
@SuppressLint("ViewConstructor")
class EmptyState(context: Context, ui: Ui) : LinearLayout(context) {
    private val image = ImageView(context)
    private val words = ui.label("", D.LEAD)
    private var run: () -> Unit = {}
    private val button = ui.button("", size = D.BODY) { run() }
    private val glyph: (Int) -> Unit = { image.setImageDrawable(ui.glyph(it, ui.p.TEXT_DIM, 40)) }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        clipChildren = false
        addView(image, ui.lp(40, 40))
        words.gravity = Gravity.CENTER
        words.standOut(ui)
        addView(words, ui.lp(top = D.SPACE))
        button.minimumHeight = ui.dp(D.ACTION)
        ui.pad(button, D.SECTION, 0)
        addView(button, ui.lp(top = D.GUTTER))
    }

    /** Without [action] there is no button: it will pass by itself. */
    fun show(icon: Int, text: String, action: String? = null, run: () -> Unit = {}) {
        glyph(icon)
        words.say(text)
        button.say(action.orEmpty())
        button.contentDescription = action
        button.show(action != null)
        this.run = run
    }
}
