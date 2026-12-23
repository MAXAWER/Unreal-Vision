package com.unrealvision.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.session.VisionSession

/** One set of primitives, with independent metrics for the phone and the optical viewport. */
class Ui(val context: Context, val density: Float, val phone: Boolean = false, scheme: Scheme? = null) {
    init {
        Fonts.init(context)
    }

    val p = scheme ?: if (phone) Palette.phone(context.resources.configuration) else Palette.glass
    private val config = context.resources.configuration
    val compact = phone && (config.screenWidthDp < Design.NARROW || config.fontScale > 1.25f)
    val landscape = phone && (config.screenWidthDp >= Design.WIDE ||
        (config.screenHeightDp < Design.LOW && config.screenWidthDp > config.screenHeightDp))
    val short = phone && config.screenHeightDp < Design.LOW

    /** The levels of type: of a page, of a part of it, of a row, and of the word beside or below it. */
    val titleSize = if (phone) Design.TITLE else 28f
    val headSize = if (phone) Design.HEAD else 20f
    val rowSize = Design.LEAD
    val noteSize = if (phone) Design.CAPTION else Design.SMALL

    /** The least height of anything to be hit: a finger is surer than a pointer in the air. */
    val target = if (phone) 48 else 52

    fun dp(value: Float): Int = (value * density + 0.5f).toInt()
    fun dp(value: Int): Int = dp(value.toFloat())
    fun sp(value: Float): Float = if (phone) TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, value, context.resources.displayMetrics,
    ) else value * density

    fun label(text: CharSequence, size: Float = Design.BODY, color: Int = p.TEXT, bold: Boolean = false): TextView {
        val view = TextView(context)
        view.text = text
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp(size))
        view.setTextColor(color)
        view.includeFontPadding = false
        view.setLineSpacing(0f, if (size < Design.HEAD) 1.16f else 1.05f)
        view.typeface = Fonts.get(if (!bold) 400 else if (size >= Design.HEAD) 700 else 600, size)
        // Inter is drawn for these sizes with its letters set a little tighter than by default.
        view.letterSpacing = when {
            size >= Design.TITLE -> -0.012f
            size >= Design.HEAD -> -0.012f
            size >= Design.BODY -> -0.011f
            else -> 0f
        }
        if (size >= Design.HEAD) view.isAccessibilityHeading = true
        return view
    }

    fun singleLine(view: TextView): TextView = view.apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    fun rounded(color: Int, radius: Float = Design.CONTROL, stroke: Int = 0, strokeWidth: Float = Design.HAIR) =
        GradientDrawable().also { drawable ->
            drawable.setColor(color)
            drawable.cornerRadius = radius * density
            if (stroke != 0) drawable.setStroke(dp(strokeWidth).coerceAtLeast(1), stroke)
        }

    fun pressable(normal: Int, pressed: Int, radius: Float = Design.CONTROL, stroke: Int = 0): Drawable {
        val states = StateListDrawable()
        states.setEnterFadeDuration(0)
        states.setExitFadeDuration(180)
        states.addState(intArrayOf(android.R.attr.state_pressed), rounded(pressed, radius))
        states.addState(intArrayOf(android.R.attr.state_hovered), rounded(if (normal == p.KEY) p.KEY else pressed, radius))
        states.addState(intArrayOf(), rounded(normal, radius, stroke))
        return states
    }

    /** A pane of glass (on the phone: a card). */
    fun glass(radius: Float = Design.PLATE, body: Float = 1f): Drawable =
        if (phone) SoftCard(radius * density, density.coerceAtLeast(1f), p === Palette.day) else Glass(radius * density, density.coerceAtLeast(1f), body)

    /** What rows and pictures lie on: a pane on the phone, a brighter patch of the panel on the glasses. */
    fun card(radius: Float = Design.PLATE): Drawable = if (phone) glass(radius) else rounded(p.CARD, radius)

    /**
     * Glass over a page of the phone, in a [GlassFrame]; where nothing can be blurred, nearly solid.
     * [dense] for a pane with text to read on it, whatever lies behind.
     */
    fun floating(radius: Float = Design.PLATE, dense: Boolean = false): Drawable {
        if (!phone) return glass(radius)
        val day = p === Palette.day
        return Glass(
            radius * density, density.coerceAtLeast(1f), tint = if (day) 0xFFF6F6F9.toInt() else 0xFF1B1C1F.toInt(),
            ground = when {
                dense -> if (day) 0xDEFFFFFF.toInt() else 0xC2141519.toInt()
                else -> if (day) 0x99FFFFFF.toInt() else 0x5C141519
            },
        )
    }

    fun feedback(v: View) {
        if (phone && VisionSession.prefs.haptics) v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    fun action(v: View, click: () -> Unit) {
        v.isFocusable = true
        v.minimumWidth = dp(Design.HIT)
        // What was made higher on purpose stays so.
        v.minimumHeight = maxOf(v.minimumHeight, dp(Design.HIT))
        v.setOnClickListener { feedback(it); click() }
        v.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = Button::class.java.name
            }
        }
    }

    fun button(text: CharSequence, accent: Boolean = false, size: Float = Design.BODY, onClick: () -> Unit): TextView {
        val view = label(text, size, if (accent) p.INK else if (phone) p.ACCENT else p.TEXT, bold = true)
        view.gravity = Gravity.CENTER
        pad(view, Design.SPACE, Design.GAP)
        action(view, onClick)
        view.background = if (accent) pressable(p.KEY, p.DOWN, Design.CAPSULE) else pressable(p.FILL, p.FILL_PRESSED, Design.CAPSULE)
        if (accent) view.minimumHeight = dp(Design.ACTION)
        Touch.lively(view, hover = 1.03f)
        return view
    }

    /** The symbol [id], [size] high, whatever the display's own density says. */
    fun glyph(id: Int, color: Int = p.TEXT, size: Int = Design.ICON): Drawable =
        Sized(requireNotNull(context.getDrawable(id)).mutate(), dp(size)).apply { setTint(color) }

    private class Sized(inner: Drawable, private val side: Int) : android.graphics.drawable.DrawableWrapper(inner) {
        init {
            setBounds(0, 0, side, side)
        }

        override fun getIntrinsicWidth() = side
        override fun getIntrinsicHeight() = side
    }

    fun icon(id: Int, title: String, color: Int = p.TEXT, run: () -> Unit): android.widget.ImageButton =
        android.widget.ImageButton(context).also { button ->
            button.background = pressable(p.FILL, p.FILL_PRESSED, Design.CAPSULE)
            button.setImageDrawable(glyph(id, color))
            Touch.lively(button)
            button.scaleType = android.widget.ImageView.ScaleType.CENTER
            button.setPadding(0, 0, 0, 0)
            button.contentDescription = title
            button.tooltipText = title
            action(button, run)
        }

    /** The coloured square a topic is known by. */
    fun badge(icon: Int, tint: Int): android.widget.ImageView = android.widget.ImageView(context).also {
        it.scaleType = android.widget.ImageView.ScaleType.CENTER
        it.background = rounded(tint, 8f)
        it.setImageDrawable(glyph(icon, Palette.WHITE, 18))
    }

    /** The symbol of a topic, in the accent on a soft patch of it. */
    fun emblem(icon: Int): android.widget.ImageView = android.widget.ImageView(context).also {
        it.scaleType = android.widget.ImageView.ScaleType.CENTER
        it.background = rounded((p.ACCENT and 0xFFFFFF) or 0x24000000, 12f)
        it.setImageDrawable(glyph(icon, p.ACCENT, 20))
    }

    fun chip(text: CharSequence, selected: Boolean, size: Float = Design.SMALL, onClick: () -> Unit): TextView {
        val view = label(text, size, bold = true)
        view.gravity = Gravity.CENTER
        pad(view, Design.INSET, Design.GAP)
        action(view, onClick)
        setChipSelected(view, selected)
        return view
    }

    fun setChipSelected(view: TextView, selected: Boolean) {
        if (view.tag == selected && view.isSelected == selected) return
        view.tag = selected
        val animate = selected && view.isShown && view.isLaidOut && ValueAnimator.areAnimatorsEnabled()
        view.isSelected = selected
        view.background = if (selected) pressable(p.KEY, p.DOWN, Design.CAPSULE) else pressable(p.FILL, p.FILL_PRESSED, Design.CAPSULE)
        view.setTextColor(if (selected) p.INK else p.TEXT)
        if (animate) {
            view.scaleX = 0.95f
            view.scaleY = 0.95f
            view.animate().scaleX(1f).scaleY(1f).setDuration(Design.SETTLE).setInterpolator(Design.settle).start()
        }
    }

    /** Navigation uses a baseline. Solid keys are reserved for control values. */
    fun selectTab(view: TextView, selected: Boolean) {
        val state = if (selected) 1 else 0
        if (view.tag == state) return
        view.tag = state
        view.isSelected = selected
        view.setTextColor(if (selected) p.TEXT else p.TEXT_DIM)
        view.background = pressable(if (selected) p.FILL_PRESSED else 0, p.FILL_PRESSED, Design.CAPSULE)
    }

    fun field(hint: String): EditText = EditText(context).also {
        it.hint = hint
        it.minimumHeight = dp(Design.ACTION)
        it.setTextColor(p.TEXT)
        it.setHintTextColor(p.TEXT_DIM)
        it.setTextSize(TypedValue.COMPLEX_UNIT_PX, sp(Design.LEAD))
        it.typeface = Fonts.get(400, Design.LEAD)
        it.background = rounded(p.FILL, Design.CONTROL)
        pad(it, Design.SPACE, Design.INSET)
    }

    fun reveal(view: View) {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        view.animate().cancel()
        view.alpha = 0.5f
        view.translationY = dp(Design.GAP).toFloat()
        view.animate().alpha(1f).translationY(0f).setDuration(Design.REVEAL).setInterpolator(Design.easing).start()
    }

    fun pad(v: View, horizontal: Int, vertical: Int = horizontal) =
        v.setPadding(dp(horizontal), dp(vertical), dp(horizontal), dp(vertical))

    fun row(gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout = LinearLayout(context).also {
        it.orientation = LinearLayout.HORIZONTAL
        it.gravity = gravity
    }
    fun column(): LinearLayout = LinearLayout(context).also { it.orientation = LinearLayout.VERTICAL }

    fun rail(content: View): HorizontalScrollView = HorizontalScrollView(context).apply {
        isHorizontalScrollBarEnabled = true
        isFillViewport = true
        addView(content)
    }

    fun rule() = View(context).also { it.setBackgroundColor(p.STROKE) }

    fun switchRow(title: String, initial: Boolean, change: (Boolean) -> Unit): LinearLayout {
        val group = row()
        val toggle = Toggle(this, initial, change)
        toggle.contentDescription = title
        group.addView(label(title, Design.BODY), lp(0, WRAP, 1f, right = Design.INSET))
        group.addView(toggle)
        return group
    }

    @Suppress("UNUSED_PARAMETER")
    fun heading(title: String, index: Int): LinearLayout = row().apply {
        addView(label(title, Design.HEAD, bold = true), lp(0, WRAP, 1f))
    }

    fun header(title: String, done: () -> Unit): LinearLayout = row().apply {
        addView(label(title, if (compact || title.length > 14) Design.HEAD else Design.TITLE, bold = true), lp(0, WRAP, 1f))
        val close = label("Готово", Design.LEAD, p.ACCENT, bold = true)
        close.gravity = Gravity.CENTER_VERTICAL or Gravity.END
        action(close, done)
        addView(close, lp(left = Design.GAP))
    }

    fun flow(maxColumns: Int = Int.MAX_VALUE, equal: Boolean = false) =
        OptionFlow(context, dp(Design.TINY), maxColumns, equal)
    fun lp(width: Int = WRAP, height: Int = WRAP, weight: Float = 0f, left: Int = 0, top: Int = 0,
           right: Int = 0, bottom: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(size(width), size(height), weight).also { it.setMargins(dp(left), dp(top), dp(right), dp(bottom)) }
    private fun size(value: Int): Int = if (value < 0) value else dp(value)

    /** Only the container owns the insets. The compositor has a separate, untouched window. */
    @Suppress("DEPRECATION")
    fun install(activity: Activity, content: View, limit: Int = Design.READING) {
        val window = activity.window
        window.setDecorFitsSystemWindows(false)
        val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        val container = FrameLayout(context)
        container.setBackgroundColor(p.PANEL)
        container.addView(content, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER_HORIZONTAL))
        container.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        container.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val desired = (v.width - v.paddingLeft - v.paddingRight).coerceIn(1, dp(limit))
            if (content.layoutParams.width != desired) {
                content.layoutParams = content.layoutParams.apply { width = desired }
            }
        }
        activity.setContentView(container)
        window.insetsController?.setSystemBarsAppearance(if (p === Palette.day) mask else 0, mask)
        container.requestApplyInsets()
    }

    companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        fun forPhone(context: Context): Ui = Ui(context, context.resources.displayMetrics.density, true)

        /** For the remote, which lies in dark surroundings: light on black, whatever the phone's theme. */
        fun forRemote(context: Context): Ui = Ui(context, context.resources.displayMetrics.density, true, Palette.night)
        fun forGlasses(context: Context, viewportHeight: Int, userScale: Float): Ui =
            Ui(context, (viewportHeight / 600f).coerceAtLeast(0.75f) * userScale)
    }
}

