package com.unrealvision.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.unrealvision.WindowMode
import com.unrealvision.session.VisionSession

/**
 * The launcher shown on the glasses: installed apps, the open windows, the window mode switch
 * and all settings. Driven entirely by the cursor.
 */
@SuppressLint("ViewConstructor")
class LauncherView(context: Context, private val ui: Ui) : LinearLayout(context) {
    private enum class Tab(val title: String) {
        APPS("Приложения"), RUNNING("Запущенные"), SCREENS("Экраны"), SETTINGS("Настройки")
    }

    private var tab = lastTab
    private var loadedVersion = -1
    private val tabChips = LinkedHashMap<Tab, TextView>()
    private val modeChips = LinkedHashMap<WindowMode, TextView>()
    private val status = ui.singleLine(ui.label("", 12f, Palette.TEXT_DIM))
    private val hideButton = ui.button("Скрыть", size = 13f) { VisionSession.setLauncherVisible(false) }
    private val body = FrameLayout(context)

    private val adapter = AppAdapter()
    private val grid = GridView(context)
    private val loading = ui.label("Загрузка списка приложений…", 14f, Palette.TEXT_DIM)
    private val windowsColumn = ui.column()
    private val windowsScroll = ScrollView(context)
    private var settings: SettingsPanel? = null
    private var screensPanel: MultiDisplayPanel? = null
    private var apps: List<AppEntry> = emptyList()

