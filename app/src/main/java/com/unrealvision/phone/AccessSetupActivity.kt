package com.unrealvision.phone

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import com.unrealvision.adb.AccessLog
import com.unrealvision.adb.Pairing
import com.unrealvision.adb.PairingService
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui

/**
 * Sets up the built-in privileged access: explains the one-time pairing with the phone's own
 * wireless debugging, starts it, and shows what state the helper process is in afterwards.
 */
class AccessSetupActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var column: LinearLayout
    private val listener: () -> Unit = { rebuild() }
    private val handler = Handler(Looper.getMainLooper())
    private var code = ""
    private var port = ""
    private var wirelessPort = ""
    private var notificationsDenied = false

    /** The debugging switches live in Settings and change without telling anyone. */
    private val poll = object : Runnable {
        override fun run() {
            val now = switches()
            if (now != lastSwitches) rebuild()
            handler.postDelayed(this, 1000)
        }
    }
    private var lastSwitches = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui.forPhone(this)
        column = ui.column()
        column.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(28))
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Palette.PANEL)
        scroll.fitsSystemWindows = true
        scroll.addView(column)
        setContentView(scroll)
    }

    override fun onStart() {
        super.onStart()
        PrivilegedClient.addListener(listener)
        Pairing.addListener(listener)
    }

    override fun onResume() {
        super.onResume()
        PrivilegedClient.refresh()
        rebuild()
        handler.postDelayed(poll, 1000)
    }

    override fun onPause() {
        handler.removeCallbacks(poll)
        super.onPause()
    }

    override fun onStop() {
        PrivilegedClient.removeListener(listener)
        Pairing.removeListener(listener)
        super.onStop()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS) {
            notificationsDenied = grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED
            beginPairing()
        }
    }

    private fun switches(): String =
        "${developerOptionsOn()}${PrivilegedClient.isUsbDebuggingOn}${PrivilegedClient.isWirelessDebuggingOn}" +
            "${PrivilegedClient.canStartAlone}${PrivilegedClient.localPortSeen}${AccessLog.tail(1)}"

    private fun developerOptionsOn(): Boolean = try {
        Settings.Global.getInt(contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
    } catch (t: Throwable) {
        false
    }

    private fun rebuild() {
        lastSwitches = switches()
        // Typed text must survive the rebuilds status changes cause.
        column.removeAllViews()

        val header = ui.row()
        header.addView(ui.label("Встроенный доступ", 22f, bold = true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        header.addView(ui.button("Готово", size = 14f) { finish() })
        column.addView(header, ui.lp(Ui.MATCH, Ui.WRAP, bottom = 10))

        text(
            "Виртуальные экраны, окна, стабилизация и выключение панели телефона требуют прав, которых у обычных " +
                "приложений нет. Unreal Vision получает их сам, через отладку этого же телефона, и запускает " +
                "собственный служебный процесс. Он работает до перезагрузки, без Wi‑Fi и без компьютера.\n" +
                "После каждой перезагрузки Android требует для запуска одно из двух: любую сеть Wi‑Fi (интернет не " +
                "нужен — подойдёт точка доступа другого телефона) или компьютер с кабелем. Обойти это без root " +
                "нельзя: приложениям не разрешено оставлять порт отладки открытым после перезагрузки.",
        )

        when (PrivilegedClient.state) {
            PrivilegedClient.State.READY -> buildReady()
            PrivilegedClient.State.STARTING -> card("Запуск…", "Подключаюсь к отладке и запускаю служебный процесс. Шаги видны в журнале внизу.")
            PrivilegedClient.State.STOPPED -> buildStopped()
            PrivilegedClient.State.UNPAIRED -> if (PrivilegedClient.lastError != null) {
                card("Не запущен", PrivilegedClient.lastError.orEmpty(), Palette.WARN, "Ещё раз") {
                    PrivilegedClient.ensureStarted(userInitiated = true)
                }
            }
        }
        if (PrivilegedClient.state != PrivilegedClient.State.READY) buildPairing()
        buildWithoutWifi()
        buildJournal()
    }

    /** The local port and the computer: the two ways that need no Wi‑Fi. */
    private fun buildWithoutWifi() {
        column.addView(ui.label("Без Wi‑Fi", 17f, bold = true), ui.lp(Ui.MATCH, Ui.WRAP, top = 16, bottom = 8))
        val wanted = PrivilegedClient.localPortWanted
        val seen = PrivilegedClient.localPortSeen
        card(
            "Локальный порт adb ${PrivilegedClient.LOCAL_PORT}: " + (if (wanted) "используется" else "не используется"),
            "При запуске по Wi‑Fi приложение просит отладку слушать ещё и порт ${PrivilegedClient.LOCAL_PORT} " +
                "(как команда adb tcpip). Тогда до перезагрузки служебный процесс перезапускается без всякой сети. " +
                "Подключиться к порту можно только ключом, которому телефон доверяет; в первый раз телефон может " +
                "спросить «Разрешить отладку?» — отметьте «Всегда» и разрешите. Порт открыт во всех сетях телефона." +
                if (seen) "\nСейчас порт открыт." else "\nСейчас порт закрыт.",
            actionText = if (wanted) "Выключить" else "Включить",
        ) {
            PrivilegedClient.localPortWanted = !wanted
            rebuild()
        }
        val command = PrivilegedClient.computerCommand
        card(
            "С компьютера (одна команда)",
            "Подключите телефон кабелем к компьютеру с adb, разрешите отладку и выполните:\n$command\n" +
                "Или: adb tcpip ${PrivilegedClient.LOCAL_PORT} — затем нажмите здесь «Запустить». Кабель после этого " +
                "можно отключить и подключить очки.",
            actionText = "Копировать",
        ) { copy("Команда", command) }
        if (PrivilegedClient.state != PrivilegedClient.State.READY) {
            column.addView(
                ui.button("Запустить (локальный порт или Wi‑Fi)", size = 14f) { PrivilegedClient.ensureStarted(userInitiated = true) },
                ui.lp(Ui.MATCH, Ui.WRAP, bottom = 8),
            )
        }
    }

    /** Every step of the last attempts, for sending along with a question. */
    private fun buildJournal() {
        column.addView(ui.label("Журнал", 17f, bold = true), ui.lp(Ui.MATCH, Ui.WRAP, top = 16, bottom = 6))
        val lines = AccessLog.tail(JOURNAL_LINES)
        val body = ui.label(if (lines.isEmpty()) "Пока пусто." else lines.joinToString("\n"), 11f, Palette.TEXT_DIM)
        body.typeface = android.graphics.Typeface.MONOSPACE
        body.background = ui.rounded(Palette.CARD, 10f)
        body.setPadding(ui.dp(10), ui.dp(8), ui.dp(10), ui.dp(8))
        body.setTextIsSelectable(true)
        column.addView(body, ui.lp(Ui.MATCH, Ui.WRAP, bottom = 8))
        val row = ui.row()
        row.addView(ui.button("Скопировать журнал", size = 13f) { copy("Журнал Unreal Vision", journalText()) }, ui.lp(0, Ui.WRAP, 1f))
        row.addView(
            ui.button("Поделиться", size = 13f) {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, journalText())
                try {
                    startActivity(Intent.createChooser(send, "Журнал Unreal Vision"))
                } catch (ignored: Throwable) {
                }
            },
            ui.lp(0, Ui.WRAP, 1f, left = 8),
        )
        row.addView(ui.button("Очистить", size = 13f) { AccessLog.clear(); rebuild() }, ui.lp(left = 8))
        column.addView(row, ui.lp(Ui.MATCH, Ui.WRAP))
    }

    private fun journalText(): String =
        "Unreal Vision ${packageVersion()} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} " +
            "(SDK ${Build.VERSION.SDK_INT})\n" + AccessLog.text()

    private fun packageVersion(): String = try {
        packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
    } catch (t: Throwable) {
        ""
    }

    private fun copy(label: String, value: String) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(this, "Скопировано", Toast.LENGTH_SHORT).show()
    }

    private fun buildReady() {
        card("✓ Работает", "Служебный процесс запущен и останется запущенным до перезагрузки телефона.", Palette.OK)
        if (!PrivilegedClient.isUsbDebuggingOn) {
            card(
                "! Включите «Отладка по USB»",
                "Сейчас включена только отладка по Wi‑Fi. Android выключает её, когда пропадает Wi‑Fi, и вместе с ней " +
                    "остановит служебный процесс. С включённой «Отладкой по USB» он продолжит работать где угодно.",
                Palette.WARN, "Открыть настройки",
            ) { openDeveloperSettings() }
        }
        if (PrivilegedClient.expiryDisabled) {
            text(
                "Приложение отключило автоматический отзыв разрешений отладки через 7 дней (как переключатель «Отключить " +
                    "тайм-аут авторизации ADB»): иначе после недели без подключения пришлось бы сопрягаться заново.",
            )
        }
        if (PrivilegedClient.canStartAlone) {
            val on = PrivilegedClient.startOnBoot
            card(
                "После перезагрузки",
                "Приложение само на несколько секунд включит отладку по Wi‑Fi и запустит процесс заново, как только " +
                    "телефон окажется в любой сети Wi‑Fi (интернет не нужен); дальше сеть не нужна." +
                    if (on) "\nАвтозапуск при включении телефона: да." else "\nАвтозапуск при включении телефона: нет.",
                actionText = if (on) "Не запускать" else "Запускать",
            ) {
                PrivilegedClient.startOnBoot = !on
                rebuild()
            }
        } else {
            card(
                "После перезагрузки",
                "Откройте приложение при включённой «Отладке по Wi‑Fi» — процесс запустится заново.",
            )
        }
        column.addView(
            ui.button("Остановить служебный процесс", size = 13f) { PrivilegedClient.stopHelper() },
            ui.lp(Ui.MATCH, Ui.WRAP, top = 6),
        )
    }

    private fun buildStopped() {
        val reason = PrivilegedClient.lastError
            ?: if (PrivilegedClient.stoppedByUser) {
                "Остановлен вами. Сам он не запустится, пока вы не нажмёте «Запустить»."
            } else {
                "Телефон уже знает приложение, но служебный процесс не запущен (так бывает после перезагрузки)."
            }
        card("Не запущен", reason, Palette.WARN, "Запустить") { PrivilegedClient.ensureStarted(userInitiated = true) }
    }

    private fun buildPairing() {
        val paired = PrivilegedClient.isPaired
        column.addView(
            ui.label(if (paired) "Сопряжение заново" else "Настройка — один раз", 17f, bold = true),
            ui.lp(Ui.MATCH, Ui.WRAP, top = 14, bottom = 8),
        )
        step(
            developerOptionsOn(), "1. Режим разработчика",
            "Настройки → О телефоне → семь раз нажмите «Номер сборки».",
        )
        step(
            PrivilegedClient.isUsbDebuggingOn, "2. Отладка по USB",
            "Настройки → Система → Для разработчиков → «Отладка по USB». Держит служебный процесс живым без Wi‑Fi.",
        )
        step(
            PrivilegedClient.isWirelessDebuggingOn, "3. Отладка по Wi‑Fi",
            "Там же: «Отладка по Wi‑Fi». Телефон должен быть подключён к сети Wi‑Fi.",
        )
        column.addView(
            ui.button("Открыть настройки для разработчиков", size = 14f) { openDeveloperSettings() },
            ui.lp(Ui.MATCH, Ui.WRAP, bottom = 12),
        )

        val working = Pairing.step == Pairing.Step.WORKING
        card(
            "4. Сопряжение",
            "Нажмите кнопку ниже, затем в «Отладка по Wi‑Fi» выберите «Подключить устройство с помощью кода». " +
                "Не закрывая окно с кодом, опустите шторку: в уведомлении Unreal Vision нажмите «Ввести код» и " +
                "наберите шесть цифр.",
        )
        if (notificationsDenied) {
            text("Уведомления запрещены, поэтому код нельзя ввести в шторке. Введите его в поле ниже: откройте настройки и это приложение в режиме разделённого экрана.")
        }
        val status = when (Pairing.step) {
            Pairing.Step.IDLE -> ""
            Pairing.Step.SEARCHING -> "Жду окно с кодом сопряжения…"
            Pairing.Step.CODE_NEEDED -> "Окно с кодом найдено (порт ${Pairing.port}). Введите код в уведомлении или ниже."
            Pairing.Step.WORKING -> "Работаю…"
            Pairing.Step.DONE -> "Готово."
            Pairing.Step.FAILED -> "Не получилось."
        }
        val details = listOf(status, Pairing.message).filter { it.isNotEmpty() }.joinToString("\n")
        if (details.isNotEmpty()) {
            val failed = Pairing.step == Pairing.Step.FAILED
            column.addView(
                ui.label(details, 13f, if (failed) Palette.DANGER else Palette.ACCENT),
                ui.lp(Ui.MATCH, Ui.WRAP, bottom = 8),
            )
        }
        if (!working) {
            column.addView(
                ui.button(if (Pairing.isRunning) "Открыть настройки и ввести код" else "Начать сопряжение", accent = true) {
                    beginPairing()
                },
                ui.lp(Ui.MATCH, Ui.WRAP, bottom = 8),
            )
            if (Pairing.isRunning) {
                column.addView(ui.button("Отмена", size = 13f) { Pairing.cancel() }, ui.lp(Ui.MATCH, Ui.WRAP, bottom = 8))
            }
            buildManualEntry()
        }
    }

    /** For split-screen use, where the code dialog and this screen are visible together. */
    private fun buildManualEntry() {
        text(
            "Другой способ: откройте настройки и это приложение в режиме разделённого экрана и введите код здесь. " +
                "Поле «Порт» обычно оставляют пустым — порт окна находится сам. Если вписывать, то число после " +
                "двоеточия под кодом в окне сопряжения (не ${PrivilegedClient.LOCAL_PORT} и не порт с экрана «Отладка по Wi‑Fi»).",
            top = 10,
        )
        val row = ui.row()
        val codeField = field("Код", code, 6) { code = it }
        val portField = field(if (Pairing.port > 0) "авто: ${Pairing.port}" else "Порт", port, 5) { port = it }
        row.addView(codeField, ui.lp(0, Ui.WRAP, 1.3f))
        row.addView(portField, ui.lp(0, Ui.WRAP, 1f, left = 8))
        row.addView(
            ui.button("Сопрячь", size = 14f) {
                Pairing.submit(this, code, port.toIntOrNull() ?: 0)
            },
            ui.lp(left = 8),
        )
        column.addView(row, ui.lp(Ui.MATCH, Ui.WRAP, top = 8))

        if (PrivilegedClient.isPaired) {
            text(
                "Если после сопряжения запуск пишет, что служба отладки не найдена: на экране «Отладка по Wi‑Fi» " +
                    "указан «IP-адрес и порт» — впишите число после двоеточия.",
                top = 10,
            )
            if (wirelessPort.isEmpty() && PrivilegedClient.manualPort > 0) wirelessPort = PrivilegedClient.manualPort.toString()
            val portRow = ui.row()
            portRow.addView(field("Порт подключения", wirelessPort, 5) { wirelessPort = it }, ui.lp(0, Ui.WRAP, 1f))
            portRow.addView(
                ui.button("Запустить", size = 14f) {
                    PrivilegedClient.manualPort = wirelessPort.toIntOrNull() ?: 0
                    PrivilegedClient.ensureStarted(userInitiated = true)
                },
                ui.lp(left = 8),
            )
            column.addView(portRow, ui.lp(Ui.MATCH, Ui.WRAP, top = 4))
        }
    }

    private fun field(hint: String, value: String, maxLength: Int, onChange: (String) -> Unit): EditText {
        val field = EditText(this)
        field.hint = hint
        field.setText(value)
        field.inputType = InputType.TYPE_CLASS_NUMBER
        field.filters = arrayOf(android.text.InputFilter.LengthFilter(maxLength))
        field.setTextColor(Palette.TEXT)
        field.setHintTextColor(Palette.TEXT_DIM)
        field.background = ui.rounded(Palette.CARD, 10f, Palette.STROKE)
        field.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10))
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = onChange(s?.toString().orEmpty())
        })
        return field
    }

    private fun beginPairing() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            !askedForNotifications
        ) {
            // The code is typed into a notification, so that has to be allowed first.
            askedForNotifications = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
            return
        }
        Pairing.acknowledge()
        if (!PairingService.start(this)) Pairing.begin(this)
        openDeveloperSettings()
    }

    private var askedForNotifications = false

    private fun openDeveloperSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (t: Throwable) {
            try {
                startActivity(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (ignored: Throwable) {
            }
        }
    }

    // ------------------------------------------------------------ building blocks

    private fun text(value: String, top: Int = 0) {
        column.addView(ui.label(value, 13f, Palette.TEXT_DIM), ui.lp(Ui.MATCH, Ui.WRAP, top = top, bottom = 10))
    }

    private fun step(done: Boolean, title: String, text: String) {
        card((if (done) "✓ " else "") + title, text, if (done) Palette.OK else Palette.TEXT)
    }

    private fun card(
        title: String, text: String, titleColor: Int = Palette.TEXT, actionText: String? = null, action: (() -> Unit)? = null,
    ) {
        val card = ui.row()
        card.background = ui.rounded(Palette.CARD, 14f)
        card.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
        val texts = ui.column()
        texts.addView(ui.label(title, 15f, titleColor, bold = true))
        texts.addView(ui.label(text, 13f, Palette.TEXT_DIM), ui.lp(Ui.MATCH, Ui.WRAP, top = 4))
        card.addView(texts, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (actionText != null && action != null) {
            card.addView(ui.button(actionText, size = 13f, onClick = action), ui.lp(left = 10))
        }
        column.addView(card, ui.lp(Ui.MATCH, Ui.WRAP, bottom = 8))
    }

    private companion object {
        const val REQUEST_NOTIFICATIONS = 2
        const val JOURNAL_LINES = 60
    }
}
