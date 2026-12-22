package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.unrealvision.R
import com.unrealvision.core.desk.Zone
import com.unrealvision.core.layout.Video3d
import com.unrealvision.scene.VdWindow
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.SCREEN_SHAPES
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui
import kotlin.math.abs

/** A pane with a heading and rows to click, above the dock. */
@SuppressLint("ViewConstructor")
abstract class MenuPane(context: Context, protected val ui: Ui) : FrameLayout(context) {
    protected val column: LinearLayout = ui.column()

    init {
        background = ui.glass(D.WINDOW)
        isClickable = true
        ui.pad(column, D.SPACE)
        addView(column, LayoutParams(ui.dp(WIDTH), Ui.WRAP))
    }

    protected fun head(title: String, picture: android.graphics.Bitmap?, symbol: Int) {
        val row = ui.row()
        val icon = ImageView(context)
        if (picture != null) icon.setImageBitmap(picture) else icon.setImageDrawable(ui.glyph(symbol, ui.p.TEXT, 22))
        row.addView(icon, ui.lp(28, 28))
        row.addView(ui.singleLine(ui.label(title, D.LEAD, bold = true)), ui.lp(0, Ui.WRAP, 1f, left = D.INSET))
        column.addView(row, ui.lp(Ui.MATCH, left = D.GAP, right = D.GAP, top = D.TINY, bottom = D.INSET))
    }

    protected fun rule() = column.addView(ui.rule(), ui.lp(Ui.MATCH, D.HAIR_DP, top = D.GAP, bottom = D.GAP))

    protected fun item(icon: Int, title: String, color: Int = ui.p.TEXT, on: Boolean = false, run: () -> Unit) {
        val row = ui.row()
        ui.pad(row, D.INSET, 0)
        val image = ImageView(context)
        image.setImageDrawable(ui.glyph(icon, color))
        row.addView(image)
        row.addView(ui.label(title, D.BODY, color), ui.lp(0, Ui.WRAP, 1f, left = D.INSET))
        if (on) row.addView(ImageView(context).also { it.setImageDrawable(ui.glyph(R.drawable.uv_check, ui.p.ACCENT, 18)) })
        row.background = ui.pressable(0, ui.p.FILL_PRESSED, D.CONTROL)
        row.contentDescription = title
        ui.action(row) {
            VisionSession.desktop.hidePanel()
            run()
        }
        row.minimumHeight = ui.dp(D.HIT)
        column.addView(row, ui.lp(Ui.MATCH))
    }

    /** Pictures side by side, each with a word below. */
    protected fun pictures(entries: List<Triple<Shape, String, () -> Unit>>, chosen: Int) {
        val row = ui.row(Gravity.TOP)
        entries.forEachIndexed { index, (shape, title, run) ->
            val cell = ui.column()
            cell.gravity = Gravity.CENTER_HORIZONTAL
            cell.addView(ShapePicture(context, ui, shape, index == chosen), ui.lp(Ui.MATCH, 44))
            cell.addView(ui.label(title, D.MICRO, if (index == chosen) ui.p.TEXT else ui.p.TEXT_DIM).also { it.gravity = Gravity.CENTER }, ui.lp(Ui.MATCH, top = D.TINY))
            cell.background = ui.pressable(0, ui.p.FILL_PRESSED, D.CONTROL)
            ui.pad(cell, D.TINY, D.DENSE)
            cell.contentDescription = title
            ui.action(cell) {
                VisionSession.desktop.hidePanel()
                run()
            }
            Touch.lively(cell, hover = 1.05f)
            row.addView(cell, ui.lp(0, Ui.WRAP, 1f))
        }
        column.addView(row, ui.lp(Ui.MATCH, bottom = D.TINY))
    }

    /** What a [ShapePicture] shows: a rectangle [wide] × [high] shares of its place. */
    protected class Shape(val wide: Float, val high: Float)

    private class ShapePicture(context: Context, private val ui: Ui, private val shape: Shape, private val on: Boolean) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val room = minOf(width / 1.8f, height.toFloat())
            val w = room * 1.6f * shape.wide
            val h = room * 0.9f * shape.high
            val r = ui.dp(4f).toFloat()
            paint.color = if (on) ui.p.ACCENT else ui.p.FILL_PRESSED
            canvas.drawRoundRect((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2, r, r, paint)
        }
    }

    protected companion object {
        const val WIDTH = 330
    }
}

