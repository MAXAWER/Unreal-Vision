package com.unrealvision.scene

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import com.unrealvision.input.Dock
import com.unrealvision.input.DockAction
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
    private val path = Path()

    var dock: Dock? = null

    /** Actions drawn as switched on (dragging armed, dwell paused). */
    var active: Set<DockAction> = emptySet()

    /** Where the dock's coordinate origin is, in this view's coordinates. */
    var originX = 0f
    var originY = 0f

    init {
        text.textAlign = Paint.Align.CENTER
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
        box.set(frame.left.toFloat(), frame.top.toFloat(), frame.right.toFloat(), frame.bottom.toFloat())
        paint.style = Paint.Style.FILL
        paint.color = BACKDROP
        canvas.drawRoundRect(box, size * 0.28f, size * 0.28f, paint)
        text.textSize = size * 0.2f
        for (button in dock.buttons) {
            val bounds = button.bounds
            box.set(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat())
            val on = button.action in active
            paint.style = Paint.Style.FILL
            paint.color = when {
                on -> Palette.ACCENT
                dock.hover == button.action -> Palette.CARD_PRESSED
                else -> Palette.CARD
            }
            canvas.drawRoundRect(box, size * 0.22f, size * 0.22f, paint)
            if (dock.hover == button.action) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = size * 0.045f
                paint.color = Palette.ACCENT
                canvas.drawRoundRect(box, size * 0.22f, size * 0.22f, paint)
            }
            drawIcon(canvas, button.action, box.centerX(), box.top + size * 0.4f, size * 0.2f, on)
            text.color = if (on) Palette.INK else Palette.TEXT_DIM
            canvas.drawText(button.action.label, box.centerX(), box.bottom - size * 0.13f, text)
        }
    }

    /** Draws the symbol for [action] around ([cx], [cy]) within a radius of [r]. */
    private fun drawIcon(canvas: Canvas, action: DockAction, cx: Float, cy: Float, r: Float, on: Boolean) {
        paint.color = if (on) Palette.INK else Palette.TEXT
        paint.strokeWidth = r * 0.24f
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
        paint.style = Paint.Style.STROKE
        path.reset()
        when (action) {
            DockAction.BACK -> {
                path.moveTo(cx + r * 0.4f, cy - r)
                path.lineTo(cx - r * 0.6f, cy)
                path.lineTo(cx + r * 0.4f, cy + r)
            }
            DockAction.HOME -> {
                path.moveTo(cx - r, cy)
                path.lineTo(cx, cy - r)
                path.lineTo(cx + r, cy)
                path.moveTo(cx - r * 0.65f, cy - r * 0.2f)
                path.lineTo(cx - r * 0.65f, cy + r)
                path.lineTo(cx + r * 0.65f, cy + r)
                path.lineTo(cx + r * 0.65f, cy - r * 0.2f)
            }
            DockAction.SWITCH -> {
                // Two overlapping windows.
                path.addRect(cx - r, cy - r * 0.3f, cx + r * 0.35f, cy + r, Path.Direction.CW)
                path.moveTo(cx - r * 0.35f, cy - r * 0.3f)
                path.lineTo(cx - r * 0.35f, cy - r)
                path.lineTo(cx + r, cy - r)
                path.lineTo(cx + r, cy + r * 0.35f)
                path.lineTo(cx + r * 0.35f, cy + r * 0.35f)
            }
            DockAction.SCROLL_UP -> {
                path.moveTo(cx - r, cy + r * 0.5f)
                path.lineTo(cx, cy - r * 0.5f)
                path.lineTo(cx + r, cy + r * 0.5f)
            }
            DockAction.SCROLL_DOWN -> {
                path.moveTo(cx - r, cy - r * 0.5f)
                path.lineTo(cx, cy + r * 0.5f)
                path.lineTo(cx + r, cy - r * 0.5f)
            }
            DockAction.DRAG -> {
                // A cross of arrows: move in any direction.
                path.moveTo(cx - r, cy)
                path.lineTo(cx + r, cy)
                path.moveTo(cx, cy - r)
                path.lineTo(cx, cy + r)
                val a = r * 0.35f
                path.moveTo(cx - r + a, cy - a)
                path.lineTo(cx - r, cy)
                path.lineTo(cx - r + a, cy + a)
                path.moveTo(cx + r - a, cy - a)
                path.lineTo(cx + r, cy)
                path.lineTo(cx + r - a, cy + a)
                path.moveTo(cx - a, cy - r + a)
                path.lineTo(cx, cy - r)
                path.lineTo(cx + a, cy - r + a)
                path.moveTo(cx - a, cy + r - a)
                path.lineTo(cx, cy + r)
                path.lineTo(cx + a, cy + r - a)
            }
            DockAction.RECENTER -> {
                path.addCircle(cx, cy, r * 0.85f, Path.Direction.CW)
                path.addCircle(cx, cy, r * 0.12f, Path.Direction.CW)
            }
            DockAction.PAUSE -> if (on) {
                // Paused: the symbol shows what a press does now, which is to resume.
                path.moveTo(cx - r * 0.5f, cy - r)
                path.lineTo(cx + r * 0.8f, cy)
                path.lineTo(cx - r * 0.5f, cy + r)
                path.close()
            } else {
                path.moveTo(cx - r * 0.45f, cy - r * 0.85f)
                path.lineTo(cx - r * 0.45f, cy + r * 0.85f)
                path.moveTo(cx + r * 0.45f, cy - r * 0.85f)
                path.lineTo(cx + r * 0.45f, cy + r * 0.85f)
            }
        }
        canvas.drawPath(path, paint)
    }

    private companion object {
        const val HANDLE = Palette.HANDLE

        /** Not black: black would be a hole in the picture on the glasses. */
        const val BACKDROP = Palette.BACKDROP
    }
}
