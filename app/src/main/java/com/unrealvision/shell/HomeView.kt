package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.OverScroller
import com.unrealvision.R
import com.unrealvision.WindowMode
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppEntry
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.MultiDisplayPanel
import com.unrealvision.ui.PageDots
import com.unrealvision.ui.SettingsPanel
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * Home on the glasses: the time, the apps as round icons hanging in the air, and at the side the
 * way to the scenery, the screens and the settings. Nothing but the icons themselves is drawn, so
 * the room stays visible between them.
 */
@SuppressLint("ViewConstructor")
class HomeView(context: Context, private val ui: Ui, private val floating: Boolean) : FrameLayout(context) {
    enum class Tab(val title: String, val icon: Int) {
        APPS("Приложения", R.drawable.uv_apps),
        RUNNING("Открытые", R.drawable.uv_tasks),
        SCENERY("Окружение", R.drawable.uv_scenery),
        SCREENS("Экраны", R.drawable.uv_displays),
        SETTINGS("Настройки", R.drawable.uv_settings),
    }

    private val tabs = ui.column()
    private val tabButtons = LinkedHashMap<Tab, ImageView>()
    private val body = FrameLayout(context)
    private val clock = ui.label("", 44f, bold = true)
    private val date = ui.label("", D.LEAD, ui.p.TEXT_DIM)
    private val pager = AppPager(context, ui)
    private val dots = PageDots(context, ui)
    private val appsPage = ui.column()
    private val empty = ui.label("Собираю приложения…", D.BODY, ui.p.TEXT_DIM)
    private var settings: SettingsPanel? = null
    private var screens: MultiDisplayPanel? = null
    private var scenery: View? = null
    private var running: RunningView? = null
    private var tab = lastTab
    private var loaded = -1
    private var apps: List<AppEntry> = emptyList()
    private val time = SimpleDateFormat("H:mm", Locale("ru"))
    private val day = SimpleDateFormat("EEEE, d MMMM", Locale("ru"))
    private val tick = object : Runnable {
        override fun run() {
            val now = Date()
            clock.text = time.format(now)
            date.text = day.format(now).replaceFirstChar { it.uppercase() }
            postDelayed(this, 5000L)
        }
    }

    init {
        // A click between the icons puts Home away, once there is something behind it.
        setOnClickListener { if (VisionSession.canHideLauncher) VisionSession.setLauncherVisible(false) }

        ui.pad(tabs, D.DENSE)
        tabs.background = ui.glass(D.CAPSULE, 0.4f)
        tabs.isClickable = true
        for (entry in Tab.entries) {
            val button = ui.icon(entry.icon, entry.title) { select(entry) }
            tabButtons[entry] = button
            tabs.addView(button, ui.lp(D.HIT, D.HIT, bottom = if (entry == Tab.entries.last()) 0 else D.TINY))
        }

        appsPage.gravity = Gravity.CENTER_HORIZONTAL
        val header = ui.column()
        header.gravity = Gravity.CENTER_HORIZONTAL
        clock.gravity = Gravity.CENTER
        date.gravity = Gravity.CENTER
        header.addView(clock, ui.lp(Ui.WRAP))
        header.addView(date, ui.lp(Ui.WRAP, top = D.TINY))
        appsPage.addView(header, ui.lp(Ui.MATCH, bottom = D.SPACE))
        appsPage.addView(pager, ui.lp(Ui.MATCH, 0, 1f))
        appsPage.addView(dots, ui.lp(Ui.WRAP, top = D.TINY))
        pager.onScrolled = { dots.position = it }
        pager.onPages = { dots.pages = it }
        body.addView(appsPage, LayoutParams(Ui.MATCH, Ui.MATCH))
        body.addView(empty, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))

