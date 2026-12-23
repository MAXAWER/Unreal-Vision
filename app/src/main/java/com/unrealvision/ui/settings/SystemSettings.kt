package com.unrealvision.ui.settings

import android.content.Context
import android.content.Intent
import com.unrealvision.phone.AccessSetupActivity
import com.unrealvision.phone.onPhone
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppRepository
import kotlin.math.roundToInt

internal fun accessNow(): String = when (PrivilegedClient.state) {
    PrivilegedClient.State.READY -> "Работает"
    PrivilegedClient.State.STARTING -> "Запускается"
    else -> "Не включён"
}

private fun glassesNow(): String = when {
    VisionSession.glassesDisplay == null -> "Не подключены"
    else -> VisionSession.usb.productName ?: "Подключены"
}

// These stand twice: by name on «Дополнительно», and with the trouble they cure.
private const val FIELD = "field"
private const val MEETING = "meeting"
private const val STEADYING = "steadying"

private fun Rows.fieldOfView(title: String, hint: String = "") =
    form.slider(title, 40..56, 1, { "$it°" }, { prefs.glassesFov }, hint) { prefs.glassesFov = it }

private fun Rows.meeting(title: String) = form.slider(
    title, 100..1000, 10, { "%.1f м".format(it / 100f) }, { prefs.stereoZeroCm }, ready = { prefs.stereoDepth }, why = WITH_DEPTH,
) { prefs.stereoZeroCm = it }

private const val WITH_DEPTH = "С «Объёмом»"

private fun Rows.steadying(title: String) =
    form.near(title, listOf("Меньше" to 1, "Обычно" to 2, "Сильнее" to 3), { prefs.stabSmoothing }) { prefs.stabSmoothing = it.toInt() }

/** What the front window's app hides from being recorded is black in a window, and only there. */
private fun Rows.openDirectly() {
    val window = VisionSession.windows.focused
    val app = window?.packageName?.let { AppRepository.find(it) }
    if (window == null || app == null) {
        VisionSession.showMessage("Сначала откройте окно, которое остаётся чёрным.")
        return
    }
    prefs.directApps = prefs.directApps + app.packageName
    VisionSession.windows.close(window)
    VisionSession.launchApp(app)
}

private fun version(context: Context): String = try {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
} catch (e: android.content.pm.PackageManager.NameNotFoundException) {
    ""
}

/** What is in the app that others made, and under which terms. */
private val LICENCES = listOf(
    "Шрифт Inter" to "SIL Open Font License 1.1",
    "Значки Phosphor" to "MIT",
    "libadb, Conscrypt" to "Apache 2.0",
    "Media3, LiteRT" to "Apache 2.0",
    "Модели лица MediaPipe" to "Apache 2.0",
    "spake2-java" to "LGPL 3.0",
    "Bouncy Castle" to "MIT",
)

