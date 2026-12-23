package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.unrealvision.R
import com.unrealvision.core.Size
import com.unrealvision.core.desk.DeskScreen
import com.unrealvision.core.desk.Zone
import com.unrealvision.core.layout.Video3d
import com.unrealvision.scene.VdWindow
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Glide
import com.unrealvision.ui.Toggle
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui
import kotlin.math.abs

/** A pane above the dock about one thing: its name, a row of pictures, and what else can be done with it. */
@SuppressLint("ViewConstructor")
abstract class MenuPane(context: Context, protected val ui: Ui) : FrameLayout(context) {
    protected val column: LinearLayout = ui.column()
    private val icon = ImageView(context)
    private val name = ui.singleLine(ui.label("", D.HEAD - 2, bold = true))

    init {
        background = ui.glass(D.WINDOW)
        isClickable = true
        clipChildren = false
        column.clipChildren = false
        column.clipToPadding = false
        ui.pad(column, D.SPACE)
        addView(column, LayoutParams(ui.dp(WIDTH), Ui.WRAP))
        val head = ui.row()
        head.addView(icon, ui.lp(D.ICON_SMALL, D.ICON_SMALL))
        head.addView(name, ui.lp(0, Ui.WRAP, 1f, left = D.INSET))
        column.addView(head, ui.lp(Ui.MATCH, left = D.GAP, right = D.GAP, top = D.TINY, bottom = D.INSET))
    }

    /** The pane is only now being opened, not brought up to date. */
    protected val opening: Boolean get() = !isAttachedToWindow || (parent as? View)?.alpha == 0f

    protected fun head(title: String, picture: Bitmap?, symbol: Int) {
        name.say(title)
        if (icon.tag == (picture ?: symbol)) return
        icon.tag = picture ?: symbol
        icon.scaleType = if (picture != null) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER
        if (picture != null) icon.setImageBitmap(picture) else icon.setImageDrawable(ui.glyph(symbol, ui.p.TEXT, 26))
    }

    /** Closes the pane, then does what was asked for. */
    protected fun leaving(run: () -> Unit): () -> Unit = {
        VisionSession.desktop.hidePanel()
        run()
    }

    protected companion object {
        const val WIDTH = 400
    }
}

/** A line of a menu: a symbol, words, and at its end a mark while it is on, or where it leads. */
@SuppressLint("ViewConstructor")
class MenuRow(context: Context, private val ui: Ui, icon: Int, title: String, color: Int = ui.p.TEXT, click: () -> Unit) : LinearLayout(context) {
    private val image = ImageView(context)
    private val name = ui.singleLine(ui.label(title, D.BODY, color))
    private val word = ui.label("", D.SMALL, ui.p.TEXT_DIM)
    private val mark = ImageView(context)

    init {
        gravity = Gravity.CENTER_VERTICAL
        ui.pad(this, D.INSET, 0)
        image.scaleType = ImageView.ScaleType.CENTER
        image.setImageDrawable(ui.glyph(icon, color, D.ICON + 2))
        addView(image, ui.lp(24, 24))
        addView(name, ui.lp(0, Ui.WRAP, 1f, left = D.INSET, right = D.GAP))
        addView(word, ui.lp(right = D.GAP))
        addView(mark, ui.lp(18, 18))
        background = ui.pressable(0, ui.p.FILL_PRESSED, D.CONTROL + 2)
        contentDescription = title
        ui.action(this, click)
        minimumHeight = ui.dp(D.ACTION)
        Touch.lively(this, hover = 1f, press = 0.985f)
        mark.visibility = View.GONE
    }

    /** It is on, or it is not. */
    fun check(on: Boolean) {
        isSelected = on
        if (mark.drawable == null) mark.setImageDrawable(ui.glyph(R.drawable.uv_check, ui.p.ACCENT, 18))
        mark.show(on, gone = View.INVISIBLE)
    }

    /** It leads on to where [state] can be changed. */
    fun lead(state: String) {
        word.say(state)
        if (mark.drawable == null) mark.setImageDrawable(ui.glyph(R.drawable.uv_forward, ui.p.TEXT_DIM, 14))
        mark.show(true)
    }
}