        addView(body, LayoutParams(Ui.MATCH, Ui.MATCH))
        addView(tabs, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.START or Gravity.CENTER_VERTICAL))
        if (!floating) {
            background = ui.glass(D.WINDOW)
            isClickable = true
        }
        select(tab)
        load()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val small = h < ui.dp(400)
        clock.visibility = if (small) View.GONE else View.VISIBLE
        val side = ui.dp(D.HIT + 2 * D.DENSE)
        val edge = ui.dp(if (floating) D.SECTION else D.SPACE)
        (tabs.layoutParams as LayoutParams).leftMargin = edge
        val inner = body.layoutParams as LayoutParams
        inner.leftMargin = edge + side + ui.dp(D.SPACE)
        // The icons are centred in the view, not in what the tabs leave.
        inner.rightMargin = inner.leftMargin.coerceAtMost(maxOf(edge, w / 6))
        inner.topMargin = ui.dp(D.SPACE)
        inner.bottomMargin = ui.dp(D.TINY)
        post { requestLayout() }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(tick)
        tick.run()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    private fun load() {
        loaded = AppRepository.version
        AppRepository.load(context) {
            apps = it
            refresh()
        }
    }

    /** Re-reads whatever can change behind Home's back. */
    fun refresh() {
        if (loaded != AppRepository.version) load()
        pendingTab?.let {
            pendingTab = null
            if (it != tab) select(it)
        }
        pager.setApps(AppRepository.withRecentFirst(apps, VisionSession.prefs.recentApps))
        empty.visibility = if (tab == Tab.APPS && apps.isEmpty()) View.VISIBLE else View.GONE
        if (apps.isEmpty() && AppRepository.failed) {
            empty.text = "Не удалось получить список приложений. Нажмите, чтобы повторить."
            ui.action(empty) {
                AppRepository.invalidate()
                load()
            }
        }
        (scenery as? SceneryPicker)?.refresh()
        if (tab == Tab.RUNNING) running?.refresh(apps)
    }

    private fun select(next: Tab) {
        val changed = tab != next
        tab = next
        lastTab = next
        for ((entry, button) in tabButtons) {
            button.isSelected = entry == next
            button.background = ui.pressable(if (entry == next) ui.p.FILL_PRESSED else 0, ui.p.FILL_PRESSED, D.CAPSULE)
            button.setImageDrawable(ui.glyph(entry.icon, if (entry == next) ui.p.TEXT else ui.p.TEXT_DIM))
        }
        fun panel(content: View): View = FrameLayout(context).also { frame ->
            frame.background = if (floating) ui.glass(D.WINDOW) else null
            frame.isClickable = true
            ui.pad(frame, D.SECTION, D.GUTTER)
            frame.addView(content, LayoutParams(Ui.MATCH, Ui.MATCH))
        }
        if (next == Tab.SCENERY && scenery == null) scenery = SceneryPicker(context, ui).also { body.addView(it, LayoutParams(Ui.MATCH, Ui.MATCH)) }
        if (next == Tab.RUNNING) {
            if (running == null) running = RunningView(context, ui).also { body.addView(panel(it), LayoutParams(Ui.MATCH, Ui.MATCH)) }
            running?.refresh(apps)
        }
        if (next == Tab.SCREENS && screens == null) {
            screens = MultiDisplayPanel(context, ui, VisionSession.prefs).also { body.addView(panel(it), LayoutParams(Ui.MATCH, Ui.MATCH)) }
        }
        if (next == Tab.SETTINGS && settings == null) {
            settings = SettingsPanel(context, ui, VisionSession.prefs).also { body.addView(panel(it), LayoutParams(Ui.MATCH, Ui.MATCH)) }
        }
        fun show(view: View?, on: Boolean) {
            view ?: return
            val was = view.visibility == View.VISIBLE
            view.visibility = if (on) View.VISIBLE else View.GONE
            if (on && !was && changed) ui.reveal(view)
        }
        show(appsPage, next == Tab.APPS)
        empty.visibility = if (next == Tab.APPS && apps.isEmpty()) View.VISIBLE else View.GONE
        show(scenery, next == Tab.SCENERY)
        show(running?.parent as? View, next == Tab.RUNNING)
        show(screens?.parent as? View, next == Tab.SCREENS)
        show(settings?.parent as? View, next == Tab.SETTINGS)
    }

    companion object {
        private var lastTab = Tab.APPS

        /** The tab to open at the next refresh. */
        private var pendingTab: Tab? = null

        fun openNext(tab: Tab) {
            pendingTab = tab
            lastTab = tab
        }

        /** The window modes in the order they are offered, with their names. */
        val MODE_TITLES: List<Pair<WindowMode, String>> = listOf(
            WindowMode.SPACE to "Пространство",
            WindowMode.VIRTUAL to "Один экран",
            WindowMode.DESKTOPS to "Мониторы",
            WindowMode.SPLIT to "Две половины",
            WindowMode.MONO to "Мини-окно",
            WindowMode.NATIVE to "Прямой вывод",
        )
    }
}

