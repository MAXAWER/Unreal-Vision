package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unrealvision.R
import com.unrealvision.core.desk.DeskScreen
import com.unrealvision.core.workspace.WindowPhase
import com.unrealvision.scene.VdWindow
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppEntry
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.OptionFlow
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui

/** What is open and what was used lately: a click goes there, the cross at the side closes it. */
@SuppressLint("ViewConstructor")
class RunningView(context: Context, private val ui: Ui, private val toApps: () -> Unit) : FrameLayout(context) {
    private val scroll = ScrollView(context)
    private val open = Group("Открыты")
    private val recent = Group("Недавние")
    private val empty = EmptyState(context, ui)
    private val all = ui.button("Закрыть все", size = D.SMALL) { closing.click() }
    private val closing: SecondClick = SecondClick(all, { asks ->
        // It stays under the pointer that is to press it again.
        all.minWidth = if (asks) all.width else 0
        all.say(if (asks) "Точно?" else "Закрыть все")
        all.setTextColor(if (asks) ui.p.DANGER else ui.p.TEXT)
    }) { VisionSession.windows.closeAll() }

    init {
        val column = ui.column()
        column.clipChildren = false
        val head = ui.row()
        head.addView(open.title, ui.lp(0, Ui.WRAP, 1f))
        all.minimumHeight = ui.dp(D.ACTION)
        ui.pad(all, D.EDGE, 0)
        head.addView(all)
        head.minimumHeight = ui.dp(D.ACTION)
        head.clipChildren = false
        column.addView(head, ui.lp(Ui.MATCH, bottom = D.GAP))
        column.addView(open.cards, ui.lp(Ui.MATCH))
        recent.title.minimumHeight = ui.dp(D.HIT)
        recent.title.gravity = Gravity.CENTER_VERTICAL
        column.addView(recent.title, ui.lp(Ui.MATCH, top = D.INSET, bottom = D.GAP))
        column.addView(recent.cards, ui.lp(Ui.MATCH, bottom = D.INSET))
        scroll.isVerticalScrollBarEnabled = false
        scroll.isVerticalFadingEdgeEnabled = true
        scroll.setFadingEdgeLength(ui.dp(D.SECTION))
        scroll.clipChildren = false
        scroll.addView(column, LayoutParams(Ui.MATCH, Ui.WRAP))
        addView(scroll, LayoutParams(Ui.MATCH, Ui.MATCH))
        empty.show(R.drawable.uv_tasks, "Пока ничего не открыто", "Выбрать приложение") { toApps() }
        addView(empty, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
    }

    /** Heading and cards of one kind. The cards stay the same as long as what they stand for is there. */
    private inner class Group(name: String) {
        val title = ui.label(name, D.HEAD - 2, bold = true)
        val cards = OptionFlow(context, ui.dp(D.INSET), COLUMNS, equal = true).also { it.clipChildren = false }
        private val byKey = HashMap<Any, Card>()

        /** Shows cards for [keys] in this order, each brought up to date by [bind]. */
        fun <T : Any> show(keys: List<T>, bind: Card.(T) -> Unit) {
            for (gone in byKey.keys - keys.toSet()) cards.removeView(byKey.remove(gone))
            keys.forEachIndexed { index, key ->
                val card = byKey.getOrPut(key) { Card() }
                if (cards.getChildAt(index) !== card) {
                    cards.removeView(card)
                    cards.addView(card, index)
                }
                card.bind(key)
            }
            title.show(keys.isNotEmpty())
        }
    }

    private inner class Card : LinearLayout(context) {
        private val icon = ImageView(context)
        private val name = ui.singleLine(ui.label("", D.BODY, bold = true))
        private val note = ui.singleLine(ui.label("", D.SMALL, ui.p.TEXT_DIM))
        private var go: () -> Unit = {}
        private var end: () -> Unit = {}
        private val cross = ui.icon(R.drawable.uv_close, "Закрыть") { end() }
        private var picture: Any? = null

        init {
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            background = ui.pressable(ui.p.CARD, ui.p.CARD_PRESSED, D.PLATE)
            ui.pad(this, D.INSET, D.COMPACT)
            addView(icon, ui.lp(HIGH - 2 * D.COMPACT, HIGH - 2 * D.COMPACT))
            val words = ui.column()
            words.addView(name)
            words.addView(note, ui.lp(top = D.FINE))
            addView(words, ui.lp(0, Ui.WRAP, 1f, left = D.INSET, right = D.GAP))
            cross.background = ui.pressable(0, ui.p.FILL_PRESSED, D.CAPSULE)
            cross.setImageDrawable(ui.glyph(R.drawable.uv_close, ui.p.TEXT_DIM, 14))
            addView(cross, ui.lp(D.ACTION, D.ACTION, right = -D.TINY))
            ui.action(this) { go() }
            Touch.lively(this, hover = 1.02f, press = 0.98f)
            minimumHeight = ui.dp(HIGH)
        }

        fun show(title: String, state: String?, image: Bitmap?, symbol: Int, front: Boolean, go: () -> Unit, end: (() -> Unit)?) {
            this.go = go
            this.end = end ?: {}
            name.say(title)
            note.say(state.orEmpty())
            note.show(!state.isNullOrEmpty())
            note.setTextColor(if (front) ui.accentWords else ui.p.TEXT_DIM)
            contentDescription = title
            cross.contentDescription = "Закрыть $title"
            cross.show(end != null)
            if (picture == (image ?: symbol)) return
            picture = image ?: symbol
            if (image != null) icon.setImageBitmap(image) else icon.setImageDrawable(ui.glyph(symbol, ui.p.TEXT_DIM, D.INDENT))
        }
    }

    /** Brings the cards in line with the windows; [apps] are all there are on the phone. */
    fun refresh(apps: List<AppEntry>) {
        val controller = VisionSession.windows
        val desk = controller.desk
        val windows = desk.row + controller.windows.filter { it.minimized }
        val screens = desk.screens.sortedBy { it.yaw }
        open.show(windows) { window ->
            show(
                window.title.ifEmpty { "Окно" }, whereIs(window, window === controller.focused, screens),
                window.packageName?.let { AppRepository.find(it)?.icon }, if (window.remote) R.drawable.uv_computer else R.drawable.uv_window,
                window === controller.focused, { VisionSession.desktop.activate(window) },
            ) { controller.close(window) }
        }
        all.show(windows.size > 1)
        val shown = windows.mapNotNull { it.packageName }.toSet()
        val lately = VisionSession.prefs.recentApps.filter { it !in shown }.mapNotNull { name -> apps.firstOrNull { it.packageName == name } }.take(MOST_RECENT)
        recent.show(lately) { app ->
            show(
                app.label, null, app.icon, R.drawable.uv_window, false, { VisionSession.launchApp(app) },
                if (VisionSession.canCloseApps) ({ VisionSession.closeApp(app.packageName) }) else null,
            )
        }
        val nothing = windows.isEmpty() && lately.isEmpty()
        empty.show(nothing)
        scroll.show(!nothing)
    }

    private fun whereIs(window: VdWindow, front: Boolean, screens: List<DeskScreen>): String = when {
        window.minimized -> "Свёрнуто"
        window.phase == WindowPhase.FAILED -> "Не открылось"
        window.phase == WindowPhase.ELSEWHERE -> "Открыто на телефоне"
        front -> "Перед вами"
        window.pinned -> "Закреплено в углу"
        window.screen != 0 && screens.size > 1 -> "Экран ${screens.indexOfFirst { it.id == window.screen } + 1}"
        window.screen != 0 -> "На экране"
        else -> "В пространстве"
    }

    private companion object {
        const val COLUMNS = 2
        const val HIGH = 64
        const val MOST_RECENT = 6
    }
}