    init {
        orientation = VERTICAL
        background = ui.rounded(Palette.PANEL, 18f, Palette.STROKE)
        setPadding(ui.dp(18), ui.dp(14), ui.dp(18), ui.dp(14))
        // Clicks on the panel itself must not fall through to the windows underneath.
        isClickable = true

        val header = ui.row()
        for (entry in Tab.entries) {
            val chip = ui.chip(entry.title, false, 15f) { select(entry) }
            tabChips[entry] = chip
            header.addView(chip, ui.lp(right = 8))
        }
        header.addView(View(context), LayoutParams(0, 1, 1f))
        header.addView(hideButton)
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val modes = ui.row()
        modes.addView(ui.label("Режим:", 13f, Palette.TEXT_DIM), ui.lp(right = 10))
        for ((mode, title) in MODE_TITLES) {
            // The multi-display mode is set up before it is switched on: its own panel.
            val chip = ui.chip(title, false, 13f) {
                if (mode == WindowMode.DESKTOPS) select(Tab.SCREENS) else VisionSession.setMode(mode)
            }
            modeChips[mode] = chip
            modes.addView(chip, ui.lp(right = 6))
        }
        val modeScroller = HorizontalScrollView(context)
        modeScroller.isHorizontalScrollBarEnabled = false
        modeScroller.addView(modes)
        addView(modeScroller, ui.lp(Ui.MATCH, Ui.WRAP, top = 10))
        addView(status, ui.lp(Ui.MATCH, Ui.WRAP, top = 8, bottom = 8))

        grid.numColumns = GridView.AUTO_FIT
        grid.columnWidth = ui.dp(112)
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.verticalSpacing = ui.dp(6)
        grid.selector = ColorDrawable(Color.TRANSPARENT)
        grid.adapter = adapter
        grid.setOnItemClickListener { _, _, position, _ -> VisionSession.launchApp(adapter.getItem(position)) }
        body.addView(grid, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        body.addView(loading, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))

        windowsScroll.addView(windowsColumn, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        body.addView(windowsScroll, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        select(lastTab)
        loadApps()
    }

    private fun loadApps() {
        loadedVersion = AppRepository.version
        AppRepository.load(context) { loaded ->
            apps = loaded
            loading.visibility = View.GONE
            refresh()
        }
    }

    override fun onDetachedFromWindow() {
        // The launcher is rebuilt when the interface scale changes; the new one opens where this
        // one was left.
        settings?.let { lastSettingsScroll = it.scrollFraction }
        super.onDetachedFromWindow()
    }

    /** Re-reads everything that can change behind the launcher's back. */
    fun refresh() {
        if (loadedVersion != AppRepository.version) loadApps()
        val current = VisionSession.prefs.windowMode
        for ((mode, chip) in modeChips) ui.setChipSelected(chip, mode == current)
        status.text = VisionSession.statusLine()
        hideButton.visibility = if (VisionSession.canHideLauncher) View.VISIBLE else View.INVISIBLE
        adapter.setItems(AppRepository.withRecentFirst(apps, VisionSession.prefs.recentApps))
        pendingRunning?.let { pendingRunning = null; if (it) select(Tab.RUNNING) }
        pendingScreens?.let { pendingScreens = null; if (it) select(Tab.SCREENS) }
        if (tab == Tab.RUNNING) buildWindowList()
    }

    private fun select(next: Tab) {
        tab = next
        lastTab = next
        for ((entry, chip) in tabChips) ui.setChipSelected(chip, entry == next)
        grid.visibility = if (next == Tab.APPS) View.VISIBLE else View.GONE
        loading.visibility = if (next == Tab.APPS && apps.isEmpty()) View.VISIBLE else View.GONE
        windowsScroll.visibility = if (next == Tab.RUNNING) View.VISIBLE else View.GONE
        if (next == Tab.SETTINGS && settings == null) {
            val panel = SettingsPanel(context, ui, VisionSession.prefs)
            body.addView(panel, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            panel.scrollFraction = lastSettingsScroll
            settings = panel
        }
        settings?.visibility = if (next == Tab.SETTINGS) View.VISIBLE else View.GONE
        if (next == Tab.SCREENS && screensPanel == null) {
            val panel = MultiDisplayPanel(context, ui, VisionSession.prefs)
            body.addView(panel, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
            screensPanel = panel
        }
        screensPanel?.visibility = if (next == Tab.SCREENS) View.VISIBLE else View.GONE
        if (next == Tab.RUNNING) buildWindowList()
    }

    /** The app switcher: windows (or desktops) that are open, then the apps used lately. */
    private fun buildWindowList() {
        windowsColumn.removeAllViews()
        val controller = VisionSession.windows
        val virtual = VisionSession.windows.mode.needsPrivileges
        if (virtual) {
            sectionTitle(if (controller.mode == WindowMode.DESKTOPS) "Рабочие столы" else "Окна")
            if (controller.mode == WindowMode.DESKTOPS) buildDesktopList() else buildOpenWindows()
        }
        buildRecentApps(virtual)
    }

    private fun sectionTitle(text: String) {
        windowsColumn.addView(ui.label(text, 15f, Palette.TEXT_DIM, bold = true), ui.lp(Ui.MATCH, Ui.WRAP, top = 10, bottom = 6))
    }

    private fun buildOpenWindows() {
        val controller = VisionSession.windows
        if (controller.windows.isEmpty()) {
            windowsColumn.addView(
                ui.label("Открытых окон нет. Выберите приложение на вкладке «Приложения».", 14f, Palette.TEXT_DIM),
                ui.lp(Ui.MATCH, Ui.WRAP, bottom = 6),
            )
            return
        }
        for (window in ArrayList(controller.windows)) {
            val row = ui.row()
            row.background = ui.rounded(Palette.CARD, 12f)
            row.setPadding(ui.dp(14), ui.dp(8), ui.dp(8), ui.dp(8))
            val title = if (window.title.isEmpty()) "Окно ${window.key}" else window.title
            val details = "${window.contentWidth}×${window.contentHeight}, ${window.dpi} dpi"
            val text = ui.column()
            text.addView(ui.singleLine(ui.label(title, 15f)))
            text.addView(ui.label(details, 12f, Palette.TEXT_DIM), ui.lp(top = 3))
            row.addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            row.addView(
                ui.button("Показать", size = 13f) {
                    controller.focus(window)
                    VisionSession.setLauncherVisible(false)
                },
                ui.lp(right = 8),
            )
            row.addView(ui.button("Закрыть", size = 13f) { controller.close(window) })
            windowsColumn.addView(row, ui.lp(Ui.MATCH, Ui.WRAP, bottom = 6))
        }
        windowsColumn.addView(ui.button("Закрыть все окна") { controller.closeAll() }, ui.lp(top = 4, bottom = 6))
    }

    /** Every screen, with the windows on it; the one with the cursor is marked. */
    private fun buildDesktopList() {
        val controller = VisionSession.windows
        for (index in 0 until controller.desktopCount) {
            val onScreen = controller.windowsOn(index)
            val row = ui.row()
            val current = index == controller.activeDesktop
            row.background = ui.rounded(if (current) Palette.CARD_PRESSED else Palette.CARD, 12f)
            row.setPadding(ui.dp(14), ui.dp(8), ui.dp(8), ui.dp(8))
            val name = "Экран ${index + 1}" + if (current) " · курсор здесь" else ""
            val text = ui.column()
            text.addView(ui.singleLine(ui.label(name, 15f)))
            text.addView(
                ui.label(onScreen.joinToString(" · ") { it.title.ifEmpty { "Окно" } }.ifEmpty { "пусто" }, 12f, Palette.TEXT_DIM),
                ui.lp(top = 3),
            )
            row.addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            row.addView(
                ui.button("Показать", size = 13f) {
                    VisionSession.showDesktop(index)
                    if (onScreen.isNotEmpty()) VisionSession.setLauncherVisible(false)
                },
                ui.lp(right = 8),
            )
            row.addView(ui.button("Открыть здесь", size = 13f) { VisionSession.openLauncherOn(index); select(Tab.APPS) })
            windowsColumn.addView(row, ui.lp(Ui.MATCH, Ui.WRAP, bottom = 6))
            for (window in onScreen) {
                val item = ui.row()
                item.setPadding(ui.dp(28), ui.dp(2), ui.dp(8), ui.dp(2))
                item.addView(ui.singleLine(ui.label(window.title.ifEmpty { "Окно" }, 14f)), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                item.addView(ui.button("Перейти", size = 12f) { VisionSession.activateWindow(window) }, ui.lp(right = 6))
                item.addView(ui.button("Закрыть", size = 12f) { controller.close(window) })
                windowsColumn.addView(item, ui.lp(Ui.MATCH, Ui.WRAP, bottom = 4))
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
                ui.label("Здесь появятся приложения, открытые через Unreal Vision.", 14f, Palette.TEXT_DIM),
                ui.lp(Ui.MATCH, Ui.WRAP),
            )
            return
        }
        val canClose = VisionSession.canCloseApps
        for (entry in recent) {
            val row = ui.row()
            row.background = ui.rounded(Palette.CARD, 12f)
            row.setPadding(ui.dp(10), ui.dp(6), ui.dp(8), ui.dp(6))
            val icon = ImageView(context)
            icon.setImageBitmap(entry.icon)
            row.addView(icon, LayoutParams(ui.dp(36), ui.dp(36)))
            row.addView(ui.singleLine(ui.label(entry.label, 15f)), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).also {
                it.leftMargin = ui.dp(12)
            })
            row.addView(ui.button("Открыть", size = 13f) { VisionSession.launchApp(entry) }, ui.lp(right = 8))
            if (canClose) row.addView(ui.button("Закрыть", size = 13f) { VisionSession.closeApp(entry.packageName) })
            windowsColumn.addView(row, ui.lp(Ui.MATCH, Ui.WRAP, bottom = 6))
        }
        if (!canClose) {
            windowsColumn.addView(
                ui.label("Закрывать приложения можно со встроенным доступом.", 12f, Palette.TEXT_DIM),
                ui.lp(Ui.MATCH, Ui.WRAP, top = 4),
            )
        }
    }

    private inner class AppAdapter : BaseAdapter() {
        private var items: List<AppEntry> = emptyList()

        fun setItems(next: List<AppEntry>) {
            if (next == items) return
            items = next
            notifyDataSetChanged()
        }

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): AppEntry = items[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val cell = convertView as? LinearLayout ?: createCell()
            val entry = items[position]
            (cell.getChildAt(0) as ImageView).setImageBitmap(entry.icon)
            (cell.getChildAt(1) as TextView).text = entry.label
            return cell
        }

        private fun createCell(): LinearLayout {
            val cell = ui.column()
            cell.gravity = Gravity.CENTER_HORIZONTAL
            cell.setPadding(ui.dp(6), ui.dp(10), ui.dp(6), ui.dp(8))
            cell.background = ui.pressable(0, Palette.CARD_PRESSED, 14f)
            val icon = ImageView(context)
            cell.addView(icon, LayoutParams(ui.dp(54), ui.dp(54)))
            val label = ui.label("", 12f)
            label.gravity = Gravity.CENTER
            label.maxLines = 2
            label.minLines = 2
            label.ellipsize = android.text.TextUtils.TruncateAt.END
            cell.addView(label, ui.lp(Ui.MATCH, Ui.WRAP, top = 7))
            return cell
        }
    }

    companion object {
        private var lastTab = Tab.APPS
        private var lastSettingsScroll = 0f
        private const val MAX_RECENT_SHOWN = 10

        /** Set to true to have the launcher open on the list of running apps at its next refresh. */
        var pendingRunning: Boolean? = null

        /** Set to true to have the launcher open on the multi-display settings at its next refresh. */
        var pendingScreens: Boolean? = null

        /** Opens the multi-display settings the next time a launcher is refreshed or built. */
        fun openMultiDisplayNext() {
            pendingScreens = true
            lastTab = Tab.SCREENS
        }

        /** Opens the list of running apps the next time a launcher is refreshed or built. */
        fun openRunningNext() {
            pendingRunning = true
            lastTab = Tab.RUNNING
        }

        val MODE_TITLES: List<Pair<WindowMode, String>> = listOf(
            WindowMode.NATIVE to "Прямой",
            WindowMode.VIRTUAL to "Экран",
            WindowMode.FLOATING to "Окна",
            WindowMode.SPLIT to "Сплит",
            WindowMode.DESKTOPS to "Мультидисплей",
            WindowMode.MONO to "Мини",
        )
    }
}