/** What can be done with one window: where on its screen it lies, how large it is, where it is kept. */
@SuppressLint("ViewConstructor")
class WindowMenu(context: Context, ui: Ui) : MenuPane(context, ui) {
    fun show(window: VdWindow) {
        val desktop = VisionSession.desktop
        val windows = VisionSession.windows
        val prefs = VisionSession.prefs
        val desk = windows.desk
        val screen = desk.screenOf(window)
        column.removeAllViews()
        head(
            window.title.ifEmpty { "Окно" }, window.packageName?.let { AppRepository.find(it)?.icon },
            if (window.remote) R.drawable.uv_computer else R.drawable.uv_window,
        )
        if (screen != null) {
            val flow = ui.flow(5, equal = true)
            for (parts in Zone.divisions(screen.width, screen.height)) {
                flow.addView(ZonePicker(context, ui, parts, screen.width / screen.height.toFloat(), window.zone) {
                    desktop.hidePanel()
                    desktop.setZone(window, it)
                })
            }
            column.addView(flow, ui.lp(Ui.MATCH, bottom = D.TINY))
        } else if (!window.remote) {
            val sizes = listOf(
                Triple(Shape(0.28f, 0.95f), "Телефон") { desktop.setSize(window, 540, 960) },
                Triple(Shape(0.55f, 0.55f), "Меньше") { desktop.setSize(window, 1120, 630) },
                Triple(Shape(0.75f, 0.75f), "Обычное") { desktop.setSize(window, prefs.spaceWindowWidth, prefs.spaceWindowHeight) },
                Triple(Shape(1f, 1f), "Кинозал") { desktop.setSize(window, 1920, 1080, zoom = 1.35) },
            )
            val chosen = when {
                window.pinned || window.fills -> -1
                window.height > window.width -> 0
                window.zoom > 1.2 -> 3
                window.width < prefs.spaceWindowWidth * 0.9 -> 1
                else -> 2
            }
            pictures(sizes, chosen)
        }
        item(if (window.fills) R.drawable.uv_restore else R.drawable.uv_corners, if (window.fills) "Вернуть размер" else "Во весь экран") { desktop.toggleFill(window) }
        item(R.drawable.uv_pip, "Всегда перед глазами", on = window.pinned) { desktop.togglePin(window) }
        val others = desk.screens.count { it.id != window.screen }
        if (others > 0) item(R.drawable.uv_transfer, if (screen == null) "Поставить на экран" else "На следующий экран") { desktop.toNextScreen(window) }
        if (screen != null) item(R.drawable.uv_space, "Поставить отдельно") { desktop.toSpace(window) }
        rule()
        item(R.drawable.uv_cube, "Это 3D-видео", on = prefs.video3d != Video3d.OFF) { VisionSession.toggleVideo3d() }
        window.packageName?.let { name ->
            val kept = name in prefs.dockApps
            item(R.drawable.uv_pin, "Держать в доке", on = kept) { desktop.keepInDock(name, !kept) }
        }
        rule()
        item(R.drawable.uv_minus, "Свернуть") { desktop.minimize(window) }
        item(R.drawable.uv_close, "Закрыть", ui.p.DANGER) { windows.close(window) }
    }
}

/** What can be done with one screen: its shape, and the others beside it. */
@SuppressLint("ViewConstructor")
class ScreenMenu(context: Context, ui: Ui) : MenuPane(context, ui) {
    fun show(id: Int) {
        val desktop = VisionSession.desktop
        val desk = VisionSession.windows.desk
        val screen = desk.screen(id) ?: return
        val number = desk.screens.sortedBy { it.yaw }.indexOfFirst { it.id == id } + 1
        column.removeAllViews()
        head(if (desk.screens.size > 1) "Экран $number" else "Рабочий стол", null, R.drawable.uv_displays)
        val shape = screen.width / screen.height.toFloat()
        pictures(
            SCREEN_SHAPES.map { (title, size) ->
                val s = size(screen)
                val aspect = s.width / s.height.toFloat()
                val wide = minOf(1f, aspect / (16 / 9f))
                Triple(Shape(if (aspect > 16 / 9f) 1f else wide, if (aspect > 16 / 9f) (16 / 9f) / aspect else 1f), title) { desktop.reshape(id, size(screen)) }
            },
            SCREEN_SHAPES.indexOfFirst { (_, size) -> size(screen).let { abs(it.width / it.height.toFloat() - shape) < 0.03f } },
        )
        item(R.drawable.uv_plus, "Добавить экран") { desktop.addScreen() }
        item(R.drawable.uv_split, "Расставить ровно") { desktop.tidy() }
        item(R.drawable.uv_displays, "Все варианты") { desktop.openHome(HomeView.Tab.SCREENS) }
        rule()
        item(R.drawable.uv_close, "Убрать этот экран", ui.p.DANGER) { desktop.removeScreen(id) }
    }
}

/** One way to divide a screen, small: a click on a part of it puts the window there. */
@SuppressLint("ViewConstructor")
private class ZonePicker(
    context: Context,
    private val ui: Ui,
    private val parts: List<Zone>,
    private val aspect: Float,
    private val now: Zone?,
    private val pick: (Zone) -> Unit,
) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private var over: Zone? = null

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "Место на экране"
        minimumHeight = ui.dp(46)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        setMeasuredDimension(getDefaultSize(ui.dp(58), widthMeasureSpec), ui.dp(46))

    private fun area(): RectF {
        val pad = ui.dp(3f).toFloat()
        val w = minOf(width - 2 * pad, (height - 2 * pad) * aspect)
        val h = w / aspect
        box.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        return box
    }

    override fun onDraw(canvas: Canvas) {
        val area = RectF(area())
        val gap = ui.dp(1f).toFloat()
        val r = ui.dp(3f).toFloat()
        for (part in parts) {
            paint.color = if (part == over) ui.p.TEXT else if (part == now) ui.p.ACCENT else ui.p.FILL_PRESSED
            canvas.drawRoundRect(
                area.left + part.left * area.width() + gap, area.top + part.top * area.height() + gap,
                area.left + part.right * area.width() - gap, area.top + part.bottom * area.height() - gap, r, r, paint,
            )
        }
    }

    private fun partAt(x: Float, y: Float): Zone? {
        val area = area()
        val px = (x - area.left) / area.width()
        val py = (y - area.top) / area.height()
        return parts.firstOrNull { px >= it.left && px <= it.right && py >= it.top && py <= it.bottom }
    }

    private fun point(part: Zone?) {
        if (part == over) return
        over = part
        invalidate()
    }

    override fun onHoverEvent(event: MotionEvent): Boolean {
        point(if (event.actionMasked == MotionEvent.ACTION_HOVER_EXIT) null else partAt(event.x, event.y))
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> point(partAt(event.x, event.y))
            MotionEvent.ACTION_UP -> {
                val part = partAt(event.x, event.y)
                point(null)
                part?.let(pick)
            }
            MotionEvent.ACTION_CANCEL -> point(null)
        }
        return true
    }
}
