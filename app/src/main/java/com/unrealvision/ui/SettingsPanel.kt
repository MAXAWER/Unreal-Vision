package com.unrealvision.ui

import android.annotation.SuppressLint
import android.content.Context
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unrealvision.ControlMode
import com.unrealvision.DockMode
import com.unrealvision.DwellScope
import com.unrealvision.GlassesButtons
import com.unrealvision.GyroSource
import com.unrealvision.PointerStyle
import com.unrealvision.Prefs
import com.unrealvision.R
import com.unrealvision.Scenery
import com.unrealvision.Stabilization
import com.unrealvision.WindowMode
import com.unrealvision.core.layout.Anchor
import com.unrealvision.core.layout.Eye
import com.unrealvision.core.layout.Video3d
import com.unrealvision.session.VisionSession
import com.unrealvision.shell.HomeView
import com.unrealvision.ui.Design as D
import kotlin.math.roundToInt

/**
 * Every setting of the app: topics at the side (or first, on a narrow phone) and the chosen one's
 * rows beside them. Built from [Ui] primitives only, so the same panel serves the phone and Home
 * on the glasses.
 */
@SuppressLint("ViewConstructor")
class SettingsPanel(context: Context, private val ui: Ui, private val prefs: Prefs) : FrameLayout(context) {
    private class Page(val title: String, val icon: Int, val tint: Int, val build: Form.() -> Unit) {
        var view: ScrollView? = null
        var form: Form? = null
        var row: LinearLayout? = null
    }

    private val pages = listOf(
        Page("Пространство", R.drawable.uv_space, 0xFF4B7BFF.toInt()) { space() },
        Page("Размер и объём", R.drawable.uv_ruler, 0xFFFF8A34.toInt()) { size() },
        Page("Стабилизация", R.drawable.uv_walk, 0xFF2BB673.toInt()) { stabilization() },
        Page("3D-видео", R.drawable.uv_film, 0xFFE0457B.toInt()) { video() },
        Page("Управление", R.drawable.uv_mouse, 0xFF7A6BF2.toInt()) { control() },
        Page("Без рук", R.drawable.uv_air, 0xFF14A8C4.toInt()) { handsFree() },
        Page("Гироскоп", R.drawable.uv_reset, 0xFF6C7486.toInt()) { gyroscope() },
        Page("Другие режимы", R.drawable.uv_split, 0xFFB0713A.toInt()) { otherModes() },
        Page("Приложения", R.drawable.uv_apps, 0xFF5D6472.toInt()) { behaviour() },
    )

    private val nav = ui.column()
    private val navScroll = ScrollView(context)
    private val host = FrameLayout(context)
    private val prefsListener: () -> Unit = { refresh() }
    private var current = -1
    private var wide = false

    /** Told the title of the open topic, or null while only the list is shown (narrow screens). */
    var onPage: ((String?) -> Unit)? = null