/** Two things that belong together, side by side. */
@SuppressLint("ViewConstructor")
private class PairRow(context: Context, private val ui: Ui) : LinearLayout(context) {
    init {
        clipChildren = false
    }

    /** One of the two; without the other it has the line to itself. */
    fun add(icon: Int, title: String, click: () -> Unit): Half = Half(icon, title, click).also { addView(it, ui.lp(0, D.ACTION, 1f, left = D.TINY, right = D.TINY)) }

    inner class Half(icon: Int, title: String, click: () -> Unit) : LinearLayout(context) {
        private val name = ui.singleLine(ui.label(title, D.SMALL, bold = true))

        init {
            gravity = Gravity.CENTER
            ui.pad(this, D.INSET, 0)
            val image = ImageView(context)
            image.setImageDrawable(ui.glyph(icon, ui.p.TEXT, 18))
            addView(image)
            addView(name, ui.lp(left = D.GAP))
            background = ui.pressable(ui.p.FILL, ui.p.FILL_PRESSED, D.CONTROL + 2)
            contentDescription = title
            ui.action(this, click)
            Touch.lively(this, hover = 1.02f)
        }

        fun call(title: String) {
            name.say(title)
            contentDescription = title
        }

        /** Pale and out of reach while there is nothing it could do. */
        fun allow(on: Boolean) {
            isEnabled = on
            alpha = if (on) 1f else 0.4f
        }
    }
}

/** What a [PictureButton] shows: parts of a frame, in shares of it. */
class Sketch(val parts: List<RectF>, val aspect: Float = 16 / 9f, val framed: Boolean = false)

/** A choice that is a picture, with a word below where the picture alone does not say it. */
@SuppressLint("ViewConstructor")
class PictureButton(context: Context, private val ui: Ui, private val sketch: Sketch, title: String, named: Boolean, click: () -> Unit) : LinearLayout(context) {
    private val name = if (named) ui.label(title, D.SMALL, ui.p.TEXT_DIM) else null
    private val picture = Picture(context)
    private var lit = 0f
    private val light = Glide(this) {
        lit = it
        picture.invalidate()
    }

    /** Told whether the pointer is on it. */
    var onPointed: ((Boolean) -> Unit)? = null

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        ui.pad(this, D.TINY, D.TINY)
        addView(picture, ui.lp(Ui.MATCH, PICTURE))
        name?.let {
            it.gravity = Gravity.CENTER
            it.maxLines = 2
            addView(it, ui.lp(Ui.MATCH, top = D.TINY, bottom = D.TINY))
        }
        background = ui.pressable(0, ui.p.FILL, D.CONTROL + 2)
        contentDescription = title
        ui.action(this, click)
        Touch.lively(this, hover = 1.06f)
    }

    fun choose(on: Boolean) {
        if (on == isSelected) return
        isSelected = on
        name?.setTextColor(if (on) ui.p.TEXT else ui.p.TEXT_DIM)
        light.to(if (on) 1f else 0f, jump = !isShown)
    }

    override fun onHoverChanged(hovered: Boolean) {
        super.onHoverChanged(hovered)
        onPointed?.invoke(hovered)
    }

    private inner class Picture(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(canvas: Canvas) {
            val high = minOf(height.toFloat(), width / sketch.aspect)
            val wide = high * sketch.aspect
            val left = (width - wide) / 2
            val top = (height - high) / 2
            val r = ui.dp(4f).toFloat()
            val gap = ui.dp(1f).toFloat()
            if (sketch.framed) {
                paint.color = Toggle.blend(ui.p.FILL, ui.p.FILL_PRESSED, lit)
                canvas.drawRoundRect(left, top, left + wide, top + high, r, r, paint)
            }
            paint.color = Toggle.blend(if (sketch.framed) 0x8CFFFFFF.toInt() else 0x66FFFFFF, ui.p.ACCENT, lit.coerceIn(0f, 1f))
            for (part in sketch.parts) {
                canvas.drawRoundRect(
                    left + part.left * wide + gap, top + part.top * high + gap, left + part.right * wide - gap, top + part.bottom * high - gap, r, r, paint,
                )
            }
        }
    }

    private companion object {
        const val PICTURE = 34
    }
}

