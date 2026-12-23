package com.unrealvision.ui.settings

import com.unrealvision.privileged.PrivilegedClient

internal val phoneSettings = listOf(
    Setting(
        SettingsPage.PHONE, "Кнопка блокировки гасит только телефон",
        "кнопка питания выключить отключить погасить экран power блокировка очки гаснут погасли выключаются",
    ) {
        form.toggle("Кнопка блокировки гасит только телефон", { prefs.lockButton }, {
            if (PrivilegedClient.isReady) "Очки продолжают работать." else "Для этого нужен доступ."
        }) { prefs.lockButton = it }
    },
    Setting(SettingsPage.PHONE, "Тачпад на погасшем экране", "вслепую темный экран телефона касания выключенный") {
        form.toggle("Тачпад на погасшем экране", { prefs.touchpadWhileScreenOff }, "Палец водит курсор вслепую. Погасили кнопкой блокировки — касания не считаются.") { prefs.touchpadWhileScreenOff = it }
    },
    Setting(SettingsPage.PHONE, "Клавиатура на телефоне", "печатать набирать текст буквы ввод") {
        form.toggle("Клавиатура на телефоне", { prefs.keyboardOnPhone }, "Иначе она появляется в очках.") { prefs.keyboardOnPhone = it }
    },
    Setting(SettingsPage.PHONE, "Кнопки громкости управляют", "громкость нажатие плюс минус звук наушники клик") {
        form.toggle("Кнопки громкости управляют", { prefs.volumeKeysAsButtons }, "Плюс — нажать, минус — назад, обе — по центру.") {
            prefs.volumeKeysAsButtons = it
        }
    },
    Setting(SettingsPage.PHONE, "Вибрация", "виброотклик дрожит вибрировать жужжит отклик") {
        form.toggle("Вибрация", { prefs.haptics }) { prefs.haptics = it }
    },
)
