package com.unrealvision.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.CornerPathEffect
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.Gravity
import android.view.View
import android.widget.ScrollView
import com.unrealvision.core.desk.DeskPreset
import com.unrealvision.core.desk.DeskScreen
import com.unrealvision.core.start.Words
import com.unrealvision.phone.DeskPicture
import com.unrealvision.session.ScreensChoice
import com.unrealvision.ui.Design as D
import kotlin.math.abs
import kotlin.math.cos

/** The name a set of screens goes by. */
val DeskPreset.title: String
    get() = when (this) {
        DeskPreset.FREE -> "Без экранов"
        DeskPreset.ONE -> "Один"
        DeskPreset.TWO -> "Два"
        DeskPreset.THREE -> "Три"
        DeskPreset.WIDE -> "Широкий"
        DeskPreset.SIDES -> "С боковыми"
        DeskPreset.FOUR -> "Четыре"
    }

/**
 * The choice of screens, as pictures: one click sets them up around the user. The same page on the
 * glasses, on Home, and on the phone.
 */
@SuppressLint("ViewConstructor")
class ScreensPanel(context: Context, private val ui: Ui, titled: Boolean = !ui.phone) : ScrollView(context) {
    private val choice = ScreensChoice(context)
    private val column = ui.column()
    private val grid = CardGrid(ui) { width -> if (width >= FOUR_ACROSS) 4 else 2 }
    private val sketches = ORDER.map { ScreensSketch(ui, it) }
    private val more: View
    private val now = ui.label("", ui.noteSize, ui.p.TEXT_DIM)

    init {
        isVerticalScrollBarEnabled = false
        isVerticalFadingEdgeEnabled = true
        setFadingEdgeLength(ui.dp(D.SECTION))
        clipToPadding = false
        clipChildren = false
        column.clipChildren = false
        if (titled) column.addView(ui.label("Экраны", ui.titleSize, bold = true), ui.lp(Ui.MATCH, left = D.TINY, bottom = D.TINY))
        column.addView(
            ui.label("Сколько их поставить вокруг. Открытые окна останутся.", ui.noteSize, ui.p.TEXT_DIM),
            ui.lp(Ui.MATCH, left = D.TINY, bottom = D.SPACE),
        )
        ORDER.forEachIndexed { index, preset -> grid.addView(card(preset.title, sketches[index]) { choice.apply(preset); mark() }) }
        more = card("Ещё один", MoreSketch(ui)) { choice.add(); mark() }
        grid.addView(more)
        column.addView(grid, ui.lp(Ui.MATCH))
        column.addView(now, ui.lp(Ui.MATCH, left = D.TINY, right = D.TINY, top = D.SPACE))
        val tidy = ui.row(Gravity.START)
        tidy.addView(ui.button("Расставить ровно") { choice.tidy(); mark() })
        column.addView(tidy, ui.lp(Ui.MATCH, top = D.SPACE, bottom = D.SPACE))
        addView(column, LayoutParams(Ui.MATCH, Ui.WRAP))
        refresh()
    }

    private fun card(title: String, sketch: SketchView, click: () -> Unit): View {
        val card = ui.column()
        card.gravity = Gravity.CENTER_HORIZONTAL
        card.background = ui.card()
        ui.pad(card, D.INSET, D.INSET)
        card.addView(sketch, ui.lp(Ui.MATCH, if (ui.phone) HIGH else HIGH_ON_GLASSES))
        val name = ui.label(title, ui.noteSize, bold = true)
        name.gravity = Gravity.CENTER
        card.addView(name, ui.lp(Ui.MATCH, top = D.GAP))
        card.contentDescription = title
        ui.action(card, click)
        Touch.lively(card, hover = 1.02f, press = 0.96f)
        return card
    }

    /** The desktop may have changed meanwhile. */
    fun refresh() {
        choice.refresh()
        mark()
    }

    /** Marks the set that is up, or will be. */
    private fun mark() {
        val index = ORDER.indexOf(choice.preset)
        grid.chosen = index
        sketches.forEachIndexed { i, sketch ->
            sketch.lit(i == index)
            grid.getChildAt(i).isSelected = i == index
        }
        val room = choice.canAdd
        more.isEnabled = room
        more.alpha = if (room) 1f else 0.4f
        val text = when {
            index < 0 -> "Сейчас по-своему: ${Words.count(choice.screens.size, "экран", "экрана", "экранов")}. Экран двигают за полоску под ним, растягивают за уголок."
            ORDER[index] == DeskPreset.FREE -> "Окна стоят сами по себе. Окно двигают за полоску под ним, растягивают за уголок."
            else -> "Окно берут за заголовок: к краю — половина, к углу — четверть, к верху — весь экран."
        }
        if (now.text.toString() != text) now.text = text
    }

