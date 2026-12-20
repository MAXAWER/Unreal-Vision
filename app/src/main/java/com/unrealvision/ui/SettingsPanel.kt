package com.unrealvision.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.unrealvision.ControlMode
import com.unrealvision.DockMode
import com.unrealvision.DwellScope
import com.unrealvision.GlassesButtons
import com.unrealvision.GyroSource
import com.unrealvision.PointerStyle
import com.unrealvision.Prefs
import com.unrealvision.Stabilization
import com.unrealvision.WindowMode
import com.unrealvision.core.layout.Anchor
import com.unrealvision.core.layout.Eye
import com.unrealvision.session.VisionSession
import kotlin.math.roundToInt

/**
 * Every setting of the app as one scrollable list. Built from [Ui] primitives only, so the same
 * panel is shown on the phone and inside the launcher on the glasses.
 */
@SuppressLint("ViewConstructor")
class SettingsPanel(context: Context, private val ui: Ui, private val prefs: Prefs) : ScrollView(context) {
    private val column = ui.column()
    private val updaters = ArrayList<() -> Unit>()
    private val handler = Handler(Looper.getMainLooper())
    private val prefsListener: () -> Unit = { refresh() }
    private var pendingScroll: Float? = null

    /** How far down the list is scrolled, from 0 to 1. Setting it applies after the next layout. */
    var scrollFraction: Float
        get() {
            val range = column.height - height
            return if (range > 0) scrollY.toFloat() / range else 0f
        }
        set(value) {
            pendingScroll = value
            requestLayout()
        }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val wanted = pendingScroll ?: return
        val range = column.height - height
        if (range <= 0) return
        pendingScroll = null
        scrollTo(0, (wanted * range).roundToInt())
    }

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = true
        column.setPadding(ui.dp(4), 0, ui.dp(12), ui.dp(24))
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        build()
        refresh()
    }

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
        for (update in updaters) update()
    }

    private fun build() {
        section("Экран очков")
        choice(
            "Режим окон",
            listOf(
                "Прямой вывод" to WindowMode.NATIVE,
                "Виртуальный экран" to WindowMode.VIRTUAL,
                "Плавающие окна" to WindowMode.FLOATING,
                "Разделённый экран" to WindowMode.SPLIT,
                "Рабочие столы" to WindowMode.DESKTOPS,
                "Мини-окно" to WindowMode.MONO,
            ),
            { prefs.windowMode },
            { VisionSession.setMode(it) },
        )
        note("Прямой вывод — приложения идут сразу на экран очков: родные 120 Гц и защищённое видео. Остальные режимы используют виртуальные дисплеи и требуют встроенный доступ (настраивается на главном экране приложения).")
        choice(
            "Частота обновления",
            listOf("60 Гц" to 60, "72 Гц" to 72, "90 Гц" to 90, "120 Гц" to 120),
            { prefs.refreshRate },
            { prefs.refreshRate = it },
        )
        stepper(
            "Плотность в прямом режиме (DPI)",
            { if (prefs.nativeDpi == 0) "Авто" else "${prefs.nativeDpi}" },
            { prefs.nativeDpi = if (prefs.nativeDpi <= 120) 0 else prefs.nativeDpi - 20 },
            { prefs.nativeDpi = if (prefs.nativeDpi == 0) 120 else (prefs.nativeDpi + 20).coerceAtMost(480) },
        )
        floatStepper("Размер интерфейса лаунчера", 0.6f, 1.8f, 0.1f, { "${(it * 100).roundToInt()}%" },
            { prefs.uiScale }, { prefs.uiScale = it })

        section("Виртуальный экран")
        choice(
            "Разрешение",
            listOf(
                "1280×720" to (1280 to 720),
                "1600×900" to (1600 to 900),
                "1920×1080" to (1920 to 1080),
                "2560×1080" to (2560 to 1080),
                "2560×1440" to (2560 to 1440),
                "2880×1620" to (2880 to 1620),
                "3840×2160" to (3840 to 2160),
                "1080×1920" to (1080 to 1920),
            ),
            { prefs.virtualWidth to prefs.virtualHeight },
            { size ->
                prefs.batch {
                    virtualWidth = size.first
                    virtualHeight = size.second
                }
            },
        )
        intStepper("Ширина", 480..3840, 40, { "$it px" }, { prefs.virtualWidth }, { prefs.virtualWidth = it })
        intStepper("Высота", 360..2160, 40, { "$it px" }, { prefs.virtualHeight }, { prefs.virtualHeight = it })
        intStepper("Плотность (DPI)", 100..640, 20, { "$it" }, { prefs.virtualDpi }, { prefs.virtualDpi = it })
        intStepper("Размер экрана", 25..250, 5, { "$it%" }, { prefs.screenScale }, { prefs.screenScale = it })
        intStepper("Сдвиг по горизонтали", -100..100, 10, { "$it" }, { prefs.screenOffsetX }, { prefs.screenOffsetX = it })
        intStepper("Сдвиг по вертикали", -100..100, 10, { "$it" }, { prefs.screenOffsetY }, { prefs.screenOffsetY = it })
        note("Размер и сдвиг действуют также на область плавающих окон и разделённого экрана. Всё вокруг остаётся чёрным — на очках это прозрачные участки. Размер больше 100% — экран шире поля зрения очков: он работает при включённой стабилизации, и его осматривают поворотом головы. Чтобы большой экран оставался чётким, поднимите и разрешение: при 150% — 2880×1620, при 200% — 3840×2160.")

        section("Экран в пространстве (стабилизация)")
        choice(
            "Стабилизация по гироскопу очков",
            listOf(
                "Выкл" to Stabilization.OFF,
                "Плавное следование" to Stabilization.FOLLOW,
                "Закреплён в пространстве" to Stabilization.FIXED,
            ),
            { prefs.stabilization },
            { prefs.stabilization = it },
        )
        note("Картинка остаётся на месте, когда двигается голова: пропадает тряска при ходьбе и в транспорте. «Плавное следование» — экран мягко возвращается в центр взгляда, стоит отвернуться. «Закреплён» — висит там, где его оставили, пока его не отцентрируют. Действует на лаунчер, виртуальный экран, плавающие окна, разделённый экран и рабочие столы. Приложения в «Прямом выводе» рисует сама система, их картинку сдвигать нельзя — откройте их в режиме «Экран» или «Столы» (нужен встроенный доступ). Мини-окно остаётся привязанным к очкам. Нужна связь с очками по USB. После подключения дайте очкам пару секунд полежать или постоять неподвижно — гироскоп откалибруется.")
        choice(
            "Подавление дрожания и вибраций",
            listOf("Выкл" to 0, "Слабое" to 1, "Среднее" to 2, "Сильное" to 3),
            { prefs.stabSmoothing },
            { prefs.stabSmoothing = it },
        )
        note("Мелкая дрожь головы и вибрация (транспорт, шаги) не дёргают картинку, а настоящие повороты проходят почти без задержки. Сильнее — спокойнее картинка, но чуть больше запаздывание при резких поворотах. При ходьбе включается сильное само.")
        floatStepper("Плавность следования", 0.1f, 1.5f, 0.05f, { "%.2f с".format(it) },
            { prefs.stabFollowTime }, { prefs.stabFollowTime = it })
        intStepper("Свободный поворот до следования", 1..20, 1, { "$it°" }, { prefs.stabDeadZone }, { prefs.stabDeadZone = it })
        toggle("Держать экран по горизонту", { prefs.stabHorizonLock }, { prefs.stabHorizonLock = it })
        toggle("Закреплённый экран сам возвращается, если отвернуться", { prefs.stabAutoRecenter }, { prefs.stabAutoRecenter = it })
        intStepper("Упреждение движения головы", 0..80, 5, { if (it == 0) "Авто" else "$it мс" },
            { prefs.stabPredictionMs }, { prefs.stabPredictionMs = it })
        intStepper("Поле зрения очков по диагонали", 30..60, 1, { "$it°" }, { prefs.glassesFov }, { prefs.glassesFov = it })
        action("Экран и курсор — по центру взгляда", "Центрировать") { VisionSession.recenterView() }
        note("Упреждение убирает «резиновое» отставание картинки: если она при повороте головы сначала уезжает, а потом догоняет — увеличьте; если дрожит и перелетает — уменьшите. Поле зрения задаёт, на сколько градусов сдвигать картинку: если экран плывёт вслед за головой — уменьшите, если убегает навстречу — увеличьте.")
        toggle("Инверсия оси: повороты влево-вправо", { prefs.stabInvertYaw }, { prefs.stabInvertYaw = it })
        toggle("Инверсия оси: наклоны вверх-вниз", { prefs.stabInvertPitch }, { prefs.stabInvertPitch = it })
        toggle("Инверсия оси: наклон к плечу", { prefs.stabInvertRoll }, { prefs.stabInvertRoll = it })
        note("Инверсии нужны, только если по какой-то оси картинка не стоит на месте, а уезжает вдвое быстрее головы.")

        section("Рабочие столы")
        intStepper("Количество столов", 2..6, 1, { "$it" }, { prefs.desktopCount }, { prefs.desktopCount = it })
        choice("Расположение", listOf("Один ряд" to 1, "Два ряда" to 2), { prefs.desktopRows }, { prefs.desktopRows = it })
        action("Следующий стол", "Показать") { VisionSession.switchApp(1) }
        note("Несколько полноразмерных виртуальных экранов, на каждом своё приложение. Со стабилизацией они стоят дугой вокруг вас: поверните голову — и курсор, клавиши и лаунчер перейдут на стол, на который вы смотрите. «Центрировать» ставит этот стол прямо перед вами. Без стабилизации виден один стол, а переключают их три пальца влево/вправо по тачпаду, кнопка «Окна» на панели без рук или список «Запущенные». Разрешение и плотность столов — как у виртуального экрана.")

        section("Плавающие окна")
        intStepper("Ширина нового окна", 320..1920, 40, { "$it px" }, { prefs.floatWidth }, { prefs.floatWidth = it })
        intStepper("Высота нового окна", 240..1080, 40, { "$it px" }, { prefs.floatHeight }, { prefs.floatHeight = it })
        intStepper("Плотность (DPI)", 100..640, 20, { "$it" }, { prefs.floatDpi }, { prefs.floatDpi = it })

        section("Разделённый экран")
        intStepper("Доля левого окна", 20..80, 5, { "$it%" }, { prefs.splitRatio }, { prefs.splitRatio = it })
        intStepper("Плотность (DPI)", 100..640, 20, { "$it" }, { prefs.splitDpi }, { prefs.splitDpi = it })

        section("Мини-окно для одного глаза")
        choice("Глаз", listOf("Левый" to Eye.LEFT, "Правый" to Eye.RIGHT), { prefs.monoEye }, { prefs.monoEye = it })
        choice(
            "Положение",
            listOf(
                "↖" to Anchor.TOP_LEFT, "↑" to Anchor.TOP_CENTER, "↗" to Anchor.TOP_RIGHT,
                "←" to Anchor.CENTER_LEFT, "•" to Anchor.CENTER, "→" to Anchor.CENTER_RIGHT,
                "↙" to Anchor.BOTTOM_LEFT, "↓" to Anchor.BOTTOM_CENTER, "↘" to Anchor.BOTTOM_RIGHT,
            ),
            { prefs.monoAnchor },
            { prefs.monoAnchor = it },
        )
        intStepper("Ширина", 240..1920, 20, { "$it px" }, { prefs.monoWidth }, { prefs.monoWidth = it })
        intStepper("Высота", 240..1080, 20, { "$it px" }, { prefs.monoHeight }, { prefs.monoHeight = it })
        intStepper("Плотность (DPI)", 100..640, 20, { "$it" }, { prefs.monoDpi }, { prefs.monoDpi = it })
        note("Очки переводятся в режим 3D (3840×1080), и окно рисуется только в одной половине кадра — его видит один глаз. Нужен доступ к очкам по USB.")

        section("Управление")
        choice(
            "Способ",
            listOf(
                "Тачпад" to ControlMode.TOUCHPAD,
                "Аэромышь (телефон как пульт)" to ControlMode.AIR_MOUSE,
                "Головой (без рук)" to ControlMode.HEAD,
            ),
            { prefs.controlMode },
            { prefs.controlMode = it },
        )
        note("«Головой» — курсор ведёт гироскоп очков, а телефон может лежать в кармане: нажатие — задержкой курсора, кнопкой громкости или тапом по телефону. Настройки — в разделе «Управление без рук».")
        choice(
            "Указатель",
            listOf("Касание" to PointerStyle.TOUCH, "Мышь" to PointerStyle.MOUSE),
            { prefs.pointerStyle },
            { prefs.pointerStyle = it },
        )
        floatStepper("Скорость курсора", 0.3f, 3f, 0.1f, { "×%.1f".format(it) },
            { prefs.touchpadSensitivity }, { prefs.touchpadSensitivity = it })
        floatStepper("Ускорение", 0f, 2f, 0.25f, { "×%.2f".format(it) },
            { prefs.touchpadAcceleration }, { prefs.touchpadAcceleration = it })
        floatStepper("Скорость прокрутки", 0.3f, 3f, 0.1f, { "×%.1f".format(it) },
            { prefs.scrollSpeed }, { prefs.scrollSpeed = it })
        toggle("Естественная прокрутка", { prefs.naturalScroll }, { prefs.naturalScroll = it })
        toggle("Тап и перетаскивание (как на ноутбуке)", { prefs.tapDrag }, { prefs.tapDrag = it })
        floatStepper("Размер курсора", 0.5f, 3f, 0.25f, { "×%.2f".format(it) },
            { prefs.cursorScale }, { prefs.cursorScale = it })
        intStepper("Скрывать курсор", 0..30, 2, { if (it == 0) "Никогда" else "$it с" },
            { prefs.cursorAutoHideSeconds }, { prefs.cursorAutoHideSeconds = it })
        toggle("Виброотклик", { prefs.haptics }, { prefs.haptics = it })
        toggle("Кнопки громкости как кнопки управления", { prefs.volumeKeysAsButtons }, { prefs.volumeKeysAsButtons = it })
        note("Громкость «+» — нажатие (удержание — перетаскивание). Громкость «−» — назад, удержание — домой. Обе вместе — экран и курсор по центру взгляда. Работают вслепую, с телефоном в кармане; нужна включённая служба специальных возможностей.")

        section("Управление без рук")
        floatStepper("Усиление поворота головы", 1f, 3f, 0.1f, { "×%.1f".format(it) },
            { prefs.headPointerGain }, { prefs.headPointerGain = it })
        note("На стабилизированном экране курсор стоит там, куда повёрнута голова; усиление позволяет достать до краёв небольшим поворотом. Без стабилизации голова толкает курсор, как аэромышь, — там действуют настройки раздела «Гироскоп».")
        intStepper("Курсор отдыхает через", 0..10, 1, { if (it == 0) "Никогда" else "$it с" },
            { prefs.headRestSeconds }, { prefs.headRestSeconds = it })
        note("Если голова какое-то время ничего не наводит (смотрите видео, читаете), курсор прячется и замирает — ничего не нажимается и не бегает перед глазами. Разбудить: кивнуть, нажать громкость+, кнопку на очках или коснуться тачпада. При ходьбе курсор замирает сам.")
        toggle("Кивок — нажатие", { prefs.headNodClick }, { prefs.headNodClick = it })
        toggle("Покачать головой — назад", { prefs.headShakeBack }, { prefs.headShakeBack = it })
        note("Кивок: быстро вниз и обратно; нажатие произойдёт там, где курсор был до кивка. Покачать: быстро влево-вправо-влево. Медленные повороты головы жестами не считаются.")
        choice(
            "Нажатие задержкой курсора",
            listOf("Выкл" to DwellScope.OFF, "Только кнопки панели" to DwellScope.DOCK, "Везде" to DwellScope.EVERYWHERE),
            { prefs.dwellScope },
            { prefs.dwellScope = it },
        )
        intStepper("Время задержки", 400..2500, 100, { "%.1f с".format(it / 1000f) }, { prefs.dwellMs }, { prefs.dwellMs = it })
        choice(
            "Кнопки яркости на очках",
            listOf("Яркость" to GlassesButtons.BRIGHTNESS, "Управление" to GlassesButtons.CONTROL),
            { prefs.glassesButtons },
            { prefs.glassesButtons = it },
        )
        note("«Управление»: «+» — нажатие (или разбудить курсор), «−» — назад; яркость при этом не меняется. Работает при связи с очками по USB.")
        choice(
            "Панель кнопок на очках",
            listOf("Авто" to DockMode.AUTO, "Всегда" to DockMode.ALWAYS, "Выкл" to DockMode.OFF),
            { prefs.dockMode },
            { prefs.dockMode = it },
        )
        note("Панель спрятана у левого края картинки и раскрывается, когда курсор подведён к краю: назад, домой, переключение окон, прокрутка, перетаскивание, центрирование и пауза нажатий задержкой. «Авто» — в режиме «Головой» и при работе мышью.")
        toggle("Не реагировать на касания в кармане", { prefs.pocketLock }, { prefs.pocketLock = it })
        note("Пока датчик приближения телефона закрыт (карман, сумка, экраном вниз), тачпад и гироскоп телефона отключены.")
        toggle("Мышь Bluetooth/USB управляет курсором очков", { prefs.externalMouse }, { prefs.externalMouse = it })
        note("Нужны Android 14+ и включённая служба специальных возможностей. Левая кнопка — нажатие, правая — назад, средняя — домой, колесо — прокрутка. Клавиатура Bluetooth печатает в приложение на очках без настройки.")

        section("Гироскоп")
        choice(
            "Источник",
            listOf("Телефон (пульт)" to GyroSource.PHONE, "Очки (голова)" to GyroSource.GLASSES),
            { prefs.gyroSource },
            { prefs.gyroSource = it },
        )
        note("Источник выбирается для способа «Аэромышь»; способ «Головой» всегда использует очки.")
        floatStepper("Чувствительность по горизонтали", 0.2f, 4f, 0.1f, { "×%.1f".format(it) },
            { prefs.gyroSensitivityX }, { prefs.gyroSensitivityX = it })
        floatStepper("Чувствительность по вертикали", 0.2f, 4f, 0.1f, { "×%.1f".format(it) },
            { prefs.gyroSensitivityY }, { prefs.gyroSensitivityY = it })
        floatStepper("Сглаживание", 0f, 1f, 0.05f, { "${(it * 100).roundToInt()}%" },
            { prefs.gyroSmoothing }, { prefs.gyroSmoothing = it })
        floatStepper("Мёртвая зона", 0f, 0.1f, 0.004f, { "${(it * 1000).roundToInt()} мрад/с" },
            { prefs.gyroDeadZone }, { prefs.gyroDeadZone = it })
        floatStepper("Ускорение", 0f, 2f, 0.1f, { "×%.1f".format(it) },
            { prefs.gyroAcceleration }, { prefs.gyroAcceleration = it })
        toggle("Инверсия по горизонтали", { prefs.gyroInvertX }, { prefs.gyroInvertX = it })
        toggle("Инверсия по вертикали", { prefs.gyroInvertY }, { prefs.gyroInvertY = it })
        toggle("Компенсация наклона кисти", { prefs.gyroRollCompensation }, { prefs.gyroRollCompensation = it })
        action("Курсор в центр экрана", "Центрировать") { VisionSession.centerCursor() }

        section("Поведение")
        toggle("Клавиатура на экране телефона", { prefs.keyboardOnPhone }, { prefs.keyboardOnPhone = it })
        toggle("Закрывать приложение вместе с окном", { prefs.closeAppsWithWindow }, { prefs.closeAppsWithWindow = it })
        toggle("Тачпад работает при выключенном экране", { prefs.touchpadWhileScreenOff }, { prefs.touchpadWhileScreenOff = it })
    }

    // ------------------------------------------------------------ row builders

    private fun section(title: String) {
        column.addView(ui.label(title, 13f, Palette.ACCENT, bold = true), ui.lp(Ui.MATCH, Ui.WRAP, top = 20, bottom = 8, left = 4))
    }

    private fun note(text: String) {
        column.addView(ui.label(text, 12f, Palette.TEXT_DIM), ui.lp(Ui.MATCH, Ui.WRAP, top = 2, bottom = 6, left = 4, right = 4))
    }

    private fun card(vertical: Boolean): LinearLayout {
        val card = if (vertical) ui.column() else ui.row()
        card.background = ui.rounded(Palette.CARD, 12f)
        card.setPadding(ui.dp(14), ui.dp(10), ui.dp(10), ui.dp(10))
        column.addView(card, ui.lp(Ui.MATCH, Ui.WRAP, bottom = 6))
        return card
    }

    private fun <T> choice(title: String, options: List<Pair<String, T>>, get: () -> T, set: (T) -> Unit) {
        val card = card(vertical = true)
        card.addView(ui.label(title, 14f))
        val chips = ui.row()
        val views = options.map { option -> ui.chip(option.first, false) { set(option.second) } }
        for (view in views) chips.addView(view, ui.lp(right = 8))
        val scroller = HorizontalScrollView(context)
        scroller.isHorizontalScrollBarEnabled = false
        scroller.addView(chips)
        card.addView(scroller, ui.lp(Ui.MATCH, Ui.WRAP, top = 8))
        updaters += {
            val current = get()
            views.forEachIndexed { index, view -> ui.setChipSelected(view, options[index].second == current) }
        }
    }

    private fun stepper(title: String, value: () -> String, decrease: () -> Unit, increase: () -> Unit) {
        val card = card(vertical = false)
        card.addView(ui.label(title, 14f), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val minus = ui.button("−", size = 17f) {}
        val plus = ui.button("+", size = 17f) {}
        repeatable(minus, decrease)
        repeatable(plus, increase)
        val valueLabel = ui.label("", 14f, bold = true)
        valueLabel.gravity = Gravity.CENTER
        valueLabel.minWidth = ui.dp(92)
        card.addView(minus, ui.lp(46, Ui.WRAP))
        card.addView(valueLabel, ui.lp(left = 4, right = 4))
        card.addView(plus, ui.lp(46, Ui.WRAP))
        updaters += { valueLabel.text = value() }
    }

    private fun intStepper(
        title: String,
        range: IntRange,
        step: Int,
        format: (Int) -> String,
        get: () -> Int,
        set: (Int) -> Unit,
    ) = stepper(
        title,
        { format(get()) },
        { set((get() - step).coerceIn(range.first, range.last)) },
        { set((get() + step).coerceIn(range.first, range.last)) },
    )

    private fun floatStepper(
        title: String,
        min: Float,
        max: Float,
        step: Float,
        format: (Float) -> String,
        get: () -> Float,
        set: (Float) -> Unit,
    ) {
        // Snap to the step grid so repeated presses do not accumulate rounding noise.
        fun moved(direction: Int): Float = (((get() / step).roundToInt() + direction) * step).coerceIn(min, max)
        stepper(title, { format(get()) }, { set(moved(-1)) }, { set(moved(1)) })
    }

    private fun toggle(title: String, get: () -> Boolean, set: (Boolean) -> Unit) {
        val card = card(vertical = false)
        card.addView(ui.label(title, 14f), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val chip = ui.chip("", false) { set(!get()) }
        chip.minWidth = ui.dp(72)
        card.addView(chip)
        updaters += {
            val on = get()
            chip.text = if (on) "Вкл" else "Выкл"
            ui.setChipSelected(chip, on)
        }
    }

    private fun action(title: String, buttonText: String, run: () -> Unit) {
        val card = card(vertical = false)
        card.addView(ui.label(title, 14f), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        card.addView(ui.button(buttonText, onClick = run))
    }

    /** Runs [step] on a click, and repeatedly while the button is held down. */
    @SuppressLint("ClickableViewAccessibility")
    private fun repeatable(view: TextView, step: () -> Unit) {
        var repeater: Runnable? = null
        var repeated = false
        view.setOnTouchListener { v: View, event: MotionEvent ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    repeated = false
                    val runnable = object : Runnable {
                        override fun run() {
                            repeated = true
                            step()
                            // A step can rebuild the whole launcher (interface scale) and take
                            // this button away; then the touch was cancelled and nothing repeats.
                            if (repeater === this && v.isAttachedToWindow) handler.postDelayed(this, REPEAT_INTERVAL_MS)
                        }
                    }
                    repeater = runnable
                    handler.postDelayed(runnable, REPEAT_DELAY_MS)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    repeater?.let { handler.removeCallbacks(it) }
                    repeater = null
                    // A scroll that started on the button arrives as CANCEL and changes nothing.
                    if (event.actionMasked == MotionEvent.ACTION_UP && !repeated) step()
                }
            }
            true
        }
    }

    private companion object {
        const val REPEAT_DELAY_MS = 450L
        const val REPEAT_INTERVAL_MS = 90L
    }
}
