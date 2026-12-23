package com.unrealvision.phone

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Canvas
import android.os.Build
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import com.unrealvision.R
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.GestureVelocity
import com.unrealvision.core.motion.Spring
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.GlassFrame
import com.unrealvision.ui.Motion
import com.unrealvision.ui.Ui
import kotlin.math.abs

/**
 * A pane of glass that comes up from the lower edge over a page and follows the finger: pulled down
 * or thrown it goes, pulled up it resists. One at a time lies on a [host]; what is behind it grows
 * dim and does not answer. It holds a [column] of rows, or a view of its own that scrolls.
 */
@SuppressLint("ViewConstructor")
class Sheet(private val ui: Ui, private val host: GlassFrame, private val title: String? = null) : FrameLayout(ui.context), Motion.Moving {
    val column: LinearLayout = ui.column()
    private val panel = Panel()
    private val inside = ui.column()

    /** How far below its place the panel is, in pixels. */
    private val low = Spring(0.0)
    private var target = 0.0
    private var held = false
    private var leaving = false

    /** Called once it has gone, or is certain to go: nothing in it answers any more. */
    var onLeave: (() -> Unit)? = null

    val isUp: Boolean get() = isAttachedToWindow && !leaving

    init {
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        panel.background = ui.floating(D.END.toFloat(), dense = true)
        panel.clipToOutline = true
        val handle = View(context)
        handle.background = ui.rounded(ui.p.TEXT_FAINT, D.CAPSULE)
        inside.addView(handle, ui.lp(36, 5, top = D.GAP, bottom = D.GAP).also { it.gravity = Gravity.CENTER_HORIZONTAL })
        if (title != null) {
            inside.addView(ui.label(title, D.HEAD, bold = true), ui.lp(Ui.MATCH, left = D.GUTTER, right = D.GUTTER, top = D.TINY, bottom = D.INSET))
            accessibilityPaneTitle = title
        }
        panel.addView(inside, LayoutParams(Ui.MATCH, Ui.WRAP))
        addView(panel, LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        setOnApplyWindowInsetsListener { _, insets ->
            settle(insets)
            insets
        }
        isFocusableInTouchMode = true
    }

    /** The back key goes by the sheet before it gets to the page, whatever on it has the focus. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_UP) leave()
        return true
    }

    /** Comes up. [own] takes the place of the [column] and scrolls by itself. */
    fun show(own: View? = null) {
        if (own != null) {
            inside.addView(own, ui.lp(Ui.MATCH, 0, 1f))
        } else {
            val scroll = ScrollView(context)
            scroll.isVerticalScrollBarEnabled = false
            scroll.isVerticalFadingEdgeEnabled = true
            scroll.setFadingEdgeLength(ui.dp(D.SECTION))
            scroll.addView(column, ViewGroup.LayoutParams(Ui.MATCH, Ui.WRAP))
            inside.addView(scroll, ui.lp(Ui.MATCH, Ui.WRAP, 1f))
        }
        panel.whole = own != null
        host.float(this, LayoutParams(Ui.MATCH, Ui.MATCH))
        host.rootWindowInsets?.let { settle(it) }
        panel.visibility = View.INVISIBLE
        requestFocus()
        catchBack()
        doOnLaidOut {
            panel.visibility = View.VISIBLE
            low.snap(if (Motion.still) 0.0 else way)
            apply()
            Motion.start(this)
        }
    }

    private fun doOnLaidOut(run: () -> Unit) {
        addOnLayoutChangeListener(object : OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                removeOnLayoutChangeListener(this)
                run()
            }
        })
    }

    fun leave() {
        if (leaving) return
        leaving = true
        freeBack()
        onLeave?.invoke()
        if (Motion.still || !isLaidOut) {
            host.removeView(this)
            return
        }
        target = way
        Motion.start(this)
    }

    /** Gone at once, with whatever it lies on. */
    fun drop() {
        if (!isAttachedToWindow) return
        if (!leaving) {
            leaving = true
            freeBack()
            onLeave?.invoke()
        }
        host.removeView(this)
    }

    /** All the way down: out of sight. */
    private val way: Double get() = (height - panel.top).toDouble().coerceAtLeast(1.0)

    override fun step(dt: Double): Boolean {
        if (held) return false
        low.step(target, dt, if (leaving) 0.32 else Feel.PLACE.response, if (leaving) 1.0 else Feel.PLACE.damping)
        val gone = leaving && low.value > way - 2
        val rests = low.rests(target, 0.4) || gone || !isAttachedToWindow
        if (rests && !leaving) low.snap(target)
        apply()
        if (rests && leaving) post { host.removeView(this) }
        return !rests
    }

    private fun apply() {
        panel.translationY = low.value.toFloat()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val there = if (panel.visibility != View.VISIBLE) 0.0 else (1 - low.value / way).coerceIn(0.0, 1.0)
        canvas.drawColor(((SCRIM * there).toInt() shl 24))
    }

    private fun settle(insets: WindowInsets) {
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
        val edge = ui.dp(D.GAP)
        // Even a tall one leaves the head of the page alone, where there is room for that.
        setPadding(bars.left + edge, bars.top + ui.dp(if (ui.short) D.GAP else HEAD), bars.right + edge, bars.bottom + edge)
    }

    /** Beside the panel: a tap there lets go of it. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) leave()
        return true
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = if (leaving) true else super.dispatchTouchEvent(event)

    // ------------------------------------------------------------ the finger

    @SuppressLint("ViewConstructor")
    private inner class Panel : FrameLayout(ui.context) {
        /** Takes all the height there is. */
        var whole = false
        private val slop = ViewConfiguration.get(context).scaledTouchSlop
        private val speed = GestureVelocity()
        private var startX = 0f
        private var startY = 0f
        private var from = 0.0

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec).coerceAtMost(ui.dp(WIDEST))
            val height = MeasureSpec.getSize(heightMeasureSpec)
            super.onMeasure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, if (whole) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST),
            )
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> begin(event)
                MotionEvent.ACTION_MOVE -> {
                    val dy = event.rawY - startY
                    if (dy > slop && dy > abs(event.rawX - startX) && !scrolls(this, event)) {
                        grab(event)
                        return true
                    }
                }
            }
            return false
        }

        /** Something under the finger has more to show above, and wants the movement for itself. */
        private fun scrolls(group: ViewGroup, event: MotionEvent): Boolean {
            for (i in 0 until group.childCount) {
                val child = group.getChildAt(i)
                child.getLocationOnScreen(spot)
                val under = event.rawY >= spot[1] && event.rawY < spot[1] + child.height
                if (!under || !child.isShown) continue
                if (child.canScrollVertically(-1)) return true
                if (child is ViewGroup && scrolls(child, event)) return true
            }
            return false
        }

        private val spot = IntArray(2)

        private fun begin(event: MotionEvent) {
            startX = event.rawX
            startY = event.rawY
            speed.reset()
            speed.add(event.eventTime, startY.toDouble())
        }

        private fun grab(event: MotionEvent) {
            held = true
            startY = event.rawY
            from = low.value
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> begin(event)
                MotionEvent.ACTION_MOVE -> {
                    speed.add(event.eventTime, event.rawY.toDouble())
                    if (!held && abs(event.rawY - startY) > slop) grab(event)
                    if (held) {
                        val to = from + event.rawY - startY
                        low.snap(if (to >= 0) to else GestureVelocity.rubber(to, ui.dp(D.END).toDouble()))
                        apply()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (held) {
                    held = false
                    val thrown = speed.velocity(event.eventTime)
                    low.velocity = thrown
                    val end = low.value + GestureVelocity.glide(thrown)
                    if (event.actionMasked == MotionEvent.ACTION_UP && end > panel.height * 0.45) leave() else Motion.start(this@Sheet)
                }
            }
            return true
        }
    }

    // ------------------------------------------------------------ the back gesture

    private var catcher: OnBackInvokedCallback? = null

    private fun catchBack() {
        if (Build.VERSION.SDK_INT < 33) return
        val made: OnBackInvokedCallback = if (Build.VERSION.SDK_INT >= 34) Led() else OnBackInvokedCallback { leave() }
        catcher = made
        (context as? Activity)?.onBackInvokedDispatcher?.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, made)
    }

    private fun freeBack() {
        if (Build.VERSION.SDK_INT < 33) return
        catcher?.let { (context as? Activity)?.onBackInvokedDispatcher?.unregisterOnBackInvokedCallback(it) }
        catcher = null
    }

    @RequiresApi(34)
    private inner class Led : OnBackAnimationCallback {
        override fun onBackProgressed(event: BackEvent) {
            low.snap(way * 0.22 * event.progress)
            apply()
        }

        override fun onBackCancelled() = Motion.start(this@Sheet)

        override fun onBackInvoked() = leave()
    }

    // ------------------------------------------------------------ what is usually on it

    /** A row to press; the sheet goes when it is. Without an [icon] (0) its place stays empty. The one that is [chosen] is lit. */
    fun row(icon: Int, title: String, value: String = "", danger: Boolean = false, chosen: Boolean = false, stays: Boolean = false, run: () -> Unit): View {
        val row = ui.row()
        ui.pad(row, D.INSET, D.TINY)
        val sign = ImageView(context)
        if (icon != 0) sign.setImageDrawable(ui.glyph(icon, if (danger) ui.p.DANGER else if (chosen) ui.p.ACCENT else ui.p.TEXT, 22))
        row.addView(sign, ui.lp(28, 28))
        val name = ui.label(title, D.LEAD, if (danger) ui.p.DANGER else ui.p.TEXT)
        if (value.isEmpty()) {
            row.addView(name, ui.lp(0, Ui.WRAP, 1f, left = D.SPACE, right = D.INSET))
        } else {
            // Where both do not fit into one line it is the value that takes a second.
            row.addView(name, ui.lp(left = D.SPACE, right = D.INSET))
            row.addView(ui.label(value, D.SMALL, ui.p.TEXT_DIM).also { it.gravity = Gravity.END }, ui.lp(0, Ui.WRAP, 1f))
        }
        row.contentDescription = if (value.isEmpty()) title else "$title. $value"
        row.background = ui.pressable(if (chosen) (ui.p.ACCENT and 0xFFFFFF) or (0x2E shl 24) else 0, ui.p.FILL_PRESSED, ROUND)
        row.isSelected = chosen
        ui.action(row) {
            if (!stays) leave()
            run()
        }
        row.minimumHeight = ui.dp(ROW)
        column.addView(row, ui.lp(Ui.MATCH, left = D.GAP, right = D.GAP))
        return row
    }

    fun words(text: String, bottom: Int = D.GUTTER) =
        column.addView(ui.label(text, D.LEAD, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, left = D.GUTTER, right = D.GUTTER, bottom = bottom))

    /** A button across the sheet; the first one is what the sheet is for. */
    fun button(title: String, accent: Boolean, danger: Boolean = false, stays: Boolean = false, run: () -> Unit): View {
        val button = ui.button(title, accent, D.LEAD) {
            if (!stays) leave()
            run()
        }
        if (danger) button.setTextColor(ui.p.DANGER)
        button.minimumHeight = ui.dp(BUTTON)
        column.addView(button, ui.lp(Ui.MATCH, left = D.GUTTER, right = D.GUTTER, bottom = D.INSET))
        return button
    }

    /** A last bit of air under the buttons, as wide as the one beside them. */
    fun end() = column.addView(View(context), ui.lp(Ui.MATCH, D.GAP))

    companion object {
        const val ROW = 56
        const val BUTTON = 52
        private const val HEAD = 56

        /** A row's corners: the sheet's, less the way to its edge. */
        const val ROUND = 24f
        private const val WIDEST = 480
        private const val SCRIM = 0x5C

        /** A question with its answers, or something to be told. */
        fun ask(ui: Ui, host: GlassFrame, title: String, text: String, yes: String, no: String? = "Отмена", danger: Boolean = false, run: () -> Unit): Sheet {
            val sheet = Sheet(ui, host, title)
            sheet.words(text)
            sheet.button(yes, accent = !danger, danger = danger, run = run)
            if (no != null) sheet.button(no, accent = false) {}
            sheet.end()
            sheet.show()
            return sheet
        }

        /**
         * Asks for something to be typed. [run] gets it and says whether it will do; until then the
         * sheet stays.
         */
        fun input(ui: Ui, host: GlassFrame, title: String, text: String, hint: String, type: Int, yes: String, run: (String) -> Boolean): Sheet {
            val sheet = Sheet(ui, host, title)
            sheet.words(text, bottom = D.SPACE)
            val field = ui.field(hint)
            field.inputType = type
            sheet.column.addView(field, ui.lp(Ui.MATCH, left = D.GUTTER, right = D.GUTTER, bottom = D.SPACE))
            fun done() {
                if (run(field.text.toString().trim())) sheet.leave()
            }
            field.setOnEditorActionListener { _, _, _ ->
                done()
                true
            }
            sheet.button(yes, accent = true, stays = true) { done() }
            sheet.end()
            sheet.show()
            field.post {
                field.requestFocus()
                field.windowInsetsController?.show(WindowInsets.Type.ime())
            }
            return sheet
        }
    }
}

/** The arrow of a row that leads on. */
fun Ui.onward(): ImageView = ImageView(context).also { it.setImageDrawable(glyph(R.drawable.uv_forward, p.TEXT_FAINT, 14)) }
