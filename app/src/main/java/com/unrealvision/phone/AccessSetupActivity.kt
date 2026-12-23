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
import android.widget.ScrollView
import android.widget.Toast
import com.unrealvision.R
import com.unrealvision.adb.AccessLog
import com.unrealvision.adb.Pairing
import com.unrealvision.adb.PairingService
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.SessionLog
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Form
import com.unrealvision.ui.Ui

/**
 * Sets up the built-in privileged access: explains the one-time pairing with the phone's own
 * wireless debugging, starts it, and shows what state the helper process is in afterwards.
 */
class AccessSetupActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var form: Form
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui.forPhone(this)
        form = Form(ui)
        form.column.setPadding(0, 0, 0, ui.dp(D.END))
        val scroll = ScrollView(this)
        scroll.id = android.R.id.list
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(form.column)
        val root = ui.column()
        root.setPadding(ui.dp(D.SPACE), ui.dp(D.INSET), ui.dp(D.SPACE), 0)
        val header = ui.header("Встроенный доступ") { finishAfterTransition() }
        header.getChildAt(0).transitionName = "accessTitle"
        root.addView(header, ui.lp(Ui.MATCH, left = D.TINY, right = D.TINY, bottom = D.SPACE))
        root.addView(scroll, ui.lp(Ui.MATCH, 0, 1f))
        ui.install(this, root)
        notificationsDenied = savedInstanceState?.getBoolean("denied") ?: false
        askedForNotifications = savedInstanceState?.getBoolean("asked") ?: false
    }

    override fun onSaveInstanceState(outState: Bundle) {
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
        form.clear()
        when (PrivilegedClient.state) {
            PrivilegedClient.State.READY -> buildReady()
            PrivilegedClient.State.STARTING -> {
                form.info(R.drawable.uv_reset, ui.p.ACCENT, "Запускаю…", "Шаги видны в журнале внизу.")
                form.gap()
            }
            PrivilegedClient.State.STOPPED -> buildStopped()
            PrivilegedClient.State.UNPAIRED -> {
                PrivilegedClient.lastError?.let {
                    form.info(R.drawable.uv_warning, ui.p.WARN, "Не запустился", it)
                    form.action("Попробовать ещё раз") { PrivilegedClient.ensureStarted(userInitiated = true) }
                    form.gap()
                }
                form.note(
                    "Открывать приложения в окнах Android разрешает только себе. Unreal Vision получает это право через отладку " +
                        "вашего же телефона — без компьютера и других приложений.",
                )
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
        form.section("Без Wi‑Fi")
        form.toggle("Локальный порт ${PrivilegedClient.LOCAL_PORT}", { PrivilegedClient.localPortWanted }) {
            PrivilegedClient.localPortWanted = it
            rebuild()
        }
        if (PrivilegedClient.state != PrivilegedClient.State.READY) {
            form.action("Запустить без Wi‑Fi") { PrivilegedClient.ensureStarted(userInitiated = true) }
        }
        form.note(
            "До перезагрузки доступ перезапускается без сети. Подключиться можно только ключом, которому телефон доверяет; если он " +
                "спросит «Разрешить отладку?», отметьте «Всегда». Порт открыт во всех сетях телефона. " +
                if (PrivilegedClient.localPortSeen) "Сейчас открыт." else "Сейчас закрыт.",
        )
        val command = PrivilegedClient.computerCommand
        form.words("С компьютера: подключите телефон кабелем, разрешите отладку и выполните")
        form.words(command, ui.p.TEXT, D.CAPTION).also {
            it.typeface = android.graphics.Typeface.MONOSPACE
            it.setTextIsSelectable(true)
        }
        form.action("Скопировать команду") { copy("Команда", command) }
        form.note("Или «adb tcpip ${PrivilegedClient.LOCAL_PORT}», а затем «Запустить без Wi‑Fi» здесь. Потом кабель можно отключить.")
    }

    /** Every step of the last attempts, for sending along with a question. */
    private fun buildJournal() {
        form.section("Журнал")
        val body = form.words("", size = D.MICRO)
        body.typeface = D.digits
        body.setTextIsSelectable(true)
        journal = body
        updateJournal()
        form.action("Скопировать") { copy("Журнал Unreal Vision", journalText()) }
        form.action("Поделиться") {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, journalText())
            try {
                startActivity(Intent.createChooser(send, "Журнал Unreal Vision"))
            } catch (ignored: Throwable) {
            }
        }
        form.action("Очистить", danger = true) { AccessLog.clear(); SessionLog.clear(); updateJournal() }
    }

    private fun updateJournal() {
        val body = journal ?: return
        if (body.hasSelection()) return
        val text = AccessLog.tail(JOURNAL_LINES).joinToString("\n").ifEmpty { "Пока пусто." }
        if (text != body.text.toString()) body.text = text
    }

    private fun journalText(): String =
        "Unreal Vision ${packageVersion()} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} " +
            "(SDK ${Build.VERSION.SDK_INT})\n" + AccessLog.text() + "\n\nСеанс:\n" + SessionLog.text()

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
        form.info(R.drawable.uv_check, ui.p.OK, "Работает", "До перезагрузки телефона, с сетью или без.")
        form.gap()
        if (!PrivilegedClient.isUsbDebuggingOn) {
            form.info(
                R.drawable.uv_warning, ui.p.WARN, "Включите «Отладка по USB»",
                "Сейчас включена только отладка по Wi‑Fi. Пропадёт сеть — Android остановит и доступ.",
            )
            form.action("Открыть настройки") { openDeveloperSettings() }
            form.gap()
        }
        if (PrivilegedClient.canStartAlone) {
            form.toggle("Запускать после перезагрузки", { PrivilegedClient.startOnBoot }) {
                PrivilegedClient.startOnBoot = it
                rebuild()
            }
            form.note("Когда телефон окажется в любой сети Wi‑Fi, приложение само на несколько секунд включит отладку. Интернет не нужен.")
        } else {
            form.note("После перезагрузки откройте приложение при включённой «Отладке по Wi‑Fi» — доступ запустится снова.")
        }
        if (PrivilegedClient.expiryDisabled) {
            form.note("Android отзывает разрешение отладки через 7 дней без подключения. Приложение это отключило, чтобы не сопрягаться заново.")
        }
        form.action("Остановить доступ", danger = true) { PrivilegedClient.stopHelper() }
    }

    private fun buildStopped() {
        val reason = PrivilegedClient.lastError
            ?: if (PrivilegedClient.stoppedByUser) "Вы остановили его. Сам он не запустится." else "Телефон уже знает приложение. Так бывает после перезагрузки."
        form.info(R.drawable.uv_warning, ui.p.WARN, "Не запущен", reason)
        form.action("Запустить") { PrivilegedClient.ensureStarted(userInitiated = true) }
        form.note("После перезагрузки Android требует любую сеть Wi‑Fi (хватит точки доступа другого телефона) или компьютер с кабелем. Обойти это без root нельзя.")
    }

    private fun buildPairing() {
        form.section(if (PrivilegedClient.isPaired) "Сопрячь заново" else "Настройка, один раз")
        step(1, developerOptionsOn(), "Режим разработчика", "Настройки → О телефоне → семь раз нажмите «Номер сборки».")
        step(2, PrivilegedClient.isUsbDebuggingOn, "Отладка по USB", "Настройки → Система → Для разработчиков.")
        step(3, PrivilegedClient.isWirelessDebuggingOn, "Отладка по Wi‑Fi", "Там же. Телефон должен быть в сети Wi‑Fi.")
        step(
            4, false, "Код",
            "Нажмите «Начать сопряжение», в «Отладке по Wi‑Fi» выберите «Подключить устройство с помощью кода». Окно не закрывайте: " +
                "опустите шторку и введите шесть цифр в уведомлении Unreal Vision.",
        )
        form.action("Открыть настройки разработчика") { openDeveloperSettings() }
        form.gap()

        val status = when (Pairing.step) {
            Pairing.Step.IDLE -> ""
            Pairing.Step.SEARCHING -> "Жду окно с кодом…"
            Pairing.Step.CODE_NEEDED -> "Окно с кодом найдено. Введите код в уведомлении или ниже."
            Pairing.Step.WORKING -> "Работаю…"
            Pairing.Step.DONE -> "Готово."
            Pairing.Step.FAILED -> "Не получилось."
        }
        val details = listOf(status, Pairing.message).filter { it.isNotEmpty() }.joinToString("\n")
        if (details.isNotEmpty()) {
            form.words(details, if (Pairing.step == Pairing.Step.FAILED) ui.p.DANGER else ui.p.ACCENT, D.SMALL)
            form.gap()
        }
        if (notificationsDenied) {
            form.note("Уведомления запрещены, поэтому код вводите ниже: откройте настройки и это приложение рядом, разделив экран.")
        }
        if (Pairing.step == Pairing.Step.WORKING) return
        form.add(
            ui.button(if (Pairing.isRunning) "Открыть настройки и ввести код" else "Начать сопряжение", accent = true, size = D.LEAD) { beginPairing() },
            ui.lp(Ui.MATCH, bottom = if (Pairing.isRunning) D.GAP else D.SPACE),
        )
        if (Pairing.isRunning) form.add(ui.button("Отмена") { Pairing.cancel() })
        buildManualEntry()
    }

    /** For split-screen use, where the code dialog and this screen are visible together. */
    private fun buildManualEntry() {
        form.heading("Ввести код здесь, разделив экран")
        form.input(field("Код", code, 6) { code = it })
        form.input(field(if (Pairing.port > 0) "Порт: ${Pairing.port}" else "Порт (обычно не нужен)", port, 5) { port = it })
        form.action("Сопрячь") { Pairing.submit(this, code, port.toIntOrNull() ?: 0) }
        form.note("Порт — число после двоеточия под кодом, не ${PrivilegedClient.LOCAL_PORT}.")
        if (!PrivilegedClient.isPaired) return
        if (wirelessPort.isEmpty() && PrivilegedClient.manualPort > 0) wirelessPort = PrivilegedClient.manualPort.toString()
        form.heading("Если служба отладки не находится")
        form.input(field("Порт с экрана «Отладка по Wi‑Fi»", wirelessPort, 5) { wirelessPort = it })
        form.action("Запустить через этот порт") {
            PrivilegedClient.manualPort = wirelessPort.toIntOrNull() ?: 0
            PrivilegedClient.ensureStarted(userInitiated = true)
        }
        form.gap()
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

    private fun step(number: Int, done: Boolean, title: String, text: String) =
        form.info(if (done) R.drawable.uv_check else NUMBERS[number - 1], if (done) ui.p.OK else ui.p.ACCENT, title, if (done) "" else text)

    private companion object {
        const val REQUEST_NOTIFICATIONS = 2
        const val JOURNAL_LINES = 60
        val NUMBERS = intArrayOf(R.drawable.uv_one, R.drawable.uv_two, R.drawable.uv_three, R.drawable.uv_four)
    }
}