    private companion object {
        val ORDER = listOf(DeskPreset.FREE, DeskPreset.ONE, DeskPreset.TWO, DeskPreset.THREE, DeskPreset.WIDE, DeskPreset.SIDES, DeskPreset.FOUR)
        const val FOUR_ACROSS = 520
        const val HIGH = 84
        const val HIGH_ON_GLASSES = 78
    }
}

/** A set of screens as it will stand around the user, those at the sides turned towards him; or a few windows by themselves. */
@SuppressLint("ViewConstructor")
private class ScreensSketch(ui: Ui, private val preset: DeskPreset) : SketchView(ui) {
    private class Shape(val path: Path, val front: Boolean)

    private var shapes: List<Shape> = emptyList()

    init {
        pen.pathEffect = CornerPathEffect(dp(5f))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val screens = DeskPicture.screensOf(preset)
        shapes = if (screens.isEmpty()) loose(w, h) else standing(screens, w, h)
    }

    private fun standing(screens: List<DeskScreen>, w: Int, h: Int): List<Shape> {
        fun wide(screen: DeskScreen) = screen.width * screen.zoom / FOCAL / 2
        fun high(screen: DeskScreen) = screen.height * screen.zoom / FOCAL / 2
        val left = screens.minOf { it.yaw - wide(it) }
        val right = screens.maxOf { it.yaw + wide(it) }
        val low = screens.minOf { it.pitch - high(it) }
        val top = screens.maxOf { it.pitch + high(it) }
        // One screen alone is not to fill the picture: beside three it would look like a cinema.
        val scale = minOf(w / maxOf(right - left, ONE * 2.1), h / maxOf(top - low, ONE * 0.86))
        val gap = dp(1.5f)
        val middle = screens.any { abs(it.yaw - (left + right) / 2) < 0.3 }
        return screens.map { screen ->
            val turn = (screen.yaw - (left + right) / 2).coerceIn(-1.2, 1.2)
            val x = w / 2 + (screen.yaw - (left + right) / 2) * scale
            val y = h / 2 - (screen.pitch - (low + top) / 2) * scale
            val half = (wide(screen) * scale - gap) * (0.55 + 0.45 * cos(turn))
            // The outer edge is nearer to the viewer, and taller.
            shape(x, y, half, high(screen) * scale - gap, 0.16 * turn, !middle || abs(turn) < 0.3)
        }
    }

    private fun loose(w: Int, h: Int): List<Shape> {
        val one = minOf(w * 0.17, h * 0.42)
        return listOf(
            shape(w / 2 - one * 2.05, h * 0.46, one * 0.78, one * 0.60, -0.09, false),
            shape(w / 2.0, h * 0.50, one * 1.05, one * 0.72, 0.0, true),
            shape(w / 2 + one * 2.0, h * 0.54, one * 0.62, one * 0.76, 0.09, false),
        )
    }

    private fun shape(x: Double, y: Double, halfWide: Double, halfHigh: Double, lean: Double, front: Boolean): Shape {
        val path = Path()
        path.moveTo((x - halfWide).toFloat(), (y - halfHigh * (1 - lean)).toFloat())
        path.lineTo((x + halfWide).toFloat(), (y - halfHigh * (1 + lean)).toFloat())
        path.lineTo((x + halfWide).toFloat(), (y + halfHigh * (1 + lean)).toFloat())
        path.lineTo((x - halfWide).toFloat(), (y + halfHigh * (1 - lean)).toFloat())
        path.close()
        return Shape(path, front)
    }

    override fun onDraw(canvas: Canvas) {
        pen.color = body
        for (shape in shapes) {
            pen.alpha = if (shape.front) 255 else 150
            canvas.drawPath(shape.path, pen)
        }
    }

    private companion object {
        /** Pixels to a radian in the middle of the glasses' view, and how wide a usual screen is there. */
        const val FOCAL = 2595.0
        const val ONE = 1920 / FOCAL
    }
}

/** Room for another screen. */
@SuppressLint("ViewConstructor")
private class MoreSketch(ui: Ui) : SketchView(ui) {
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.style = Paint.Style.STROKE
        it.strokeWidth = dp(1.5f)
        it.pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(3.5f)), 0f)
    }

    override fun onDraw(canvas: Canvas) {
        val w = minOf(width * 0.46f, height * 0.80f * 16 / 9)
        val h = w * 9 / 16
        box.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        dash.color = line
        canvas.drawRoundRect(box, dp(6f), dp(6f), dash)
        pen.color = ui.p.ACCENT
        pen.strokeWidth = dp(2.5f)
        pen.strokeCap = Paint.Cap.ROUND
        val arm = dp(7f)
        canvas.drawLine(width / 2f - arm, height / 2f, width / 2f + arm, height / 2f, pen)
        canvas.drawLine(width / 2f, height / 2f - arm, width / 2f, height / 2f + arm, pen)
    }
}
