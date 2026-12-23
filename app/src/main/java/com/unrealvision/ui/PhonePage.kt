package com.unrealvision.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.annotation.RequiresApi
import com.unrealvision.R
import com.unrealvision.Scenery
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.Spring
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import kotlin.math.abs

/**
 * A page of the phone. Its large title scrolls away with the rest and comes back small, in a
 * capsule of glass that floats over the page together with the round buttons beside it. What the
 * page shows goes into [column]; [leave] makes a way back at its left. The first page of all has
 * none, and its title stands in one line with the buttons.
 */
@SuppressLint("ViewConstructor")
class PhonePage private constructor(
    private val ui: Ui, title: String, private val leave: (() -> Unit)?, private val scroll: ScrollView,
) : GlassFrame(ui.context, scroll, ui.p === Palette.day, ui.density) {
    constructor(ui: Ui, title: String, leave: (() -> Unit)? = null) : this(ui, title, leave, ScrollView(ui.context))

    val column: LinearLayout = ui.column()
    private val large = ui.label(title, D.TITLE, bold = true)
    private val small = ui.singleLine(ui.label(title, D.BODY, bold = true))
    private val head = FrameLayout(ui.context)
    private val actions = ui.row()
    private val shown = Appear(small)

    /** Not to be touched: on its way out. */
    var leaving = false

    init {
        ground = Ambient(ui.p === Palette.day, VisionSession.prefs.scenery)
        scroll.isVerticalScrollBarEnabled = false
        scroll.isVerticalFadingEdgeEnabled = true
        scroll.overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        scroll.clipChildren = false
        column.clipChildren = false
        column.addView(large, ui.lp(Ui.MATCH, left = D.TINY, bottom = D.SPACE))
        if (leave == null) {
            large.gravity = Gravity.CENTER_VERTICAL
            large.minimumHeight = ui.dp(ROUND)
        }
        scroll.addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        scroll.setOnScrollChangeListener { _, _, y, _, _ -> shown.on(y > large.bottom - column.paddingTop + ui.dp(D.GAP)) }

        small.gravity = Gravity.CENTER
        small.background = ui.floating(D.CAPSULE)
        ui.pad(small, D.GUTTER, 0)
        head.clipChildren = false
        if (leave != null) {
            head.addView(round(R.drawable.uv_back, "Назад", leave), LayoutParams(ui.dp(ROUND), ui.dp(ROUND), Gravity.START))
        }
        head.addView(small, LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(ROUND), Gravity.CENTER_HORIZONTAL))
        head.addView(actions, LayoutParams(LayoutParams.WRAP_CONTENT, ui.dp(ROUND), Gravity.END))
        float(head, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        setOnApplyWindowInsetsListener { _, insets ->
            settle(insets)
            insets
        }
    }

    /** The light the page lies on, after the user has chosen other surroundings while it was not in front. */
    fun light(scenery: Scenery) {
        val day = ui.p === Palette.day
        ground = Ambient(day, scenery).also { it.setBounds(0, 0, width, height) }
        background = Ambient(day, scenery)
    }

    /** A round button of glass at the right end of the head. */
    fun action(icon: Int, title: String, run: () -> Unit): ImageButton = round(icon, title, run).also {
        actions.addView(it, ui.lp(ROUND, ROUND, left = D.GAP))
    }

    private fun round(icon: Int, title: String, run: () -> Unit) = ui.icon(icon, title, run = run).also {
        it.background = ui.floating(D.CAPSULE)
        it.setImageDrawable(ui.glyph(icon, ui.p.TEXT, 22))
    }

    private var topInset = 0
    private var bottomInset = 0
    private var sideInset = 0

    private fun settle(insets: WindowInsets) {
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
        topInset = bars.top
        bottomInset = bars.bottom
        sideInset = maxOf(bars.left, bars.right)
        place(width)
    }

    /** The page reaches behind the system's bars; what is on it keeps clear of them. */
    private fun place(width: Int) {
        val side = maxOf(sideInset + ui.dp(D.GUTTER), (width - ui.dp(D.READING)) / 2)
        val top = topInset + ui.dp(if (leave == null) D.GAP else ROUND + D.INSET + D.SPACE)
        val bottom = bottomInset + ui.dp(D.END)
        if (column.paddingLeft != side || column.paddingTop != top || column.paddingBottom != bottom) column.setPadding(side, top, side, bottom)
        scroll.setFadingEdgeLength(topInset + ui.dp(D.GAP))
        val edge = maxOf(sideInset + ui.dp(D.SPACE), side - ui.dp(D.TINY))
        head.setPadding(edge, topInset + ui.dp(D.GAP), edge, 0)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        ground?.setBounds(0, 0, w, h)
        // Changing paddings while being laid out would be too late for this pass.
        if (w != oldw) post { place(w) }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean = !leaving && super.dispatchTouchEvent(event)

    private companion object {
        const val ROUND = 48
    }
}

/** Lets a view come and go on a spring: it grows out of the middle and is not there for touches while gone. */
class Appear(private val view: View) : Motion.Moving {
    private val spring = Spring(0.0)
    private var target = 0.0

    init {
        apply()
    }

    fun on(there: Boolean) {
        val next = if (there) 1.0 else 0.0
        if (next == target) return
        target = next
        if (Motion.still || !view.isAttachedToWindow) {
            spring.snap(target)
            apply()
        } else {
            Motion.start(this)
        }
    }

    override fun step(dt: Double): Boolean {
        spring.step(target, dt, Feel.HOVER.response, Feel.HOVER.damping)
        val rests = spring.rests(target, 0.002) || !view.isAttachedToWindow
        if (rests) spring.snap(target)
        apply()
        return !rests
    }

    private fun apply() {
        val now = spring.value.toFloat()
        view.alpha = now.coerceIn(0f, 1f)
        view.scaleX = 0.86f + 0.14f * now
        view.scaleY = 0.86f + 0.14f * now
        view.visibility = if (now > 0.01f) View.VISIBLE else View.INVISIBLE
    }
}

/**
 * The pages of one activity, lying on the same soft light: the next one comes in from the right, and
 * the back gesture leads it out again under the finger.
 */
@SuppressLint("ViewConstructor")
class PageStack(private val ui: Ui) : FrameLayout(ui.context), Motion.Moving {
    private val pages = ArrayList<PhonePage>()

    /** The page in view, counted from the first: between two of them while one glides over the other. */
    private val place = Spring(0.0)
    private var target = 0.0

    /** Told whenever another page is in front. */
    var onTurned: ((PhonePage) -> Unit)? = null

    val top: PhonePage? get() = pages.lastOrNull { !it.leaving }

    init {
        background = Ambient(ui.p === Palette.day, VisionSession.prefs.scenery)
        clipChildren = false
    }

    /** Lays [page] on top of the others. */
    fun push(page: PhonePage, animate: Boolean = true) {
        for (gone in pages.filter { it.leaving }) drop(gone)
        pages += page
        addView(page, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        rootWindowInsets?.let { page.dispatchApplyWindowInsets(it) }
        turn(pages.size - 1, animate && pages.size > 1)
    }

    /** Takes the uppermost page away; false when it is the last one. */
    fun pop(): Boolean {
        val staying = pages.count { !it.leaving }
        if (staying < 2) return false
        pages[staying - 1].leaving = true
        turn(staying - 2, animate = true)
        return true
    }

    private fun turn(index: Int, animate: Boolean) {
        target = index.toDouble()
        if (!animate || Motion.still || !isAttachedToWindow) {
            place.snap(target)
            rest()
        } else {
            Motion.start(this)
        }
        pages.getOrNull(index)?.let { onTurned?.invoke(it) }
        apply()
    }

    override fun step(dt: Double): Boolean {
        place.step(target, dt, Feel.PLACE.response, 0.95)
        val rests = place.rests(target, 0.001) || !isAttachedToWindow
        if (rests) {
            place.snap(target)
            rest()
        }
        apply()
        return !rests
    }

    private fun rest() {
        for (gone in pages.filter { it.leaving }) drop(gone)
    }

    private fun drop(page: PhonePage) {
        pages.remove(page)
        removeView(page)
    }

    private fun apply() {
        val shift = width * SHIFT
        pages.forEachIndexed { index, page ->
            val off = (index - place.value).toFloat()
            page.translationX = shift * off
            // The one that goes is gone before the one that comes is there: they are see-through.
            page.alpha = (1f - abs(off) * 2.2f).coerceIn(0f, 1f)
            page.visibility = if (page.alpha > 0f) VISIBLE else INVISIBLE
        }
    }

    // ------------------------------------------------------------ the back gesture

    private fun hold(progress: Float) {
        val top = pages.count { !it.leaving } - 1
        if (top < 1) return
        place.snap(top - progress.coerceIn(0f, 1f) * HELD.toDouble())
        apply()
    }

    private fun letGo() {
        target = (pages.count { !it.leaving } - 1).coerceAtLeast(0).toDouble()
        Motion.start(this)
    }

    /** Makes the phone's back gesture turn the pages, and [leave] the activity from the first one. */
    fun followBack(activity: Activity, leave: () -> Unit) {
        fun back() {
            if (!pop()) leave()
        }
        if (Build.VERSION.SDK_INT >= 34) {
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, Led { back() })
        } else if (Build.VERSION.SDK_INT >= 33) {
            activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, OnBackInvokedCallback { back() })
        }
    }

    @RequiresApi(34)
    private inner class Led(private val back: () -> Unit) : OnBackAnimationCallback {
        override fun onBackProgressed(event: BackEvent) = hold(event.progress)

        override fun onBackCancelled() = letGo()

        override fun onBackInvoked() = back()
    }

    private companion object {
        /** How far apart two pages lie, as part of the width. */
        const val SHIFT = 0.24f

        /** How far the gesture alone takes a page out. */
        const val HELD = 0.4f
    }
}

/** Shows [content] behind the system's bars, whose symbols are dark by day and light by night. */
fun Ui.spread(activity: Activity, content: View) {
    val window = activity.window
    window.setDecorFitsSystemWindows(false)
    val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
    if (content.background == null) content.background = Ambient(p === Palette.day, VisionSession.prefs.scenery)
    activity.setContentView(content)
    window.insetsController?.setSystemBarsAppearance(if (p === Palette.day) mask else 0, mask)
    content.requestApplyInsets()
}