/**
 * What can be done with one window: where it lies on its screen or what shape it has where it stands
 * free, where else it could go, and how it is kept. Only what applies to it is there.
 */
@SuppressLint("ViewConstructor")
class WindowMenu(context: Context, ui: Ui) : MenuPane(context, ui) {
    private val prefs = VisionSession.prefs
    private val desktop get() = VisionSession.desktop
    private var window: VdWindow? = null

    private val places = ui.row()
    private val placeName = ui.label("", D.SMALL, ui.p.TEXT_DIM)
    private var zones: List<Zone> = emptyList()
    private var pointed = -1

    private val shapes = ui.row(Gravity.TOP)
    private val moving = PairRow(context, ui)
    private val toScreen = moving.add(R.drawable.uv_displays, "На другой экран", leaving { window?.let { desktop.toNextScreen(it) } })
    private val toSpace = moving.add(R.drawable.uv_space, "В пространство", leaving { window?.let { desktop.toSpace(it) } })
    private val pin = MenuRow(context, ui, R.drawable.uv_pip, "Закрепить в углу", click = leaving { window?.let { desktop.togglePin(it) } })
    private val video = MenuRow(context, ui, R.drawable.uv_cube, "3D") { turn(true) }
    private val direct = MenuRow(context, ui, R.drawable.uv_direct, "Открыть прямо на очках", click = leaving { window?.let { openDirectly(it) } })
    private val keep = MenuRow(context, ui, R.drawable.uv_pin, "Оставить в доке") {
        window?.packageName?.let { desktop.keepInDock(it, it !in prefs.dockApps) }
        window?.let { show(it) }
    }
    private val close = MenuRow(context, ui, R.drawable.uv_close, "Закрыть", ui.p.DANGER, leaving { window?.let { VisionSession.windows.close(it) } })

    // The lines, and what 3D leads to in their place.
    private val lines = ui.column()
    private val formats = ui.column()
    private val formatRow = ui.row(Gravity.TOP)
    private val swap = MenuRow(context, ui, R.drawable.uv_transfer, "Поменять глаза") {
        prefs.video3dSwap = !prefs.video3dSwap
        window?.let { show(it) }
    }
    private val turned = Glide(this) { place ->
        lines.translationX = -ui.dp(SHIFT) * place
        lines.alpha = (1 - place * 2).coerceIn(0f, 1f)
        lines.show(place < 0.5f, gone = View.INVISIBLE)
        formats.translationX = ui.dp(SHIFT) * (1 - place)
        formats.alpha = (place * 2 - 1).coerceIn(0f, 1f)
        formats.show(place > 0.5f, gone = View.INVISIBLE)
    }

    init {
        for (row in arrayOf(places, shapes, formatRow, lines, formats)) row.clipChildren = false
        column.addView(places, ui.lp(Ui.MATCH))
        placeName.gravity = Gravity.CENTER
        column.addView(placeName, ui.lp(Ui.MATCH, top = D.TINY, bottom = D.INSET))
        for ((shape, sketch, title) in SHAPES) {
            shapes.addView(PictureButton(context, ui, sketch, title, named = true, click = leaving { window?.let { give(it, shape) } }), ui.lp(0, Ui.WRAP, 1f))
        }
        column.addView(shapes, ui.lp(Ui.MATCH, bottom = D.GAP))

        lines.addView(moving, ui.lp(Ui.MATCH, bottom = D.GAP))
        for (row in listOf(pin, video, direct, keep)) lines.addView(row, ui.lp(Ui.MATCH))
        lines.addView(ui.rule(), ui.lp(Ui.MATCH, D.HAIR_DP, left = D.INSET, right = D.INSET, top = D.DENSE, bottom = D.DENSE))
        lines.addView(close, ui.lp(Ui.MATCH))

        formats.addView(MenuRow(context, ui, R.drawable.uv_back, "3D-видео") { turn(false) }, ui.lp(Ui.MATCH))
        for ((format, sketch, title) in FORMATS) {
            formatRow.addView(
                PictureButton(context, ui, sketch, title, named = true) {
                    prefs.video3d = format
                    window?.let { show(it) }
                },
                ui.lp(0, Ui.WRAP, 1f),
            )
        }
        formats.addView(formatRow, ui.lp(Ui.MATCH, top = D.GAP, bottom = D.GAP))
        formats.addView(swap, ui.lp(Ui.MATCH))
        val area = FrameLayout(context)
        area.clipChildren = false
        area.addView(lines, LayoutParams(Ui.MATCH, Ui.WRAP))
        area.addView(formats, LayoutParams(Ui.MATCH, Ui.WRAP))
        column.addView(area, ui.lp(Ui.MATCH))
        turned.to(0f, jump = true)
    }

