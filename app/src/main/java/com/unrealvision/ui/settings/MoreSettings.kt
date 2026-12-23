package com.unrealvision.ui.settings

import com.unrealvision.DockMode
import com.unrealvision.GyroSource
import com.unrealvision.PinnedEye
import com.unrealvision.Prefs
import com.unrealvision.WindowMode
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Form
import com.unrealvision.ui.Look
import com.unrealvision.ui.ShapeSketch
import kotlin.math.abs

internal const val PICTURE = "Картинка"
private const val STEERING = "Управление"
private const val APPS = "Приложения"

/** A shape for new windows, as pixels of the picture. */
private data class Shape(val width: Int, val height: Int)

private val SHAPES = listOf("Широкое" to Shape(1392, 784), "Среднее" to Shape(1120, 840), "Высокое" to Shape(784, 1040))
    .map { (name, shape) -> Look(shape, name) { ShapeSketch(it, shape.width.toFloat(), shape.height.toFloat()) } }

private fun nearestSpeed(now: Float) = Prefs.CURSOR_SPEEDS.minBy { abs(it - now) }

private fun Rows.after(title: String, get: () -> Int, hint: String = "", set: (Int) -> Unit) =
    form.near(title, listOf("Скоро" to 2, "Обычно" to 4, "Позже" to 8, "Никогда" to 0), get, hint) { set(it.toInt()) }

/** The apps that are opened directly, by name, each with a way back into a window. */
private fun Rows.directApps() {
    val host = ui.column()
    form.add(host)
    var shown: Set<String>? = null
    form.live {
        val apps = prefs.directApps
        if (apps != shown) {
            shown = apps
            host.removeAllViews()
            val list = Form(ui, host)
            if (apps.isEmpty()) list.words("Пока таких нет.", size = ui.rowSize)
            for (name in apps.sortedBy { nameOf(it) }) list.removable(nameOf(name)) { prefs.directApps = prefs.directApps - name }
        }
    }
    // Their names are known once the list of apps has been read.
    AppRepository.load(ui.context) {
        shown = null
        form.refresh()
    }
    form.note("Банки и кино в окне чёрные. Уберите приложение — оно снова попробует открыться окном.")
}

private fun nameOf(packageName: String): String = AppRepository.find(packageName)?.label ?: packageName

