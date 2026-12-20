package com.unrealvision.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unrealvision.Prefs
import com.unrealvision.WindowMode
import com.unrealvision.core.layout.Arrangement
import com.unrealvision.core.layout.ScreenLayout
import com.unrealvision.core.layout.ScreenShape
import com.unrealvision.core.layout.ScreenSpec
import com.unrealvision.privileged.PrivilegedClient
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
    private val column = ui.column()
    var selected = VisionSession.windows.primaryScreen
    private var lastView: List<Any?>? = null
    private val listener: () -> Unit = { rebuild() }
    private var rebuildPending = false

    init {
        isFillViewport = true
        column.setPadding(0, 0, 0, ui.dp(D.END))
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        rebuild()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        prefs.addListener(listener)
        VisionSession.addListener(listener)
        rebuild()
    }

    override fun onDetachedFromWindow() {
        prefs.removeListener(listener)
        VisionSession.removeListener(listener)
        super.onDetachedFromWindow()
    }

    private fun rebuild() {
        if (rebuildPending) return
        rebuildPending = true
        post {
            rebuildPending = false
            if (isAttachedToWindow) build()
        }
    }

    private fun build() {
        val windows = VisionSession.windows
        val live = VisionSession.canNavigateDesktops
        val active = if (live) windows.activeDesktop else -1
        val focused = windows.focused
        val model = listOf(prefs.desktopCount, prefs.desktopArrangement, prefs.desktopScreensText,
            prefs.desktopPrimary, prefs.desktopGap, prefs.glassesFov, prefs.desktopTaskbar, prefs.desktopBringToFront,
            prefs.windowMode, selected, windows.displaySize, VisionSession.glassesDisplay != null, active, PrivilegedClient.isReady, focused?.key,
            focused?.title, focused?.slot, windows.windows.map { Triple(it.key, it.slot, it.title) })
        if (model == lastView) return
        lastView = model
        column.removeAllViews()
        val count = prefs.desktopCount.coerceIn(1, ScreenLayout.MAX_SCREENS)
        val specs = prefs.desktopScreens
        selected = selected.coerceIn(0, count - 1)
        val on = VisionSession.prefs.windowMode == WindowMode.DESKTOPS
        val primary = prefs.desktopPrimary.takeIf { it in 0 until count } ?: ((count - 1) / 2)

        column.addView(ui.label("Мультидисплей", D.HEAD, bold = true), ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.TINY))
        column.addView(
            ui.label(
                if (on) "Включён: $count ${screensWord(count)}, ${prefs.desktopArrangement.label.lowercase()}."
                else "Выключен. Настройте экраны и нажмите «Включить».",
                D.CAPTION, if (on) ui.p.OK else ui.p.TEXT_DIM,
            ),
            ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.COMPACT),
        )

        val preview = ArrangementPreview(context, ui, windows.screens, primary, selected, active,
            windows.focal, windows.screenGapAngle) { index ->
            selected = index
            build()
        }
        column.addView(preview, ui.lp(Ui.MATCH, D.MAP, bottom = D.GAP))
        if (count > 1) {
            chips((0 until count).map { "${it + 1}" to it }, selected) {
                selected = it
                build()
            }
        }
        if (live) {
            val names = windows.windowsOn(selected).joinToString(" · ") { it.title.ifEmpty { "Окно" } }.ifEmpty { "пусто" }
            note("Экран ${selected + 1} · $names")
            note("Экран ${active + 1} · курсор здесь")
            val jumps = ui.flow()
            jumps.addView(ui.button("Показать", true) { VisionSession.visitDesktop(selected) })
            jumps.addView(ui.button("Открыть здесь") { VisionSession.visitDesktop(selected, apps = true) })
            if (focused != null && focused.slot != selected) {
                jumps.addView(ui.button("Перенести · ${focused.title.ifEmpty { "Окно" }}") {
                    if (focused in windows.windows && VisionSession.canNavigateDesktops) {
                        windows.moveToScreen(focused, selected)
                        VisionSession.activateWindow(focused)
                        VisionSession.showDesktop(selected)
                    }
                })
            }
            column.addView(jumps, ui.lp(Ui.MATCH, bottom = D.GAP))
        }
        if (on && !PrivilegedClient.isReady) note("Выбранный режим ждёт встроенный доступ — пока работает прямой вывод.")
        if (on && VisionSession.glassesDisplay == null) note("Очки не подключены")
        note("Так экраны стоят вокруг вас; пунктир — то, что очки показывают сразу. Нажмите на экран, чтобы настроить его.")
        addModeActions(on)

        label("Количество экранов")
        chips((1..ScreenLayout.MAX_SCREENS).map { "$it" to it }, count) { next ->
            prefs.batch {
                desktopScreens = ScreenSpec.fit(specs, next)
                desktopCount = next
                if (desktopPrimary >= next) desktopPrimary = -1
            }
        }

        label("Расположение")
        chips(Arrangement.entries.map { it.label to it }, prefs.desktopArrangement) { prefs.desktopArrangement = it }

        stepper("Промежуток между экранами", "${prefs.desktopGap}°", {
            prefs.desktopGap = (prefs.desktopGap - 1).coerceAtLeast(0)
        }) { prefs.desktopGap = (prefs.desktopGap + 1).coerceAtMost(15) }

        // The selected screen.
        label("Экран ${selected + 1}" + if (selected == primary) " — главный" else "")
        chips((0 until count).map { "${it + 1}" to it }, selected) {
            selected = it
            build()
        }
        val spec = specs[selected]
        chips(ScreenShape.entries.map { it.label to it }, spec.shape) { shape ->
            prefs.desktopScreens = specs.toMutableList().also { it[selected] = spec.copy(shape = shape) }
        }
        stepper("Размер (высота от поля зрения)", "${spec.sizePercent} %", {
            prefs.desktopScreens = specs.toMutableList().also {
                it[selected] = spec.copy(sizePercent = (spec.sizePercent - 10).coerceAtLeast(ScreenSpec.MIN_SIZE))
            }
        }) {
            prefs.desktopScreens = specs.toMutableList().also {
                it[selected] = spec.copy(sizePercent = (spec.sizePercent + 10).coerceAtMost(ScreenSpec.MAX_SIZE))
            }
        }
        val row = ui.flow()
        row.addView(ui.button("Сделать главным", size = D.CAPTION) { prefs.desktopPrimary = selected })
        row.addView(ui.button("Всем такой же", size = D.CAPTION) { prefs.desktopScreens = List(count) { spec } })
        column.addView(row, ui.lp(Ui.MATCH, Ui.WRAP, top = D.DENSE, bottom = D.TINY))
        note("Главный экран стоит прямо перед вами после «Центрировать» и при включении. 9:16 — вертикальный, как телефон (мессенджеры, ленты); 21:9 — широкий, его осматривают поворотом головы.")

        toggle("Панель задач внизу каждого экрана", prefs.desktopTaskbar) { prefs.desktopTaskbar = it }
        toggle("Поворачивать экраны к выбранному окну", prefs.desktopBringToFront) { prefs.desktopBringToFront = it }
        note(
            "Со стабилизацией («Плавное следование» или «Закреплён») экраны стоят в пространстве — поверните голову к нужному. " +
                "Курсор переходит с экрана на экран через их края, как между мониторами. Без стабилизации виден один экран: " +
                "уведите курсор за край — появится соседний.",
        )
        note(
            "Если приложение показывает чёрный экран, оно запрещает показ на виртуальных экранах (банки, защищённое видео) — " +
                "так устроен Android. Такие приложения открывайте в «Прямом» режиме.",
        )

    }

    private fun addModeActions(on: Boolean) {
        if (on) {
            val actions = ui.flow()
            if (VisionSession.canNavigateDesktops) actions.addView(ui.button("Центрировать", size = D.SMALL) { VisionSession.recenterPrimary() })
            actions.addView(
                ui.button("Выключить", size = D.SMALL) {
                    val back = prefs.desktopPreviousMode.takeIf { it != WindowMode.DESKTOPS } ?: WindowMode.VIRTUAL
                    VisionSession.setMode(if (PrivilegedClient.isReady) back else WindowMode.NATIVE)
                },
            )
            column.addView(actions, ui.lp(Ui.MATCH, Ui.WRAP, top = D.INSET))
        } else {
            column.addView(
                ui.button("Включить мультидисплей", accent = true) {
                    if (!PrivilegedClient.isReady) {
                        VisionSession.showMessage("Нужен встроенный доступ — запустите его на главном экране приложения.")
                    } else {
                        VisionSession.setMode(WindowMode.DESKTOPS)
                    }
                },
                ui.lp(Ui.MATCH, Ui.WRAP, top = D.INSET),
            )
        }
    }

    private fun screensWord(count: Int): String = when {
        count % 10 == 1 && count % 100 != 11 -> "экран"
        count % 10 in 2..4 && count % 100 !in 12..14 -> "экрана"
        else -> "экранов"
    }

    // ------------------------------------------------------------ building blocks

    private fun label(text: String) {
        column.addView(ui.rule(), ui.lp(Ui.MATCH, D.HAIR_DP, top = D.GAP))
        column.addView(ui.label(text, D.BODY, ui.p.TEXT, bold = true), ui.lp(Ui.MATCH, top = D.INSET, bottom = D.GAP))
    }

    private fun note(text: String) {
        column.addView(ui.label(text, D.CAPTION, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, Ui.WRAP, top = D.TINY, bottom = D.TINY))
    }

    private fun <T> chips(options: List<Pair<String, T>>, current: T, onPick: (T) -> Unit) {
        val numeric = options.all { it.second is Int }
        val fit = numeric && !ui.compact && ui.phone && options.size * (D.HIT + D.TINY) <= context.resources.configuration.screenWidthDp - D.GUTTER * 2
        val choices = if (fit) ui.flow(options.size, equal = true) else ui.flow()
        for ((title, value) in options) {
            val chip = ui.chip(title, value == current) { onPick(value) }
            if (numeric) {
                val id = value as Int
                chip.contentDescription = if (options.first().second == 0) "Экран ${id + 1}" else "$id ${screensWord(id)}"
            }
            if (numeric && options.first().second == 0) ui.selectTab(chip, value == current)
            choices.addView(chip)
        }
        column.addView(choices, ui.lp(Ui.MATCH, bottom = D.TINY))
    }

    private fun stepper(title: String, value: String, minus: () -> Unit, plus: () -> Unit) {
        label(title)
        val row = ui.row()
        row.addView(ui.button("−", onClick = minus).apply { contentDescription = "− $title" }, ui.lp(D.ACTION))
        val readout = ui.label(value, D.BODY, ui.p.ACCENT)
        readout.gravity = android.view.Gravity.CENTER
        readout.typeface = D.digits
        row.addView(readout, ui.lp(0, Ui.WRAP, 1f))
        row.addView(ui.button("+", onClick = plus).apply { contentDescription = "+ $title" }, ui.lp(D.ACTION))
        column.addView(row, ui.lp(Ui.MATCH, bottom = D.TINY))
    }

    private fun toggle(title: String, value: Boolean, onChange: (Boolean) -> Unit) {
        val row = ui.row()
        row.addView(ui.label(title, D.CAPTION), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        val toggle = ui.chip(if (value) "Вкл" else "Выкл", value, D.CAPTION) { onChange(!value) }
        toggle.contentDescription = "$title, ${toggle.text}"
        row.addView(toggle)
        column.addView(row, ui.lp(Ui.MATCH, Ui.WRAP, top = D.COMPACT, bottom = D.FINE))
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
