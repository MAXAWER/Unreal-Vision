package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unrealvision.R
import com.unrealvision.WindowMode
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppEntry
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Ui

/** What is open and what was used lately, as a list: to go there, or to close it. */
@SuppressLint("ViewConstructor")
class RunningView(context: Context, private val ui: Ui) : ScrollView(context) {
    private val windowsColumn = ui.column()
    private var windowModel: List<Any?>? = null
    private var apps: List<AppEntry> = emptyList()

    init {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(windowsColumn, LayoutParams(Ui.MATCH, Ui.WRAP))
    }

    fun refresh(all: List<AppEntry>) {
        apps = all
        build()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) post { if (isAttachedToWindow) build() }
    }

    /** The app switcher: windows (or desktops) that are open, then the apps used lately. */
    private fun build() {
        val controller = VisionSession.windows
        val nextModel = listOf(controller.mode, controller.activeDesktop, controller.desktopCount,
            controller.windows.map { listOf(it.key, it.title, it.slot, it.spaceOrder) }, controller.focused?.key,
            VisionSession.canCloseApps, VisionSession.prefs.recentApps, apps, width)
        if (windowModel == nextModel) return
        windowModel = nextModel
        windowsColumn.removeAllViews()
        val virtual = VisionSession.windows.mode.needsPrivileges
        if (virtual) {
            sectionTitle(if (controller.mode == WindowMode.DESKTOPS) "Рабочие столы" else "Окна")
            if (controller.mode == WindowMode.DESKTOPS) buildDesktopList() else buildOpenWindows()
        }
        buildRecentApps(virtual)
    }

    private fun addRunningRow(row: LinearLayout, params: LinearLayout.LayoutParams) {
        if (width in 1 until ui.dp(D.LOW)) {
            row.minimumWidth = ui.dp(D.LOW)
            windowsColumn.addView(ui.rail(row), params)
        } else {
            windowsColumn.addView(row, params)
        }
    }

    private fun sectionTitle(text: String) {
        windowsColumn.addView(ui.label(text, D.BODY, ui.p.TEXT_DIM, bold = true), ui.lp(Ui.MATCH, Ui.WRAP, top = D.COMPACT, bottom = D.DENSE))
    }

    private fun buildOpenWindows() {
        val controller = VisionSession.windows
        if (controller.windows.isEmpty()) {
            windowsColumn.addView(
                ui.label("Открытых окон нет.", D.SMALL, ui.p.TEXT_DIM),
                ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.DENSE),
            )
            return
        }
        for (window in controller.row.ifEmpty { controller.windows.toList() }) {
            val note = if (window === controller.focused) "Впереди" else null
            addApp(window.packageName?.let { AppRepository.find(it) }, window.title.ifEmpty { "Окно ${window.key}" }, note,
                { VisionSession.activateWindow(window) }) { controller.close(window) }
        }
        if (controller.windows.size > 1) {
            windowsColumn.addView(ui.button("Закрыть все", size = D.SMALL) { controller.closeAll() }, ui.lp(top = D.TINY, bottom = D.DENSE))
        }
    }

    /** One app: the whole row goes to it, the cross at its end closes it. */
    private fun addApp(entry: AppEntry?, title: String, note: String?, go: () -> Unit, close: (() -> Unit)?) {
        val row = ui.row()
        row.background = ui.pressable(ui.p.CARD, ui.p.CARD_PRESSED, D.PLATE)
        ui.pad(row, D.COMPACT, D.DENSE)
        ui.action(row, go)
        row.contentDescription = title
        val icon = ImageView(context)
        val picture = entry?.icon
        if (picture != null) icon.setImageBitmap(picture) else icon.setImageDrawable(ui.glyph(R.drawable.uv_window, ui.p.TEXT_DIM, D.ICON_SMALL))
        row.addView(icon, ui.lp(D.ICON_SMALL, D.ICON_SMALL))
        row.addView(ui.singleLine(ui.label(title, D.BODY)), ui.lp(0, Ui.WRAP, 1f, left = D.INSET, right = D.INSET))
        if (note != null) row.addView(ui.label(note, D.CAPTION, ui.p.TEXT_DIM), ui.lp(right = D.INSET))
        if (close != null) row.addView(ui.icon(R.drawable.uv_close, "Закрыть $title", run = close).also {
            it.setImageDrawable(ui.glyph(R.drawable.uv_close, ui.p.TEXT, 14))
        }, ui.lp(D.ICON_SMALL, D.ICON_SMALL))
        windowsColumn.addView(row, ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.DENSE))
    }

    /** Every screen, with the windows on it; the one with the cursor is marked. */
    private fun buildDesktopList() {
        val controller = VisionSession.windows
        for (index in 0 until controller.desktopCount) {
            val onScreen = controller.windowsOn(index)
            val row = ui.row()
            val current = index == controller.activeDesktop
            row.background = ui.rounded(if (current) ui.p.FILL_PRESSED else ui.p.CARD, D.CONTROL)
            row.setPadding(ui.dp(D.OFFSET), ui.dp(D.GAP), ui.dp(D.GAP), ui.dp(D.GAP))
            val name = "Экран ${index + 1}" + if (current) " · курсор здесь" else ""
            val text = ui.column()
            text.addView(ui.singleLine(ui.label(name, D.BODY)))
            text.addView(
                ui.label(onScreen.joinToString(" · ") { it.title.ifEmpty { "Окно" } }.ifEmpty { "пусто" }, D.CAPTION, ui.p.TEXT_DIM),
                ui.lp(top = D.TINY),
            )
            row.addView(text, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            row.addView(
                ui.button("Показать", size = D.CAPTION) {
                    VisionSession.visitDesktop(index)
                },
                ui.lp(right = D.GAP),
            )
            row.addView(ui.button("Открыть здесь", size = D.CAPTION) { VisionSession.visitDesktop(index, apps = true) })
            addRunningRow(row, ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.DENSE))
            for (window in onScreen) {
                val item = ui.row()
                item.setPadding(ui.dp(D.INDENT), ui.dp(D.FINE), ui.dp(D.GAP), ui.dp(D.FINE))
                item.addView(ui.singleLine(ui.label(window.title.ifEmpty { "Окно" }, D.SMALL)), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
                item.addView(ui.button("Перейти", size = D.MICRO) { VisionSession.activateWindow(window) }, ui.lp(right = D.DENSE))
                item.addView(ui.button("Закрыть", size = D.MICRO) { controller.close(window) })
                addRunningRow(item, ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.TINY))
            }
        }
    }

    /** Apps launched lately, to go back to or to close. */
    private fun buildRecentApps(virtual: Boolean) {
        val open = VisionSession.windows.windows.mapNotNull { it.packageName }.toSet()
        val recent = VisionSession.prefs.recentApps
            .filter { it !in open }
            .mapNotNull { AppRepository.find(it) }
            .take(MAX_RECENT_SHOWN)
        sectionTitle(if (virtual) "Недавние" else "Запущенные и недавние")
        if (recent.isEmpty()) {
            windowsColumn.addView(
                ui.label("Здесь появятся приложения, открытые через Unreal Vision.", D.SMALL, ui.p.TEXT_DIM),
                ui.lp(Ui.MATCH, Ui.WRAP),
            )
            return
        }
        val canClose = VisionSession.canCloseApps
        for (entry in recent) {
            addApp(entry, entry.label, null, { VisionSession.launchApp(entry) },
                if (canClose) ({ VisionSession.closeApp(entry.packageName) }) else null)
        }
        if (!canClose) {
            windowsColumn.addView(
                ui.label("Закрывать приложения можно со встроенным доступом.", D.CAPTION, ui.p.TEXT_DIM),
                ui.lp(Ui.MATCH, Ui.WRAP, top = D.TINY),
            )
        }
    }

    private companion object {
        const val MAX_RECENT_SHOWN = 10
    }
}
