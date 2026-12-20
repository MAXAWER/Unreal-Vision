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
import com.unrealvision.R
import com.unrealvision.adb.AccessLog
import com.unrealvision.adb.Pairing
import com.unrealvision.adb.PairingService
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.ui.Design as D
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
            if (now != lastSwitches) rebuild() else updateJournal()
            handler.postDelayed(this, 1000)
        }
    }
    private var lastSwitches = ""
    private var journal: android.widget.TextView? = null
    private val fields = ArrayList<EditText>()
    private var expandedIntro = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui.forPhone(this)
        column = ui.column()
        column.setPadding(0, 0, 0, ui.dp(D.END))
        val scroll = ScrollView(this)
        scroll.id = android.R.id.list
        scroll.addView(column)
        val root = ui.column()
        root.setPadding(ui.dp(D.GUTTER), ui.dp(D.INSET), ui.dp(D.GUTTER), 0)
        val header = ui.header("Встроенный доступ") { finishAfterTransition() }
        header.getChildAt(0).transitionName = "accessTitle"
        root.addView(header, ui.lp(Ui.MATCH, bottom = D.INSET))
        root.addView(scroll, ui.lp(Ui.MATCH, 0, 1f))
        ui.install(this, root)
        expandedIntro = savedInstanceState?.getBoolean("expanded") ?: false
        notificationsDenied = savedInstanceState?.getBoolean("denied") ?: false
        askedForNotifications = savedInstanceState?.getBoolean("asked") ?: false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("expanded", expandedIntro)
        outState.putBoolean("denied", notificationsDenied)
        outState.putBoolean("asked", askedForNotifications)
        super.onSaveInstanceState(outState)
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
            "${PrivilegedClient.canStartAlone}${PrivilegedClient.localPortSeen}"

    private fun developerOptionsOn(): Boolean = try {
        Settings.Global.getInt(contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1
    } catch (t: Throwable) {
        false
    }

    private fun rebuild() {
        lastSwitches = switches()
        val focused = fields.indexOfFirst { it === currentFocus }
        val caret = fields.getOrNull(focused)?.selectionStart ?: 0
        fields.clear()
        column.removeAllViews()
        text(
            "Виртуальные экраны, окна, стабилизация и выключение панели телефона требуют прав, которых у обычных " +
                "приложений нет. Unreal Vision получает их сам, через отладку этого же телефона, и запускает " +
                "собственный служебный процесс. Он работает до перезагрузки, без Wi‑Fi и без компьютера.",
        )

        val more = ui.button("Подробнее", size = D.SMALL) {
            expandedIntro = !expandedIntro
            rebuild()
        }
        ui.setChipSelected(more, expandedIntro)
        more.gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
        more.setCompoundDrawables(null, null, ui.glyph(if (expandedIntro) R.drawable.uv_close else R.drawable.uv_down,
            if (expandedIntro) ui.p.INK else ui.p.ACCENT), null)
        column.addView(more, ui.lp(Ui.MATCH, bottom = D.GAP))
        if (expandedIntro) text(
                "После каждой перезагрузки Android требует для запуска одно из двух: любую сеть Wi‑Fi (интернет не " +
                "нужен — подойдёт точка доступа другого телефона) или компьютер с кабелем. Обойти это без root " +
                "нельзя: приложениям не разрешено оставлять порт отладки открытым после перезагрузки.",
        )

        when (PrivilegedClient.state) {
            PrivilegedClient.State.READY -> buildReady()
            PrivilegedClient.State.STARTING -> card("Запуск…", "Подключаюсь к отладке и запускаю служебный процесс. Шаги видны в журнале внизу.")
            PrivilegedClient.State.STOPPED -> buildStopped()
            PrivilegedClient.State.UNPAIRED -> if (PrivilegedClient.lastError != null) {
                card("Не запущен", PrivilegedClient.lastError.orEmpty(), ui.p.WARN, "Ещё раз") {
                    PrivilegedClient.ensureStarted(userInitiated = true)
                }
            }
        }
        if (PrivilegedClient.state != PrivilegedClient.State.READY) buildPairing()
        buildWithoutWifi()
        buildJournal()
        fields.getOrNull(focused)?.let {
            it.requestFocus()
            it.setSelection(caret.coerceIn(0, it.length()))
        }
    }

    /** The local port and the computer: the two ways that need no Wi‑Fi. */
    private fun buildWithoutWifi() {
        column.addView(ui.heading("Без Wi‑Fi", 2), ui.lp(Ui.MATCH, top = D.SECTION, bottom = D.GAP))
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
                ui.button("Запустить (локальный порт или Wi‑Fi)", size = D.SMALL) { PrivilegedClient.ensureStarted(userInitiated = true) },
                ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.GAP),
            )
        }
    }

    /** Every step of the last attempts, for sending along with a question. */
    private fun buildJournal() {
        column.addView(ui.heading("Журнал", 3), ui.lp(Ui.MATCH, top = D.SECTION, bottom = D.GAP))
        val lines = AccessLog.tail(JOURNAL_LINES)
        val body = ui.label(if (lines.isEmpty()) "Пока пусто." else lines.joinToString("\n"), D.MICRO, ui.p.TEXT_DIM)
        journal = body
        body.typeface = D.digits
        body.background = ui.rounded(ui.p.CARD, D.CUT)
        body.setPadding(ui.dp(D.COMPACT), ui.dp(D.GAP), ui.dp(D.COMPACT), ui.dp(D.GAP))
        body.setTextIsSelectable(true)
        column.addView(body, ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.GAP))
        val row = ui.flow()
        row.addView(ui.button("Скопировать журнал", size = D.CAPTION) { copy("Журнал Unreal Vision", journalText()) })
        row.addView(ui.button("Поделиться", size = D.CAPTION) {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, journalText())
            try {
                startActivity(Intent.createChooser(send, "Журнал Unreal Vision"))
            } catch (ignored: Throwable) {
            }
        })
        row.addView(ui.button("Очистить", size = D.CAPTION) { AccessLog.clear(); updateJournal() })
        column.addView(row, ui.lp(Ui.MATCH))
    }

    private fun updateJournal() {
        val body = journal ?: return
        if (body.hasSelection()) return
        val text = AccessLog.tail(JOURNAL_LINES).joinToString("\n").ifEmpty { "Пока пусто." }
        if (text != body.text.toString()) body.text = text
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
        card("✓ Работает", "Служебный процесс запущен и останется запущенным до перезагрузки телефона.", ui.p.OK)
        if (!PrivilegedClient.isUsbDebuggingOn) {
            card(
                "! Включите «Отладка по USB»",
                "Сейчас включена только отладка по Wi‑Fi. Android выключает её, когда пропадает Wi‑Fi, и вместе с ней " +
                    "остановит служебный процесс. С включённой «Отладкой по USB» он продолжит работать где угодно.",
                ui.p.WARN, "Открыть настройки",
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
            ui.button("Остановить служебный процесс", size = D.CAPTION) { PrivilegedClient.stopHelper() },
            ui.lp(Ui.MATCH, Ui.WRAP, top = D.DENSE),
        )
    }

    private fun buildStopped() {
        val reason = PrivilegedClient.lastError
            ?: if (PrivilegedClient.stoppedByUser) {
                "Остановлен вами. Сам он не запустится, пока вы не нажмёте «Запустить»."
            } else {
                "Телефон уже знает приложение, но служебный процесс не запущен (так бывает после перезагрузки)."
            }
        card("Не запущен", reason, ui.p.WARN, "Запустить") { PrivilegedClient.ensureStarted(userInitiated = true) }
    }

    private fun buildPairing() {
        val paired = PrivilegedClient.isPaired
        column.addView(
            ui.heading(if (paired) "Сопряжение заново" else "Настройка — один раз", 1),
            ui.lp(Ui.MATCH, Ui.WRAP, top = D.OFFSET, bottom = D.GAP),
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
            ui.button("Открыть настройки для разработчиков", size = D.SMALL) { openDeveloperSettings() },
            ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.INSET),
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
                ui.label(details, D.CAPTION, if (failed) ui.p.DANGER else ui.p.ACCENT),
                ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.GAP),
            )
        }
        if (!working) {
            column.addView(
                ui.button(if (Pairing.isRunning) "Открыть настройки и ввести код" else "Начать сопряжение", accent = true) {
                    beginPairing()
                },
                ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.GAP),
            )
            if (Pairing.isRunning) {
                column.addView(ui.button("Отмена", size = D.CAPTION) { Pairing.cancel() }, ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.GAP))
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
            top = D.COMPACT,
        )
        val row = ui.column()
        val codeField = field("Код", code, 6) { code = it }
        val portField = field(if (Pairing.port > 0) "авто: ${Pairing.port}" else "Порт", port, 5) { port = it }
        row.addView(codeField, ui.lp(Ui.MATCH))
        row.addView(portField, ui.lp(Ui.MATCH, top = D.GAP))
        row.addView(
            ui.button("Сопрячь", size = D.SMALL) {
                Pairing.submit(this, code, port.toIntOrNull() ?: 0)
            },
            ui.lp(Ui.MATCH, top = D.GAP),
        )
        column.addView(row, ui.lp(Ui.MATCH, Ui.WRAP, top = D.GAP))

        if (PrivilegedClient.isPaired) {
            text(
                "Если после сопряжения запуск пишет, что служба отладки не найдена: на экране «Отладка по Wi‑Fi» " +
                    "указан «IP-адрес и порт» — впишите число после двоеточия.",
                top = D.COMPACT,
            )
            if (wirelessPort.isEmpty() && PrivilegedClient.manualPort > 0) wirelessPort = PrivilegedClient.manualPort.toString()
            val portRow = ui.column()
            portRow.addView(field("Порт подключения", wirelessPort, 5) { wirelessPort = it }, ui.lp(Ui.MATCH))
            portRow.addView(
                ui.button("Запустить", size = D.SMALL) {
                    PrivilegedClient.manualPort = wirelessPort.toIntOrNull() ?: 0
                    PrivilegedClient.ensureStarted(userInitiated = true)
                },
                ui.lp(Ui.MATCH, top = D.GAP),
            )
            column.addView(portRow, ui.lp(Ui.MATCH, Ui.WRAP, top = D.TINY))
        }
    }

    private fun field(hint: String, value: String, maxLength: Int, onChange: (String) -> Unit): EditText {
        val field = ui.field(hint)
        fields += field
        field.setText(value)
        field.inputType = InputType.TYPE_CLASS_NUMBER
        field.filters = arrayOf(android.text.InputFilter.LengthFilter(maxLength))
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
        column.addView(ui.label(value, D.CAPTION, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, Ui.WRAP, top = top, bottom = D.COMPACT))
    }

    private fun step(done: Boolean, title: String, text: String) {
        card((if (done) "✓ " else "") + title, text, if (done) ui.p.OK else ui.p.TEXT)
    }

    private fun card(
        title: String, text: String, titleColor: Int = ui.p.TEXT, actionText: String? = null, action: (() -> Unit)? = null,
    ) {
        val block = ui.column()
        column.addView(ui.rule(), ui.lp(Ui.MATCH, D.HAIR_DP))
        ui.pad(block, 0, D.SPACE)
        val heading = ui.label(title.removePrefix("✓ ").removePrefix("! "), D.LEAD, titleColor, bold = true)
        val symbol = when {
            title.startsWith("✓ ") -> R.drawable.uv_check
            title.startsWith("! ") -> R.drawable.uv_warning
            else -> null
        }
        if (symbol != null) {
            heading.setCompoundDrawables(ui.glyph(symbol, titleColor), null, null, null)
            heading.compoundDrawablePadding = ui.dp(D.GAP)
        }
        block.addView(heading, ui.lp(Ui.MATCH))
        block.addView(ui.label(text, D.SMALL, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, top = D.GAP))
        if (actionText != null && action != null) {
            block.addView(ui.button(actionText, size = D.SMALL, onClick = action), ui.lp(top = D.INSET))
        }
        column.addView(block, ui.lp(Ui.MATCH))
    }

    private companion object {
        const val REQUEST_NOTIFICATIONS = 2
        const val JOURNAL_LINES = 60
    }
}