internal val systemSettings = listOf(
    Setting(SettingsPage.SYSTEM, "Доступ", "разрешение отладка права wi-fi порт перезагрузка запуск не работает adb") {
        form.link("Доступ", ::accessNow, hint = "Нужен, чтобы открывать окна.") {
            ui.onPhone(Intent(ui.context, AccessSetupActivity::class.java), "Доступ открыт на телефоне")
        }
    },
    Setting(SettingsPage.SYSTEM, "Очки", "яркость модель разрешение частота светлее темнее nreal xreal") { link(SettingsPage.GLASSES, ::glassesNow) },
    Setting(SettingsPage.SYSTEM, "Если что-то не так", "проблема ошибка не работает помощь плывет двоится дрожит чёрное погасли") { link(SettingsPage.TROUBLE) },
    Setting(SettingsPage.SYSTEM, "О приложении", "версия лицензии автор") { link(SettingsPage.ABOUT, { version(ui.context) }) },
    Setting(SettingsPage.SYSTEM, "Вернуть обычные настройки", "сбросить сброс по умолчанию как было исходные") {
        form.gap()
        form.question("Вернуть обычные настройки", "Окна, доступ и док останутся как есть.", "Вернуть") { prefs.reset() }
    },

    Setting(SettingsPage.GLASSES, "") {
        val there = { VisionSession.glassesDisplay != null }
        form.readout("Очки", ::glassesNow)
        form.readout("Точек") { if (there()) VisionSession.displaySize.let { "${it.width} × ${it.height}" } else "Пока неизвестно" }
        form.readout("Частота") { if (there()) "${VisionSession.displayRefreshRate.roundToInt()} Гц" else "Пока неизвестно" }
        form.gap()
    },
    Setting(SettingsPage.GLASSES, "Яркость очков", "светлее темнее слепит тускло") {
        form.slider(
            "Яркость очков", 0..100, 1, { "$it %" }, { ((VisionSession.glassesBrightness ?: 0f) * 100).roundToInt() },
            ready = { VisionSession.glassesBrightness != null }, why = "Нет связи",
        ) { VisionSession.setGlassesBrightness(it / 100f) }
    },

    Setting(SettingsPage.TROUBLE, "Картинка плывёт", "едет уезжает убегает двигается за головой не стоит", control = FIELD) {
        form.trouble("Картинка плывёт") { "Едет за головой — сдвиньте влево, навстречу ей — вправо." }
        fieldOfView("")
    },
    Setting(SettingsPage.TROUBLE, "Двоится", "две картинки раздваивается болят глаза объём 3d", control = MEETING) {
        form.trouble("Двоится") {
            if (prefs.stereoDepth) "Двигайте, пока два края не станут одним." else "«Объём» выключен, значит дело в посадке: поправьте очки на носу."
        }
        meeting("")
    },
    Setting(SettingsPage.TROUBLE, "Дрожит", "дёргается дергаются трясется скачет прыгает рывки", control = STEADYING) {
        form.trouble("Дрожит") { "Сильнее сглаживать — спокойнее, но чуть ленивее." }
        steadying("")
    },
    Setting(SettingsPage.TROUBLE, "Чёрное окно", "черный экран не показывает видео банк кино пусто темно netflix") {
        form.trouble("Чёрное окно") { "Приложение прячет картинку, как банки и кино. Прямо на очках её видно." }
        form.action("Открыть это окно прямо на очках") { openDirectly() }
    },
    Setting(SettingsPage.TROUBLE, "Очки погасли", "нет картинки темно выключились не включаются черные не показывают пропала") {
        form.trouble("Очки погасли") { "Выньте кабель, сосчитайте до трёх и вставьте снова." }
        form.action("Включить картинку снова") { VisionSession.start() }
    },

    Setting(SettingsPage.ABOUT, "") {
        form.readout("Unreal Vision") { version(ui.context) }
        form.heading("Чужое, с благодарностью")
        for ((what, terms) in LICENCES) form.readout(what) { terms }
    },
)

/** The same controls once more where one looks for them by name. */
internal val pictureCalibration = listOf(
    Setting(SettingsPage.MORE, "Поле зрения очков", "градусы угол fov плывет едет", PICTURE, control = FIELD) {
        fieldOfView("Поле зрения очков", "Плывёт за головой — меньше, навстречу — больше.")
    },
    Setting(SettingsPage.MORE, "Расстояние между глазами", "зрачки миллиметры ipd двоится объём", PICTURE) {
        form.slider("Расстояние между глазами", 50..80, 1, { "$it мм" }, { prefs.ipdMm }, ready = { prefs.stereoDepth }, why = WITH_DEPTH) {
            prefs.ipdMm = it
        }
    },
    Setting(SettingsPage.MORE, "Где сходятся картинки", "двоится объём 3d расстояние", PICTURE, control = MEETING) { meeting("Где сходятся картинки") },
)

internal val trembling = Setting(SettingsPage.MORE, "Сглаживать дрожание", "дёргается дергаются дрожит трясется сглаживание стабилизация плавность рывки", PICTURE, control = STEADYING) {
    steadying("Сглаживать дрожание")
}
