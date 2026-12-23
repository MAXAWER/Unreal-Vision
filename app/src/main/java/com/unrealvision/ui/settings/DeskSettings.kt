package com.unrealvision.ui.settings

import com.unrealvision.session.VisionSession
import com.unrealvision.ui.title

/** The name of the screens that stand on the desktop now. */
internal fun screensNow(): String = VisionSession.windows.desk.preset?.title ?: "Свои"

internal val deskSettings = listOf(
    Setting(SettingsPage.DESK, "Экраны", "монитор мониторы сколько второй экран два три разложить широкий расставить половины") {
        form.link("Экраны", ::screensNow, hint = "Сколько их и как стоят.") { open(SettingsPage.SCREENS) }
    },
    Setting(SettingsPage.DESK, "Возвращать окна", "восстановить открыть снова запомнить сохранить как было") {
        form.toggle("Возвращать окна", { prefs.restoreDesk }, "Всё откроется там, где было.") { prefs.restoreDesk = it }
    },
    Setting(SettingsPage.DESK, "Начинать, когда подключены очки", "сам автоматически запуск старт кабель включать") {
        form.toggle("Начинать, когда подключены очки", { prefs.autoStart }) { prefs.autoStart = it }
    },
    Setting(SettingsPage.DESK, "Закрывать приложение вместе с окном", "остаётся на телефоне завершить закрыть") {
        form.toggle("Закрывать приложение вместе с окном", { prefs.closeAppsWithWindow }) { prefs.closeAppsWithWindow = it }
    },
)
