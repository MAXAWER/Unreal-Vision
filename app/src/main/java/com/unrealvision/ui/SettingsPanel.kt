package com.unrealvision.ui

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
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
import com.unrealvision.ui.Design as D
import kotlin.math.roundToInt

/**
 * Every setting of the app as one scrollable list. Built from [Ui] primitives only, so the same
 * panel is shown on the phone and inside the launcher on the glasses.
 */
@SuppressLint("ViewConstructor")
class SettingsPanel(context: Context, private val ui: Ui, private val prefs: Prefs) : ScrollView(context) {
    private val column = ui.column()
    private val index = ui.row()
    private val anchors = ArrayList<Pair<View, TextView>>()
    private var highlighted = -1
    private val updaters = ArrayList<() -> Unit>()
    private val handler = Handler(Looper.getMainLooper())
    private val prefsListener: () -> Unit = { refresh() }
    private var number = 0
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
        column.setPadding(0, 0, 0, ui.dp(D.END))
        addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        if (!ui.phone) column.addView(sectionIndex(), ui.lp(Ui.MATCH))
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
        handler.removeCallbacksAndMessages(null)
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
                "Мультидисплей" to WindowMode.DESKTOPS,
                "Мини-окно" to WindowMode.MONO,
            ),
            { prefs.windowMode },
            { if (it == WindowMode.DESKTOPS) VisionSession.openMultiDisplaySetup(context) else VisionSession.setMode(it) },
        )
        note("«Виртуальный экран» — режим по умолчанию: приложения открываются внутри сцены, и на них действуют стабилизация, размер, расстояние и 3D. Прямой вывод — приложения идут сразу на экран очков: родные 120 Гц, но без стабилизации. Все режимы, кроме прямого, используют виртуальные дисплеи и требуют встроенный доступ (настраивается на главном экране приложения). Приложения, которые запрещают захват картинки (Netflix, банки), сами открываются напрямую.")
        readout("Открываются напрямую", { prefs.directApps.size.let { if (it == 0) "нет" else "$it шт." } })
        action("Снова пробовать их в окне", "Сбросить") { prefs.directApps = emptySet() }

        section("Размер, расстояние и объём")
        intStepper("Размер экрана по диагонали", 20..400, 5, { "$it″" }, { prefs.screenDiagonal }, { prefs.screenDiagonal = it })
        intStepper("Расстояние до экрана", 50..2000, 10, { formatMetres(it) }, { prefs.screenDistanceCm }, { prefs.screenDistanceCm = it })
        readout("Видимый размер", { sizeSummary() })
        toggle("Объём: экран на этом расстоянии для обоих глаз", { prefs.stereoDepth }, { prefs.stereoDepth = it })
        note("Как настоящий телевизор: диагональ и расстояние вместе задают, сколько места экран занимает в поле зрения (100″ на 3 м — как очки показывают сами). «Объём» переводит очки в режим 3D (3840×1080, до 90 Гц): каждый глаз получает свою картинку со сдвигом, и глаза сводятся на выбранном расстоянии — экран ощущается ближе или дальше. Нужен доступ к очкам по USB; в «Прямом выводе» не действует.")
        intStepper("Расстояние между зрачками", 50..80, 1, { "$it мм" }, { prefs.ipdMm }, { prefs.ipdMm = it })
        intStepper("Калибровка: где сходятся картинки очков", 100..1000, 10, { formatMetres(it) }, { prefs.stereoZeroCm }, { prefs.stereoZeroCm = it })
        note("Калибровка: поставьте одинаковые значения расстояния и калибровки — сдвига нет. Если экран на «3 м» кажется слишком близким, увеличьте калибровку; если двоится — уменьшите расстояние между зрачками или поставьте расстояние ближе к калибровке.")

        section("Датчики очков для приложений")
        toggle("Приложения видят повороты головы (эксперимент)", { prefs.headSensorsForApps }, { prefs.headSensorsForApps = it })
        note("Приложения в окнах получают гироскоп и датчик поворота очков вместо телефонных — как будто телефон и есть шлем: ролики 360° в YouTube поворачиваются за головой, Cardboard-приложения и игры с гироскопом слушаются очков, а телефон лежит в кармане. Действует на окна, открытые после включения. Работает через виртуальное устройство Android 14+ и встроенный доступ; разрешит ли система — станет ясно на вашем телефоне: если нет, окно откроется обычным, а причина появится в сообщении и журнале доступа. Для Cardboard-приложений выключите стабилизацию и включите «3D-видео: SBS».")

        section("3D-видео")
        choice(
            "Формат видео в окне",
            listOf(
                "Выкл" to com.unrealvision.core.layout.Video3d.OFF,
                "SBS (половинки)" to com.unrealvision.core.layout.Video3d.SBS_HALF,
                "SBS (полный)" to com.unrealvision.core.layout.Video3d.SBS_FULL,
                "Верх-низ" to com.unrealvision.core.layout.Video3d.TB_HALF,
                "Верх-низ (полный)" to com.unrealvision.core.layout.Video3d.TB_FULL,
            ),
            { prefs.video3d },
            { prefs.video3d = it },
        )
        toggle("Поменять глаза местами", { prefs.video3dSwap }, { prefs.video3dSwap = it })
        note("Для 3D-роликов «две картинки рядом» (SBS) или «одна над другой» из YouTube, браузера или плеера: включите формат во время просмотра — каждый глаз увидит свою половину, во весь экран. Очки сами перейдут в 3D-режим. Обычно нужен «SBS (половинки)»; если картинка «выворачивается» — поменяйте глаза. Для роликов 360° и VR180 есть VR-плеер на главном экране приложения.")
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
        note("Картинка остаётся на месте, когда двигается голова: пропадает тряска при ходьбе и в транспорте. «Плавное следование» — экран мягко возвращается в центр взгляда, стоит отвернуться. «Закреплён» — висит там, где его оставили, пока его не отцентрируют. Действует на лаунчер, виртуальный экран, плавающие окна, разделённый экран и рабочие столы. Приложения в «Прямом выводе» рисует сама система, их картинку сдвигать нельзя — поэтому по умолчанию включён «Виртуальный экран» (нужен встроенный доступ). Мини-окно остаётся привязанным к очкам. Нужна связь с очками по USB. После подключения дайте очкам пару секунд полежать или постоять неподвижно — гироскоп откалибруется.")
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

        section("Мультидисплей")
        action("Экраны вокруг вас: сколько, где, какой формы", "Настроить") { VisionSession.openMultiDisplaySetup(context) }
        note("Несколько виртуальных экранов, как мониторы у компьютера: на каждом окна и панель задач с «Пуском», курсор переходит между экранами, окна перетаскиваются с экрана на экран.")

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

    fun sectionIndex() = ui.rail(index)

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        val next = if (t > 0 && !canScrollVertically(1)) anchors.lastIndex
            else anchors.indexOfLast { it.first.top <= t + ui.dp(D.SECTION) }
        if (next < 0 || next == highlighted) return
        anchors.getOrNull(highlighted)?.let { ui.selectTab(it.second, false) }
        highlighted = next
        val button = anchors[next].second
        ui.selectTab(button, true)
        (index.parent as? android.widget.HorizontalScrollView)?.let {
            val x = (button.left - ui.dp(D.GAP)).coerceAtLeast(0)
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) it.smoothScrollTo(x, 0) else it.scrollTo(x, 0)
        }
    }

    private fun formatMetres(centimetres: Int): String =
        if (centimetres < 100) "$centimetres см" else "%.1f м".format(centimetres / 100f)

    private fun sizeSummary(): String {
        val factor = prefs.screenSizeFactor
        return "${(factor * 100).roundToInt()}% поля зрения очков"
    }

    private fun section(title: String) {
        number++
        val marker = ui.heading(title, number)
        val jump = ui.chip(title, number == 1, D.CAPTION) {
            val y = (marker.top - ui.dp(D.GAP)).coerceAtLeast(0)
            if (android.animation.ValueAnimator.areAnimatorsEnabled()) smoothScrollTo(0, y) else scrollTo(0, y)
        }
        ui.selectTab(jump, number == 1)
        if (number == 1) highlighted = 0
        anchors.add(marker to jump)
        index.addView(jump, ui.lp(right = D.TINY))
        column.addView(marker, ui.lp(Ui.MATCH, top = D.SECTION, bottom = D.GAP))
    }

    private fun note(text: String) {
        column.addView(ui.label(text, D.CAPTION, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, top = D.TINY, bottom = D.INSET))
    }

    private fun card(vertical: Boolean): LinearLayout {
        column.addView(ui.rule(), ui.lp(Ui.MATCH, D.HAIR_DP))
        val card = if (vertical) ui.column() else ui.row()
        ui.pad(card, 0, D.INSET)
        column.addView(card, ui.lp(Ui.MATCH))
        return card
    }

    private fun <T> choice(title: String, options: List<Pair<String, T>>, get: () -> T, set: (T) -> Unit) {
        val card = card(vertical = true)
        card.addView(ui.label(title, D.BODY, bold = true))
        val directional = options.firstOrNull()?.second is Anchor
        val chips = ui.flow(if (directional) 3 else Int.MAX_VALUE, equal = directional)
        val views = options.map { option -> ui.chip(option.first, false) { set(option.second) } }
        for (view in views) chips.addView(view)
        card.addView(chips, ui.lp(Ui.MATCH, top = D.GAP))
        updaters += {
            val current = get()
            views.forEachIndexed { index, view -> ui.setChipSelected(view, options[index].second == current) }
        }
    }

    /** A value that is shown, not set. */
    private fun readout(title: String, value: () -> String) {
        val card = card(vertical = false)
        card.addView(ui.label(title, D.BODY), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val valueLabel = ui.label("", D.BODY, ui.p.ACCENT)
        valueLabel.typeface = D.digits
        card.addView(valueLabel, ui.lp(Ui.WRAP))
        updaters += {
            val next = value()
            if (valueLabel.text.toString() != next) valueLabel.text = next
        }
    }

    private fun stepper(title: String, value: () -> String, decrease: () -> Unit, increase: () -> Unit) {
        val block = card(vertical = true)
        block.addView(ui.label(title, D.BODY, bold = true))
        val line = ui.row()
        val minus = ui.button("−", size = D.LEAD, onClick = decrease)
        val plus = ui.button("+", size = D.LEAD, onClick = increase)
        minus.contentDescription = "− $title"
        plus.contentDescription = "+ $title"
        ui.pad(minus, 0, D.TINY)
        ui.pad(plus, 0, D.TINY)
        repeatable(minus, decrease)
        repeatable(plus, increase)
        val valueLabel = ui.label("", D.BODY, ui.p.ACCENT)
        valueLabel.typeface = D.digits
        valueLabel.gravity = Gravity.CENTER
        line.addView(minus, ui.lp(D.ACTION))
        line.addView(valueLabel, ui.lp(0, Ui.WRAP, 1f))
        line.addView(plus, ui.lp(D.ACTION))
        block.addView(line, ui.lp(Ui.MATCH, top = D.GAP))
        updaters += {
            val next = value()
            if (valueLabel.text.toString() != next) valueLabel.text = next
        }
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
        card.addView(ui.label(title, D.BODY), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val chip = ui.chip("", false) { set(!get()) }
        chip.minWidth = ui.dp(D.SWITCH)
        card.addView(chip)
        updaters += {
            val on = get()
            val label = if (on) "Вкл" else "Выкл"
            if (chip.text.toString() != label) {
                chip.text = label
                chip.contentDescription = "$title, $label"
            }
            ui.setChipSelected(chip, on)
        }
    }

    private fun action(title: String, buttonText: String, run: () -> Unit) {
        val card = card(vertical = true)
        card.addView(ui.label(title, D.BODY))
        card.addView(ui.button(buttonText, onClick = run), ui.lp(top = D.GAP))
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
                            if (!v.isAttachedToWindow || !v.isPressed) return
                            if (!repeated) ui.feedback(v)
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
                    if (event.actionMasked == MotionEvent.ACTION_UP && !repeated) v.performClick()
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
