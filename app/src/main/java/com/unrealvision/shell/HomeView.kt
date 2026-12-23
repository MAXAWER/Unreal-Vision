package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import com.unrealvision.R
import com.unrealvision.core.shell.AppSearch
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppEntry
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.ScreensPanel
import com.unrealvision.ui.SettingsPanel
import com.unrealvision.ui.Ui
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Home on the glasses: the time, the apps as round icons hanging in the air with a field to find
 * one by its first letters, and at the side the way to the screens, the windows, the surroundings
 * and the settings. Nothing but the icons themselves is drawn, so the room stays visible between
 * them.
 */
@SuppressLint("ViewConstructor")
class HomeView(context: Context, private val ui: Ui) : FrameLayout(context) {
    enum class Tab(val title: String, val icon: Int) {
        APPS("Приложения", R.drawable.uv_apps),
        SCREENS("Экраны", R.drawable.uv_displays),
        RUNNING("Окна", R.drawable.uv_tasks),
        SCENERY("Окружение", R.drawable.uv_scenery),
        SETTINGS("Настройки", R.drawable.uv_settings),
    }

    private val tabs = TabBar(context, ui, Tab.entries) { select(it) }
    private val body = FrameLayout(context)
    private val clock = ui.label("", CLOCK, bold = true)
    private val date = ui.label("", D.LEAD)
    private val search = ui.row()
    private val field: EditText = ui.field("Найти приложение")
    private val clear = ui.icon(R.drawable.uv_close, "Стереть") { field.setText("") }

    /** Has the keys while Home is open, so that a name can simply be typed. It is no field itself, or the phone's keyboard would come up by itself. */
    private val typing = View(context)
    private val pager = AppPager(context, ui) { launch(it) }
    private val dots = PageStrip(context, ui) { pager.turnTo(it) }
    private val appsPage = ui.column()
    private val empty = EmptyState(context, ui)
    private var settings: SettingsPanel? = null
    private var screens: ScreensPanel? = null
    private var scenery: SceneryPicker? = null
    private var running: RunningView? = null
    private var tab = lastTab
    private var loaded = -1

    /** It was put away since it was last seen. */
    private var away = false
    private var apps: List<AppEntry> = emptyList()
    private var found: List<AppEntry> = emptyList()
    private val time = SimpleDateFormat("H:mm", Locale("ru"))
    private val day = SimpleDateFormat("EEEE, d MMMM", Locale("ru"))
    private val tick = object : Runnable {
        override fun run() {
            val now = Date()
            clock.say(time.format(now))
            date.say(day.format(now).replaceFirstChar { it.uppercase() })
            postDelayed(this, 5000L)
        }
    }

    init {
        // A click between the icons puts Home away, once there is something behind it.
        setOnClickListener { VisionSession.desktop.showHome(false) }
        clipChildren = false
        body.clipChildren = false

        appsPage.gravity = Gravity.CENTER_HORIZONTAL
        appsPage.clipChildren = false
        clock.standOut(ui)
        clock.fontFeatureSettings = "tnum"
        date.standOut(ui)
        appsPage.addView(clock, ui.lp(Ui.WRAP))
        appsPage.addView(date, ui.lp(Ui.WRAP, top = D.FINE))
        buildSearch()
        appsPage.addView(search, ui.lp(SEARCH, D.ACTION, top = D.INSET, bottom = D.INSET))
        val middle = FrameLayout(context)
        middle.clipChildren = false
        middle.addView(pager, LayoutParams(Ui.MATCH, Ui.MATCH))
        middle.addView(empty, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        appsPage.addView(middle, ui.lp(Ui.MATCH, 0, 1f))
        appsPage.addView(dots, ui.lp(DOTS, D.HIT, top = -D.INSET))
        pager.onTurned = { pages, place -> dots.show(pages, place) }
        body.addView(appsPage, LayoutParams(Ui.MATCH, Ui.MATCH))

        typing.isFocusable = true
        typing.isFocusableInTouchMode = true
        typing.defaultFocusHighlightEnabled = false
        typing.setOnKeyListener { _, _, event -> type(event) }
        addView(typing, LayoutParams(1, 1))
        addView(body, LayoutParams(Ui.MATCH, Ui.MATCH))
        addView(tabs, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.START or Gravity.CENTER_VERTICAL))
        select(tab)
        load()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val small = h < ui.dp(LOW)
        clock.show(!small)
        date.show(!small)
        val edge = ui.dp(D.SECTION)
        (tabs.layoutParams as LayoutParams).leftMargin = edge
        val inner = body.layoutParams as LayoutParams
        inner.leftMargin = edge + tabs.narrow + ui.dp(D.SPACE)
        // The icons are centred in the view, not in what the tabs leave.
        inner.rightMargin = inner.leftMargin.coerceAtMost(maxOf(edge, w / 6))
        inner.topMargin = ui.dp(D.INSET)
        post { requestLayout() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        typing.requestFocus()
        removeCallbacks(tick)
        tick.run()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    // ------------------------------------------------------------ apps

    private fun buildSearch() {
        search.background = ui.glass(D.CAPSULE, 0.4f)
        ui.pad(search, D.EDGE, 0)
        val lens = ImageView(context)
        lens.setImageDrawable(ui.glyph(R.drawable.uv_search, ui.p.TEXT_DIM, 18))
        search.addView(lens)
        field.background = null
        field.minimumHeight = 0
        field.setPadding(ui.dp(D.INSET), 0, ui.dp(D.TINY), 0)
        field.isSingleLine = true
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        field.imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        field.contentDescription = "Найти приложение"
        search.addView(field, ui.lp(0, Ui.MATCH, 1f))
        clear.background = ui.pressable(0, ui.p.FILL_PRESSED, D.CAPSULE)
        clear.setImageDrawable(ui.glyph(R.drawable.uv_close, ui.p.TEXT_DIM, 14))
        clear.show(false)
        search.addView(clear, ui.lp(D.ACTION, D.ACTION, right = -D.EDGE))
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(s: Editable?) = showApps()
        })
        field.setOnEditorActionListener { _, action, event ->
            if (action != EditorInfo.IME_ACTION_GO && event?.action != KeyEvent.ACTION_DOWN) return@setOnEditorActionListener false
            if (field.text.isNotBlank()) found.firstOrNull()?.let { launch(it) }
            true
        }
    }