    init {
        navScroll.isVerticalScrollBarEnabled = false
        navScroll.addView(nav, LayoutParams(Ui.MATCH, Ui.WRAP))
        addView(navScroll)
        addView(host)
        buildNav()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val next = width >= ui.dp(D.LOW)
        val first = navScroll.layoutParams.width == Ui.MATCH && host.layoutParams.width == Ui.MATCH && !built
        if (next != wide || first) {
            built = true
            wide = next
            val side = if (wide) ui.dp(NAV) else Ui.MATCH
            navScroll.layoutParams = LayoutParams(side, Ui.MATCH)
            host.layoutParams = LayoutParams(Ui.MATCH, Ui.MATCH).also { it.leftMargin = if (wide) ui.dp(NAV + D.SECTION) else 0 }
            open(if (wide) current.coerceAtLeast(lastPage) else current, animate = false)
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private var built = false

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        prefs.addListener(prefsListener)
        refresh()
    }

    override fun onDetachedFromWindow() {
        prefs.removeListener(prefsListener)
        super.onDetachedFromWindow()
    }

    fun refresh() {
        for (page in pages) page.form?.refresh()
    }

    /** Leaves the open topic for the list. False when there is nothing to leave. */
    fun back(): Boolean {
        if (wide || current < 0) return false
        open(-1)
        return true
    }

    private fun buildNav() {
        // On the phone the topics lie on a card, like any other rows.
        if (ui.phone) nav.background = ui.rounded(ui.p.CARD, D.PLATE)
        pages.forEachIndexed { index, page ->
            val row = ui.row()
            ui.pad(row, D.INSET, 0)
            row.minimumHeight = ui.dp(if (ui.phone) D.ACTION else D.HIT)
            row.addView(ui.badge(page.icon, page.tint), ui.lp(30, 30))
            row.addView(ui.singleLine(ui.label(page.title, D.BODY)), ui.lp(0, Ui.WRAP, 1f, left = D.INSET))
            if (ui.phone) {
                val arrow = ImageView(context)
                arrow.setImageDrawable(ui.glyph(R.drawable.uv_forward, ui.p.TEXT_FAINT, 14))
                row.addView(arrow)
            }
            row.contentDescription = page.title
            ui.action(row) { open(index) }
            page.row = row
            nav.addView(row, ui.lp(Ui.MATCH, bottom = if (ui.phone) 0 else D.FINE))
        }
    }

    private fun open(index: Int, animate: Boolean = true) {
        current = index
        if (index >= 0) lastPage = index
        for ((i, page) in pages.withIndex()) {
            val on = i == index
            if (on && page.view == null) {
                val form = Form(ui)
                page.form = form
                page.build(form)
                val scroll = ScrollView(context)
                scroll.isVerticalScrollBarEnabled = false
                scroll.clipToPadding = false
                scroll.setPadding(0, 0, 0, ui.dp(D.END))
                scroll.addView(form.column, LayoutParams(Ui.MATCH, Ui.WRAP))
                host.addView(scroll, LayoutParams(Ui.MATCH, Ui.MATCH))
                page.view = scroll
            }
            page.view?.visibility = if (on) View.VISIBLE else View.GONE
            page.row?.background = ui.pressable(if (on && wide) ui.p.FILL_PRESSED else 0, ui.p.FILL_PRESSED, D.CONTROL)
            if (on && animate) page.view?.let { ui.reveal(it) }
        }
        navScroll.visibility = if (wide || index < 0) View.VISIBLE else View.GONE
        host.visibility = if (index >= 0) View.VISIBLE else View.GONE
        onPage?.invoke(if (wide) null else pages.getOrNull(index)?.title)
        refresh()
    }

    // ------------------------------------------------------------ topics

    private fun Form.space() {
        title("Пространство")
        choice("Как показывать приложения", HomeView.MODE_TITLES.map { it.second to it.first }, { prefs.windowMode }) {
            if (it == WindowMode.DESKTOPS) VisionSession.openMultiDisplaySetup(context) else VisionSession.setMode(it)
        }
        note("«Пространство» — каждое приложение в своём окне вокруг вас, с доком внизу. Окно двигают за полоску под ним, растягивают за правый нижний угол, двойное нажатие по полоске — во весь экран.")
        slider("Ширина нового окна", 640..1920, 16, { "$it" }, { prefs.spaceWindowWidth }) {
            prefs.batch {
                spaceWindowWidth = it / 2 * 2
                spaceWindowHeight = it * 9 / 16 / 2 * 2
            }
        }
        slider("Масштаб содержимого", 120..360, 10, { "${it * 100 / 200} %" }, { prefs.spaceWindowDpi }) { prefs.spaceWindowDpi = it }
        slider("Промежуток между окнами", 0..10, 1, { "$it°" }, { prefs.spaceGap }) { prefs.spaceGap = it }
        gap()
        choice(
            "Окружение",
            listOf("Комната" to Scenery.ROOM, "Закат" to Scenery.DUSK, "Сияние" to Scenery.AURORA, "Ночь" to Scenery.NIGHT, "Студия" to Scenery.STUDIO),
            { prefs.scenery },
        ) { prefs.scenery = it }
        note("Чёрное на очках прозрачно, поэтому «Комната» — это ваша настоящая комната.")
        choice("Частота экрана очков", listOf("60 Гц" to 60, "72 Гц" to 72, "90 Гц" to 90, "120 Гц" to 120), { prefs.refreshRate }) { prefs.refreshRate = it }
        slider("Размер значков и кнопок", 60..180, 10, { "$it %" }, { (prefs.uiScale * 100).roundToInt() }) { prefs.uiScale = it / 100f }
    }

    private fun Form.size() {
        title("Размер и объём")
        slider("Диагональ экрана", 20..400, 5, { "$it″" }, { prefs.screenDiagonal }) { prefs.screenDiagonal = it }
        slider("Расстояние", 50..1500, 10, { metres(it) }, { prefs.screenDistanceCm }) { prefs.screenDistanceCm = it }
        readout("Занимает поля зрения") { "${(prefs.screenSizeFactor * 100).roundToInt()} %" }
        note("Как у телевизора: 100″ на 3 м — ровно то, что очки показывают сами.")
        toggle("Объём", { prefs.stereoDepth }) { prefs.stereoDepth = it }
        note("Каждый глаз получает свою картинку, и экран ощущается на заданном расстоянии. Очки переходят в 3D-режим, до 90 Гц.")
        slider("Расстояние между зрачками", 50..80, 1, { "$it мм" }, { prefs.ipdMm }) { prefs.ipdMm = it }
        slider("Где сходятся картинки очков", 100..1000, 10, { metres(it) }, { prefs.stereoZeroCm }) { prefs.stereoZeroCm = it }
        note("Если двоится — приблизьте второе значение к выбранному расстоянию.")
        slider("Поле зрения очков", 30..60, 1, { "$it°" }, { prefs.glassesFov }) { prefs.glassesFov = it }
        note("Если картинка плывёт вслед за головой — уменьшите, если убегает навстречу — увеличьте.")
    }

    private fun Form.stabilization() {
        title("Стабилизация")
        choice(
            "Поведение",
            listOf("Следует за мной" to Stabilization.FOLLOW, "Закреплено" to Stabilization.FIXED, "Как монитор" to Stabilization.OFF),
            { prefs.stabilization },
        ) { prefs.stabilization = it }
        note("«Следует» — окна висят в воздухе, тряска при ходьбе пропадает, а за поворотом головы они мягко идут сами. «Закреплено» — стоят на месте, пока не нажать «По центру». Нужна связь с очками по USB.")
        choice("Подавление дрожания", listOf("Выкл" to 0, "Слабое" to 1, "Среднее" to 2, "Сильное" to 3), { prefs.stabSmoothing }) { prefs.stabSmoothing = it }
        slider("Плавность", 10..150, 5, { "%.2f с".format(it / 100f) }, { (prefs.stabFollowTime * 100).roundToInt() }) { prefs.stabFollowTime = it / 100f }
        slider("Свободный поворот", 1..20, 1, { "$it°" }, { prefs.stabDeadZone }) { prefs.stabDeadZone = it }
        slider("Упреждение", 0..80, 5, { if (it == 0) "Авто" else "$it мс" }, { prefs.stabPredictionMs }) { prefs.stabPredictionMs = it }
        note("При ходьбе подавление само становится сильным. Если картинка сначала уезжает, а потом догоняет — прибавьте упреждение; если дрожит — убавьте.")
        toggle("Держать по горизонту", { prefs.stabHorizonLock }) { prefs.stabHorizonLock = it }
        toggle("Возвращать, если отвернуться", { prefs.stabAutoRecenter }) { prefs.stabAutoRecenter = it }
        action("Поставить по центру взгляда") { VisionSession.recenterView() }
        gap()
        toggle("Обратить поворот", { prefs.stabInvertYaw }) { prefs.stabInvertYaw = it }
        toggle("Обратить наклон вверх-вниз", { prefs.stabInvertPitch }) { prefs.stabInvertPitch = it }
        toggle("Обратить наклон к плечу", { prefs.stabInvertRoll }) { prefs.stabInvertRoll = it }
        note("Только если по какой-то оси картинка убегает вдвое быстрее головы.")
    }

    private fun Form.video() {
        title("3D-видео")
        choice(
            "Формат ролика",
            listOf(
                "Выкл" to Video3d.OFF, "Рядом (SBS)" to Video3d.SBS_HALF, "Рядом, полный" to Video3d.SBS_FULL,
                "Одна над другой" to Video3d.TB_HALF, "Одна над другой, полный" to Video3d.TB_FULL,
            ),
            { prefs.video3d },
        ) { prefs.video3d = it }
        toggle("Поменять глаза местами", { prefs.video3dSwap }) { prefs.video3dSwap = it }
        note("Для роликов с двумя картинками в кадре — в YouTube, браузере или плеере. Каждый глаз увидит свою. Обычно подходит «Рядом (SBS)». Для 360° и VR180 есть VR-плеер в приложении на телефоне.")
        toggle("Приложения видят повороты головы", { prefs.headSensorsForApps }) { prefs.headSensorsForApps = it }
        note("Эксперимент. Окна, открытые после включения, получают гироскоп очков вместо телефонного: ролики 360° поворачиваются за головой. Если телефон не разрешит, окно откроется обычным с пояснением.")
    }

    private fun Form.control() {
        title("Управление")
        choice(
            "Чем водить курсор",
            listOf("Тачпад" to ControlMode.TOUCHPAD, "Телефон как пульт" to ControlMode.AIR_MOUSE, "Голова" to ControlMode.HEAD),
            { prefs.controlMode },
        ) { prefs.controlMode = it }
        choice("Приложения видят", listOf("Касания" to PointerStyle.TOUCH, "Мышь" to PointerStyle.MOUSE), { prefs.pointerStyle }) { prefs.pointerStyle = it }
        note("«Касания» привычнее приложениям, «Мышь» даёт наведение и выделение текста.")
        slider("Скорость курсора", 2..40, 1, { times(it) }, { (prefs.touchpadSensitivity * 10).roundToInt() }) { prefs.touchpadSensitivity = it / 10f }
        slider("Ускорение", 0..30, 1, { times(it) }, { (prefs.touchpadAcceleration * 10).roundToInt() }) { prefs.touchpadAcceleration = it / 10f }
        slider("Скорость прокрутки", 3..30, 1, { times(it) }, { (prefs.scrollSpeed * 10).roundToInt() }) { prefs.scrollSpeed = it / 10f }
        choice("Вид курсора", listOf("Точка" to false, "Стрелка" to true), { prefs.cursorArrow }) { prefs.cursorArrow = it }
        slider("Размер курсора", 50..300, 25, { "$it %" }, { (prefs.cursorScale * 100).roundToInt() }) { prefs.cursorScale = it / 100f }
        slider("Прятать курсор через", 0..30, 2, { if (it == 0) "Никогда" else "$it с" }, { prefs.cursorAutoHideSeconds }) { prefs.cursorAutoHideSeconds = it }
        gap()
        toggle("Естественная прокрутка", { prefs.naturalScroll }) { prefs.naturalScroll = it }
        toggle("Касание и перетаскивание", { prefs.tapDrag }) { prefs.tapDrag = it }
        toggle("Виброотклик", { prefs.haptics }) { prefs.haptics = it }
        toggle("Кнопки громкости управляют", { prefs.volumeKeysAsButtons }) { prefs.volumeKeysAsButtons = it }
        note("«+» — нажать, «−» — назад, удержание «−» — домой, обе вместе — по центру. Нужна служба специальных возможностей.")
        toggle("Мышь Bluetooth или USB", { prefs.externalMouse }) { prefs.externalMouse = it }
        note("Левая кнопка — нажатие, правая — назад, средняя — домой. Нужны Android 14 и служба специальных возможностей.")
    }

    private fun Form.handsFree() {
        title("Без рук")
        toggle("Кивок — нажатие", { prefs.headNodClick }) { prefs.headNodClick = it }
        toggle("Покачать головой — назад", { prefs.headShakeBack }) { prefs.headShakeBack = it }
        choice(
            "Нажатие задержкой взгляда",
            listOf("Выкл" to DwellScope.OFF, "Только на панели" to DwellScope.DOCK, "Везде" to DwellScope.EVERYWHERE),
            { prefs.dwellScope },
        ) { prefs.dwellScope = it }
        slider("Время задержки", 400..2500, 100, { "%.1f с".format(it / 1000f) }, { prefs.dwellMs }) { prefs.dwellMs = it }
        slider("Усиление поворота", 10..30, 1, { times(it) }, { (prefs.headPointerGain * 10).roundToInt() }) { prefs.headPointerGain = it / 10f }
        slider("Курсор засыпает через", 0..10, 1, { if (it == 0) "Никогда" else "$it с" }, { prefs.headRestSeconds }) { prefs.headRestSeconds = it }
        note("Пока вы просто смотрите, курсор прячется и ничего не нажимает. Разбудить: кивнуть, нажать кнопку очков или коснуться телефона.")
        choice("Кнопки яркости на очках", listOf("Яркость" to GlassesButtons.BRIGHTNESS, "Управление" to GlassesButtons.CONTROL), { prefs.glassesButtons }) { prefs.glassesButtons = it }
        choice("Панель у левого края", listOf("Когда нужна" to DockMode.AUTO, "Всегда" to DockMode.ALWAYS, "Выкл" to DockMode.OFF), { prefs.dockMode }) { prefs.dockMode = it }
        toggle("Не слушать касания в кармане", { prefs.pocketLock }) { prefs.pocketLock = it }
    }

    private fun Form.gyroscope() {
        title("Гироскоп")
        choice("Источник для «Телефон как пульт»", listOf("Телефон" to GyroSource.PHONE, "Очки" to GyroSource.GLASSES), { prefs.gyroSource }) { prefs.gyroSource = it }
        slider("Чувствительность вбок", 2..40, 1, { times(it) }, { (prefs.gyroSensitivityX * 10).roundToInt() }) { prefs.gyroSensitivityX = it / 10f }
        slider("Чувствительность вверх-вниз", 2..40, 1, { times(it) }, { (prefs.gyroSensitivityY * 10).roundToInt() }) { prefs.gyroSensitivityY = it / 10f }
        slider("Сглаживание", 0..100, 5, { "$it %" }, { (prefs.gyroSmoothing * 100).roundToInt() }) { prefs.gyroSmoothing = it / 100f }
        slider("Мёртвая зона", 0..100, 4, { "$it" }, { (prefs.gyroDeadZone * 1000).roundToInt() }) { prefs.gyroDeadZone = it / 1000f }
        slider("Ускорение", 0..20, 1, { times(it) }, { (prefs.gyroAcceleration * 10).roundToInt() }) { prefs.gyroAcceleration = it / 10f }
        gap()
        toggle("Обратить вбок", { prefs.gyroInvertX }) { prefs.gyroInvertX = it }
        toggle("Обратить вверх-вниз", { prefs.gyroInvertY }) { prefs.gyroInvertY = it }
        toggle("Учитывать наклон кисти", { prefs.gyroRollCompensation }) { prefs.gyroRollCompensation = it }
        action("Курсор в середину") { VisionSession.centerCursor() }
    }

    private fun Form.otherModes() {
        title("Другие режимы")
        note("Для тех, кому привычнее обычные экраны. Режим выбирается в разделе «Пространство».")
        heading("Мониторы")
        action("Число, расположение и форма") { VisionSession.openMultiDisplaySetup(context) }
        gap()
        heading("Один экран")
        choice(
            "Разрешение",
            listOf(
                "1280×720" to (1280 to 720), "1920×1080" to (1920 to 1080), "2560×1080" to (2560 to 1080),
                "2560×1440" to (2560 to 1440), "3840×2160" to (3840 to 2160), "1080×1920" to (1080 to 1920),
            ),
            { prefs.virtualWidth to prefs.virtualHeight },
        ) {
            prefs.batch {
                virtualWidth = it.first
                virtualHeight = it.second
            }
        }
        slider("Плотность", 100..640, 20, { "$it dpi" }, { prefs.virtualDpi }) { prefs.virtualDpi = it }
        slider("Рабочая область", 25..250, 5, { "$it %" }, { prefs.screenScale }) { prefs.screenScale = it }
        slider("Сдвиг вбок", -100..100, 10, { "$it" }, { prefs.screenOffsetX }) { prefs.screenOffsetX = it }
        slider("Сдвиг по высоте", -100..100, 10, { "$it" }, { prefs.screenOffsetY }) { prefs.screenOffsetY = it }
        gap()
        heading("Две половины")
        slider("Доля левого окна", 20..80, 5, { "$it %" }, { prefs.splitRatio }) { prefs.splitRatio = it }
        slider("Плотность", 100..640, 20, { "$it dpi" }, { prefs.splitDpi }) { prefs.splitDpi = it }
        gap()
        heading("Мини-окно для одного глаза")
        choice("Глаз", listOf("Левый" to Eye.LEFT, "Правый" to Eye.RIGHT), { prefs.monoEye }) { prefs.monoEye = it }
        choice(
            "Место",
            listOf(
                "↖" to Anchor.TOP_LEFT, "↑" to Anchor.TOP_CENTER, "↗" to Anchor.TOP_RIGHT,
                "←" to Anchor.CENTER_LEFT, "•" to Anchor.CENTER, "→" to Anchor.CENTER_RIGHT,
                "↙" to Anchor.BOTTOM_LEFT, "↓" to Anchor.BOTTOM_CENTER, "↘" to Anchor.BOTTOM_RIGHT,
            ),
            { prefs.monoAnchor },
        ) { prefs.monoAnchor = it }
        slider("Ширина", 240..1920, 20, { "$it" }, { prefs.monoWidth }) { prefs.monoWidth = it }
        slider("Высота", 240..1080, 20, { "$it" }, { prefs.monoHeight }) { prefs.monoHeight = it }
        slider("Плотность", 100..640, 20, { "$it dpi" }, { prefs.monoDpi }) { prefs.monoDpi = it }
        gap()
        heading("Прямой вывод")
        slider("Плотность", 100..480, 20, { if (it <= 100) "Авто" else "$it dpi" }, { prefs.nativeDpi.coerceAtLeast(100) }) { prefs.nativeDpi = if (it <= 100) 0 else it }
        note("Приложение рисует прямо на очки: родные 120 Гц и защищённое видео, но без стабилизации, размера и 3D.")
    }

    private fun Form.behaviour() {
        title("Приложения")
        toggle("Клавиатура на экране телефона", { prefs.keyboardOnPhone }) { prefs.keyboardOnPhone = it }
        toggle("Закрывать приложение с окном", { prefs.closeAppsWithWindow }) { prefs.closeAppsWithWindow = it }
        toggle("Тачпад при погасшем экране", { prefs.touchpadWhileScreenOff }) { prefs.touchpadWhileScreenOff = it }
        gap()
        readout("Открываются напрямую") { prefs.directApps.size.let { if (it == 0) "нет" else "$it" } }
        action("Снова пробовать в окне") { prefs.directApps = emptySet() }
        note("Приложения, которые запрещают захват картинки (Netflix, банки), в окне были бы чёрными, поэтому открываются прямо на очках.")
    }

    private fun metres(centimetres: Int) = if (centimetres < 100) "$centimetres см" else "%.1f м".format(centimetres / 100f)

    private fun times(tenths: Int) = "×%.1f".format(tenths / 10f)

    private companion object {
        const val NAV = 230

        /** The topic last open, kept while the panel itself is rebuilt. */
        var lastPage = 0
    }
}
