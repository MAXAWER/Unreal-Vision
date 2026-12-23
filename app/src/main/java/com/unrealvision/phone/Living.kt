package com.unrealvision.phone

import android.annotation.SuppressLint
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.R
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.Spring
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Motion
import com.unrealvision.ui.Squish
import com.unrealvision.ui.Ui

/**
 * Lets [view] say something else: what it said fades out, the change is made while nothing is to be
 * seen, and the new fades in. Asked again meanwhile, only the last change is made.
 */
class Swap(private val view: View) : Motion.Moving {
    private val seen = Spring(1.0)
    private var next: (() -> Unit)? = null
    private var said: Any? = null

    /** Makes [change], unless [what] is what was shown last. */
    fun to(what: Any?, change: () -> Unit) {
        if (what == said) return
        val first = said == null
        said = what
        if (first || Motion.still || !view.isShown || !view.isLaidOut) {
            next = null
            seen.snap(1.0)
            view.alpha = 1f
            change()
            return
        }
        next = change
        Motion.start(this)
    }

    override fun step(dt: Double): Boolean {
        val change = next
        seen.step(if (change != null) 0.0 else 1.0, dt, if (change != null) OUT else Feel.FADE.response)
        if (change != null && (seen.value < GONE || !view.isAttachedToWindow)) {
            next = null
            change()
        }
        val rests = next == null && (seen.rests(1.0, 0.004) || !view.isAttachedToWindow)
        if (rests) seen.snap(1.0)
        view.alpha = seen.value.toFloat().coerceIn(0f, 1f)
        return !rests
    }

    private companion object {
        const val OUT = 0.16
        const val GONE = 0.08
    }
}

/** Sets a text by way of a [Swap]. */
fun Swap.text(view: TextView, text: CharSequence) = to(text.toString()) { view.text = text }

/**
 * A column whose things glide to their new places when one of them comes, goes or grows, and never
 * jump. What is new rises a little and fades in.
 */
@SuppressLint("ViewConstructor")
open class Settling(private val ui: Ui) : LinearLayout(ui.context), Motion.Moving {
    private class Place(var top: Int) {
        val shift = Spring(0.0)
        val seen = Spring(1.0)
    }

    private val places = HashMap<View, Place>()
    private var laidOut = false

    init {
        orientation = VERTICAL
        clipChildren = false
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val glides = laidOut && isShown && !Motion.still
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) {
                places.remove(child)
                continue
            }
            val place = places[child]
            if (place == null) {
                val fresh = Place(child.top)
                places[child] = fresh
                if (glides) {
                    fresh.shift.snap(ui.dp(D.SPACE).toDouble())
                    // Below nothing: what was there before has time to go first, and to make room.
                    fresh.seen.snap(-3.0)
                }
            } else if (place.top != child.top) {
                if (glides) place.shift.value += (place.top - child.top) else place.shift.snap(0.0)
                place.top = child.top
            }
        }
        laidOut = true
        apply()
        if (glides) Motion.start(this)
    }

    override fun step(dt: Double): Boolean {
        var moving = false
        for (place in places.values) {
            place.shift.step(0.0, dt, Feel.PLACE.response, Feel.PLACE.damping)
            place.seen.step(1.0, dt, Feel.FADE.response)
            if (!place.shift.rests(0.0, 0.3) || !place.seen.rests(1.0, 0.004)) moving = true
        }
        if (!isAttachedToWindow) moving = false
        if (!moving) for (place in places.values) {
            place.shift.snap(0.0)
            place.seen.snap(1.0)
        }
        apply()
        return moving
    }

    private fun apply() {
        for ((child, place) in places) {
            child.translationY = place.shift.value.toFloat()
            child.transitionAlpha = place.seen.value.toFloat().coerceIn(0f, 1f)
        }
    }

    override fun onViewRemoved(child: View) {
        super.onViewRemoved(child)
        places.remove(child)
    }
}

/**
 * Something for those who want to know: a row with its [title] that opens under the finger and shows
 * [content]. What lies below makes room on a spring.
 */
@SuppressLint("ViewConstructor")
class Fold(private val ui: Ui, title: String, private val content: View) : LinearLayout(ui.context), Motion.Moving {
    private val arrow = ImageView(ui.context)
    private val room = Room(ui)
    private val open = Spring(0.0)

    var isOpen = false
        private set

    init {
        orientation = VERTICAL
        val head = ui.row()
        ui.pad(head, D.SPACE, 0)
        head.addView(ui.label(title, D.LEAD), ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
        arrow.setImageDrawable(ui.glyph(R.drawable.uv_down, ui.p.TEXT_FAINT, 16))
        head.addView(arrow)
        head.contentDescription = title
        ui.action(head) { show(!isOpen) }
        head.minimumHeight = ui.dp(ROW)
        head.background = ui.pressable(0, ui.p.FILL, 0f)
        addView(head, ui.lp(Ui.MATCH))
        room.addView(content, ViewGroup.LayoutParams(Ui.MATCH, Ui.WRAP))
        addView(room, ui.lp(Ui.MATCH))
        head.stateDescription = STATES[0]
    }

    fun show(on: Boolean, animate: Boolean = true) {
        if (isOpen == on) return
        isOpen = on
        getChildAt(0).stateDescription = STATES[if (on) 1 else 0]
        if (Motion.still || !animate || !isLaidOut) {
            open.snap(if (on) 1.0 else 0.0)
            apply()
        } else {
            Motion.start(this)
        }
    }

    override fun step(dt: Double): Boolean {
        val target = if (isOpen) 1.0 else 0.0
        open.step(target, dt, Feel.PLACE.response, 0.95)
        val rests = open.rests(target, 0.001) || !isAttachedToWindow
        if (rests) open.snap(target)
        apply()
        return !rests
    }

    private fun apply() {
        val now = open.value.toFloat()
        room.part = now.coerceIn(0f, 1.05f)
        content.alpha = (now * 1.6f - 0.6f).coerceIn(0f, 1f)
        arrow.rotation = 180 * now
    }

    /** Shows the upper [part] of what is in it. */
    private class Room(ui: Ui) : ViewGroup(ui.context) {
        var part = 0f
            set(value) {
                if (field == value) return
                field = value
                requestLayout()
            }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            val child = getChildAt(0)
            // Closed there is nothing in it to be found with a keyboard or a screen reader either.
            child.visibility = if (part > 0f) VISIBLE else INVISIBLE
            child.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(width, (child.measuredHeight * part).toInt())
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) =
            getChildAt(0).let { it.layout(0, 0, it.measuredWidth, it.measuredHeight) }
    }

    private companion object {
        const val ROW = 56
        val STATES = arrayOf("Свёрнуто", "Развёрнуто")
    }
}

/** Makes a card give under the finger; the wider it is, the less. */
fun give(view: View): Squish = Squish(view, 1.0, 0.975).also { it.follow() }

/** The symbol of a thing in the accent, on a soft square of the same. */
fun Ui.mark(icon: Int, side: Int = 40): ImageView = ImageView(context).also {
    it.scaleType = ImageView.ScaleType.CENTER
    it.background = rounded((p.ACCENT and 0xFFFFFF) or 0x22000000, side * 0.3f)
    it.setImageDrawable(glyph(icon, p.ACCENT, side * 11 / 20))
    it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}