    /** Leads to the kinds of 3D and back, in the same place, so that the pane stays as it is. */
    private fun turn(toFormats: Boolean) = turned.to(if (toFormats) 1f else 0f, jump = false)

    fun show(shown: VdWindow) {
        if (opening || shown !== window) turned.to(0f, jump = true)
        window = shown
        val windows = VisionSession.windows
        val desk = windows.desk
        val screen = desk.screenOf(shown)
        head(
            shown.title.ifEmpty { "Окно" }, shown.packageName?.let { AppRepository.find(it)?.icon },
            if (shown.remote) R.drawable.uv_computer else R.drawable.uv_window,
        )
        places.show(screen != null)
        placeName.show(screen != null)
        if (screen != null) showPlaces(shown, screen)
        shapes.show(screen == null && !shown.remote)
        val shape = Shape.of(shown)
        SHAPES.forEachIndexed { index, (each, _, _) -> (shapes.getChildAt(index) as PictureButton).choose(each == shape) }

        toScreen.show(desk.screens.any { it.id != shown.screen })
        toScreen.call(if (screen == null) "На экран" else "На другой экран")
        toSpace.show(screen != null)
        moving.show(toScreen.visibility == View.VISIBLE || toSpace.visibility == View.VISIBLE)
        pin.check(shown.pinned)
        val format = prefs.video3d
        video.lead(FORMATS.first { it.first == packed(format) }.third)
        FORMATS.forEachIndexed { index, (each, _, _) -> (formatRow.getChildAt(index) as PictureButton).choose(each == packed(format)) }
        swap.check(prefs.video3dSwap)
        swap.isEnabled = format != Video3d.OFF
        swap.alpha = if (swap.isEnabled) 1f else 0.4f
        direct.show(shown.packageName != null && !shown.remote)
        keep.show(shown.packageName != null)
        keep.check(shown.packageName in prefs.dockApps)
    }

    private fun showPlaces(shown: VdWindow, screen: DeskScreen) {
        val next = Zone.places(screen.width, screen.height)
        if (next != zones) {
            zones = next
            places.removeAllViews()
            next.forEachIndexed { index, zone ->
                val sketch = Sketch(listOf(RectF(zone.left, zone.top, zone.right, zone.bottom)), screen.width / screen.height.toFloat(), framed = true)
                val button = PictureButton(context, ui, sketch, nameOf(zone), named = false, click = leaving { window?.let { desktop.setZone(it, zone) } })
                button.onPointed = { on ->
                    pointed = if (on) index else if (pointed == index) -1 else pointed
                    namePlace()
                }
                places.addView(button, ui.lp(0, D.ACTION, 1f))
            }
            pointed = -1
        }
        zones.forEachIndexed { index, zone -> (places.getChildAt(index) as PictureButton).choose(zone == shown.zone) }
        namePlace()
    }

    /** The place the pointer is on, or the one the window has. */
    private fun namePlace() {
        val at = if (pointed >= 0) pointed else zones.indexOf(window?.zone)
        placeName.say(if (at >= 0) places.getChildAt(at).contentDescription else "Лежит свободно")
    }