    /** Something was typed without going to the field first: that is where it is meant to go. */
    private fun type(event: KeyEvent): Boolean {
        if (tab != Tab.APPS || event.action != KeyEvent.ACTION_DOWN || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) return false
        if (event.unicodeChar <= ' '.code) return false
        field.requestFocus()
        return field.dispatchKeyEvent(event)
    }

    private fun load() {
        loaded = AppRepository.version
        AppRepository.load(context) {
            apps = it
            refresh()
        }
    }

    private fun showApps() {
        val query = field.text.toString()
        val searching = query.isNotBlank()
        val all = AppRepository.withRecentFirst(apps, VisionSession.prefs.recentApps)
        found = if (searching) AppSearch.find(query, all.map { it.label }).map { all[it] } else all
        pager.setApps(found)
        pager.firstMarked = searching
        clear.show(query.isNotEmpty())
        empty.show(found.isEmpty())
        when {
            found.isNotEmpty() -> Unit
            searching -> empty.show(R.drawable.uv_search, "Такого приложения нет", "Показать все") { field.setText("") }
            AppRepository.failed -> empty.show(R.drawable.uv_apps, "Не получилось собрать приложения", "Ещё раз") {
                AppRepository.invalidate()
                load()
            }
            else -> empty.show(R.drawable.uv_apps, "Собираю приложения…")
        }
    }

    private fun launch(app: AppEntry) {
        VisionSession.launchApp(app)
        field.setText("")
    }

    /** Home is not there any more: the next time it begins with the apps again. */
    fun putAway() {
        away = true
    }

    /** Re-reads whatever can change behind Home's back. */
    fun refresh() {
        if (loaded != AppRepository.version) load()
        val wanted = pendingTab ?: if (away) Tab.APPS else tab
        pendingTab = null
        if (wanted != tab) select(wanted)
        if (away) {
            away = false
            if (field.text.isNotEmpty()) field.setText("")
            typing.requestFocus()
        }
        showApps()
        scenery?.refresh()
        if (tab == Tab.RUNNING) running?.refresh(apps)
        if (tab == Tab.SCREENS) screens?.refresh()
    }

    // ------------------------------------------------------------ tabs

    private fun select(next: Tab) {
        val changed = tab != next
        tab = next
        lastTab = next
        tabs.select(next)
        if (next == Tab.SCENERY && scenery == null) scenery = SceneryPicker(context, ui).also { body.addView(it, LayoutParams(Ui.MATCH, Ui.MATCH)) }
        if (next == Tab.RUNNING) {
            if (running == null) running = RunningView(context, ui) { select(Tab.APPS) }.also { panel(it) }
            running?.refresh(apps)
        }
        if (next == Tab.SCREENS && screens == null) screens = ScreensPanel(context, ui).also { panel(it) }
        if (next == Tab.SETTINGS && settings == null) settings = SettingsPanel(context, ui, VisionSession.prefs).also { panel(it) }
        fun turn(view: View?, on: Boolean) {
            view ?: return
            val was = view.visibility == View.VISIBLE
            view.show(on)
            if (on && !was && changed) ui.reveal(view)
        }
        turn(appsPage, next == Tab.APPS)
        turn(scenery, next == Tab.SCENERY)
        turn(running?.parent as? View, next == Tab.RUNNING)
        turn(screens?.parent as? View, next == Tab.SCREENS)
        turn(settings?.parent as? View, next == Tab.SETTINGS)
        typing.requestFocus()
    }

    /** Goes back within the page that is open; false when there is nothing to go back to there. */
    fun back(): Boolean = tab == Tab.SETTINGS && settings?.back() == true

    /** Lays [content] on a pane of glass that fills the page. */
    private fun panel(content: View) {
        val frame = FrameLayout(context)
        frame.background = ui.glass(D.WINDOW)
        frame.isClickable = true
        ui.pad(frame, D.SECTION, D.GUTTER)
        frame.addView(content, LayoutParams(Ui.MATCH, Ui.MATCH))
        body.addView(frame, LayoutParams(Ui.MATCH, Ui.MATCH))
    }

    companion object {
        private const val CLOCK = 44f
        private const val SEARCH = 320
        private const val DOTS = 220

        /** Lower than this there is no room for the time. */
        private const val LOW = 400
        private var lastTab = Tab.APPS

        /** The tab to open at the next refresh. */
        private var pendingTab: Tab? = null

        fun openNext(tab: Tab) {
            pendingTab = tab
            lastTab = tab
        }
    }
}
