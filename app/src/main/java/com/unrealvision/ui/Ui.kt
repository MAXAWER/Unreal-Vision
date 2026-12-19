package com.unrealvision.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/** Colours shared by the phone and the glasses. Pure black is "off" (see-through) on the glasses. */
object Palette {
    const val BLACK = 0xFF000000.toInt()
    const val PANEL = 0xFF15181D.toInt()
    const val CARD = 0xFF20252C.toInt()
    const val CARD_PRESSED = 0xFF323A45.toInt()
    const val STROKE = 0xFF39414D.toInt()
    const val ACCENT = 0xFF4C8DFF.toInt()
    const val ACCENT_PRESSED = 0xFF2F6FE0.toInt()
    const val TEXT = 0xFFF1F3F5.toInt()
    const val TEXT_DIM = 0xFFA3ABB5.toInt()
    const val OK = 0xFF3DBE7B.toInt()
    const val WARN = 0xFFF2B33D.toInt()
    const val DANGER = 0xFFEF5A5F.toInt()
}

/**
 * A tiny view toolkit with an explicit density, so the same screens can be built for the phone
 * (its real density) and for the glasses (a density derived from the picture size, independent of
 * whatever density Android assigned to the external display).
 */
class Ui(val context: Context, val density: Float) {

    fun dp(value: Float): Int = (value * density + 0.5f).toInt()

    fun dp(value: Int): Int = dp(value.toFloat())

    fun label(
        text: CharSequence,
        size: Float = 15f,
        color: Int = Palette.TEXT,
        bold: Boolean = false,
    ): TextView {
        val view = TextView(context)
        view.text = text
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * density)
        view.setTextColor(color)
        view.includeFontPadding = false
        if (bold) view.typeface = Typeface.DEFAULT_BOLD
        return view
    }

    fun singleLine(view: TextView): TextView {
        view.maxLines = 1
        view.ellipsize = TextUtils.TruncateAt.END
        return view
    }

    fun rounded(color: Int, radius: Float = 12f, stroke: Int = 0, strokeWidth: Float = 1.5f): GradientDrawable {
        val drawable = GradientDrawable()
        drawable.setColor(color)
        drawable.cornerRadius = radius * density
        if (stroke != 0) drawable.setStroke(dp(strokeWidth).coerceAtLeast(1), stroke)
        return drawable
    }

    fun pressable(normal: Int, pressed: Int, radius: Float = 12f, stroke: Int = 0): Drawable {
        val states = StateListDrawable()
        states.addState(intArrayOf(android.R.attr.state_pressed), rounded(pressed, radius, stroke))
        states.addState(intArrayOf(), rounded(normal, radius, stroke))
        return states
    }

    /** A text button. [accent] makes it the primary action of its group. */
    fun button(text: CharSequence, accent: Boolean = false, size: Float = 15f, onClick: () -> Unit): TextView {
        val view = label(text, size, Palette.TEXT, bold = accent)
        view.gravity = Gravity.CENTER
        view.setPadding(dp(16), dp(11), dp(16), dp(11))
        view.background = if (accent) {
            pressable(Palette.ACCENT, Palette.ACCENT_PRESSED)
        } else {
            pressable(Palette.CARD, Palette.CARD_PRESSED, stroke = Palette.STROKE)
        }
        view.isClickable = true
        view.setOnClickListener { onClick() }
        return view
    }

    /** A selectable pill. Call [setChipSelected] to change its state later. */
    fun chip(text: CharSequence, selected: Boolean, size: Float = 14f, onClick: () -> Unit): TextView {
        val view = label(text, size)
        view.gravity = Gravity.CENTER
        view.setPadding(dp(14), dp(9), dp(14), dp(9))
        view.isClickable = true
        view.setOnClickListener { onClick() }
        setChipSelected(view, selected)
        return view
    }

    fun setChipSelected(view: TextView, selected: Boolean) {
        view.background = if (selected) {
            pressable(Palette.ACCENT, Palette.ACCENT_PRESSED, 100f)
        } else {
            pressable(Palette.CARD, Palette.CARD_PRESSED, 100f, Palette.STROKE)
        }
        view.setTextColor(if (selected) Palette.TEXT else Palette.TEXT_DIM)
        view.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    fun row(gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout {
        val layout = LinearLayout(context)
        layout.orientation = LinearLayout.HORIZONTAL
        layout.gravity = gravity
        return layout
    }

    fun column(): LinearLayout {
        val layout = LinearLayout(context)
        layout.orientation = LinearLayout.VERTICAL
        return layout
    }

    fun space(width: Int = 0, height: Int = 0): View {
        val view = View(context)
        view.layoutParams = LinearLayout.LayoutParams(dp(width), dp(height))
        return view
    }

    /** Layout params for a LinearLayout child; sizes other than MATCH/WRAP are in dp. */
    fun lp(
        width: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
        height: Int = ViewGroup.LayoutParams.WRAP_CONTENT,
        weight: Float = 0f,
        left: Int = 0,
        top: Int = 0,
        right: Int = 0,
        bottom: Int = 0,
    ): LinearLayout.LayoutParams {
        val params = LinearLayout.LayoutParams(size(width), size(height), weight)
        params.setMargins(dp(left), dp(top), dp(right), dp(bottom))
        return params
    }

    private fun size(value: Int): Int = if (value < 0) value else dp(value)

    companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

        fun forPhone(context: Context): Ui = Ui(context, context.resources.displayMetrics.density)

        /**
         * For the glasses: sized so a 1080 line picture feels like a comfortable desktop, scaled by
         * the user's interface size setting.
         */
        fun forGlasses(context: Context, viewportHeight: Int, userScale: Float): Ui =
            Ui(context, (viewportHeight / 600f).coerceAtLeast(0.75f) * userScale)
    }
}
