package com.unrealvision.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unrealvision.Prefs
import com.unrealvision.R
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.Spring
import com.unrealvision.ui.settings.Rows
import com.unrealvision.ui.settings.Settings
import com.unrealvision.ui.settings.SettingsHost
import com.unrealvision.ui.settings.SettingsPage
import com.unrealvision.ui.settings.SettingsResults
import com.unrealvision.ui.Design as D

/**
 * The settings on the glasses, inside Home's panel: the topics and the search at the left, the page
 * at the right. What the pages show is in ui/settings and the same on the phone.
 */
@SuppressLint("ViewConstructor")
class SettingsPanel(context: Context, private val ui: Ui, private val prefs: Prefs) : FrameLayout(context), SettingsHost {
    /** A page that is open; one that leads to another stays below it as it was. */
    private class Opened(val page: SettingsPage?, val view: View, val refresh: () -> Unit)

    private val path = ArrayList<Opened>()
    private val topics = Topics(ui) { choose(it) }
    private val search = SearchField(ui, "Найти") { query ->
        if (query.isBlank()) endSearch() else find(query)
    }
    private val found = SettingsResults(ui, this)
    private val back = ui.icon(R.drawable.uv_back, "Назад") { back() }
    private val title = ui.singleLine(ui.label("", ui.titleSize, bold = true))
    private val pages = Turning(context, ui)
    private val listener: () -> Unit = { refresh() }

    /** Some of what is shown changes without a word: what is connected, how the head is followed. */
    private val look = object : Runnable {
        override fun run() {
            refresh()
            postDelayed(this, LOOK_MS)
        }
    }

    init {
        val left = ui.column()
        left.clipChildren = false
        left.addView(search, ui.lp(Ui.MATCH, bottom = D.INSET))
        left.addView(topics, ui.lp(Ui.MATCH))
        addView(left, LayoutParams(ui.dp(NAV), Ui.WRAP))

        val right = ui.column()
        right.clipChildren = false
        val head = ui.row()
        head.minimumHeight = ui.dp(ui.target)
        head.addView(back, ui.lp(ui.target, ui.target, right = D.GAP))
        head.addView(title, ui.lp(0, Ui.WRAP, 1f, left = D.TINY))
        right.addView(head, ui.lp(Ui.MATCH, bottom = D.INSET))
        right.addView(pages, ui.lp(Ui.MATCH, 0, 1f))
        addView(right, LayoutParams(Ui.MATCH, Ui.MATCH).also { it.leftMargin = ui.dp(NAV + D.SECTION) })
        choose(last)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        prefs.addListener(listener)
    }

    override fun onDetachedFromWindow() {
        prefs.removeListener(listener)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        removeCallbacks(look)
        if (isVisible) look.run()
    }

    fun refresh() {
        if (!isShown) return
        path.lastOrNull()?.refresh?.invoke()
    }

    /** Leaves the page for the one that led to it. False when there is nothing to leave. */
    fun back(): Boolean {
        if (path.size < 2) {
            if (search.text.isEmpty()) return false
            search.text = ""
            return true
        }
        path.removeAt(path.size - 1)
        show(-1)
        return true
    }

    override fun open(page: SettingsPage) {
        path += opened(page)
        show(1)
    }

    /** Opens a topic, which is a new beginning. */
    private fun choose(page: SettingsPage) {
        val down = page.ordinal > last.ordinal
        last = page
        if (search.text.isNotEmpty()) search.text = ""
        if (path.size == 1 && path[0].page == page) return
        path.clear()
        path += opened(page)
        show(if (down) 1 else -1)
    }

    private fun find(query: String) {
        found.find(query)
        if (path.size == 1 && path[0].page == null) {
            pages.top()
            return
        }
        path.clear()
        path += Opened(null, scrolling(found.view), found::refresh)
        show(0)
    }

    private fun endSearch() {
        if (path.none { it.page == null }) return
        path.clear()
        path += opened(last)
        show(0)
    }

    private fun opened(page: SettingsPage): Opened {
        if (page == SettingsPage.SCREENS) {
            val screens = ScreensPanel(context, ui, titled = false)
            return Opened(page, screens, screens::refresh)
        }
        val form = Form(ui)
        Settings.build(page, Rows(ui, form, this))
        return Opened(page, scrolling(form.column), form::refresh)
    }

