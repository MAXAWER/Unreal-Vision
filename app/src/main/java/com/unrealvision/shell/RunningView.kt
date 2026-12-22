package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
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
            controller.windows.map { listOf(it.key, it.title, it.slot, it.contentWidth, it.contentHeight, it.dpi) },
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
        for (window in ArrayList(controller.windows)) {
            val row = ui.row()
            row.background = ui.rounded(ui.p.CARD, D.PLATE)
            row.setPadding(ui.dp(D.OFFSET), ui.dp(D.GAP), ui.dp(D.GAP), ui.dp(D.GAP))
            val title = if (window.title.isEmpty()) "Окно ${window.key}" else window.title
            val details = "${window.contentWidth}×${window.contentHeight}, ${window.dpi} dpi"
            val text = ui.column()
            text.addView(ui.singleLine(ui.label(title, D.BODY)))
            text.addView(ui.label(details, D.CAPTION, ui.p.TEXT_DIM), ui.lp(top = D.TINY))
            row.addView(text, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
            row.addView(
                ui.button("Показать", size = D.CAPTION) {
                    controller.focus(window)
                    VisionSession.setLauncherVisible(false)
                },
                ui.lp(right = D.GAP),
            )
            row.addView(ui.button("Закрыть", size = D.CAPTION) { controller.close(window) })
            addRunningRow(row, ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.DENSE))
        }
        windowsColumn.addView(ui.button("Закрыть все окна") { controller.closeAll() }, ui.lp(top = D.TINY, bottom = D.DENSE))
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
        sectionTitle(if (virtual) "Недавние приложения" else "Запущенные и недавние")
        if (recent.isEmpty()) {
            windowsColumn.addView(
                ui.label("Здесь появятся приложения, открытые через Unreal Vision.", D.SMALL, ui.p.TEXT_DIM),
                ui.lp(Ui.MATCH, Ui.WRAP),
            )
            return
        }
        val canClose = VisionSession.canCloseApps
        for (entry in recent) {
            val row = ui.row()
            row.background = ui.rounded(ui.p.CARD, D.PLATE)
            row.setPadding(ui.dp(D.COMPACT), ui.dp(D.DENSE), ui.dp(D.GAP), ui.dp(D.DENSE))
            val icon = ImageView(context)
            icon.setImageBitmap(entry.icon)
            row.addView(icon, LinearLayout.LayoutParams(ui.dp(D.ICON_SMALL), ui.dp(D.ICON_SMALL)))
            row.addView(ui.singleLine(ui.label(entry.label, D.BODY)), LinearLayout.LayoutParams(0, Ui.WRAP, 1f).also {
                it.leftMargin = ui.dp(D.INSET)
            })
            row.addView(ui.button("Открыть", size = D.CAPTION) { VisionSession.launchApp(entry) }, ui.lp(right = D.GAP))
            if (canClose) row.addView(ui.button("Закрыть", size = D.CAPTION) { VisionSession.closeApp(entry.packageName) })
            addRunningRow(row, ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.DENSE))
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
