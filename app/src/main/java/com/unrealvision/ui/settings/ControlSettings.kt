package com.unrealvision.ui.settings

import android.Manifest
import android.content.Context
import android.content.Intent
import android.provider.Settings.ACTION_BLUETOOTH_SETTINGS
import com.unrealvision.ControlMode
import com.unrealvision.DwellScope
import com.unrealvision.GlassesButtons
import com.unrealvision.Prefs
import com.unrealvision.core.input.NodeKind
import com.unrealvision.core.input.PointerArbiter
import com.unrealvision.phone.onPhone
import com.unrealvision.phone.permitted
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.CardGrid
import com.unrealvision.ui.GestureSketch
import com.unrealvision.ui.PadSketch
import com.unrealvision.ui.StateCard
import com.unrealvision.ui.Ui
import com.unrealvision.ui.Design as D

/** A way of controlling as its card shows it: how it stands, and whether it is there; null for what always is. */
private class Way(val page: SettingsPage, val source: PointerArbiter.Source? = null, val here: () -> Boolean? = { null }, val state: Prefs.(Context) -> String) {
    val name: String get() = if (page == SettingsPage.TOUCHPAD) "Телефон" else page.title
}

private fun connected(vararg kinds: NodeKind): List<String> =
    VisionSession.devices.devices.filter { it.kind in kinds }.map { it.name }.distinct()

private val DESK_DEVICES = arrayOf(NodeKind.MOUSE, NodeKind.TOUCHPAD, NodeKind.KEYBOARD, NodeKind.KEYBOARD_WITH_POINTER)

private val WAYS = listOf(
    Way(SettingsPage.TOUCHPAD, PointerArbiter.Source.TOUCHPAD) { phoneNow() },
    Way(SettingsPage.MOUSE, PointerArbiter.Source.MOUSE, { connected(*DESK_DEVICES).isNotEmpty() }) {
        connected(*DESK_DEVICES).joinToString(", ").ifEmpty { "Не подключены" }
    },
    Way(SettingsPage.GAMEPAD, PointerArbiter.Source.GAMEPAD, { connected(NodeKind.GAMEPAD).isNotEmpty() }) {
        connected(NodeKind.GAMEPAD).joinToString(", ").ifEmpty { "Не подключён" }
    },
    Way(SettingsPage.HEAD, PointerArbiter.Source.HEAD, { VisionSession.headTracked }) {
        when {
            !headWhenAway && controlMode != ControlMode.HEAD -> "Выключена"
            !VisionSession.headTracked -> "Нет связи с очками"
            else -> "Готова"
        }
    },
    Way(SettingsPage.BUTTONS) {
        when (glassesButtons) {
            GlassesButtons.AUTO -> "Сами"
            GlassesButtons.BRIGHTNESS -> "Яркость"
            GlassesButtons.CONTROL -> "Управляют"
        }
    },
    Way(SettingsPage.VOICE) { if (voice && it.permitted(Manifest.permission.RECORD_AUDIO)) "Включён" else "Выключен" },
)

/** What a finger on the phone or the phone in the hand is good for. */
private fun Prefs.phoneNow(): String = when (controlMode) {
    ControlMode.TOUCHPAD -> "Тачпад"
    ControlMode.AIR_MOUSE -> "Указка"
    ControlMode.HEAD -> "Прокручивает"
}

/** What was chosen to lead the cursor, for the row of the topic. */
internal fun Prefs.controlNow(): String = if (controlMode == ControlMode.HEAD) "Голова" else phoneNow()

/** Six ways to control, all of them at once: there is nothing to switch over. The ring is around the one that leads. */
private fun Rows.ways() {
    val grid = CardGrid(ui) { width -> if (width >= THREE_ACROSS) 3 else 2 }
    val cards = WAYS.map { way -> StateCard(ui, way.page.icon, way.name) { open(way.page) } }
    for (card in cards) grid.addView(card)
    form.add(grid)
    form.live {
        VisionSession.devices.look()
        val leading = VisionSession.pointedBy
        // What led last may have been unplugged since.
        grid.chosen = if (leading == null) -1 else WAYS.indexOfFirst { it.source == leading && it.here() != false }
        cards.forEachIndexed { index, card ->
            val way = WAYS[index]
            card.show(if (index == grid.chosen && way.page == SettingsPage.HEAD) "Ведёт сейчас" else way.state(prefs, ui.context), way.here())
        }
    }
}

private const val THREE_ACROSS = 480

/** Six gestures of the touchpad, drawn. */
private fun Rows.gestures() {
    val grid = CardGrid(ui) { width -> if (width >= 300 && !ui.compact) 3 else 2 }
    for ((kind, name) in GESTURES) {
        val cell = ui.column()
        cell.background = ui.card()
        ui.pad(cell, D.GAP, D.INSET)
        cell.addView(GestureSketch(ui, kind), ui.lp(Ui.MATCH, 72))
        val words = ui.label(name, ui.noteSize)
        words.gravity = android.view.Gravity.CENTER
        cell.addView(words, ui.lp(Ui.MATCH, top = D.GAP))
        grid.addView(cell)
    }
    form.add(grid)
}

