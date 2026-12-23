package com.unrealvision.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unrealvision.core.Size
import com.unrealvision.core.desk.DeskPreset
import com.unrealvision.core.desk.DeskScreen
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D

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
    private val column = ui.column()
    private val cards = LinkedHashMap<DeskPreset, PresetCard>()
    private val own = ui.label("", D.CAPTION, ui.p.TEXT_DIM)

    init {
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        clipChildren = false
        column.clipChildren = false
        if (titled) column.addView(ui.label("Экраны", 26f, bold = true), ui.lp(Ui.MATCH))
        column.addView(
            ui.label("Как разложить рабочий стол. Открытые окна никуда не денутся.", D.SMALL, ui.p.TEXT_DIM),
            ui.lp(Ui.MATCH, top = if (titled) D.TINY else 0, bottom = D.SPACE),
        )
        val flow = ui.flow(if (ui.phone) 2 else 4, equal = true)
        flow.clipChildren = false
        for (preset in ORDER) {
            val card = PresetCard(context, ui, preset) { VisionSession.desktop.apply(preset) }
            cards[preset] = card
            flow.addView(card)
        }
        column.addView(flow, ui.lp(Ui.MATCH))
        column.addView(own, ui.lp(Ui.MATCH, top = D.SPACE))
        val actions = ui.flow(3)
        actions.addView(ui.button("Добавить экран", size = D.SMALL) { VisionSession.desktop.addScreen() })
        actions.addView(ui.button("Расставить ровно", size = D.SMALL) { VisionSession.desktop.tidy() })
        column.addView(actions, ui.lp(Ui.MATCH, top = D.INSET, bottom = D.END))
        addView(column, LayoutParams(Ui.MATCH, Ui.WRAP))
        refresh()
    }

    /** Marks the set that is up. */
    fun refresh() {
        val desk = VisionSession.windows.desk
        val now = desk.preset
        for ((preset, card) in cards) card.isSelected = preset == now
        own.text = when {
            now != null -> "Окно ставят на экран за заголовок: к краю — половина, к углу — четверть, к верху — весь экран."
            else -> "Сейчас своя расстановка: ${count(desk.screens.size)}. Экраны двигают за полосу под ними и растягивают за уголок."
        }
    }

    private fun count(n: Int) = when (n) {
        1 -> "1 экран"
        in 2..4 -> "$n экрана"
        else -> "$n экранов"
    }

    private companion object {
        val ORDER = listOf(DeskPreset.FREE, DeskPreset.ONE, DeskPreset.TWO, DeskPreset.THREE, DeskPreset.WIDE, DeskPreset.SIDES, DeskPreset.FOUR)
    }
}

/** A set of screens, drawn small, with its name. */
@SuppressLint("ViewConstructor")
private class PresetCard(context: Context, private val ui: Ui, preset: DeskPreset, click: () -> Unit) : LinearLayout(context) {
    private val picture = PresetPicture(context, ui, preset)
    private val name = ui.label(preset.title, D.SMALL, ui.p.TEXT_DIM, bold = true)

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        ui.pad(this, D.INSET, D.INSET)
        addView(picture, ui.lp(Ui.MATCH, 62))
        name.gravity = Gravity.CENTER
        addView(name, ui.lp(Ui.MATCH, top = D.GAP))
        contentDescription = preset.title
        ui.action(this, click)
        Touch.lively(this, hover = 1.03f)
        look()
    }

    override fun setSelected(selected: Boolean) {
        if (isSelected == selected) return
        super.setSelected(selected)
        look()
    }

    private fun look() {
        val on = isSelected
        background = if (on) ui.pressable(ui.p.FILL_PRESSED, ui.p.FILL_PRESSED, D.PLATE, ui.p.ACCENT) else ui.pressable(ui.p.CARD, ui.p.FILL_PRESSED, D.PLATE)
        name.setTextColor(if (on) ui.p.TEXT else ui.p.TEXT_DIM)
        picture.lit = on
    }
}

private class PresetPicture(context: Context, private val ui: Ui, private val preset: DeskPreset) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    var lit = false
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        // Without screens the windows themselves stand around: a few of different sizes.
        val rows = preset.rows(BASE).ifEmpty { listOf(listOf(Size(90, 60), Size(140, 90), Size(70, 80))) }
        val gap = ui.dp(3f).toFloat()
        val wide = rows.maxOf { row -> row.sumOf { it.width } }.toFloat()
        val high = rows.sumOf { row -> row.maxOf { it.height } }.toFloat()
        val scale = minOf((width - gap * 2) / maxOf(wide, 330f), (height - gap) / maxOf(high, 110f))
        var top = (height - high * scale - gap * (rows.size - 1)) / 2
        for (row in rows) {
            var left = (width - row.sumOf { it.width } * scale - gap * (row.size - 1)) / 2
            val tall = row.maxOf { it.height } * scale
            for (size in row) {
                val h = size.height * scale
                box.set(left, top + (tall - h) / 2, left + size.width * scale, top + (tall + h) / 2)
                val radius = ui.dp(4f).toFloat()
                paint.style = Paint.Style.FILL
                paint.color = if (preset == DeskPreset.FREE) ui.p.FILL else if (lit) ui.p.ACCENT else ui.p.FILL_PRESSED
                canvas.drawRoundRect(box, radius, radius, paint)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = ui.dp(1.5f).toFloat()
                paint.color = if (lit) ui.p.ACCENT else ui.p.TEXT_FAINT
                canvas.drawRoundRect(box, radius, radius, paint)
                left += box.width() + gap
            }
            top += tall + gap
        }
    }

    private companion object {
        /** A screen of 16:9, small enough for [DeskPreset.rows] to keep its proportions. */
        val BASE = Size(160, 90)
    }
}

/** The shapes a screen can be given, with what they are good for. */
val SCREEN_SHAPES: List<Pair<String, (DeskScreen) -> Size>> = listOf(
    "16:9" to { s -> Size(s.height * 16 / 9, s.height) },
    "21:9" to { s -> Size(s.height * 21 / 9, s.height) },
    "32:9" to { s -> Size(s.height * 32 / 9, s.height) },
    "Книжный" to { s -> Size(s.height * 10 / 16, s.height) },
)
