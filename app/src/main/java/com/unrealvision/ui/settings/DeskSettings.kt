package com.unrealvision.ui.settings

import android.content.Intent
import android.provider.Settings
import com.unrealvision.phone.onPhone
import com.unrealvision.session.Notices
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.title

/** The name of the screens that stand on the desktop now. */
internal fun screensNow(): String = VisionSession.windows.desk.preset?.title ?: "Свои"

/** The right to see notifications is given by the app's own helper; without it, by the user on a page of the phone. */
private fun Rows.notices(on: Boolean) {
    if (!on) {
        prefs.notices = false
        Notices.allow(ui.context, false) {}
        return
    }
    Notices.allow(ui.context, true) { allowed ->
        prefs.notices = true
        if (allowed) form.refresh()
        else ui.onPhone(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS), "Разрешите уведомления для Unreal Vision на телефоне.")
    }
}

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
    Setting(SettingsPage.DESK, "Уведомления в очках", "сообщения звонок звонки письма оповещения показывать мессенджер") {
        form.toggle("Уведомления в очках", { prefs.notices && Notices.allowed(ui.context) }, "Сообщения и звонки видно, не доставая телефон.") { on -> notices(on) }
    },
    Setting(SettingsPage.DESK, "Закрывать приложение вместе с окном", "остаётся на телефоне завершить закрыть") {
        form.toggle("Закрывать приложение вместе с окном", { prefs.closeAppsWithWindow }) { prefs.closeAppsWithWindow = it }
    },
)
