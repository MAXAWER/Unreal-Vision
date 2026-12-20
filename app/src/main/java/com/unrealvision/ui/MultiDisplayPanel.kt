package com.unrealvision.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unrealvision.Prefs
import com.unrealvision.WindowMode
import com.unrealvision.core.Size
import com.unrealvision.core.layout.Arrangement
import com.unrealvision.core.layout.ScreenLayout
import com.unrealvision.core.layout.ScreenShape
import com.unrealvision.core.layout.ScreenSpec
import com.unrealvision.core.tracking.ScreenProjection
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.VisionSession
import kotlin.math.atan

/**
 * The multi-display settings, the same on the phone and in the launcher on the glasses: how many
 * screens, how they stand, the shape and size of each, which one is in front, and the switch
 * that turns the mode on and off. A drawing shows the arrangement as seen by the user.
 */
@SuppressLint("ViewConstructor")
class MultiDisplayPanel(context: Context, private val ui: Ui, private val prefs: Prefs) : ScrollView(context) {
    private val column = ui.column()
    private var selected = 0
    private val listener: () -> Unit = { post { rebuild() } }
    private var rebuildPending = false

    init {
        isFillViewport = true
        column.setPadding(0, 0, ui.dp(8), ui.dp(24))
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
            build()
        }
    }

    private fun build() {
        column.removeAllViews()
        val count = prefs.desktopCount.coerceIn(1, ScreenLayout.MAX_SCREENS)
        val specs = prefs.desktopScreens
        selected = selected.coerceIn(0, count - 1)
        val on = VisionSession.prefs.windowMode == WindowMode.DESKTOPS
        val primary = prefs.desktopPrimary.takeIf { it in 0 until count } ?: ((count - 1) / 2)

        column.addView(ui.label("Мультидисплей", 20f, bold = true), ui.lp(Ui.MATCH, Ui.WRAP, bottom = 4))
        column.addView(
            ui.label(
                if (on) "Включён: $count ${screensWord(count)}, ${prefs.desktopArrangement.label.lowercase()}."
                else "Выключен. Настройте экраны и нажмите «Включить».",
                13f, if (on) Palette.OK else Palette.TEXT_DIM,
            ),
            ui.lp(Ui.MATCH, Ui.WRAP, bottom = 10),
        )

        val preview = ArrangementPreview(context, ui, layoutFor(specs), primary, selected) { index ->
            selected = index
            build()
        }
        column.addView(preview, ui.lp(Ui.MATCH, 170, bottom = 6))
        note("Так экраны стоят вокруг вас; пунктир — то, что очки показывают сразу. Нажмите на экран, чтобы настроить его.")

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
        val row = ui.row()
        row.addView(ui.button("Сделать главным", size = 13f) { prefs.desktopPrimary = selected }, ui.lp(0, Ui.WRAP, 1f))
        row.addView(ui.button("Всем такой же", size = 13f) { prefs.desktopScreens = List(count) { spec } }, ui.lp(0, Ui.WRAP, 1f, left = 8))
        column.addView(row, ui.lp(Ui.MATCH, Ui.WRAP, top = 6, bottom = 4))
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

        if (on) {
            val actions = ui.row()
            actions.addView(ui.button("Центрировать", size = 14f) { VisionSession.recenterView() }, ui.lp(0, Ui.WRAP, 1f))
            actions.addView(
                ui.button("Выключить", size = 14f) {
                    val back = prefs.desktopPreviousMode.takeIf { it != WindowMode.DESKTOPS } ?: WindowMode.VIRTUAL
                    VisionSession.setMode(back)
                },
                ui.lp(0, Ui.WRAP, 1f, left = 8),
            )
            column.addView(actions, ui.lp(Ui.MATCH, Ui.WRAP, top = 12))
        } else {
            column.addView(
                ui.button("Включить мультидисплей", accent = true) {
                    if (!PrivilegedClient.isReady) {
                        VisionSession.showMessage("Нужен встроенный доступ — запустите его на главном экране приложения.")
                    } else {
                        VisionSession.setMode(WindowMode.DESKTOPS)
                    }
                },
                ui.lp(Ui.MATCH, Ui.WRAP, top = 12),
            )
        }
    }

    private fun layoutFor(specs: List<ScreenSpec>): ScreenLayout {
        val view = Size(1920, 1080)
        val focal = ScreenProjection.focalLength(view.width, view.height, prefs.glassesFov.toFloat())
        val gap = (focal * kotlin.math.tan(Math.toRadians(prefs.desktopGap.toDouble()))).toInt().coerceAtLeast(16)
        return ScreenLayout(specs, prefs.desktopArrangement, view, gap)
    }

    private fun screensWord(count: Int): String = when {
        count % 10 == 1 && count % 100 != 11 -> "экран"
        count % 10 in 2..4 && count % 100 !in 12..14 -> "экрана"
        else -> "экранов"
    }

    // ------------------------------------------------------------ building blocks

    private fun label(text: String) {
        column.addView(ui.label(text, 14f, Palette.TEXT, bold = true), ui.lp(Ui.MATCH, Ui.WRAP, top = 12, bottom = 6))
    }

    private fun note(text: String) {
        column.addView(ui.label(text, 12f, Palette.TEXT_DIM), ui.lp(Ui.MATCH, Ui.WRAP, top = 4, bottom = 4))
    }

    private fun <T> chips(options: List<Pair<String, T>>, current: T, onPick: (T) -> Unit) {
        val row = ui.row()
        for ((title, value) in options) {
            row.addView(ui.chip(title, value == current, 13f) { onPick(value) }, ui.lp(right = 6))
        }
        val scroller = HorizontalScrollView(context)
        scroller.isHorizontalScrollBarEnabled = false
        scroller.addView(row)
        column.addView(scroller, ui.lp(Ui.MATCH, Ui.WRAP, bottom = 4))
    }

    private fun stepper(title: String, value: String, minus: () -> Unit, plus: () -> Unit) {
        val row = ui.row()
        row.addView(ui.label(title, 13f), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        row.addView(ui.button("−", size = 15f, onClick = minus), ui.lp(right = 6))
        row.addView(ui.label(value, 14f), ui.lp(right = 6))
        row.addView(ui.button("+", size = 15f, onClick = plus))
        column.addView(row, ui.lp(Ui.MATCH, Ui.WRAP, top = 8, bottom = 4))
    }

    private fun toggle(title: String, value: Boolean, onChange: (Boolean) -> Unit) {
        val row = ui.row()
        row.addView(ui.label(title, 13f), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        row.addView(ui.chip(if (value) "Вкл" else "Выкл", value, 13f) { onChange(!value) })
        column.addView(row, ui.lp(Ui.MATCH, Ui.WRAP, top = 10, bottom = 2))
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
    private val onSelect: (Int) -> Unit,
) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG)
    private val boxes = Array(layout.count) { RectF() }
    private val box = RectF()

    init {
        stroke.style = Paint.Style.STROKE
        text.textAlign = Paint.Align.CENTER
        text.color = Palette.TEXT
        dashed.style = Paint.Style.STROKE
        dashed.color = Palette.TEXT_DIM
        dashed.strokeWidth = ui.dp(1.5f).toFloat()
        dashed.pathEffect = DashPathEffect(floatArrayOf(ui.dp(5f).toFloat(), ui.dp(4f).toFloat()), 0f)
        isClickable = true
    }

    override fun onDraw(canvas: Canvas) {
        val focal = ScreenProjection.focalLength(layout.view.width, layout.view.height, 46f)
        val gap = Math.toRadians(3.0)
        // Every screen by direction and angular size, in degrees.
        var minX = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE
        var maxY = -Double.MAX_VALUE
        val degrees = Array(layout.count) { DoubleArray(4) }
        for (i in 0 until layout.count) {
            val size = layout.size(i)
            val halfW = Math.toDegrees(atan(size.width / 2.0 / focal))
            val halfH = Math.toDegrees(atan(size.height / 2.0 / focal))
            val cx = Math.toDegrees(layout.yaw(i, focal, gap))
            val cy = -Math.toDegrees(layout.pitch(i, focal, gap))
            degrees[i][0] = cx - halfW
            degrees[i][1] = cy - halfH
            degrees[i][2] = cx + halfW
            degrees[i][3] = cy + halfH
            minX = minOf(minX, cx - halfW)
            maxX = maxOf(maxX, cx + halfW)
            minY = minOf(minY, cy - halfH)
            maxY = maxOf(maxY, cy + halfH)
        }
        // The glasses' own view, centred on the primary screen.
        val viewHalfW = Math.toDegrees(atan(layout.view.width / 2.0 / focal))
        val viewHalfH = Math.toDegrees(atan(layout.view.height / 2.0 / focal))
        val centreX = (degrees[primary.coerceIn(0, layout.count - 1)][0] + degrees[primary.coerceIn(0, layout.count - 1)][2]) / 2
        val centreY = (degrees[primary.coerceIn(0, layout.count - 1)][1] + degrees[primary.coerceIn(0, layout.count - 1)][3]) / 2
        minX = minOf(minX, centreX - viewHalfW)
        maxX = maxOf(maxX, centreX + viewHalfW)
        minY = minOf(minY, centreY - viewHalfH)
        maxY = maxOf(maxY, centreY + viewHalfH)

        val pad = ui.dp(10).toFloat()
        val scale = minOf((width - 2 * pad) / (maxX - minX), (height - 2 * pad) / (maxY - minY)).toFloat()
        val offsetX = (width - (maxX - minX).toFloat() * scale) / 2 - minX.toFloat() * scale
        val offsetY = (height - (maxY - minY).toFloat() * scale) / 2 - minY.toFloat() * scale
        fun map(r: DoubleArray, out: RectF) = out.set(
            r[0].toFloat() * scale + offsetX, r[1].toFloat() * scale + offsetY,
            r[2].toFloat() * scale + offsetX, r[3].toFloat() * scale + offsetY,
        )

        text.textSize = ui.dp(13f).toFloat()
        for (i in 0 until layout.count) {
            map(degrees[i], boxes[i])
            val b = boxes[i]
            fill.color = if (i == selected) Palette.CARD_PRESSED else Palette.CARD
            canvas.drawRoundRect(b, ui.dp(5f).toFloat(), ui.dp(5f).toFloat(), fill)
            stroke.color = if (i == selected) Palette.ACCENT else Palette.STROKE
            stroke.strokeWidth = ui.dp(if (i == selected) 2.5f else 1.2f).toFloat()
            canvas.drawRoundRect(b, ui.dp(5f).toFloat(), ui.dp(5f).toFloat(), stroke)
            val name = "${i + 1}" + if (i == primary) " ★" else ""
            canvas.drawText(name, b.centerX(), b.centerY() - ui.dp(2f), text)
            text.textSize = ui.dp(10f).toFloat()
            canvas.drawText(layout.specs[i].shape.label, b.centerX(), b.centerY() + ui.dp(12f), text)
            text.textSize = ui.dp(13f).toFloat()
        }
        box.set(
            ((centreX - viewHalfW) * scale + offsetX).toFloat(), ((centreY - viewHalfH) * scale + offsetY).toFloat(),
            ((centreX + viewHalfW) * scale + offsetX).toFloat(), ((centreY + viewHalfH) * scale + offsetY).toFloat(),
        )
        canvas.drawRoundRect(box, ui.dp(4f).toFloat(), ui.dp(4f).toFloat(), dashed)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val hit = boxes.indexOfFirst { it.contains(event.x, event.y) }
            if (hit >= 0) onSelect(hit)
        }
        return true
    }
}