internal val moreSettings = listOf(
    Setting(SettingsPage.MORE, "Частота", "герцы гц fps плавность батарея заряд греется нагрев 120 90 60 обновление", PICTURE) {
        form.choice(
            "Частота", listOf("Как у очков" to 0, "120 Гц" to 120, "90 Гц" to 90, "72 Гц" to 72, "60 Гц" to 60), { prefs.refreshRate }, "При смене картинка пропадёт на секунду, и Android может спросить о дублировании.",
        ) { prefs.refreshRate = it }
    },
    trembling,
    Setting(SettingsPage.MORE, "Плавность следования", "идут за мной догоняют быстро медленно", PICTURE) {
        form.near("Плавность следования", listOf("Быстрее" to 0.15f, "Обычно" to 0.3f, "Плавнее" to 0.7f), { prefs.stabFollowTime }, "Когда окна «Идут за мной».") {
            prefs.stabFollowTime = it.toFloat()
        }
    },
    Setting(SettingsPage.MORE, "Свободный поворот", "идут за мной сдвинуть голову стоят порог", PICTURE) {
        form.near("Свободный поворот", listOf("Меньше" to 3, "Обычно" to 6, "Больше" to 12), { prefs.stabDeadZone }, "Если перед вами одно окно или экран: насколько отвернуться, чтобы пошло следом.") {
            prefs.stabDeadZone = it.toInt()
        }
    },
    Setting(SettingsPage.MORE, "Отставание картинки", "задержка лаг тормозит догоняет упреждение миллисекунды", PICTURE) {
        form.slider(
            "Отставание картинки", 0..80, 5, { if (it == 0) "Само" else "$it мс" }, { prefs.stabPredictionMs }, "Картинка догоняет голову — прибавьте.",
        ) { prefs.stabPredictionMs = it }
    },
    Setting(SettingsPage.MORE, "Держать по горизонту", "наклон ровно плечо криво завалено", PICTURE) {
        form.toggle("Держать по горизонту", { prefs.stabHorizonLock }, "Наклоните голову — окна останутся ровными.") { prefs.stabHorizonLock = it }
    },
) + pictureCalibration + listOf(
    Setting(SettingsPage.MORE, "Кнопки и надписи", "мелко крупно размер интерфейс значки мелкие буквы", PICTURE) {
        form.near("Кнопки и надписи", listOf("Обычные" to 1f, "Крупные" to 1.2f, "Огромные" to 1.4f), { prefs.uiScale }) { prefs.uiScale = it.toFloat() }
    },
    Setting(SettingsPage.MORE, "Картинка движется не туда", "наоборот перевёрнуто инверсия обратить ось поворот", PICTURE) { link(SettingsPage.AXES) },
    Setting(SettingsPage.AXES, "") {
        form.toggle("Поворот", { prefs.stabInvertYaw }) { prefs.stabInvertYaw = it }
        form.toggle("Вверх и вниз", { prefs.stabInvertPitch }) { prefs.stabInvertPitch = it }
        form.toggle("Наклон к плечу", { prefs.stabInvertRoll }) { prefs.stabInvertRoll = it }
        form.note("Поворачиваетесь, а картинка убегает в ту же сторону? Включите для этого движения.")
    },
    Setting(SettingsPage.MORE, "Окно для одного глаза", "левый правый закрепить угол второй свободен", PICTURE) {
        form.choice(
            "Окно для одного глаза", listOf("Обоим" to PinnedEye.BOTH, "Левому" to PinnedEye.LEFT, "Правому" to PinnedEye.RIGHT), { prefs.pinnedEye },
            "Для закреплённого окна.",
        ) { prefs.pinnedEye = it }
    },

    Setting(SettingsPage.MORE, "Ускорение курсора", "быстрое движение палец тачпад", STEERING) {
        form.toggle("Ускорение курсора", { prefs.touchpadAcceleration > 0f }, "Быстрое движение пальца ведёт дальше.") {
            prefs.touchpadAcceleration = if (it) 1f else 0f
        }
    },
    Setting(SettingsPage.MORE, "Скорость прокрутки", "скролл листать колесо быстро медленно", STEERING) {
        form.near("Скорость прокрутки", listOf("Медленно" to 0.6f, "Обычно" to 1f, "Быстро" to 1.6f), { prefs.scrollSpeed }) { prefs.scrollSpeed = it.toFloat() }
    },
    Setting(SettingsPage.MORE, "Перетаскивание двойным касанием", "тачпад тянуть перетащить drag", STEERING) {
        form.toggle("Перетаскивание двойным касанием", { prefs.tapDrag }, "Коснуться, коснуться снова и вести.") { prefs.tapDrag = it }
    },
    Setting(SettingsPage.MORE, "Вид курсора", "стрелка точка указатель", STEERING) {
        form.choice("Вид курсора", listOf("Точка" to false, "Стрелка" to true), { prefs.cursorArrow }) { prefs.cursorArrow = it }
    },
    Setting(SettingsPage.MORE, "Размер курсора", "мелкий крупный не видно указатель стрелка", STEERING) {
        form.near("Размер курсора", listOf("Обычный" to 1f, "Крупный" to 1.5f, "Огромный" to 2f), { prefs.cursorScale }) { prefs.cursorScale = it.toFloat() }
    },
    Setting(SettingsPage.MORE, "Прятать курсор", "исчезает пропадает скрыть время", STEERING) {
        after("Прятать курсор", { prefs.cursorAutoHideSeconds }) { prefs.cursorAutoHideSeconds = it }
    },
    Setting(SettingsPage.MORE, "Время задержки взгляда", "dwell само нажимается дольше короче", STEERING) {
        form.near("Время задержки взгляда", listOf("Короче" to 600, "Обычно" to 900, "Дольше" to 1400), { prefs.dwellMs }) { prefs.dwellMs = it.toInt() }
    },
    Setting(SettingsPage.MORE, "Курсор головы засыпает", "отдыхает прячется кивнуть разбудить", STEERING) {
        after("Курсор головы засыпает", { prefs.headRestSeconds }, "Кивок будит его.") { prefs.headRestSeconds = it }
    },
    Setting(SettingsPage.MORE, "Кнопки у левого края", "панель без рук назад домой док", STEERING) {
        form.choice(
            "Кнопки у левого края", listOf("Когда нужны" to DockMode.AUTO, "Всегда" to DockMode.ALWAYS, "Никогда" to DockMode.OFF), { prefs.dockMode },
        ) { prefs.dockMode = it }
    },
    Setting(SettingsPage.MORE, "Не реагировать в кармане", "карман случайные касания датчик приближения", STEERING) {
        form.toggle("Не реагировать в кармане", { prefs.pocketLock }, "Касания не считаются, пока датчик закрыт.") { prefs.pocketLock = it }
    },
    Setting(SettingsPage.MORE, "Мышь напрямую", "bluetooth usb мышка геймпад не работает", STEERING) {
        form.toggle("Мышь напрямую", { prefs.externalMouse }, "Мышь работает в очках, а не на телефоне.") { prefs.externalMouse = it }
    },
    Setting(SettingsPage.MORE, "Указка", "гироскоп пульт телефон наклон чувствительность", STEERING) { link(SettingsPage.POINTER) },

    Setting(SettingsPage.POINTER, "Скорость указки вбок", "гироскоп чувствительность пульт") {
        form.steps("Вбок", Prefs.CURSOR_SPEEDS, "Медленнее", "Быстрее", { nearestSpeed(prefs.gyroSensitivityX) }) { prefs.gyroSensitivityX = it }
    },
    Setting(SettingsPage.POINTER, "Скорость указки вверх и вниз", "гироскоп чувствительность пульт") {
        form.steps("Вверх и вниз", Prefs.CURSOR_SPEEDS, "Медленнее", "Быстрее", { nearestSpeed(prefs.gyroSensitivityY) }) { prefs.gyroSensitivityY = it }
    },
    Setting(SettingsPage.POINTER, "Дрожь руки", "указка сглаживание гироскоп трясётся дёргается") {
        form.near("Сглаживать", listOf("Меньше" to 0.25f, "Обычно" to 0.5f, "Сильнее" to 0.75f), { prefs.gyroSmoothing }) { prefs.gyroSmoothing = it.toFloat() }
        form.near("Не замечать дрожь руки", listOf("Меньше" to 0.004f, "Обычно" to 0.012f, "Больше" to 0.03f), { prefs.gyroDeadZone }) {
            prefs.gyroDeadZone = it.toFloat()
        }
    },
    Setting(SettingsPage.POINTER, "Ускорять быстрый взмах", "указка гироскоп") {
        form.near("Ускорять быстрый взмах", listOf("Нет" to 0f, "Немного" to 0.3f, "Сильно" to 1f), { prefs.gyroAcceleration }) {
            prefs.gyroAcceleration = it.toFloat()
        }
        form.gap()
    },
    Setting(SettingsPage.POINTER, "Указка наоборот", "инверсия перевернуть направление гироскоп") {
        form.toggle("Вбок наоборот", { prefs.gyroInvertX }) { prefs.gyroInvertX = it }
        form.toggle("Вверх и вниз наоборот", { prefs.gyroInvertY }) { prefs.gyroInvertY = it }
        form.toggle("Учитывать наклон руки", { prefs.gyroRollCompensation }, "Телефон повёрнут в руке — курсор идёт прямо.") { prefs.gyroRollCompensation = it }
        form.gap()
    },
    Setting(SettingsPage.POINTER, "Чем наводить", "указка очками телефоном гироскоп источник") {
        form.choice(
            "Чем наводить", listOf("Телефоном" to GyroSource.PHONE, "Очками" to GyroSource.GLASSES), { prefs.gyroSource },
        ) { prefs.gyroSource = it }
    },

    Setting(SettingsPage.MORE, "Новое окно", "форма размер широкое высокое приложение открывается", APPS) {
        form.label("Новое окно")
        form.pictures(SHAPES, 60, { Shape(prefs.spaceWindowWidth, prefs.spaceWindowHeight) }) {
            prefs.batch {
                spaceWindowWidth = it.width
                spaceWindowHeight = it.height
            }
        }
        form.note("Для окон, которые стоят сами по себе. На экране новое окно занимает всё свободное место.")
    },
    Setting(SettingsPage.MORE, "Промежуток между окнами", "расстояние рядом вплотную щель", APPS) {
        form.near("Промежуток между окнами", listOf("Вплотную" to 0, "Обычный" to 2, "Широкий" to 5), { prefs.spaceGap }, "И между экранами. Чтобы увидеть сразу, нажмите «Выровнять окна» в пункте управления.") { prefs.spaceGap = it.toInt() }
    },
    Setting(SettingsPage.MORE, "Открываются прямо на очках", "чёрное окно защита банк кино netflix список", APPS) {
        link(SettingsPage.DIRECT, { prefs.directApps.size.let { if (it == 0) "Нет" else "$it" } })
    },
    Setting(SettingsPage.DIRECT, "") { directApps() },
    Setting(SettingsPage.MORE, "Приложения чувствуют поворот головы", "видео 360 гироскоп датчики vr", APPS) {
        form.toggle("Приложения чувствуют поворот головы", { prefs.headSensorsForApps }, "Для видео 360°, в новых окнах. Опыт, работает не везде.") {
            prefs.headSensorsForApps = it
        }
    },
    Setting(SettingsPage.MORE, "Всё прямо на очках", "без окон напрямую защищённое видео игры", APPS) {
        form.toggle("Всё прямо на очках", { prefs.windowMode == WindowMode.NATIVE }, "Окон не будет, зато видно и защищённое видео.") {
            prefs.windowMode = if (it) WindowMode.NATIVE else WindowMode.SPACE
        }
    },
    Setting(SettingsPage.MORE, "Крупность прямо на очках", "мелко крупно масштаб без окон", APPS) {
        form.near("Крупность прямо на очках", listOf("Мельче" to 160, "Сама" to 0, "Крупнее" to 280), {
            // «Сама» is no number between the others.
            prefs.nativeDpi.let { if (it == 0) 0 else if (it < 220) 160 else 280 }
        }) { prefs.nativeDpi = it.toInt() }
    },
)
