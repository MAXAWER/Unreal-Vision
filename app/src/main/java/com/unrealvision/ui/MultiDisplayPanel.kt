package com.unrealvision.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ScrollView
import com.unrealvision.Prefs
import com.unrealvision.WindowMode
import com.unrealvision.core.layout.Arrangement
import com.unrealvision.core.layout.ScreenLayout
import com.unrealvision.core.layout.ScreenShape
import com.unrealvision.core.layout.ScreenSpec
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.scene.VdWindow
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import kotlin.math.atan

/**
 * The multi-display settings, the same on the phone and in the launcher on the glasses: how many
 * screens, how they stand, the shape and size of each, which one is in front, and the switch
 * that turns the mode on and off. A drawing shows the arrangement as seen by the user.
 */
@SuppressLint("ViewConstructor")
class MultiDisplayPanel(context: Context, private val ui: Ui, private val prefs: Prefs) : ScrollView(context) {
    private val form = Form(ui)
    private val stage = FrameLayout(context)
    var selected = VisionSession.windows.primaryScreen
        set(value) {
            field = value
            sync()
        }
    private var shape: List<Any?>? = null
    private var drawn: List<Any?>? = null
    private val listener: () -> Unit = { schedule() }
    private var pending = false

    init {
        isVerticalScrollBarEnabled = false
        form.column.setPadding(0, 0, 0, ui.dp(D.END))
        addView(form.column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        sync()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        prefs.addListener(listener)
        VisionSession.addListener(listener)
        sync()
    }

    override fun onDetachedFromWindow() {
        prefs.removeListener(listener)
        VisionSession.removeListener(listener)
        super.onDetachedFromWindow()
    }

    private fun schedule() {
        if (pending) return
        pending = true
        post {
            pending = false
            if (isAttachedToWindow) sync()
        }
    }

    private val count get() = prefs.desktopCount.coerceIn(1, ScreenLayout.MAX_SCREENS)
    private val primary get() = prefs.desktopPrimary.takeIf { it in 0 until count } ?: ((count - 1) / 2)
    private val on get() = prefs.windowMode == WindowMode.DESKTOPS
    private val spec get() = prefs.desktopScreens[selected]

    private fun edit(change: (ScreenSpec) -> ScreenSpec) {
        val index = selected
        prefs.desktopScreens = prefs.desktopScreens.toMutableList().also { it[index] = change(it[index]) }
    }

    /** Lays the rows out anew only when there are others to show; otherwise only their values change. */
    private fun sync() {
        if (selected !in 0 until count) {
            selected = selected.coerceIn(0, count - 1)
            return
        }
        val windows = VisionSession.windows
        val live = VisionSession.canNavigateDesktops && !windows.spatial
        val focused = windows.focused.takeIf { live }
        val names = if (live) windows.windowsOn(selected).joinToString(", ") { it.title.ifEmpty { "Окно" } }.ifEmpty { "Пусто" } else null
        val next = listOf(count, selected, primary, on, live, names, focused?.key, focused?.slot, PrivilegedClient.isReady, VisionSession.glassesDisplay != null)
        if (next != shape) {
            shape = next
            form.clear()
            build(names, focused)
        }
        draw(if (live) windows.activeDesktop else -1)
        form.refresh()
    }

    private fun draw(active: Int) {
        val windows = VisionSession.windows
        val next = listOf(prefs.desktopScreensText, prefs.desktopArrangement, prefs.desktopGap, prefs.glassesFov, count, selected, primary, active, windows.displaySize)
        if (next == drawn && stage.childCount > 0) return
        drawn = next
        stage.removeAllViews()
        stage.addView(ArrangementPreview(context, ui, windows.screens, primary, selected, active, windows.focal, windows.screenGapAngle) { selected = it })
    }

    private fun build(names: String?, focused: VdWindow?) {
        val windows = VisionSession.windows
        form.title("Мониторы")
        form.add(stage, ui.lp(Ui.MATCH, D.MAP, bottom = D.INSET))
        if (on) {
            val actions = ui.row()
            if (names != null) actions.addView(ui.button("По центру") { VisionSession.recenterPrimary() }, ui.lp(0, Ui.WRAP, 1f, right = D.GAP))
            actions.addView(ui.button("Выключить") {
                val back = prefs.desktopPreviousMode.takeIf { it != WindowMode.DESKTOPS } ?: WindowMode.SPACE
                VisionSession.setMode(back)
            }.also { it.setTextColor(ui.p.DANGER) }, ui.lp(0, Ui.WRAP, 1f))
            form.add(actions, ui.lp(Ui.MATCH))
        } else {
            form.add(ui.button("Включить мониторы", accent = true) {
                if (PrivilegedClient.isReady) VisionSession.setMode(WindowMode.DESKTOPS)
                else VisionSession.showMessage("Сначала настройте встроенный доступ — он на главном экране приложения.")
            }, ui.lp(Ui.MATCH))
        }
        form.note(
            when {
                on && !PrivilegedClient.isReady -> "Мониторы ждут встроенный доступ, пока работает прямой вывод."
                on && VisionSession.glassesDisplay == null -> "Включены. Появятся, когда подключите очки."
                else -> "Пунктир — то, что очки показывают сразу. Остальное увидите, повернув голову."
            },
        )

        form.choice("Сколько", (1..ScreenLayout.MAX_SCREENS).map { "$it" to it }, { count }) { next ->
            prefs.batch {
                desktopScreens = ScreenSpec.fit(desktopScreens, next)
                desktopCount = next
                if (desktopPrimary >= next) desktopPrimary = -1
            }
        }
        form.choice("Как стоят", Arrangement.entries.map { it.label to it }, { prefs.desktopArrangement }) { prefs.desktopArrangement = it }
        form.slider("Промежуток", 0..15, 1, { "$it°" }, { prefs.desktopGap }) { prefs.desktopGap = it }
        form.gap()

        form.heading(if (count == 1) "Экран" else "Экран ${selected + 1}" + if (selected == primary) " — главный" else "")
        if (count > 1) form.choice("Какой настроить", (0 until count).map { "${it + 1}" to it }, { selected }) { selected = it }
        form.choice("Форма", ScreenShape.entries.map { it.label to it }, { spec.shape }) { shape -> edit { it.copy(shape = shape) } }
        form.slider("Высота", ScreenSpec.MIN_SIZE..ScreenSpec.MAX_SIZE, 10, { "$it %" }, { spec.sizePercent }) { size -> edit { it.copy(sizePercent = size) } }
        if (count > 1) {
            if (selected != primary) form.action("Сделать главным") { prefs.desktopPrimary = selected }
            form.action("Остальным такой же") { prefs.desktopScreens = List(count) { spec } }
        }
        if (names != null) {
            form.readout("Сейчас на нём") { names }
            form.action("Показать") { VisionSession.visitDesktop(selected) }
            form.action("Открыть приложение здесь") { VisionSession.visitDesktop(selected, apps = true) }
            if (focused != null && focused.slot != selected) {
                form.action("Перенести сюда: ${focused.title.ifEmpty { "Окно" }}") {
                    if (focused in windows.windows && VisionSession.canNavigateDesktops) {
                        windows.moveToScreen(focused, selected)
                        VisionSession.activateWindow(focused)
                        VisionSession.showDesktop(selected)
                    }
                }
            }
        }
        form.note("Главный стоит прямо перед вами. 9:16 удобен для чатов и лент, 21:9 — для работы вширь.")

        form.toggle("Панель задач на каждом экране", { prefs.desktopTaskbar }) { prefs.desktopTaskbar = it }
        form.toggle("Поворачивать к выбранному окну", { prefs.desktopBringToFront }) { prefs.desktopBringToFront = it }
        form.note("Курсор переходит с экрана на экран через края, как между настоящими мониторами.")
    }
}

/**
 * The screens as the user sees them, by direction: each one where it stands and as big as it
 * looks. The dashed frame is what the glasses show at once.
 */
@SuppressLint("ViewConstructor")
class ArrangementPreview(
    context: Context,
    private val ui: Ui,
    private val layout: ScreenLayout,
    private val primary: Int,
    private val selected: Int,
    private val active: Int,
    private val focal: Double,
    private val gap: Double,
    private val onSelect: (Int) -> Unit,
) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG)
    private val boxes = Array(layout.count) { RectF() }
    private val box = RectF()
    private val degrees = Array(layout.count) { layout.angularBounds(it, focal, gap) }
    private val numbers = Array(layout.count) { (it + 1).toString() }
    private val backdrop = android.graphics.RectF()
    private var down = -1

    init {
        stroke.style = Paint.Style.STROKE
        text.textAlign = Paint.Align.CENTER
        text.color = ui.p.TEXT
        dashed.style = Paint.Style.STROKE
        dashed.color = Palette.TEXT_DIM
        dashed.strokeWidth = ui.dp(D.PEN).toFloat()
        dashed.pathEffect = DashPathEffect(floatArrayOf(ui.dp(D.MAP_DASH).toFloat(), ui.dp(D.TINY).toFloat()), 0f)
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val minLeft = degrees.minOf { it[0] }
        val minTop = degrees.minOf { it[1] }
        val maxRight = degrees.maxOf { it[2] }
        val maxBottom = degrees.maxOf { it[3] }
        var minX = minLeft
        var maxX = maxRight
        var minY = minTop
        var maxY = maxBottom
        backdrop.set(0f, 0f, width.toFloat(), height.toFloat())
        fill.color = Palette.PANEL
        val corner = ui.dp(D.PLATE).toFloat()
        canvas.drawRoundRect(backdrop, corner, corner, fill)
        fill.color = Palette.STROKE
        val spacing = ui.dp(D.SPACE).coerceAtLeast(1)
        for (x in spacing until (width - spacing / 2) step spacing) {
            for (y in spacing until (height - spacing / 2) step spacing) canvas.drawCircle(x.toFloat(), y.toFloat(), ui.density, fill)
        }
        // The glasses' own view, centred on the primary screen.
        val viewHalfW = Math.toDegrees(atan(layout.view.width / 2.0 / focal))
        val viewHalfH = Math.toDegrees(atan(layout.view.height / 2.0 / focal))
        val centreX = Math.toDegrees(layout.yaw(primary, focal, gap))
        val centreY = -Math.toDegrees(layout.pitch(primary, focal, gap))
        minX = minOf(minX, centreX - viewHalfW)
        maxX = maxOf(maxX, centreX + viewHalfW)
        minY = minOf(minY, centreY - viewHalfH)
        maxY = maxOf(maxY, centreY + viewHalfH)

        val pad = ui.dp(D.GUTTER).toFloat()
        val scale = minOf((width - 2 * pad) / (maxX - minX), (height - 2 * pad) / (maxY - minY)).toFloat()
        val offsetX = (width - (maxX - minX).toFloat() * scale) / 2 - minX.toFloat() * scale
        val offsetY = (height - (maxY - minY).toFloat() * scale) / 2 - minY.toFloat() * scale
        fun map(r: DoubleArray, out: RectF) = out.set(
            r[0].toFloat() * scale + offsetX, r[1].toFloat() * scale + offsetY,
            r[2].toFloat() * scale + offsetX, r[3].toFloat() * scale + offsetY,
        )

        text.typeface = D.digits
        for (i in 0 until layout.count) {
            map(degrees[i], boxes[i])
            val b = boxes[i]
            val selectedNow = i == selected
            val radius = minOf(ui.dp(D.CUT).toFloat(), b.width() / 4, b.height() / 4)
            fill.color = if (selectedNow) Palette.CARD_PRESSED else Palette.CARD
            canvas.drawRoundRect(b, radius, radius, fill)
            stroke.color = if (selectedNow) Palette.ACCENT else Palette.night.RIM
            stroke.strokeWidth = ui.density * if (selectedNow) 2.5f else 1.2f
            canvas.drawRoundRect(b, radius, radius, stroke)
            text.color = if (selectedNow) Palette.ACCENT else Palette.TEXT
            text.textSize = minOf(ui.sp(D.LEAD), b.width() * 0.85f, b.height() * 0.6f)
            val shape = layout.specs[i].shape.label
            val roomy = b.height() > ui.sp(D.LEAD) + ui.sp(D.SMALL) + ui.dp(D.SPACE) &&
                b.width() > ui.sp(D.SMALL) * shape.length
            val dy = if (roomy) -ui.dp(D.TINY).toFloat() else text.textSize * 0.35f
            if (text.textSize >= ui.dp(D.BADGE)) canvas.drawText(numbers[i], b.centerX(), b.centerY() + dy, text)
            if (roomy) {
                text.color = Palette.TEXT_DIM
                text.textSize = ui.sp(D.MICRO)
                canvas.drawText(shape, b.centerX(), b.centerY() + text.textSize * 1.25f, text)
            }
            if (i == active) {
                fill.color = Palette.night.OK
                canvas.drawCircle(b.centerX(), b.bottom + ui.dp(D.GAP), ui.dp(D.TINY).toFloat(), fill)
            }
        }
        box.set(
            ((centreX - viewHalfW) * scale + offsetX).toFloat(), ((centreY - viewHalfH) * scale + offsetY).toFloat(),
            ((centreX + viewHalfW) * scale + offsetX).toFloat(), ((centreY + viewHalfH) * scale + offsetY).toFloat(),
        )
        box.inset(-ui.dp(D.TINY).toFloat(), -ui.dp(D.TINY).toFloat())
        canvas.drawRoundRect(box, ui.dp(D.CUT).toFloat(), ui.dp(D.CUT).toFloat(), dashed)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        // Full-size number keys below the diagram remain available for very
        // small planes. Enlarge each miniature's hit area to at least 48 dp.
        val half = ui.dp(D.HIT) * 0.5f
        val hit = boxes.indexOfFirst { it.contains(event.x, event.y) }.takeIf { it >= 0 }
            ?: boxes.indices.filter { i ->
                val b = boxes[i]
                kotlin.math.abs(event.x - b.centerX()) <= maxOf(half, b.width() / 2) &&
                    kotlin.math.abs(event.y - b.centerY()) <= maxOf(half, b.height() / 2)
            }.minByOrNull { i -> kotlin.math.hypot(event.x - boxes[i].centerX(), event.y - boxes[i].centerY()) } ?: -1
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> down = hit
            MotionEvent.ACTION_CANCEL -> down = -1
            MotionEvent.ACTION_UP -> if (hit >= 0 && down == hit) {
                ui.feedback(this)
                onSelect(hit)
                down = -1
            }
        }
        return true
    }
}
