package com.unrealvision.scene

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import com.unrealvision.R
import com.unrealvision.input.Dock
import com.unrealvision.input.DockAction
import com.unrealvision.ui.Fonts
import com.unrealvision.ui.Glass
import com.unrealvision.ui.Palette

/**
 * Draws the hands-free [Dock]. It never takes input itself: presses are matched against the
 * dock's geometry by the session, which lets the same dock work above other apps, where this
 * view sits in a window that cannot be touched.
 */
class DockView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val symbols = HashMap<Int, Drawable>()
    private var glass: Glass? = null
    private var glassSize = 0f

    var dock: Dock? = null

    /** Actions drawn as switched on (dragging armed, dwell paused). */
    var active: Set<DockAction> = emptySet()

    /** Where the dock's coordinate origin is, in this view's coordinates. */
    var originX = 0f
    var originY = 0f

    init {
        text.textAlign = Paint.Align.CENTER
        text.typeface = Fonts.get(600, 13f)
    }

    override fun onDraw(canvas: Canvas) {
        val dock = dock ?: return
        if (!dock.shown) return
        canvas.translate(originX, originY)
        if (!dock.expanded) {
            val handle = dock.handle
            box.set(handle.left.toFloat(), handle.top.toFloat(), handle.right.toFloat(), handle.bottom.toFloat())
            paint.style = Paint.Style.FILL
            paint.color = HANDLE
            canvas.drawRoundRect(box, box.width() / 2f, box.width() / 2f, paint)
            return
        }
        val size = dock.buttonSize.toFloat()
        val frame = dock.frame
        val pane = glass?.takeIf { glassSize == size } ?: Glass(size * 0.42f, (size / 60f).coerceAtLeast(1f)).also {
            glass = it
            glassSize = size
        }
        pane.setBounds(frame.left, frame.top, frame.right, frame.bottom)
        pane.draw(canvas)
        paint.style = Paint.Style.FILL
        text.textSize = size * 0.17f
        for (button in dock.buttons) {
            val bounds = button.bounds
            box.set(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
            val on = button.action in active
            val under = dock.hover == button.action
            if (on || under) {
                paint.color = if (on) Palette.ACCENT else Palette.CARD_PRESSED
                canvas.drawRoundRect(box, size * 0.3f, size * 0.3f, paint)
            }
            val half = (size * if (under) 0.21f else 0.19f).toInt()
            val cx = box.centerX().toInt()
            val cy = (box.top + size * 0.4f).toInt()
            symbol(button.action, on).let {
                it.setTint(if (on) Palette.INK else Palette.TEXT)
                it.setBounds(cx - half, cy - half, cx + half, cy + half)
                it.draw(canvas)
            }
            text.color = if (on || under) Palette.TEXT else Palette.TEXT_DIM
            canvas.drawText(button.action.label, box.centerX(), box.bottom - size * 0.14f, text)
        }
    }

    private fun symbol(action: DockAction, on: Boolean): Drawable {
        val id = when (action) {
            DockAction.BACK -> R.drawable.uv_back
            DockAction.HOME -> R.drawable.uv_home
            DockAction.SWITCH -> R.drawable.uv_tasks
            DockAction.SCROLL_UP -> R.drawable.uv_up
            DockAction.SCROLL_DOWN -> R.drawable.uv_down
            DockAction.DRAG -> R.drawable.uv_move
            DockAction.RECENTER -> R.drawable.uv_focus
            // Paused: the symbol shows what a press does now, which is to resume.
            DockAction.PAUSE -> if (on) R.drawable.uv_play else R.drawable.uv_pause
        }
        return symbols.getOrPut(id) { requireNotNull(context.getDrawable(id)).mutate() }
    }

    private companion object {
        const val HANDLE = Palette.HANDLE
    }
}