/** App icons in pages of a few rows that are swiped sideways and settle on a page. */
@SuppressLint("ViewConstructor")
private class AppPager(context: Context, private val ui: Ui) : ViewGroup(context) {
    var onScrolled: ((Float) -> Unit)? = null
    var onPages: ((Int) -> Unit)? = null

    private var apps: List<AppEntry> = emptyList()
    private var columns = 6
    private var rows = 3
    private val scroller = OverScroller(context, D.easing)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var tracker: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var dragStart = 0f
    private var dragging = false

    private val pages: Int get() = ceil(apps.size / (columns * rows).toDouble()).toInt().coerceAtLeast(1)

    init {
        clipToPadding = false
    }

    fun setApps(next: List<AppEntry>) {
        if (next == apps && childCount == next.size) return
        apps = next
        while (childCount > next.size) removeViewAt(childCount - 1)
        for (index in next.indices) {
            val cell = (getChildAt(index) as? LinearLayout) ?: cell().also { addView(it) }
            val entry = next[index]
            if (cell.tag === entry) continue
            cell.tag = entry
            cell.contentDescription = entry.label
            (cell.getChildAt(0) as ImageView).setImageBitmap(entry.icon)
            (cell.getChildAt(1) as android.widget.TextView).text = entry.label
        }
        onPages?.invoke(pages)
        requestLayout()
    }

