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
import com.unrealvision.R
import com.unrealvision.WindowMode
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D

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
    private val status = ui.singleLine(ui.label("", D.MICRO, Palette.TEXT_DIM))
    private val hideButton = ui.button("Скрыть", size = D.CAPTION) { VisionSession.setLauncherVisible(false) }
    private val body = FrameLayout(context)

    private val adapter = AppAdapter()
    private val grid = GridView(context)
    private val loading = ui.label("Загрузка списка приложений…", D.SMALL, Palette.TEXT_DIM)
    private var windowModel: List<Any?>? = null
    private val windowsColumn = ui.column()
    private val windowsScroll = ScrollView(context)
    private var settings: SettingsPanel? = null
    private var screensPanel: MultiDisplayPanel? = null
    private var apps: List<AppEntry> = emptyList()

    init {
        orientation = VERTICAL
        background = ui.rounded(Palette.PANEL, D.WINDOW, Palette.STROKE)
        setPadding(ui.dp(D.EDGE), ui.dp(D.OFFSET), ui.dp(D.EDGE), ui.dp(D.OFFSET))
        // Clicks on the panel itself must not fall through to the windows underneath.
        isClickable = true

        val header = ui.row()
        val mark = ImageView(context)
        mark.setImageDrawable(ui.glyph(R.drawable.uv_mark, Palette.ACCENT, D.END))
        header.addView(mark, ui.lp(D.HIT, D.HIT, right = D.GAP))
        for (entry in Tab.entries) {
            val chip = ui.chip(entry.title, false, D.BODY) { select(entry) }
            tabChips[entry] = chip
            header.addView(chip, ui.lp(right = D.GAP))
        }
        val navigation = ui.row()
        navigation.addView(ui.rail(header), ui.lp(0, Ui.WRAP, 1f))
        navigation.addView(hideButton, ui.lp(left = D.GAP))
        addView(navigation, ui.lp(Ui.MATCH))

        val modes = ui.row()
        modes.addView(ui.label("Режим:", D.CAPTION, Palette.TEXT_DIM), ui.lp(right = D.COMPACT))
        for ((mode, title) in MODE_TITLES) {
            // The multi-display mode is set up before it is switched on: its own panel.
            val chip = ui.chip(title, false, D.CAPTION) {
                if (mode == WindowMode.DESKTOPS) select(Tab.SCREENS) else VisionSession.setMode(mode)
            }
            modeChips[mode] = chip
            modes.addView(chip, ui.lp(right = D.DENSE))
        }
        val modeScroller = HorizontalScrollView(context)
        modeScroller.isHorizontalScrollBarEnabled = true
        modeScroller.addView(modes)
        addView(modeScroller, ui.lp(Ui.MATCH, Ui.WRAP, top = D.COMPACT))
        addView(ui.rail(status), ui.lp(Ui.MATCH, top = D.GAP, bottom = D.GAP))
        addView(ui.rule(), ui.lp(Ui.MATCH, D.HAIR_DP, bottom = D.TINY))

        grid.numColumns = GridView.AUTO_FIT
        grid.columnWidth = ui.dp(D.TILE)
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.verticalSpacing = ui.dp(D.GAP)
        grid.horizontalSpacing = ui.dp(D.GAP)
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
        loading.text = "Загрузка списка приложений…"
        loading.isClickable = false
        loading.isFocusable = false
        loadedVersion = AppRepository.version
        AppRepository.load(context) { loaded ->
            apps = loaded
            loading.visibility = if (tab == Tab.APPS && apps.isEmpty()) View.VISIBLE else View.GONE
            if (apps.isEmpty()) {
                loading.text = if (AppRepository.failed) "Не удалось загрузить приложения. Ещё раз" else "Пока пусто."
                ui.action(loading) { AppRepository.invalidate(); loadApps() }
            }
            refresh()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw && tab == Tab.RUNNING) post { if (isAttachedToWindow && tab == Tab.RUNNING) buildWindowList() }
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
        val prefix = if (VisionSession.canNavigateDesktops) "Экран ${VisionSession.windows.launcherScreen + 1}   /   " else ""
        val nextStatus = prefix + VisionSession.statusLine()
        if (status.text.toString() != nextStatus) status.text = nextStatus
        hideButton.visibility = if (VisionSession.canHideLauncher) View.VISIBLE else View.INVISIBLE
        adapter.setItems(AppRepository.withRecentFirst(apps, VisionSession.prefs.recentApps))
        if (pendingApps) { pendingApps = false; select(Tab.APPS) }
        pendingRunning?.let { pendingRunning = null; if (it) select(Tab.RUNNING) }
        pendingScreens?.let { pendingScreens = null; if (it) select(Tab.SCREENS) }
        if (tab == Tab.RUNNING) buildWindowList()
    }

    private fun select(next: Tab) {
        if (tab != next) ui.reveal(body)
        tab = next
        lastTab = next
        for ((entry, chip) in tabChips) ui.selectTab(chip, entry == next)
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

    private fun addRunningRow(row: LinearLayout, params: LayoutParams) {
        if (width in 1 until ui.dp(D.LOW)) {
            row.minimumWidth = ui.dp(D.LOW)
            windowsColumn.addView(ui.rail(row), params)
        } else {
            windowsColumn.addView(row, params)
        }
    }

    private fun sectionTitle(text: String) {
        windowsColumn.addView(ui.label(text, D.BODY, Palette.TEXT_DIM, bold = true), ui.lp(Ui.MATCH, Ui.WRAP, top = D.COMPACT, bottom = D.DENSE))
    }

    private fun buildOpenWindows() {
        val controller = VisionSession.windows
        if (controller.windows.isEmpty()) {
            windowsColumn.addView(
                ui.label("Открытых окон нет. Выберите приложение на вкладке «Приложения».", D.SMALL, Palette.TEXT_DIM),
                ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.DENSE),
            )
            return
        }
        for (window in ArrayList(controller.windows)) {
            val row = ui.row()
            row.background = ui.rounded(Palette.CARD, D.CONTROL)
            row.setPadding(ui.dp(D.OFFSET), ui.dp(D.GAP), ui.dp(D.GAP), ui.dp(D.GAP))
            val title = if (window.title.isEmpty()) "Окно ${window.key}" else window.title
            val details = "${window.contentWidth}×${window.contentHeight}, ${window.dpi} dpi"
            val text = ui.column()
            text.addView(ui.singleLine(ui.label(title, D.BODY)))
            text.addView(ui.label(details, D.MICRO, Palette.TEXT_DIM), ui.lp(top = D.TINY))
            row.addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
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
            row.background = ui.rounded(if (current) Palette.CARD_PRESSED else Palette.CARD, D.CONTROL)
            row.setPadding(ui.dp(D.OFFSET), ui.dp(D.GAP), ui.dp(D.GAP), ui.dp(D.GAP))
            val name = "Экран ${index + 1}" + if (current) " · курсор здесь" else ""
            val text = ui.column()
            text.addView(ui.singleLine(ui.label(name, D.BODY)))
            text.addView(
                ui.label(onScreen.joinToString(" · ") { it.title.ifEmpty { "Окно" } }.ifEmpty { "пусто" }, D.MICRO, Palette.TEXT_DIM),
                ui.lp(top = D.TINY),
            )
            row.addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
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
                item.addView(ui.singleLine(ui.label(window.title.ifEmpty { "Окно" }, D.SMALL)), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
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
                ui.label("Здесь появятся приложения, открытые через Unreal Vision.", D.SMALL, Palette.TEXT_DIM),
                ui.lp(Ui.MATCH, Ui.WRAP),
            )
            return
        }
        val canClose = VisionSession.canCloseApps
        for (entry in recent) {
            val row = ui.row()
            row.background = ui.rounded(Palette.CARD, D.CONTROL)
            row.setPadding(ui.dp(D.COMPACT), ui.dp(D.DENSE), ui.dp(D.GAP), ui.dp(D.DENSE))
            val icon = ImageView(context)
            icon.setImageBitmap(entry.icon)
            row.addView(icon, LayoutParams(ui.dp(D.ICON_SMALL), ui.dp(D.ICON_SMALL)))
            row.addView(ui.singleLine(ui.label(entry.label, D.BODY)), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).also {
                it.leftMargin = ui.dp(D.INSET)
            })
            row.addView(ui.button("Открыть", size = D.CAPTION) { VisionSession.launchApp(entry) }, ui.lp(right = D.GAP))
            if (canClose) row.addView(ui.button("Закрыть", size = D.CAPTION) { VisionSession.closeApp(entry.packageName) })
            addRunningRow(row, ui.lp(Ui.MATCH, Ui.WRAP, bottom = D.DENSE))
        }
        if (!canClose) {
            windowsColumn.addView(
                ui.label("Закрывать приложения можно со встроенным доступом.", D.MICRO, Palette.TEXT_DIM),
                ui.lp(Ui.MATCH, Ui.WRAP, top = D.TINY),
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
            cell.contentDescription = entry.label
            (cell.getChildAt(0) as ImageView).setImageBitmap(entry.icon)
            (cell.getChildAt(1) as TextView).text = entry.label
            return cell
        }

        private fun createCell(): LinearLayout {
            val cell = ui.column()
            cell.gravity = Gravity.CENTER_HORIZONTAL
            cell.setPadding(ui.dp(D.DENSE), ui.dp(D.COMPACT), ui.dp(D.DENSE), ui.dp(D.GAP))
            cell.background = ui.pressable(0, Palette.CARD_PRESSED, D.WINDOW)
            val icon = ImageView(context)
            cell.addView(icon, LayoutParams(ui.dp(D.TILE_ICON), ui.dp(D.TILE_ICON)))
            val label = ui.label("", D.MICRO)
            label.gravity = Gravity.CENTER
            label.maxLines = 2
            label.minLines = 2
            label.ellipsize = android.text.TextUtils.TruncateAt.END
            cell.addView(label, ui.lp(Ui.MATCH, Ui.WRAP, top = D.GAP))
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

        private var pendingApps = false

        fun openAppsNext() {
            pendingApps = true
            pendingScreens = null
            pendingRunning = null
            lastTab = Tab.APPS
        }

        /** Opens the multi-display settings the next time a launcher is refreshed or built. */
        fun openMultiDisplayNext() {
            pendingApps = false
            pendingRunning = null
            pendingScreens = true
            lastTab = Tab.SCREENS
        }

        /** Opens the list of running apps the next time a launcher is refreshed or built. */
        fun openRunningNext() {
            pendingApps = false
            pendingScreens = null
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
