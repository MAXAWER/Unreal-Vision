package com.unrealvision.ui.settings

import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.unrealvision.BuildConfig
import com.unrealvision.core.layout.Video3d
import com.unrealvision.phone.AccessSetupActivity
import com.unrealvision.phone.onPhone
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppRepository
import kotlin.math.roundToInt

private fun accessNow(): String = when (PrivilegedClient.state) {
    PrivilegedClient.State.READY -> "Включён"
    PrivilegedClient.State.STARTING -> "Включается"
    else -> "Не включён"
}

/** For the line of the topic, which does not name what is on or off: only what is missing is worth a word. */
internal fun systemNow(): String = when (PrivilegedClient.state) {
    PrivilegedClient.State.UNPAIRED, PrivilegedClient.State.STOPPED -> "Нет доступа"
    else -> ""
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

private const val WITH_DEPTH = "Нужен «Объём»"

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

/** Ends the session and begins it anew, as one would by hand; the desktop comes back as it was. */
private fun startAnew() {
    if (!VisionSession.active) return VisionSession.start()
    VisionSession.showMessage("Включаю заново…")
    VisionSession.stop()
    // The glasses need a moment to let go.
    Handler(Looper.getMainLooper()).postDelayed({ VisionSession.start() }, ANEW_MS)
}

private const val ANEW_MS = 1500L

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
    Setting(SettingsPage.SYSTEM, "Доступ", "разрешение отладка права wi-fi wifi вайфай порт перезагрузка запуск не работает adb журнал лог") {
        form.link("Доступ", ::accessNow, hint = "Нужен, чтобы открывать окна.") {
            ui.onPhone(Intent(ui.context, AccessSetupActivity::class.java), "Доступ открыт на телефоне")
        }
    },
    Setting(SettingsPage.SYSTEM, "Очки", "яркость модель разрешение частота светлее темнее nreal xreal") { link(SettingsPage.GLASSES, ::glassesNow) },
    Setting(SettingsPage.SYSTEM, "Если что-то не так", "проблема ошибка не работает помощь плывет двоится дрожит чёрное погасли") { link(SettingsPage.TROUBLE) },
    Setting(SettingsPage.SYSTEM, "О приложении", "версия лицензии автор") { link(SettingsPage.ABOUT, { BuildConfig.VERSION_NAME }) },
    Setting(SettingsPage.SYSTEM, "Вернуть обычные настройки", "сбросить сброс по умолчанию как было исходные") {
        form.gap()
        form.question("Вернуть обычные настройки", "Экраны, открытые окна, доступ и док останутся.", "Вернуть") {
            prefs.reset()
            VisionSession.showMessage("Настройки снова обычные")
        }
    },

    Setting(SettingsPage.GLASSES, "") {
        val there = { VisionSession.glassesDisplay != null }
        form.readout("Очки", ::glassesNow)
        form.readout("Разрешение") { if (there()) VisionSession.displaySize.let { "${it.width} × ${it.height}" } else "Пока неизвестно" }
        form.readout("Частота") { if (there()) "${VisionSession.displayRefreshRate.roundToInt()} Гц" else "Пока неизвестно" }
        form.gap()
    },
    Setting(SettingsPage.GLASSES, "Яркость очков", "светлее темнее ярче темно слепит тускло подсветка") {
        form.slider(
            "Яркость очков", 0..100, 1, { "$it %" }, { ((VisionSession.glassesBrightness ?: 0f) * 100).roundToInt() },
            ready = { VisionSession.glassesBrightness != null }, why = "Нет связи",
        ) { VisionSession.setGlassesBrightness(it / 100f) }
    },

    Setting(SettingsPage.TROUBLE, "Картинка плывёт", "едет уезжает убегает двигается за головой не стоит", control = FIELD) {
        form.trouble("Картинка плывёт") { "Едет за головой — сдвиньте влево, навстречу ей — вправо." }
        fieldOfView("")
    },
    Setting(SettingsPage.TROUBLE, "Двоится", "две картинки раздваивается расплывается мутно нечётко болят глаза объём 3d 3д", control = MEETING) {
        form.trouble("Двоится") {
            when {
                prefs.video3d != Video3d.OFF -> "Включено 3D-видео. Для обычной картинки выключите 3D в меню окна."
                prefs.stereoDepth -> "Двигайте, пока два края не станут одним."
                else -> "«Объём» выключен, значит дело в посадке: поправьте очки на носу."
            }
        }
        meeting("")
    },
    Setting(SettingsPage.TROUBLE, "Дрожит", "дёргается дергаются трясется тряска скачет прыгает рывки", control = STEADYING) {
        form.trouble("Дрожит") { "Сильнее сглаживать — спокойнее, но чуть ленивее." }
        steadying("")
    },
    Setting(SettingsPage.TROUBLE, "Чёрное окно", "черный экран не показывает видео банк кино пусто темно netflix") {
        form.trouble("Чёрное окно") { "Приложение прячет картинку, как банки и кино. Прямо на очках её видно." }
        form.action("Открыть окно прямо на очках") { openDirectly() }
    },
    Setting(SettingsPage.TROUBLE, "Очки погасли", "нет картинки темно выключились не включаются черные не показывают пропала") {
        form.trouble("Очки погасли") { "Выньте кабель, сосчитайте до трёх и вставьте снова." }
        form.action("Включить картинку заново") { startAnew() }
    },

    Setting(SettingsPage.ABOUT, "") {
        form.readout("Unreal Vision") { BuildConfig.VERSION_NAME }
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