    private fun cell(): LinearLayout {
        val cell = ui.column()
        cell.gravity = Gravity.CENTER_HORIZONTAL
        val icon = ImageView(context)
        cell.addView(icon, LinearLayout.LayoutParams(ui.dp(D.TILE_ICON), ui.dp(D.TILE_ICON)))
        val label = ui.singleLine(ui.label("", D.CAPTION, bold = true))
        label.gravity = Gravity.CENTER
        cell.addView(label, ui.lp(Ui.MATCH, top = D.GAP))
        ui.action(cell) { (cell.tag as? AppEntry)?.let { VisionSession.launchApp(it) } }
        Touch.lively(cell, hover = 1.1f)
        return cell
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        val cellHeight = ui.dp(D.TILE_ICON + 26)
        columns = (width / ui.dp(118)).coerceIn(2, 7)
        rows = ((height + ui.dp(D.INSET)) / (cellHeight + ui.dp(D.INSET))).coerceIn(1, 4)
        val cell = MeasureSpec.makeMeasureSpec(minOf(width / columns, ui.dp(128)) - ui.dp(D.TINY), MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(cell, MeasureSpec.makeMeasureSpec(cellHeight, MeasureSpec.EXACTLY))
        onPages?.invoke(pages)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val width = r - l
        val height = b - t
        val perPage = columns * rows
        val cellHeight = ui.dp(D.TILE_ICON + 26)
        val stepX = minOf(width / columns, ui.dp(128))
        val used = minOf(rows, ceil(minOf(apps.size, perPage) / columns.toDouble()).toInt().coerceAtLeast(1))
        val spare = height - used * cellHeight
        val gapY = if (used > 1) minOf(spare / (used - 1), ui.dp(D.SECTION)) else 0
        val top = (height - used * cellHeight - gapY * (used - 1)) / 2
        val left = (width - stepX * columns) / 2
        for (i in 0 until childCount) {
            val view = getChildAt(i)
            val page = i / perPage
            val inPage = i % perPage
            val x = page * width + left + (inPage % columns) * stepX + (stepX - view.measuredWidth) / 2
            val y = top + (inPage / columns) * (cellHeight + gapY)
            view.layout(x, y, x + view.measuredWidth, y + view.measuredHeight)
        }
        if (changed) scrollTo(0, 0)
        fade()
    }

    /** Icons grow pale towards the edges instead of being cut off there. */
    private fun fade() {
        if (width == 0) return
        val zone = ui.dp(64).toFloat()
        for (i in 0 until childCount) {
            val view = getChildAt(i)
            val left = view.left - scrollX
            val right = width - (view.right - scrollX)
            val alpha = (minOf(left, right) / zone + 1f).coerceIn(0f, 1f)
            if (view.alpha != alpha) view.alpha = alpha
        }
        onScrolled?.invoke(scrollX / width.toFloat())
    }

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        fade()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                val moving = !scroller.isFinished
                scroller.abortAnimation()
                if (moving) startDrag() else dragging = false
            }
            MotionEvent.ACTION_MOVE ->
                if (!dragging && maxOf(abs(event.x - downX), abs(event.y - downY)) > slop && pages > 1) startDrag()
        }
        return dragging
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (pages < 2) return false
        val velocity = tracker ?: VelocityTracker.obtain().also { tracker = it }
        velocity.addMovement(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && maxOf(abs(event.x - downX), abs(event.y - downY)) > slop) startDrag()
                if (dragging) {
                    // A vertical swipe turns pages just as well: that is what a wheel or two
                    // fingers on the touchpad send.
                    val across = downX - event.x
                    val along = downY - event.y
                    val wanted = dragStart + if (abs(along) > abs(across)) along else across
                    val limit = ((pages - 1) * width).toFloat()
                    val held = wanted.coerceIn(0f, limit)
                    scrollTo((held + (wanted - held) * 0.35f).roundToInt(), 0)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                velocity.computeCurrentVelocity(1000)
                val sideways = abs(event.x - downX) >= abs(event.y - downY)
                val speed = if (sideways) -velocity.xVelocity else -velocity.yVelocity
                if (dragging) settle(speed) else if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                dragging = false
                tracker?.recycle()
                tracker = null
            }
        }
        return true
    }

    private fun startDrag() {
        dragging = true
        dragStart = scrollX.toFloat()
    }

    override fun performClick(): Boolean {
        // Between the icons: the same as a click beside them.
        (parent?.parent?.parent as? View)?.performClick()
        return super.performClick()
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_SCROLL || pages < 2) return super.onGenericMotionEvent(event)
        val turn = event.getAxisValue(MotionEvent.AXIS_HSCROLL) - event.getAxisValue(MotionEvent.AXIS_VSCROLL)
        if (turn != 0f && scroller.isFinished) settle(if (turn > 0) 2000f else -2000f)
        return true
    }

    private fun settle(speed: Float) {
        val at = scrollX / width.toFloat()
        val page = when {
            speed > ui.dp(300) -> ceil(at.toDouble()).toInt()
            speed < -ui.dp(300) -> kotlin.math.floor(at.toDouble()).toInt()
            else -> at.roundToInt()
        }.let { if (abs(speed) > ui.dp(300) && it.toFloat() == at) it + if (speed > 0) 1 else -1 else it }.coerceIn(0, pages - 1)
        scroller.startScroll(scrollX, 0, page * width - scrollX, 0, 520)
        postInvalidateOnAnimation()
    }

    override fun computeScroll() {
        if (scroller.computeScrollOffset()) {
            scrollTo(scroller.currX, 0)
            postInvalidateOnAnimation()
        }
    }
}
