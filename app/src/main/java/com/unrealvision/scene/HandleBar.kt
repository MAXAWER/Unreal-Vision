package com.unrealvision.scene

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui
import kotlin.math.hypot

/** What a window or a screen is held by while it is moved or pulled larger. */
enum class Grip { MOVE, LEFT, RIGHT, TOP, BOTTOM, CORNER, LEFT_CORNER }

/**
 * Takes hold of something while the pointer's button is down. The desktop then moves it with the
 * pointer, frame by frame; here only the beginning, the end and a double click are told.
 */
class Holding(private val doubleClick: () -> Unit = {}, private val take: () -> Unit) : View.OnTouchListener {
    private var lastClick = 0L
    private var downX = 0f
    private var downY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                view.isPressed = true
                downX = event.x
                downY = event.y
                take()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                view.isPressed = false
                // A finger that scrolled moved without anything being carried.
                val moved = VisionSession.desktop.drop() || hypot(event.x - downX, event.y - downY) > CLICK_SLOP
                if (moved || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                    lastClick = 0L
                } else if (event.eventTime - lastClick < DOUBLE_CLICK_MS) {
                    lastClick = 0L
                    doubleClick()
                } else {
                    lastClick = event.eventTime
                }
            }
        }
        return true
    }

    private companion object {
        const val DOUBLE_CLICK_MS = 350L

        /** A click that travelled further than this is none, pixels. */
        const val CLICK_SLOP = 8f
    }
}

/**
 * The strip under something that stands in space by itself: a bar to carry it by, round buttons to
 * either side of that, and the corner to pull it larger.
 */
@SuppressLint("ViewConstructor")
class HandleBar(
    context: Context,
    private val ui: Ui,
    left: List<Button>,
    right: List<Button>,
    doubleClick: () -> Unit,
    hold: (Grip) -> Unit,
) : FrameLayout(context) {
    class Button(val icon: Int, val title: String, val run: () -> Unit)

    private val bar = GrabBar(context, ui)
    private val corner = Corner(context, ui)
    private val buttons = ArrayList<View>()

    init {
        clipChildren = false
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // The one that matters most is nearest to the edge of the group.
        left.forEachIndexed { index, button -> add(button, -(BAR / 2 + 24 + (left.size - 1 - index) * STEP)) }
        right.forEachIndexed { index, button -> add(button, BAR / 2 + 24 + index * STEP) }
        addView(corner, LayoutParams(ui.dp(44), LayoutParams.MATCH_PARENT, Gravity.END))
        bar.setOnTouchListener(Holding(doubleClick) { hold(Grip.MOVE) })
        corner.setOnTouchListener(Holding { hold(Grip.CORNER) })
    }

    private fun add(button: Button, aside: Int) {
        val view = ui.icon(button.icon, button.title, run = button.run)
        view.minimumWidth = 0
        view.minimumHeight = 0
        view.setImageDrawable(ui.glyph(button.icon, ui.p.TEXT, 12))
        view.background = ui.pressable(0xD9393A40.toInt(), 0xFF6A6B73.toInt(), D.CAPSULE)
        Touch.lively(view, hover = 1.16f)
        val size = ui.dp(SIZE)
        addView(view, LayoutParams(size, size, Gravity.CENTER).also { if (aside < 0) it.rightMargin = ui.dp(-aside) else it.leftMargin = ui.dp(aside) })
        buttons += view
    }

    /** What the pointer is on at ([x], [y]). */
    fun partAt(x: Float): View {
        val reach = ui.dp(4)
        for (part in buttons + corner) if (part.visibility == View.VISIBLE && x >= part.left - reach && x < part.right + reach) return part
        return bar
    }

    fun sync(focused: Boolean, resizable: Boolean) {
        val shown = if (resizable) View.VISIBLE else View.INVISIBLE
        if (corner.visibility != shown) corner.visibility = shown
        val strength = if (focused) 1f else 0.55f
        for (part in buttons + bar + corner) if (part.alpha != strength) part.alpha = strength
    }

    private class GrabBar(context: Context, private val ui: Ui) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            isClickable = true
            isFocusable = true
            contentDescription = "Переместить"
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val live = isHovered || isPressed
            val w = ui.dp(if (live) BAR + 12 else BAR) / 2f
            val h = ui.dp(if (live) 7f else 5f) / 2f
            paint.color = if (isPressed) 0xFFFFFFFF.toInt() else if (live) 0xF2FFFFFF.toInt() else 0xB8D4D5DC.toInt()
            canvas.drawRoundRect(width / 2f - w, height / 2f - h, width / 2f + w, height / 2f + h, h, h, paint)
        }
    }

    private class Corner(context: Context, private val ui: Ui) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            isClickable = true
            isFocusable = true
            contentDescription = "Изменить размер"
            paint.style = Paint.Style.STROKE
            paint.strokeCap = Paint.Cap.ROUND
        }

        override fun drawableStateChanged() {
            super.drawableStateChanged()
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            val live = isHovered || isPressed
            paint.color = if (live) 0xFFFFFFFF.toInt() else 0xB8D4D5DC.toInt()
            paint.strokeWidth = ui.dp(if (live) 5f else 4f).toFloat()
            // A piece of an arc around the thing's own corner, just outside of it.
            val corner = ui.dp(D.PLATE).toFloat()
            val r = corner + ui.dp(7f)
            canvas.drawArc(width - corner - r, -corner - r, width - corner + r, -corner + r, 47f, 34f, false, paint)
        }
    }

    private companion object {
        const val SIZE = 24
        const val STEP = 32
        const val BAR = 112
    }
}
