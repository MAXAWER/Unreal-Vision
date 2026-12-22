package com.unrealvision.phone

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.session.PcLink
import com.unrealvision.session.VisionSession
import com.unrealvision.stream.HostInfo
import com.unrealvision.stream.HostStore
import com.unrealvision.stream.Discovery
import com.unrealvision.stream.UvLinkClient
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Ui
import java.util.Locale

/**
 * The phone's screen for the computer: finds Unreal Vision hosts on the network (Wi‑Fi or the
 * phone's USB tethering), pairs with them by PIN, and shows a PC's screen on the glasses, or
 * uses the glasses as its SteamVR headset.
 */
class PcActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var status: TextView
    private lateinit var hostsList: LinearLayout
    private lateinit var disconnectButton: TextView
    private lateinit var store: HostStore
    private var discovery: Discovery? = null
    private val found = LinkedHashMap<String, HostInfo>()
    private var manualAddresses = ArrayList<String>()
    private var pinDialog: AlertDialog? = null
    private val listener: () -> Unit = { refresh() }
    private val updaters = ArrayList<() -> Unit>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VisionSession.init(this)
        store = HostStore(this)
        ui = Ui.forPhone(this)
        val prefs = VisionSession.prefs
        val root = ui.column()
        root.setPadding(ui.dp(D.GUTTER), ui.dp(D.INSET), ui.dp(D.GUTTER), ui.dp(D.INSET))
        root.addView(ui.header("Компьютер") { finish() }, ui.lp(Ui.MATCH, bottom = D.INSET))

        val column = ui.column()
        status = ui.label("", D.SMALL, ui.p.TEXT_DIM)
        column.addView(status, ui.lp(Ui.MATCH))
        disconnectButton = ui.button("Отключить", accent = true) { PcLink.disconnect() }
        column.addView(disconnectButton, ui.lp(Ui.MATCH, top = D.GAP))

        column.addView(ui.label("Компьютеры", D.BODY, bold = true), ui.lp(Ui.MATCH, top = D.INSET))
        hostsList = ui.column()
        column.addView(hostsList, ui.lp(Ui.MATCH, top = D.GAP))
        val search = ui.row()
        search.addView(ui.button("Искать снова") { rescan() }, ui.lp(0, Ui.WRAP, 1f, right = D.GAP))
        search.addView(ui.button("Адрес вручную") { askAddress() }, ui.lp(0, Ui.WRAP, 1f))
        column.addView(search, ui.lp(Ui.MATCH, top = D.GAP))

        column.addView(ui.label("Монитор", D.BODY, bold = true), ui.lp(Ui.MATCH, top = D.INSET))
        choice(column, listOf("Дополнительный" to 0, "Основной" to 2, "Повтор монитора ПК" to 1), { prefs.pcDisplay }) { prefs.pcDisplay = it }
        choice(column, listOf("Монитор 1" to 0, "Монитор 2" to 1, "Монитор 3" to 2), { prefs.pcMonitor }) { prefs.pcMonitor = it }
        choice(
            column,
            listOf("1920×1080" to (1920 to 1080), "2560×1440" to (2560 to 1440), "3840×2160" to (3840 to 2160), "1080×1920" to (1080 to 1920)),
            { prefs.pcWidth to prefs.pcHeight },
        ) { prefs.batch { pcWidth = it.first; pcHeight = it.second } }
        choice(column, listOf("60 Гц" to 60, "90 Гц" to 90, "120 Гц" to 120), { prefs.pcFps }) { prefs.pcFps = it }
        choice(column, listOf("20 Мбит/с" to 20, "40 Мбит/с" to 40, "80 Мбит/с" to 80, "150 Мбит/с" to 150), { prefs.pcBitrateMbps }) { prefs.pcBitrateMbps = it }
        choice(column, listOf("Звук с ПК" to true, "Без звука" to false), { prefs.pcAudio }) { prefs.pcAudio = it }
        column.addView(
            ui.label(
                "Как подключить:\n" +
                    "1. Установите на ПК программу Unreal Vision для Windows (страница проекта на GitHub, папка pc).\n" +
                    "2. Телефон и ПК — в одной сети Wi‑Fi (лучше 5 ГГц), либо соедините их кабелем и включите на телефоне «Режим модема» → «USB-модем». USB-отладка не нужна.\n" +
                    "3. Выберите ПК здесь, введите PIN-код с его экрана — пара запоминается.\n\n" +
                    "«Дополнительный» — ПК подключает виртуальный монитор нужного разрешения. «Основной» — он же становится главным. " +
                    "«Повтор» — показывается существующий монитор. Экран ПК — окно сцены: стабилизация, размер, объём и мультидисплей действуют и на него. " +
                    "Курсор ведёт тачпад, голова или мышь, клавиатура пульта печатает в ПК.\n\n" +
                    "SteamVR: очки становятся шлемом с поворотом головы (без перемещения), картинка для двух глаз приходит с ПК. Нужен установленный драйвер (см. программу на ПК).",
                D.CAPTION, ui.p.TEXT_DIM,
            ),
            ui.lp(Ui.MATCH, top = D.INSET),
        )
        val scroll = android.widget.ScrollView(this)
        scroll.addView(column)
        root.addView(scroll, ui.lp(Ui.MATCH, 0, 1f))
        ui.install(this, root)
    }

    override fun onResume() {
        super.onResume()
        VisionSession.setPhoneActivity(this)
        PcLink.addListener(listener)
        rescan()
        refresh()
    }

    override fun onPause() {
        PcLink.removeListener(listener)
        discovery?.stop()
        discovery = null
        super.onPause()
    }

    private fun <T> choice(parent: LinearLayout, options: List<Pair<String, T>>, get: () -> T, set: (T) -> Unit) {
        val chips = ui.flow(options.size.coerceAtMost(4), equal = true)
        val views = options.map { (label, value) ->
            ui.chip(label, false) {
                set(value)
                refresh()
            }.also {
                ui.pad(it, D.TINY, D.TINY)
                chips.addView(it)
            }
        }
        parent.addView(chips, ui.lp(Ui.MATCH, top = D.GAP))
        updaters += {
            val current = get()
            views.forEachIndexed { index, view -> ui.setChipSelected(view, options[index].second == current) }
        }
    }

    private fun rescan() {
        discovery?.stop()
        val scanner = Discovery(this)
        discovery = scanner
        scanner.scan(manualAddresses + store.pairedHosts().map { it.address }.filter { it.isNotEmpty() }) { host ->
            runOnUiThread {
                found[host.id] = host
                if (store.isPaired(host.id)) store.updateAddress(host)
                refresh()
            }
        }
    }

    private fun askAddress() {
        val input = ui.field("192.168.1.10")
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        val box = ui.column()
        box.setPadding(ui.dp(D.GUTTER), 0, ui.dp(D.GUTTER), 0)
        box.addView(input, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        AlertDialog.Builder(this)
            .setTitle("Адрес компьютера")
            .setMessage("IP-адрес ПК в вашей сети (его показывает программа на ПК).")
            .setView(box)
            .setPositiveButton("Найти") { _, _ ->
                val address = input.text.toString().trim()
                if (address.isNotEmpty()) {
                    manualAddresses += address
                    rescan()
                }
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun refresh() {
        for (update in updaters) update()
        val state = PcLink.state
        val stats = PcLink.stats
        val name = PcLink.host?.name ?: ""
        status.text = when (state) {
            UvLinkClient.State.IDLE -> PcLink.message ?: "Не подключено."
            UvLinkClient.State.PAIRING_WAIT_PIN -> "Сопряжение с «$name»: введите PIN-код с экрана ПК."
            UvLinkClient.State.CONNECTING -> "Подключение к «$name»…"
            UvLinkClient.State.STREAMING -> buildString {
                append(if (PcLink.steamVr) "SteamVR: " else "Экран ПК: ")
                append("«$name»")
                if (stats != null) {
                    append(String.format(Locale.US, "\n%d×%d, %.0f к/с, %d Мбит/с", stats.width, stats.height, stats.shownFps, stats.receivedKbps / 1000))
                    append(String.format(Locale.US, ", задержка ≈ %d мс, потеряно кадров %d", stats.latencyMicros / 1000, stats.framesLost))
                }
            }
            UvLinkClient.State.ERROR -> "Ошибка: ${PcLink.message ?: "соединение прервано"}"
        }
        disconnectButton.visibility = if (PcLink.connected) View.VISIBLE else View.GONE
        if (state == UvLinkClient.State.PAIRING_WAIT_PIN) askPin() else {
            pinDialog?.dismiss()
            pinDialog = null
        }
        buildHosts()
    }

    private fun buildHosts() {
        hostsList.removeAllViews()
        val paired = store.pairedHosts().associateBy { it.id }
        val all = LinkedHashMap<String, HostInfo>()
        for ((id, host) in paired) all[id] = found[id] ?: host
        for ((id, host) in found) all.putIfAbsent(id, host)
        if (all.isEmpty()) {
            hostsList.addView(ui.label("Ищу компьютеры с программой Unreal Vision…", D.SMALL, ui.p.TEXT_DIM), ui.lp(Ui.MATCH))
            return
        }
        for (host in all.values) {
            val isPaired = host.id in paired
            val online = host.id in found
            val card = ui.column()
            card.background = ui.rounded(ui.p.CARD, D.CONTROL, ui.p.STROKE)
            ui.pad(card, D.INSET)
            card.addView(ui.label(host.name, D.BODY, bold = true), ui.lp(Ui.MATCH))
            val details = listOfNotNull(
                host.address.ifEmpty { null },
                if (online) "в сети" else "не найден сейчас",
                if (isPaired) "сопряжён" else null,
                if (host.hasSteamVr) "SteamVR" else null,
                if (host.isService) "экран блокировки" else null,
            ).joinToString(" · ")
            card.addView(ui.label(details, D.CAPTION, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, top = D.TINY))
            val actions = ui.row()
            if (isPaired) {
                actions.addView(ui.button("Экран ПК", accent = true) { PcLink.connectDesktop(host) }, ui.lp(0, Ui.WRAP, 1f, right = D.GAP))
                if (host.hasSteamVr) actions.addView(ui.button("SteamVR") { PcLink.connectSteamVr(host) }, ui.lp(0, Ui.WRAP, 1f, right = D.GAP))
                actions.addView(ui.button("Забыть") { forget(host) }, ui.lp(0, Ui.WRAP, 1f))
            } else {
                actions.addView(ui.button("Сопрячь", accent = true) { PcLink.pair(host) }, ui.lp(0, Ui.WRAP, 1f))
            }
            card.addView(actions, ui.lp(Ui.MATCH, top = D.GAP))
            hostsList.addView(card, ui.lp(Ui.MATCH, bottom = D.GAP))
        }
    }

    private fun forget(host: HostInfo) {
        AlertDialog.Builder(this)
            .setTitle("Забыть «${host.name}»?")
            .setMessage("Чтобы снова подключиться, понадобится новое сопряжение по PIN-коду.")
            .setPositiveButton("Забыть") { _, _ ->
                store.remove(host.id)
                refresh()
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun askPin() {
        if (pinDialog?.isShowing == true) return
        val input = ui.field("6 цифр")
        input.inputType = InputType.TYPE_CLASS_NUMBER
        val box = ui.column()
        box.setPadding(ui.dp(D.GUTTER), 0, ui.dp(D.GUTTER), 0)
        box.addView(input, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        pinDialog = AlertDialog.Builder(this)
            .setTitle("PIN-код с экрана ПК")
            .setView(box)
            .setPositiveButton("Сопрячь") { _, _ -> PcLink.submitPin(input.text.toString().trim()) }
            .setNegativeButton("Отмена") { _, _ -> PcLink.disconnect() }
            .setCancelable(false)
            .show()
    }
}