/** Intrinsic chip widths, wrapped at the actual available width, including split-screen. */
class OptionFlow(context: Context, private val gap: Int, private val maxColumns: Int, private val equal: Boolean) : ViewGroup(context) {
    private var positions = IntArray(0)
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
        if (positions.size < childCount * 2) positions = IntArray(childCount * 2)
        var x = 0
        var y = 0
        var rowHeight = 0
        var col = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == GONE) continue
            val cell = if (equal) ((width - (maxColumns - 1) * gap) / maxColumns).coerceAtLeast(1) else width
            val mode = if (equal) MeasureSpec.EXACTLY else MeasureSpec.AT_MOST
            v.measure(MeasureSpec.makeMeasureSpec(cell, mode), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && (x + v.measuredWidth > width || col >= maxColumns)) {
                x = 0
                col = 0
                y += rowHeight + gap
                rowHeight = 0
            }
            positions[i * 2] = x
            positions[i * 2 + 1] = y
            x += v.measuredWidth + gap
            rowHeight = maxOf(rowHeight, v.measuredHeight)
            col++
        }
        setMeasuredDimension(width, resolveSize(y + rowHeight, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == GONE) continue
            val x = positions[i * 2]
            val y = positions[i * 2 + 1]
            val endOfRow = if (equal) (i / maxColumns + 1) * maxColumns else childCount
            val bottom = when {
                !equal -> y + v.measuredHeight
                endOfRow < childCount -> positions[endOfRow * 2 + 1] - gap
                else -> measuredHeight
            }
            v.layout(x, y, x + v.measuredWidth, bottom)
        }
    }
}