private val GESTURES = listOf(
    GestureSketch.Kind.SCROLL to "Прокрутить",
    GestureSketch.Kind.BACK to "Назад",
    GestureSketch.Kind.HOME to "Домой",
    GestureSketch.Kind.WINDOWS to "Все окна",
    GestureSketch.Kind.OTHER to "Другое окно",
    GestureSketch.Kind.DRAG to "Перетащить",
)

private fun Rows.bluetooth() {
    form.gap()
    form.action("Подключить по Bluetooth") { ui.onPhone(Intent(ACTION_BLUETOOTH_SETTINGS), "Bluetooth открыт на телефоне") }
}

/** What core/input/KeyboardShortcuts.kt does, in the words of the user. */
private val SHORTCUTS = listOf(
    "Окна" to listOf(
        listOf("Alt", "Tab") to "Другое окно",
        listOf("Win", "Tab") to "Все окна",
        listOf("Win", "← →") to "Половина экрана",
        listOf("Win", "↑") to "Вверх, на весь экран",
        listOf("Win", "↓") to "Вниз, обычный размер",
        listOf("Win", "+", "−") to "Крупнее и мельче",
        listOf("Win", "Shift", "← →") to "На соседний экран",
        listOf("Win", "Q") to "Закрыть окно",
    ),
    "Рабочий стол" to listOf(
        listOf("Win") to "Домой",
        listOf("Win", "1…9") to "Приложение из дока",
        listOf("Win", "A") to "Пункт управления",
        listOf("Win", "C") to "Всё по центру",
        listOf("Win", "Ctrl", "← →") to "Посмотреть рядом",
        listOf("Win", "Esc") to "Назад",
    ),
    "Ввод" to listOf(
        listOf("Alt", "Shift") to "Другой язык",
        listOf("Win", "H") to "Сказать голосом",
        listOf("Win", "L") to "Погасить телефон",
    ),
)

/** What core/input/GamepadInput.kt does with the buttons. */
private val PAD = listOf(
    listOf("A") to "Нажать",
    listOf("B") to "Назад",
    listOf("X") to "Меню",
    listOf("Y") to "Все окна",
    listOf("LB", "RB") to "Другое окно",
    listOf("Левый стик") to "Курсор",
    listOf("Правый стик") to "Прокрутка",
    listOf("LT") to "Курсор медленнее",
    listOf("Start") to "Домой",
    listOf("Select") to "Пункт управления",
    listOf("Start", "Select") to "Отдать игре (держать)",
)