    private fun scrolling(content: View): View = ScrollView(context).also {
        (content.parent as? ViewGroup)?.removeView(content)
        it.isVerticalScrollBarEnabled = false
        it.isVerticalFadingEdgeEnabled = true
        it.setFadingEdgeLength(ui.dp(D.SECTION))
        it.overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        content.setPadding(0, 0, 0, ui.dp(D.GUTTER))
        it.addView(content, LayoutParams(Ui.MATCH, Ui.WRAP))
    }

    /** Brings the end of [path] to the front, from the right (1), from the left (-1) or from where it is (0). */
    private fun show(from: Int) {
        val now = path.last()
        title.text = now.page?.title ?: "Найдено"
        back.visibility = if (path.size > 1) View.VISIBLE else View.GONE
        topics.mark(now.page?.let { path[0].page })
        pages.turn(now.view, from)
        now.refresh()
    }

    private companion object {
        const val NAV = 214
        const val LOOK_MS = 1000L

        /** The topic last open, kept while the panel itself is made again. */
        var last = SettingsPage.VIEW
    }
}

/** The topics, one below the other; the patch behind the open one slides to the next. */
@SuppressLint("ViewConstructor")
private class Topics(private val ui: Ui, open: (SettingsPage) -> Unit) : LinearLayout(ui.context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var place = 0f
    private val glide = Glide(this) {
        place = it
        invalidate()
    }
    private var there = false

    init {
        orientation = VERTICAL
        setWillNotDraw(false)
        for (page in SettingsPage.topics) {
            val row = ui.row()
            ui.pad(row, D.GAP, 0)
            row.addView(ui.emblem(page.icon), ui.lp(D.ICON_SMALL, D.ICON_SMALL))
            row.addView(ui.singleLine(ui.label(page.title, ui.rowSize)), ui.lp(0, Ui.WRAP, 1f, left = D.INSET))
            row.contentDescription = page.title
            row.background = ui.pressable(0, ui.p.FILL, D.PLATE)
            ui.action(row) { open(page) }
            addView(row, ui.lp(Ui.MATCH, ui.target, top = if (childCount == 0) 0 else D.TINY))
        }
    }

    fun mark(page: SettingsPage?) {
        val index = SettingsPage.topics.indexOf(page)
        for (i in 0 until childCount) getChildAt(i).isSelected = i == index
        val before = there
        there = index >= 0
        if (there) glide.to(index.toFloat(), jump = !before || !isShown) else invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val row = getChildAt(0) ?: return
        if (!there) return
        val top = place * (row.height + ui.dp(D.TINY))
        val r = ui.dp(D.PLATE).toFloat()
        paint.color = ui.p.FILL_PRESSED
        canvas.drawRoundRect(0f, top, width.toFloat(), top + row.height, r, r, paint)
    }
}

/** Shows one page; the next one comes a little from the side while the last one fades. */
@SuppressLint("ViewConstructor")
private class Turning(context: Context, private val ui: Ui) : FrameLayout(context), Motion.Moving {
    private val spring = Spring(1.0)
    private var side = 0
    private var now: View? = null
    private var gone: View? = null

    fun turn(next: View, from: Int) {
        if (next === now) return
        gone?.let { removeView(it) }
        gone = now
        now = next
        side = from
        (next.parent as? ViewGroup)?.removeView(next)
        addView(next, LayoutParams(Ui.MATCH, Ui.MATCH))
        if (Motion.still || !isShown || !isLaidOut) {
            rest()
        } else {
            spring.snap(0.0)
            Motion.start(this)
            place()
        }
    }

    /** Back to the first line. */
    fun top() {
        (now as? ScrollView)?.scrollTo(0, 0)
    }

    override fun step(dt: Double): Boolean {
        spring.step(1.0, dt, Feel.PLACE.response, 0.95)
        if (spring.rests(1.0, 0.002) || !isAttachedToWindow) {
            rest()
            return false
        }
        place()
        return true
    }

    private fun rest() {
        spring.snap(1.0)
        gone?.let { removeView(it) }
        gone = null
        place()
    }

    private fun place() {
        val done = spring.value.toFloat()
        val way = ui.dp(WAY) * side
        now?.let {
            it.alpha = ((done - 0.25f) / 0.6f).coerceIn(0f, 1f)
            it.translationX = way * (1 - done)
        }
        gone?.let {
            it.alpha = (1 - done / 0.35f).coerceIn(0f, 1f)
            it.translationX = -way * done
        }
    }

    private companion object {
        const val WAY = 36
    }
}
