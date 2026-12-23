package com.unrealvision.phone

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.R
import com.unrealvision.adb.AccessLog
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.SessionLog
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.PhonePage
import com.unrealvision.ui.Toggle
import com.unrealvision.ui.Ui
import com.unrealvision.ui.spread

/**
 * The right to open apps in windows, for those who want to know: how it stands, and below, folded
 * away, the ways to bring it up without Wi-Fi or from a computer, and the journal. Whoever has not
 * got it yet is led there by [SetupActivity].
 */
class AccessSetupActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var sign: ImageView
    private lateinit var state: TextView
    private lateinit var line: TextView
    private lateinit var saying: Swap
    private lateinit var main: TextView
    private lateinit var offering: Swap
    private lateinit var reboot: SwitchRow
    private lateinit var local: SwitchRow
    private lateinit var again: View
    private lateinit var stop: View
    private lateinit var journal: TextView
    private lateinit var page: PhonePage
    private var move: () -> Unit = {}
    private val listener: () -> Unit = { refresh() }
    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            updateJournal()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VisionSession.init(this)
        ui = Ui.forPhone(this)
        page = PhonePage(ui, "Доступ") { finishAfterTransition() }
        val column = Settling(ui)
        column.addView(buildState(), ui.lp(Ui.MATCH, bottom = D.INSET))
        val rows = card()
        reboot = SwitchRow(rows, "Включать после перезагрузки", "Как только телефон окажется в сети Wi‑Fi.") { PrivilegedClient.startOnBoot = it }
        column.addView(rows, ui.lp(Ui.MATCH, bottom = D.INSET))
        val wireless = Fold(ui, "Запуск без Wi‑Fi", buildLocal())
        val computer = Fold(ui, "С компьютера", buildComputer())
        val log = Fold(ui, "Журнал", buildJournal())
        val folds = ui.column()
        folds.background = ui.card()
        folds.clipToOutline = true
        for (fold in listOf(wireless, computer, log)) {
            if (folds.childCount > 0) folds.addView(ui.rule(), LinearLayout.LayoutParams(Ui.MATCH, 1).also { it.leftMargin = ui.dp(D.SPACE) })
            folds.addView(fold, ui.lp(Ui.MATCH))
        }
        column.addView(folds, ui.lp(Ui.MATCH, bottom = D.INSET))
        val ends = card()
        again = plain(ends, "Настроить заново") { startActivity(Intent(this, SetupActivity::class.java)) }
        stop = plain(ends, "Выключить доступ", danger = true) {
            Sheet.ask(ui, page, "Выключить доступ?", "Окна на очках закроются. Включить его можно здесь же.", "Выключить", danger = true) { PrivilegedClient.stopHelper() }
        }
        column.addView(ends, ui.lp(Ui.MATCH))
        page.column.addView(column, ui.lp(Ui.MATCH))
        ui.spread(this, page)
        when (intent.getStringExtra(PART)) {
            COMPUTER -> computer.show(true, animate = false)
            JOURNAL -> log.show(true, animate = false)
        }
    }

    override fun onStart() {
        super.onStart()
        PrivilegedClient.addListener(listener)
    }

    override fun onResume() {
        super.onResume()
        PrivilegedClient.refresh()
        refresh()
        poll.run()
    }

    override fun onPause() {
        handler.removeCallbacks(poll)
        super.onPause()
    }

    override fun onStop() {
        PrivilegedClient.removeListener(listener)
        super.onStop()
    }

    // ------------------------------------------------------------ how it stands

    private fun buildState(): View {
        val card = card()
        ui.pad(card, D.GUTTER)
        val head = ui.row()
        sign = ImageView(this)
        head.addView(sign, ui.lp(28, 28))
        state = ui.label("", D.HEAD, bold = true)
        head.addView(state, ui.lp(0, Ui.WRAP, 1f, left = D.INSET))
        card.addView(head, ui.lp(Ui.MATCH))
        line = ui.label("", D.SMALL, ui.p.TEXT_DIM)
        card.addView(line, ui.lp(Ui.MATCH, top = D.GAP))
        main = ui.button("", accent = true, size = D.LEAD) { move() }
        card.addView(main, ui.lp(Ui.MATCH, top = D.SPACE))
        saying = Swap(state)
        offering = Swap(main)
        return card
    }

    private fun refresh() {
        val client = PrivilegedClient
        val ready = client.isReady
        val starting = client.state == PrivilegedClient.State.STARTING
        val title = when {
            ready -> "Работает"
            starting -> "Запускаю…"
            !client.isPaired -> "Не настроен"
            client.stoppedByUser -> "Выключен"
            else -> "Не включился"
        }
        val text = when {
            ready && !client.isUsbDebuggingOn -> "Пропадёт Wi‑Fi — пропадёт и доступ. Чтобы этого не было, включите «Отладку по USB»."
            ready -> "Приложения открываются в окнах. До перезагрузки телефона сеть больше не нужна."
            starting -> "Несколько секунд."
            else -> client.lastError ?: "Без него приложения не открываются в окнах."
        }
        saying.to(title) {
            state.text = title
            sign.setImageDrawable(
                ui.glyph(if (ready) R.drawable.uv_check else if (starting) R.drawable.uv_reset else R.drawable.uv_warning, if (ready) ui.p.OK else if (starting) ui.p.ACCENT else ui.p.WARN, 24),
            )
        }
        if (line.text.toString() != text) line.text = text
        val offer = when {
            ready || starting -> ""
            client.isPaired -> "Включить"
            else -> "Настроить"
        }
        main.visibility = if (offer.isEmpty()) View.GONE else View.VISIBLE
        if (offer.isNotEmpty()) offering.text(main, offer)
        move = if (client.isPaired) ({ client.ensureStarted(userInitiated = true) }) else ({ startActivity(Intent(this, SetupActivity::class.java)) })

        // Before the first start the app has no right to switch anything on by itself.
        reboot.set(client.startOnBoot, possible = client.canStartAlone)
        local.set(client.localPortWanted, possible = true)
        stop.visibility = if (ready) View.VISIBLE else View.GONE
        again.visibility = if (ready) View.GONE else View.VISIBLE
        updateJournal()
    }

    // ------------------------------------------------------------ folded away

    private fun buildLocal(): View {
        val column = ui.column()
        local = SwitchRow(column, "Включать и без сети", "Открывает порт ${PrivilegedClient.LOCAL_PORT} во всех сетях телефона. Закроется он только с перезагрузкой.") { PrivilegedClient.localPortWanted = it }
        val port = ui.field("Порт с экрана «Отладка по Wi‑Fi»")
        port.inputType = InputType.TYPE_CLASS_NUMBER
        port.filters = arrayOf(InputFilter.LengthFilter(5))
        if (PrivilegedClient.manualPort > 0) port.setText(PrivilegedClient.manualPort.toString())
        port.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(s: Editable) {
                PrivilegedClient.manualPort = s.toString().toIntOrNull() ?: 0
            }
        })
        column.addView(ui.label("Если телефон не находится сам, впишите порт.", D.CAPTION, ui.p.TEXT_DIM), inset(top = D.GAP))
        column.addView(port, inset(top = D.GAP))
        column.addView(button("Включить сейчас") { PrivilegedClient.ensureStarted(userInitiated = true) }, inset(top = D.INSET, bottom = D.SPACE))
        return column
    }

    private fun buildComputer(): View {
        val column = ui.column()
        val command = PrivilegedClient.computerCommand
        column.addView(ui.label("Подключите телефон кабелем, разрешите отладку и выполните на компьютере:", D.SMALL, ui.p.TEXT_DIM), inset())
        val shown = ui.label(command, D.CAPTION)
        shown.typeface = Typeface.MONOSPACE
        shown.setTextIsSelectable(true)
        shown.background = ui.rounded(ui.p.FILL, D.CONTROL)
        ui.pad(shown, D.INSET)
        column.addView(shown, inset(top = D.INSET))
        column.addView(button("Скопировать") { copy("Команда", command) }, inset(top = D.INSET, bottom = D.SPACE))
        return column
    }

    /** Every step of the last attempts, for sending along with a question. */
    private fun buildJournal(): View {
        val column = ui.column()
        journal = ui.label("", D.CAPTION, ui.p.TEXT_DIM)
        journal.typeface = Typeface.MONOSPACE
        journal.setTextIsSelectable(true)
        journal.background = ui.rounded(ui.p.FILL, D.CONTROL)
        ui.pad(journal, D.INSET)
        val both = ui.row()
        both.addView(button("Отправить") { share() }, ui.lp(0, Ui.WRAP, 1f, right = D.GAP))
        both.addView(button("Скопировать") { copy("Журнал Unreal Vision", journalText()) }, ui.lp(0, Ui.WRAP, 1f))
        column.addView(both, inset())
        column.addView(journal, inset(top = D.INSET))
        val clear = button("Очистить") {
            AccessLog.clear()
            SessionLog.clear()
            updateJournal()
        }
        clear.setTextColor(ui.p.DANGER)
        column.addView(clear, inset(top = D.INSET, bottom = D.SPACE))
        return column
    }

    private fun updateJournal() {
        if (journal.hasSelection()) return
        val text = AccessLog.tail(JOURNAL_LINES).joinToString("\n").ifEmpty { "Пока пусто." }
        if (text != journal.text.toString()) journal.text = text
    }

    private fun journalText(): String =
        "Unreal Vision ${packageManager.getPackageInfo(packageName, 0).versionName} · ${Build.MANUFACTURER} ${Build.MODEL} · " +
            "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})\n" + AccessLog.text() + "\n\nСеанс:\n" + SessionLog.text()

    private fun share() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, journalText())
        startActivity(Intent.createChooser(send, "Журнал Unreal Vision"))
    }

    private fun copy(label: String, value: String) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, value))
        // Android 13 and later say so by themselves.
        if (Build.VERSION.SDK_INT < 33) VisionSession.showMessage("Скопировано")
    }

    // ------------------------------------------------------------ building blocks

    private fun card(): LinearLayout = Settling(ui).also {
        it.background = ui.card()
        it.clipToOutline = true
    }

    private fun inset(top: Int = 0, bottom: Int = 0) = ui.lp(Ui.MATCH, left = D.SPACE, right = D.SPACE, top = top, bottom = bottom)

    private fun button(title: String, run: () -> Unit) = ui.button(title, size = D.SMALL, onClick = run).also { it.minimumHeight = ui.dp(48) }

    private fun plain(on: LinearLayout, title: String, danger: Boolean = false, run: () -> Unit): View {
        val row = ui.label(title, D.LEAD, if (danger) ui.p.DANGER else ui.p.ACCENT)
        row.gravity = Gravity.CENTER_VERTICAL
        ui.pad(row, D.SPACE, 0)
        row.background = ui.pressable(0, ui.p.FILL, 0f)
        ui.action(row, run)
        row.minimumHeight = ui.dp(56)
        on.addView(row, ui.lp(Ui.MATCH))
        return row
    }

    /** A switch with what it is and what comes of it; the whole row answers. */
    private inner class SwitchRow(on: LinearLayout, title: String, hint: String, private val change: (Boolean) -> Unit) {
        private val row = ui.row()
        private val toggle = Toggle(ui, false) { turn() }

        init {
            ui.pad(row, D.SPACE, D.COMPACT)
            val words = ui.column()
            words.addView(ui.label(title, D.LEAD))
            words.addView(ui.label(hint, D.CAPTION, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, top = D.FINE))
            row.addView(words, ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
            toggle.contentDescription = title
            row.addView(toggle)
            ui.action(row) { turn() }
            row.minimumHeight = ui.dp(68)
            on.addView(row, ui.lp(Ui.MATCH))
        }

        private fun turn() {
            change(!toggle.isOn)
            toggle.set(!toggle.isOn)
        }

        fun set(on: Boolean, possible: Boolean) {
            toggle.set(on && possible)
            row.alpha = if (possible) 1f else 0.5f
            row.isEnabled = possible
            toggle.isEnabled = possible
        }
    }

    companion object {
        private const val PART = "part"
        private const val JOURNAL_LINES = 60

        /** Parts of the page that can be opened at once. */
        const val COMPUTER = "computer"
        const val JOURNAL = "journal"

        fun at(context: Context, part: String): Intent = Intent(context, AccessSetupActivity::class.java).putExtra(PART, part)
    }
}
