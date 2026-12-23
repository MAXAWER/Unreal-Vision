package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.GestureVelocity
import com.unrealvision.core.motion.Spring
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppEntry
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Motion
import com.unrealvision.ui.Toggle
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Words in the air stay legible before a bright sky: it is darkened a little around the letters. */
internal fun TextView.standOut(ui: Ui) = setShadowLayer(ui.dp(3f).toFloat(), 0f, ui.dp(1f).toFloat(), 0xB3000000.toInt())

/** App icons in pages of a few rows. They are swiped sideways, go on as they were let go and settle on a page. */
@SuppressLint("ViewConstructor")
class AppPager(context: Context, private val ui: Ui, private val open: (AppEntry) -> Unit) : ViewGroup(context), Motion.Moving {
    /** Told how many pages there are and which one, or what between two, is in view. */
    var onTurned: ((Int, Float) -> Unit)? = null

    private var apps: List<AppEntry> = emptyList()

    /** Cells of apps that are not among those found just now. */
    private val spare = ArrayList<LinearLayout>()
    private var columns = 6
    private var rows = 3
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val speed = GestureVelocity()
    private val place = Spring(0.0)
    private var page = 0
    private var downX = 0f
    private var downY = 0f
    private var dragStart = 0f
    private var dragging = false

    private val pages: Int get() = ceil(apps.size / (columns * rows).toDouble()).toInt().coerceAtLeast(1)

    /** The first app is marked: Enter opens it. */
    var firstMarked = false
        set(value) {
            if (field == value) return
            field = value
            mark()
        }

    init {
        clipToPadding = false
        clipChildren = false
    }

    fun setApps(next: List<AppEntry>) {
        if (next == apps && childCount == next.size) return
        apps = next
        while (childCount > next.size) {
            spare += getChildAt(childCount - 1) as LinearLayout
            removeViewAt(childCount - 1)
        }
        for (index in next.indices) {
            val cell = (getChildAt(index) as? LinearLayout) ?: (spare.removeLastOrNull() ?: cell()).also { addView(it) }
            val entry = next[index]
            if (cell.tag === entry) continue
            cell.tag = entry
            cell.contentDescription = entry.label
            (cell.getChildAt(0) as ImageView).setImageBitmap(entry.icon)
            (cell.getChildAt(1) as TextView).text = entry.label
        }
        mark()
        jump(0)
        requestLayout()
    }

    private fun mark() {
        for (i in 0 until childCount) {
            val on = firstMarked && i == 0
            val cell = getChildAt(i)
            if (cell.isSelected == on && cell.background != null) continue
            cell.isSelected = on
            cell.background = ui.rounded(if (on) ui.p.FILL else 0, D.PLATE)
        }
    }