    private fun give(window: VdWindow, shape: Shape) = when (shape) {
        Shape.SMALL -> desktop.setSize(window, 1120, 630)
        Shape.NORMAL -> desktop.setSize(window, prefs.spaceWindowWidth, prefs.spaceWindowHeight)
        Shape.TALL -> desktop.setSize(window, 640, 960)
        Shape.FULL -> if (!window.fills) desktop.toggleFill(window) else Unit
    }

    /** From now on the app has the glasses to itself: at their full rate, and even if it does not let itself be shown in a window. */
    private fun openDirectly(window: VdWindow) {
        val app = window.packageName?.let { AppRepository.find(it) } ?: return
        prefs.directApps = prefs.directApps + app.packageName
        VisionSession.showMessage("«${app.label}» теперь открывается прямо на очках. Вернуть окно можно в настройках.", null, asked = true)
        VisionSession.windows.close(window)
        VisionSession.launchApp(app)
    }

    /** What a window that stands free looks like. */
    private enum class Shape {
        SMALL, NORMAL, TALL, FULL;

        companion object {
            fun of(window: VdWindow): Shape? = when {
                window.pinned -> null
                window.fills -> FULL
                window.width == VisionSession.prefs.spaceWindowWidth && window.height == VisionSession.prefs.spaceWindowHeight -> NORMAL
                window.height > window.width -> TALL
                window.width < VisionSession.prefs.spaceWindowWidth * 0.9 -> SMALL
                else -> NORMAL
            }
        }
    }

    private companion object {
        /** As far as the pane's own edge leaves room for. */
        const val SHIFT = 14
        val WHOLE = RectF(0f, 0f, 1f, 1f)

        val SHAPES = listOf(
            Triple(Shape.SMALL, Sketch(listOf(RectF(0.24f, 0.24f, 0.76f, 0.76f)), framed = true), "Маленькое"),
            Triple(Shape.NORMAL, Sketch(listOf(RectF(0.12f, 0.12f, 0.88f, 0.88f)), framed = true), "Обычное"),
            Triple(Shape.TALL, Sketch(listOf(RectF(0.34f, 0.08f, 0.66f, 0.92f)), framed = true), "Высокое"),
            Triple(Shape.FULL, Sketch(listOf(WHOLE), framed = true), "Во весь экран"),
        )

        val FORMATS = listOf(
            Triple(Video3d.OFF, Sketch(listOf(WHOLE)), "Выкл"),
            Triple(Video3d.SBS_HALF, Sketch(listOf(RectF(0f, 0f, 0.5f, 1f), RectF(0.5f, 0f, 1f, 1f))), "Рядом"),
            Triple(Video3d.TB_HALF, Sketch(listOf(RectF(0f, 0f, 1f, 0.5f), RectF(0f, 0.5f, 1f, 1f))), "Одна над другой"),
        )

        /** The two ways the eyes' pictures lie, whatever their resolution. */
        fun packed(format: Video3d) = when (format) {
            Video3d.OFF -> Video3d.OFF
            Video3d.SBS_HALF, Video3d.SBS_FULL -> Video3d.SBS_HALF
            Video3d.TB_HALF, Video3d.TB_FULL -> Video3d.TB_HALF
        }

        fun nameOf(zone: Zone): String = when (zone) {
            Zone.FULL -> "Весь экран"
            Zone.LEFT -> "Левая половина"
            Zone.RIGHT -> "Правая половина"
            Zone.TOP -> "Верхняя половина"
            Zone.BOTTOM -> "Нижняя половина"
            Zone.LEFT_THIRD -> "Левая треть"
            Zone.MIDDLE_THIRD -> "Посередине"
            Zone.RIGHT_THIRD -> "Правая треть"
            Zone.TOP_LEFT -> "Левый верхний угол"
            Zone.TOP_RIGHT -> "Правый верхний угол"
            Zone.BOTTOM_LEFT -> "Левый нижний угол"
            else -> "Правый нижний угол"
        }
    }
}

