package com.unrealvision.phone

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.R
import com.unrealvision.session.PcLink
import com.unrealvision.session.VisionSession
import com.unrealvision.stream.Discovery
import com.unrealvision.stream.HostInfo
import com.unrealvision.stream.HostStore
import com.unrealvision.stream.UvLinkClient
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Form
import com.unrealvision.ui.PhonePage
import com.unrealvision.ui.Ui
import com.unrealvision.ui.spread

/**
 * The phone's screen for the computer: finds Unreal Vision hosts on the network (Wi‑Fi or the
 * phone's USB tethering), gets to know them by a code, and shows a PC's screen on the glasses, or
 * uses the glasses as its SteamVR headset.
 */
class PcActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var page: PhonePage
    private lateinit var store: HostStore
    private lateinit var now: LinearLayout
    private lateinit var nowName: TextView
    private lateinit var nowState: TextView
    private lateinit var trouble: TextView
    private lateinit var list: LinearLayout
    private lateinit var nobody: TextView
    private lateinit var primary: Form
    private lateinit var which: Form
    private val forms = ArrayList<Form>()
    private val rows = LinkedHashMap<String, HostRow>()
    private var discovery: Discovery? = null
    private val found = LinkedHashMap<String, HostInfo>()
    private val typedAddresses = ArrayList<String>()
    private var codeSheet: Sheet? = null
    private val listener: () -> Unit = {
        refresh()
        askForCode()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VisionSession.init(this)
        store = HostStore(this)
        ui = Ui.forPhone(this)
        page = PhonePage(ui, "Компьютер") { finishAfterTransition() }
        val column = Settling(ui)
        column.addView(buildNow(), ui.lp(Ui.MATCH, bottom = D.INSET))
        trouble = ui.label("", D.SMALL, ui.p.WARN)
        column.addView(trouble, ui.lp(Ui.MATCH, left = D.TINY, right = D.TINY, bottom = D.INSET))

        list = Settling(ui)
        list.background = ui.card()
        list.clipToOutline = true
        nobody = ui.label("Ищу компьютеры с программой Unreal Vision…", D.SMALL, ui.p.TEXT_DIM)
        ui.pad(nobody, D.SPACE, D.GUTTER)
        list.addView(nobody, ui.lp(Ui.MATCH))
        column.addView(list, ui.lp(Ui.MATCH, bottom = D.INSET))
        val search = ui.row()
        search.addView(quiet("Искать снова") { rescan() }, ui.lp(0, Ui.WRAP, 1f, right = D.GAP))
        search.addView(quiet("Ввести адрес") { askAddress() }, ui.lp(0, Ui.WRAP, 1f))
        column.addView(search, ui.lp(Ui.MATCH, bottom = D.INSET))

        val help = Fold(ui, "Как подключить", buildHelp())
        help.background = ui.card()
        help.clipToOutline = true
        column.addView(help, ui.lp(Ui.MATCH))
        column.addView(ui.label("Картинка", D.HEAD, bold = true), ui.lp(Ui.MATCH, left = D.TINY, top = D.SECTION, bottom = D.INSET))
        buildPicture(column)
        page.column.addView(column, ui.lp(Ui.MATCH))
        ui.spread(this, page)
    }

    override fun onResume() {
        super.onResume()
        VisionSession.setPhoneActivity(this)
        PcLink.addListener(listener)
        rescan()
        refresh()
        askForCode()
    }

    override fun onPause() {
        PcLink.removeListener(listener)
        discovery?.stop()
        discovery = null
        super.onPause()
    }

    private fun quiet(title: String, run: () -> Unit) = ui.button(title, size = D.SMALL, onClick = run).also { it.minimumHeight = ui.dp(48) }

    // ------------------------------------------------------------ the one that is connected

    private fun buildNow(): View {
        now = ui.column()
        now.background = ui.card()
        ui.pad(now, D.GUTTER)
        val head = ui.row()
        head.addView(ui.mark(R.drawable.uv_computer), ui.lp(40, 40))
        val words = ui.column()
        nowName = ui.label("", D.LEAD, bold = true)
        words.addView(nowName)
        nowState = ui.label("", D.CAPTION, ui.p.TEXT_DIM)
        words.addView(nowState, ui.lp(Ui.MATCH, top = D.FINE))
        head.addView(words, ui.lp(0, Ui.WRAP, 1f, left = D.INSET))
        now.addView(head, ui.lp(Ui.MATCH))
        val leave = quiet("Отключить") { PcLink.disconnect() }
        leave.setTextColor(ui.p.DANGER)
        now.addView(leave, ui.lp(Ui.MATCH, top = D.SPACE))
        return now
    }

    private fun refresh() {
        val state = PcLink.state
        val stats = PcLink.stats
        val name = PcLink.host?.name ?: "Компьютер"
        now.visibility = if (PcLink.connected) View.VISIBLE else View.GONE
        if (nowName.text.toString() != name) nowName.text = name
        val said = when {
            state == UvLinkClient.State.CONNECTING -> "Подключаю…"
            stats == null -> if (PcLink.steamVr) "Очки — шлем этого компьютера" else "Экран — в окне на очках"
            else -> "${stats.width}×${stats.height}, задержка ${stats.latencyMicros / 1000} мс" + if (stats.framesLost > 0) ", кадров потеряно: ${stats.framesLost}" else ""
        }
        if (nowState.text.toString() != said) nowState.text = said
        val problem = PcLink.message?.takeIf { state == UvLinkClient.State.ERROR || state == UvLinkClient.State.IDLE }.orEmpty()
        if (trouble.text.toString() != problem) trouble.text = problem
        trouble.setTextColor(if (state == UvLinkClient.State.ERROR) ui.p.WARN else ui.p.TEXT_DIM)
        trouble.visibility = if (problem.isEmpty()) View.GONE else View.VISIBLE
        if (state != UvLinkClient.State.PAIRING_WAIT_PIN) codeSheet?.leave()
        showHosts()
    }

    // ------------------------------------------------------------ the computers

    /** A computer that was met before, or is in the network now. Kept while the list changes around it. */
    private inner class HostRow(var host: HostInfo) {
        private val state = ui.label("", D.CAPTION, ui.p.TEXT_DIM)
        private val name = ui.label(host.name, D.LEAD, bold = true)
        private val headset = ui.icon(R.drawable.uv_headset, "Как шлем для SteamVR") { connect { PcLink.connectSteamVr(host) } }
        private var known = false
        val view: LinearLayout = ui.row()

        init {
            ui.pad(view, D.SPACE, D.INSET)
            view.addView(ui.mark(R.drawable.uv_computer), ui.lp(40, 40))
            val words = ui.column()
            words.addView(name)
            words.addView(state, ui.lp(Ui.MATCH, top = D.FINE))
            view.addView(words, ui.lp(0, Ui.WRAP, 1f, left = D.INSET, right = D.INSET))
            view.addView(headset, ui.lp(48, 48))
            view.background = ui.pressable(0, ui.p.FILL, 0f)
            ui.action(view) { if (known) connect { PcLink.connectDesktop(host) } else PcLink.pair(host) }
            view.minimumHeight = ui.dp(68)
            view.setOnLongClickListener {
                if (known) forget(host)
                known
            }
        }

        fun show(next: HostInfo, known: Boolean, online: Boolean) {
            host = next
            this.known = known
            if (name.text.toString() != next.name) name.text = next.name
            val said = when {
                !known -> "Новый. Нажмите, чтобы подключить"
                online -> "В сети. Нажмите, чтобы показать экран"
                else -> "Сейчас не в сети"
            }
            if (state.text.toString() != said) state.text = said
            headset.visibility = if (known && next.hasSteamVr) View.VISIBLE else View.GONE
            view.contentDescription = "${next.name}. $said"
        }
    }

    private fun showHosts() {
        val paired = store.pairedHosts().associateBy { it.id }
        val all = LinkedHashMap<String, HostInfo>()
        for ((id, host) in paired) all[id] = found[id] ?: host
        for ((id, host) in found) all.putIfAbsent(id, host)
        for (gone in rows.keys - all.keys) list.removeView(rows.remove(gone)?.view)
        for ((id, host) in all) {
            val row = rows.getOrPut(id) { HostRow(host).also { list.addView(it.view, ui.lp(Ui.MATCH)) } }
            row.show(host, known = id in paired, online = id in found)
        }
        nobody.visibility = if (all.isEmpty()) View.VISIBLE else View.GONE
    }

    /** Both the screen and the headset's picture need glasses that are in use. */
    private fun connect(run: () -> Unit) {
        if (VisionSession.glassesDisplay == null) return VisionSession.showMessage("Сначала подключите очки.")
        if (!VisionSession.active) VisionSession.start()
        run()
    }

    private fun rescan() {
        discovery?.stop()
        val scanner = Discovery(this)
        discovery = scanner
        scanner.scan(typedAddresses + store.pairedHosts().map { it.address }.filter { it.isNotEmpty() }) { host ->
            runOnUiThread {
                found[host.id] = host
                if (store.isPaired(host.id)) store.updateAddress(host)
                refresh()
            }
        }
    }

    private fun askAddress() = Sheet.input(
        ui, page, "Адрес компьютера", "Его показывает программа Unreal Vision на компьютере.", "192.168.1.10",
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, "Найти",
    ) { address ->
        if (address.isNotEmpty()) {
            typedAddresses += address
            rescan()
        }
        address.isNotEmpty()
    }

    private fun forget(host: HostInfo) = Sheet.ask(
        ui, page, "Забыть «${host.name}»?", "Чтобы подключиться снова, понадобится новый код с его экрана.", "Забыть", danger = true,
    ) {
        store.remove(host.id)
        refresh()
    }

    /**
     * Asks when the computer does, not whenever the page is shown anew: between a code that was sent
     * and the answer to it nothing is to be typed.
     */
    private fun askForCode() {
        if (PcLink.state != UvLinkClient.State.PAIRING_WAIT_PIN || codeSheet?.isUp == true) return
        // What was wrong with the code before, where there was one.
        val trouble = PcLink.message?.let { "$it. " }.orEmpty()
        val name = PcLink.host?.name ?: "Компьютер"
        var sent = false
        val sheet = Sheet.input(
            ui, page, "Код с экрана компьютера", "$trouble«$name» показывает шесть цифр.", "Шесть цифр", InputType.TYPE_CLASS_NUMBER, "Подключить",
        ) { code ->
            sent = code.length == CODE_LENGTH
            if (sent) PcLink.submitPin(code)
            sent
        }
        codeSheet = sheet
        sheet.onLeave = {
            codeSheet = null
            // Put away without an answer: the computer need not wait for one.
            if (!sent && PcLink.state == UvLinkClient.State.PAIRING_WAIT_PIN) PcLink.disconnect()
        }
    }

    // ------------------------------------------------------------ what is shown, and how to get there

    private fun buildPicture(column: LinearLayout) {
        val prefs = VisionSession.prefs
        fun form(fill: Form.() -> Unit): Form = Form(ui).also {
            it.fill()
            forms += it
            column.addView(it.column, ui.lp(Ui.MATCH, bottom = D.INSET))
        }

        fun changed() {
            for (each in forms) each.refresh()
            arrangePicture()
        }
        form {
            choice("Что показать", listOf("Ещё один экран" to false, "Экран ПК" to true), { prefs.pcDisplay == MIRROR }) {
                prefs.pcDisplay = if (it) MIRROR else EXTRA
                changed()
            }
        }
        primary = form {
            toggle("Сделать его главным", { prefs.pcDisplay == EXTRA_PRIMARY }) {
                prefs.pcDisplay = if (it) EXTRA_PRIMARY else EXTRA
                changed()
            }
        }
        which = form {
            choice("Какой по счёту", listOf("Первый" to 0, "Второй" to 1, "Третий" to 2), { prefs.pcMonitor }) {
                prefs.pcMonitor = it
                changed()
            }
        }
        form {
            choice(
                "Экран", listOf("Обычный" to (1920 to 1080), "Чёткий" to (2560 to 1440), "4K" to (3840 to 2160), "Высокий" to (1080 to 1920)),
                { prefs.pcWidth to prefs.pcHeight },
            ) {
                prefs.batch {
                    pcWidth = it.first
                    pcHeight = it.second
                }
                changed()
            }
            choice("Качество", listOf("Экономно" to (60 to 20), "Обычно" to (60 to 40), "Плавно" to (120 to 80)), { prefs.pcFps to prefs.pcBitrateMbps }) {
                prefs.batch {
                    pcFps = it.first
                    pcBitrateMbps = it.second
                }
                changed()
            }
            toggle("Звук с компьютера", { prefs.pcAudio }) {
                prefs.pcAudio = it
                changed()
            }
        }
        arrangePicture()
    }

    private fun arrangePicture() {
        val mirror = VisionSession.prefs.pcDisplay == MIRROR
        primary.column.visibility = if (mirror) View.GONE else View.VISIBLE
        which.column.visibility = if (mirror) View.VISIBLE else View.GONE
    }

    private fun buildHelp(): View {
        val column = ui.column()
        ui.pad(column, D.SPACE, 0)
        val icons = intArrayOf(R.drawable.uv_one, R.drawable.uv_two, R.drawable.uv_three)
        HELP.forEachIndexed { index, text ->
            val row = ui.row(Gravity.TOP)
            val sign = ImageView(this)
            sign.setImageDrawable(ui.glyph(icons[index], ui.p.ACCENT, 24))
            row.addView(sign)
            row.addView(ui.label(text, D.SMALL, ui.p.TEXT_DIM), ui.lp(0, Ui.WRAP, 1f, left = D.INSET))
            column.addView(row, ui.lp(Ui.MATCH, bottom = D.SPACE))
        }
        return column
    }

    private companion object {
        const val CODE_LENGTH = 6

        // Values of Prefs.pcDisplay.
        const val EXTRA = 0
        const val MIRROR = 1
        const val EXTRA_PRIMARY = 2
        val HELP = listOf(
            "Поставьте на компьютер программу Unreal Vision для Windows. Она лежит на странице проекта, в папке pc.",
            "Подключите телефон и компьютер к одной сети Wi‑Fi. Или соедините их кабелем и включите на телефоне «USB-модем».",
            "Выберите компьютер в списке и введите код с его экрана. Дальше телефон его помнит. Чтобы забыть, подержите строку.",
        )
    }
}