internal val controlSettings = listOf(
    Setting(SettingsPage.CONTROL, "") { ways() },
    Setting(SettingsPage.CONTROL, "Телефон в руке", "телефон тачпад указка пульт жесты палец свайп", place = Place.SEARCH) {
        link(SettingsPage.TOUCHPAD, { prefs.phoneNow() })
    },
    Setting(SettingsPage.CONTROL, "Мышь и клавиатура", "мышка bluetooth блютуз блютус подключить колесо правая", place = Place.SEARCH) { link(SettingsPage.MOUSE) },
    Setting(SettingsPage.CONTROL, "Геймпад", "джойстик контроллер xbox playstation кнопки стик bluetooth", place = Place.SEARCH) { link(SettingsPage.GAMEPAD) },
    Setting(SettingsPage.CONTROL, "Голова", "кивок без рук взгляд повернуть", place = Place.SEARCH) { link(SettingsPage.HEAD) },
    Setting(SettingsPage.CONTROL, "Скорость курсора", "быстро медленно чувствительность мышь тачпад геймпад стрелка") {
        form.gap()
        form.steps("Скорость курсора", Prefs.CURSOR_SPEEDS, "Медленнее", "Быстрее", { prefs.cursorSpeed }) { prefs.cursorSpeed = it }
    },
    Setting(SettingsPage.CONTROL, "Вести головой, когда телефон убран", "без рук карман курсор взгляд") {
        form.toggle("Вести головой, когда телефон убран", { prefs.headWhenAway }, "Если нет мыши и геймпада.") { prefs.headWhenAway = it }
    },

    Setting(SettingsPage.TOUCHPAD, "Чем вести курсор", "тачпад указка пульт палец навести гироскоп") {
        form.options(
            listOf(
                Triple("Тачпад", "Палец водит курсор, касание нажимает.", ControlMode.TOUCHPAD),
                Triple("Указка", "Наводите телефон, как пульт.", ControlMode.AIR_MOUSE),
            ),
            { prefs.controlMode },
        ) { prefs.controlMode = it }
    },
    Setting(SettingsPage.TOUCHPAD, "Жесты", "два пальца три пальца край назад домой свайп прокрутка") {
        form.label("Жесты")
        gestures()
    },
    Setting(SettingsPage.TOUCHPAD, "Естественная прокрутка", "наоборот направление скролл листать перевернуть") {
        form.gap()
        form.toggle("Естественная прокрутка", { prefs.naturalScroll }, "Страница идёт за пальцем.") { prefs.naturalScroll = it }
    },

    Setting(SettingsPage.MOUSE, "Правая кнопка", "мышь клик меню назад контекстное") {
        form.choice("Правая кнопка", listOf("Меню" to false, "Назад" to true), { prefs.mouseRightIsBack }) { prefs.mouseRightIsBack = it }
    },
    Setting(SettingsPage.MOUSE, "Крутить колесо", "мышь колесико прокрутка скролл направление наоборот листать") {
        form.choice("Крутить колесо", listOf("Как на компьютере" to false, "Как на телефоне" to true), { prefs.mouseNaturalScroll }) {
            prefs.mouseNaturalScroll = it
        }
    },
    Setting(SettingsPage.MOUSE, "Сочетания клавиш", "клавиатура горячие клавиши win alt tab язык раскладка shortcuts") { link(SettingsPage.SHORTCUTS) },
    Setting(SettingsPage.MOUSE, "Подключить по Bluetooth", "мышь клавиатура блютуз блютус сопряжение беспроводная") { bluetooth() },
    Setting(SettingsPage.SHORTCUTS, "") {
        for ((group, rows) in SHORTCUTS) {
            form.heading(group)
            for ((keys, meaning) in rows) form.keys(keys, meaning)
        }
    },

    Setting(SettingsPage.GAMEPAD, "") {
        form.add(PadSketch(ui), ui.lp(Ui.MATCH, if (ui.phone) 190 else 160))
        for ((buttons, meaning) in PAD) form.keys(buttons, meaning)
        bluetooth()
    },

    Setting(SettingsPage.HEAD, "Кивок нажимает", "голова кивнуть клик да") {
        form.toggle("Кивок нажимает", { prefs.headNodClick }) { prefs.headNodClick = it }
    },
    Setting(SettingsPage.HEAD, "Покачать головой — назад", "голова нет вернуться") {
        form.toggle("Покачать головой — назад", { prefs.headShakeBack }) { prefs.headShakeBack = it }
    },
    Setting(SettingsPage.HEAD, "Нажимать, задержав взгляд", "взгляд остановить глаза само нажимается dwell задержка") {
        form.choice(
            "Нажимать, задержав взгляд",
            listOf("Нет" to DwellScope.OFF, "Кнопки" to DwellScope.DOCK, "Везде" to DwellScope.EVERYWHERE), { prefs.dwellScope },
            "«Кнопки» — те, что у левого края.",
        ) { prefs.dwellScope = it }
    },
    Setting(SettingsPage.HEAD, "Вести головой и с телефоном в руке", "голова всегда курсор") {
        form.toggle("Вести головой и с телефоном в руке", { prefs.controlMode == ControlMode.HEAD }, "Палец на телефоне тогда прокручивает.") {
            prefs.controlMode = if (it) ControlMode.HEAD else ControlMode.TOUCHPAD
        }
    },

    Setting(SettingsPage.BUTTONS, "Кнопки очков", "яркость дужка плюс минус управляют нажать") {
        form.options(
            listOf(
                Triple("Сами", "Управляют, пока нет мыши, геймпада и тачпада. Иначе — яркость.", GlassesButtons.AUTO),
                Triple("Яркость", "Светлее и темнее, как всегда.", GlassesButtons.BRIGHTNESS),
                Triple("Управляют", "Плюс — нажать, минус — назад, минус сразу после плюса — по центру.", GlassesButtons.CONTROL),
            ),
            { prefs.glassesButtons },
        ) { prefs.glassesButtons = it }
    },

    Setting(SettingsPage.VOICE, "Управлять голосом", "голос микрофон говорить сказать команды диктовка речь слушать распознавание") {
        form.toggle("Управлять голосом", { prefs.voice && ui.context.permitted(Manifest.permission.RECORD_AUDIO) }, "Слушает, только когда вы попросите.") { on ->
            if (on) allowed(Manifest.permission.RECORD_AUDIO) { prefs.voice = true } else prefs.voice = false
        }
    },
    Setting(SettingsPage.VOICE, "") {
        form.heading("Как попросить")
        form.keys(listOf("Win", "H"), "На клавиатуре")
        form.keys(listOf("Правый стик"), "На геймпаде: нажать и держать")
        form.keys(listOf("Наклон к плечу"), "Головой: подержать")
        form.heading("Что можно сказать")
        for ((said, done) in SAYINGS) form.readout("«$said»") { done }
    },
)

/** Five of what core/input/VoiceCommands.kt understands. */
private val SAYINGS = listOf(
    "Открой Музыку" to "Приложение",
    "Окно вправо" to "Половина экрана",
    "Сверни" to "Окно в док",
    "Листай вниз" to "Прокрутка",
    "Напиши привет" to "Текст в поле",
)