/** What can be done with one screen: its shape and size, its place among the others. */
@SuppressLint("ViewConstructor")
class ScreenMenu(context: Context, ui: Ui) : MenuPane(context, ui) {
    private var id = 0
    private val desk get() = VisionSession.windows.desk
    private val shapes = ui.row(Gravity.TOP)
    private val sizes = PairRow(context, ui)
    private val smaller = sizes.add(R.drawable.uv_minus, "Меньше") { resize(1 / STEP) }
    private val larger = sizes.add(R.drawable.uv_plus, "Больше") { resize(STEP) }
    private val moving = PairRow(context, ui)
    private val left = moving.add(R.drawable.uv_back, "Левее") { move(-1) }
    private val right = moving.add(R.drawable.uv_forward, "Правее") { move(1) }
    private val more = MenuRow(context, ui, R.drawable.uv_plus, "Добавить экран", click = leaving { VisionSession.desktop.addScreen() })
    private val remove = MenuRow(context, ui, R.drawable.uv_close, "Убрать экран", ui.p.DANGER, leaving { VisionSession.desktop.removeScreen(id) })

    init {
        shapes.clipChildren = false
        for ((sketch, title, size) in SHAPES) {
            shapes.addView(
                PictureButton(context, ui, sketch, title, named = true) { desk.screen(id)?.let { VisionSession.desktop.reshape(id, size(it)) } },
                ui.lp(0, Ui.WRAP, 1f),
            )
        }
        column.addView(shapes, ui.lp(Ui.MATCH, bottom = D.INSET))
        column.addView(sizes, ui.lp(Ui.MATCH))
        column.addView(moving, ui.lp(Ui.MATCH, top = D.GAP))
        column.addView(more, ui.lp(Ui.MATCH, top = D.GAP))
        column.addView(ui.rule(), ui.lp(Ui.MATCH, D.HAIR_DP, left = D.INSET, right = D.INSET, top = D.DENSE, bottom = D.DENSE))
        column.addView(remove, ui.lp(Ui.MATCH))
    }

    fun show(shown: Int) {
        id = shown
        val screen = desk.screen(id) ?: return
        val row = desk.screens.sortedBy { it.yaw }
        val at = row.indexOf(screen)
        head(if (row.size > 1) "Экран ${at + 1}" else "Экран", null, R.drawable.uv_displays)
        val aspect = screen.width / screen.height.toFloat()
        SHAPES.forEachIndexed { index, (_, _, size) ->
            (shapes.getChildAt(index) as PictureButton).choose(size(screen).let { abs(it.width / it.height.toFloat() - aspect) < 0.03f })
        }
        smaller.allow(screen.zoom > SMALLEST)
        larger.allow(screen.zoom < LARGEST)
        moving.show(row.size > 1)
        left.allow(desk.neighbour(screen, -1) != null)
        right.allow(desk.neighbour(screen, 1) != null)
        more.show(row.size < DeskScreen.MAX)
    }

    /** Seen larger or smaller; its neighbours make room. */
    private fun resize(by: Double) {
        val screen = desk.screen(id) ?: return
        VisionSession.windows.change { resize(screen.copy(zoom = (screen.zoom * by).coerceIn(SMALLEST, LARGEST))) }
    }

    /** Changes places with the neighbour on that side. */
    private fun move(step: Int) {
        val screen = desk.screen(id) ?: return
        val other = desk.neighbour(screen, step) ?: return
        VisionSession.windows.change { swap(screen, other) }
    }

    private companion object {
        const val STEP = 1.15
        const val SMALLEST = 0.5
        const val LARGEST = 2.0

        fun sketch(aspect: Float) = Sketch(listOf(RectF(0f, 0f, 1f, 1f)), aspect)

        val SHAPES: List<Triple<Sketch, String, (DeskScreen) -> Size>> = listOf(
            Triple(sketch(16 / 9f), "Обычный") { s -> Size(s.height * 16 / 9, s.height) },
            Triple(sketch(21 / 9f), "Широкий") { s -> Size(s.height * 21 / 9, s.height) },
            Triple(sketch(32 / 9f), "Очень широкий") { s -> Size(s.height * 32 / 9, s.height) },
            Triple(sketch(10 / 16f), "Высокий") { s -> Size(s.height * 10 / 16, s.height) },
        )
    }
}