    private fun cell(): LinearLayout {
        val cell = ui.column()
        cell.gravity = Gravity.CENTER_HORIZONTAL
        ui.pad(cell, 0, AIR)
        cell.addView(ImageView(context), LinearLayout.LayoutParams(ui.dp(D.TILE_ICON), ui.dp(D.TILE_ICON)))
        val name = ui.singleLine(ui.label("", D.SMALL, bold = true))
        name.gravity = Gravity.CENTER
        name.standOut(ui)
        cell.addView(name, ui.lp(Ui.MATCH, top = D.GAP))
        ui.action(cell) { (cell.tag as? AppEntry)?.let(open) }
        Touch.lively(cell, hover = 1.1f)
        return cell
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        val high = ui.dp(CELL)
        columns = (width / ui.dp(118)).coerceIn(2, 7)
        rows = ((height + ui.dp(LEAST)) / (high + ui.dp(LEAST))).coerceIn(1, 4)
        val cell = MeasureSpec.makeMeasureSpec(minOf(width / columns, ui.dp(WIDEST)) - ui.dp(D.TINY), MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(cell, MeasureSpec.makeMeasureSpec(high, MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val width = r - l
        val height = b - t
        val perPage = columns * rows
        val high = ui.dp(CELL)
        val stepX = minOf(width / columns, ui.dp(WIDEST))
        val spare = height - rows * high
        val gapY = if (rows > 1) (spare / (rows - 1)).coerceIn(0, ui.dp(D.SPACE)) else 0
        // A few found apps stand in the middle, under what was typed.
        val left = (width - stepX * minOf(columns, childCount)) / 2
        for (i in 0 until childCount) {
            val view = getChildAt(i)
            val inPage = i % perPage
            val x = i / perPage * width + left + (inPage % columns) * stepX + (stepX - view.measuredWidth) / 2
            val y = (inPage / columns) * (high + gapY)
            view.layout(x, y, x + view.measuredWidth, y + view.measuredHeight)
        }
        if (changed) jump(page) else fade()
    }

    // ------------------------------------------------------------ turning pages

    fun turnTo(next: Int) {
        page = next.coerceIn(0, pages - 1)
        Motion.start(this)
    }

    private fun jump(to: Int) {
        page = to.coerceIn(0, pages - 1)
        place.snap(page * width.toDouble())
        scrollTo(place.value.toInt(), 0)
        fade()
    }

    override fun step(dt: Double): Boolean {
        if (dragging) return false
        val target = page * width.toDouble()
        place.step(target, dt, Feel.PLACE.response, 1.0)
        val rests = Motion.still || !isAttachedToWindow || place.rests(target, 0.5)
        if (rests) place.snap(target)
        scrollTo(place.value.roundToInt(), 0)
        fade()
        return !rests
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
        onTurned?.invoke(pages, scrollX / width.toFloat())
    }

    private fun startDrag() {
        dragging = true
        dragStart = scrollX.toFloat()
        speed.reset()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                // Caught while it moves, it is held at once.
                if (abs(place.value - page * width) > slop) startDrag() else dragging = false
            }
            MotionEvent.ACTION_MOVE ->
                if (!dragging && pages > 1 && maxOf(abs(event.x - downX), abs(event.y - downY)) > slop) startDrag()
        }
        return dragging
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (pages < 2) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && maxOf(abs(event.x - downX), abs(event.y - downY)) > slop) startDrag()
                if (dragging) drag(event)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging) {
                    dragging = false
                    letGo(speed.velocity(SystemClock.uptimeMillis()))
                } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                    performClick()
                }
            }
        }
        return true
    }

    private fun drag(event: MotionEvent) {
        // A vertical swipe turns pages just as well: that is what two fingers on the touchpad send.
        val across = downX - event.x
        val along = downY - event.y
        val wanted = dragStart + if (abs(along) > abs(across)) along else across
        val held = wanted.coerceIn(0f, ((pages - 1) * width).toFloat())
        val at = held + GestureVelocity.rubber((wanted - held).toDouble(), width * GIVE)
        speed.add(SystemClock.uptimeMillis(), wanted.toDouble())
        place.snap(at)
        scrollTo(at.roundToInt(), 0)
        fade()
    }

    /** Goes on at [velocity] to the page it is heading for, one further at the most. */
    private fun letGo(velocity: Double) {
        place.velocity = velocity
        val aim = ((place.value + GestureVelocity.glide(velocity)) / width.coerceAtLeast(1)).roundToInt()
        turnTo(aim.coerceIn((dragStart / width).roundToInt() - 1, (dragStart / width).roundToInt() + 1))
    }

    override fun performClick(): Boolean {
        // Between the icons: the same as a click beside them.
        VisionSession.desktop.showHome(false)
        return super.performClick()
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_SCROLL || pages < 2) return super.onGenericMotionEvent(event)
        val turn = event.getAxisValue(MotionEvent.AXIS_HSCROLL) - event.getAxisValue(MotionEvent.AXIS_VSCROLL)
        // One turn of the wheel is one page, however many notches it has.
        if (turn != 0f && abs(place.value - page * width) < width * NEARLY) turnTo(page + if (turn > 0) 1 else -1)
        return true
    }

    private companion object {
        /** Above and below what is in a cell, and all of it: the icon, its name and the space between. */
        const val AIR = 6
        const val CELL = 103
        const val WIDEST = 128
        const val LEAST = 2

        /** How far, in widths, it gives when pulled beyond the last page. */
        const val GIVE = 0.3
        const val NEARLY = 0.2
    }
}

/** The dots under the pages; a click on one goes there, one beside them to the next page on that side. */
@SuppressLint("ViewConstructor")
class PageStrip(context: Context, private val ui: Ui, private val turn: (Int) -> Unit) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pages = 1
    private var place = 0f

    init {
        ui.action(this) {}
        minimumWidth = 0
        minimumHeight = 0
        isClickable = false
    }

    fun show(pages: Int, place: Float) {
        if (pages == this.pages && place == this.place) return
        this.pages = pages
        this.place = place
        contentDescription = "Страница ${place.roundToInt() + 1} из $pages"
        isClickable = pages > 1
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (pages < 2) return
        val step = ui.dp(STEP).toFloat()
        val r = ui.dp(3.5f).toFloat()
        val left = (width - step * (pages - 1)) / 2
        // It reaches up to the names of the last row, so as to be hit more easily; the dots keep away from them.
        val y = height - ui.dp(LOW).toFloat()
        for (i in 0 until pages) {
            // The one in view is drawn out; on the way the length wanders to the next.
            val near = (1f - abs(place - i)).coerceIn(0f, 1f)
            val x = left + step * i
            paint.color = Toggle.blend(ui.p.TEXT_FAINT, ui.p.TEXT, near)
            canvas.drawRoundRect(x - r - r * near, y - r, x + r + r * near, y + r, r, r, paint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (pages < 2) return false
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val step = ui.dp(STEP).toFloat()
            val at = (event.x - (width - step * (pages - 1)) / 2) / step
            val now = place.roundToInt()
            val meant = at.roundToInt()
            turn((if (meant in 0 until pages && meant != now) meant else if (at > now) now + 1 else now - 1).coerceIn(0, pages - 1))
        }
        return true
    }

    private companion object {
        const val STEP = 18
        const val LOW = 18
    }
}
