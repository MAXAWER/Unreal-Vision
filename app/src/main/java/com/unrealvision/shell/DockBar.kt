package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.os.BatteryManager
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.unrealvision.R
import com.unrealvision.scene.VdWindow
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.DockWave
import com.unrealvision.ui.Glide
import com.unrealvision.ui.Toggle
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The dock of the spatial desktop: Home, the apps kept there and those that are open (with a dot),
 * and at its end the time and charge, which open the control centre.
 */
@SuppressLint("ViewConstructor")
class DockBar(context: Context, private val ui: Ui) : FrameLayout(context) {
    private val bar = ui.row()
    private val apps = ui.row()
    private val home = ui.icon(R.drawable.uv_home, "Домой") { VisionSession.goHome() }
    private val overview = ui.icon(R.drawable.uv_tasks, "Все окна") { VisionSession.desktop.toggleOverview() }
    private val clock = ui.label("", D.BODY, bold = true)
    private val battery = ImageView(context)
    private val status = ui.row()
    private val tip = ui.label("", D.SMALL, bold = true)
    private val time = SimpleDateFormat("H:mm", Locale.getDefault())
    private val items = HashMap<Any, DockItem>()
    private val rule = rule()
    private var tipFor: View? = null
    private val wave = DockWave { ui.dp(CELL).toDouble() }
    private val tick = object : Runnable {
        override fun run() {
            refreshStatus()
            postDelayed(this, 10_000L)
        }
    }

    init {
        ui.pad(bar, D.DENSE)
        bar.background = ui.glass(D.CAPSULE)
        bar.isClickable = true
        bar.addView(home, ui.lp(CELL, CELL))
        bar.addView(overview, ui.lp(CELL, CELL, left = D.DENSE))
        bar.addView(rule, ui.lp(D.HAIR_DP, D.INDENT, left = D.INSET, right = D.GAP))
        bar.addView(apps, ui.lp(Ui.WRAP))
        bar.addView(rule(), ui.lp(D.HAIR_DP, D.INDENT, left = D.GAP, right = D.GAP))

        status.gravity = Gravity.CENTER
        ui.pad(status, D.SPACE, 0)
        clock.typeface = D.digits
        status.addView(clock)
        status.addView(battery, ui.lp(left = D.GAP))
        status.background = ui.pressable(0, ui.p.FILL_PRESSED, D.CAPSULE)
        status.contentDescription = "Пункт управления"
        ui.action(status) { VisionSession.desktop.toggleControls() }
        Touch.lively(status, hover = 1.03f)
        bar.addView(status, ui.lp(Ui.WRAP, CELL))

        // The name of what the pointer is on: above the bar and outside of this view, so that it
        // takes no room from the windows.
        tip.background = ui.glass(D.CAPSULE)
        ui.pad(tip, D.OFFSET, D.GAP)
        tip.alpha = 0f
        addView(tip, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.START))
        addView(bar, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER_HORIZONTAL))
        clipChildren = false
        clipToPadding = false
        for (group in arrayOf(bar, apps)) {
            group.clipChildren = false
            group.clipToPadding = false
        }
        refreshStatus()
    }

    private fun rule() = View(context).also { it.setBackgroundColor(ui.p.GRID) }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        removeCallbacks(tick)
        tick.run()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    private fun refreshStatus() {
        clock.text = time.format(Date())
        val state = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = state?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val charging = (state?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val icon = when {
            charging -> R.drawable.uv_battery_charge
            level in 0..20 -> R.drawable.uv_battery_low
            level in 21..65 -> R.drawable.uv_battery_mid
            else -> R.drawable.uv_battery
        }
        battery.setImageDrawable(ui.glyph(icon, if (level in 0..20 && !charging) ui.p.DANGER else ui.p.TEXT, 24))
        battery.contentDescription = if (level >= 0) "Заряд $level%" else null
    }

    /**
     * Brings the row of apps in line with [windows] and the kept apps. An app that is kept stays at
     * its place whether it is open or not; the others follow in the order they were opened.
     */
    fun sync(windows: List<VdWindow>, focused: VdWindow?, homeShown: Boolean) {
        val open = windows.filter { it.remote || it.packageName != null }
        val (names, others) = VisionSession.desktop.dock
        if (home.isSelected != homeShown || home.background == null) {
            home.isSelected = homeShown
            home.background = ui.pressable(if (homeShown) ui.p.FILL_PRESSED else ui.p.FILL, ui.p.FILL_PRESSED, D.CAPSULE)
        }
        overview.alpha = if (open.size > 1) 1f else 0.35f
        overview.isEnabled = open.size > 1

        val kept = names.mapNotNull { AppRepository.find(it) }
        // Where there is no room for all it shows the ones opened last; the rest is among all the windows.
        val places = ((VisionSession.windows.displaySize.width / ui.density).toInt() - BESIDE) / CELL
        val rest = others.takeLast((places - kept.size).coerceAtLeast(1))
        val row = ArrayList<DockItem>()
        for (entry in kept) {
            val window = open.firstOrNull { it.packageName == entry.packageName }
            row += item(entry.packageName).also {
                it.show(entry.label, entry.icon, R.drawable.uv_window, window, window != null && window === focused && !homeShown) {
                    if (window != null) VisionSession.desktop.toggle(window) else VisionSession.launchApp(entry)
                }
            }
        }
        for (window in rest) {
            val icon = window.packageName?.let { AppRepository.find(it)?.icon }
            row += item(window.key).also {
                it.show(window.title.ifEmpty { "Окно" }, icon, if (window.remote) R.drawable.uv_computer else R.drawable.uv_window, window, window === focused && !homeShown) {
                    VisionSession.desktop.toggle(window)
                }
            }
        }
        arrange(row)
    }

    private fun item(key: Any) = items.getOrPut(key) { DockItem(context, ui) }

    /** Puts [row] on the bar without touching what is there already: a press goes on over it. */
    private fun arrange(row: List<DockItem>) {
        if (row.size == apps.childCount && row.indices.all { apps.getChildAt(it) === row[it] }) return
        items.values.retainAll(row.toSet())
        for (i in apps.childCount - 1 downTo 0) if (apps.getChildAt(i) !in row) apps.removeViewAt(i)
        row.forEachIndexed { index, item ->
            if (apps.getChildAt(index) !== item) {
                apps.removeView(item)
                apps.addView(item, index, ui.lp(CELL, CELL))
            }
        }
        wave.arrange(row)
        apps.show(row.isNotEmpty())
        rule.show(row.isNotEmpty())
        hideTip()
    }

    /** The pointer is at ([x], [y]) of this view; NaN when it is elsewhere. */
    fun onPointer(x: Float, y: Float) {
        val inside = !x.isNaN() && y >= bar.top + bar.height * 0.1f && x >= bar.left + apps.left && x < bar.left + apps.right
        wave.pointer(if (inside) (x - bar.left - apps.left).toDouble() else Double.NaN)
    }

    /** The pointer is over [target] (null: over nothing here); shows its name. */
    fun onPointer(target: View?) {
        val named = target?.takeIf { it === home || it === overview || it === status || it.parent === apps }
        if (named === tipFor) return
        tipFor = named
        val text = named?.contentDescription
        if (text.isNullOrEmpty()) {
            hideTip()
            return
        }
        tip.text = text
        tip.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val spot = intArrayOf(0, 0)
        var view: View = named
        while (view !== this) {
            spot[0] += view.left
            view = view.parent as? View ?: return
        }
        val x = spot[0] + named.width / 2f - tip.measuredWidth / 2f
        tip.translationX = x.coerceIn(0f, (width - tip.measuredWidth).coerceAtLeast(0).toFloat())
        tip.translationY = -(tip.measuredHeight + ui.dp(D.DENSE)).toFloat()
        tip.animate().alpha(1f).setDuration(D.FEEDBACK).start()
    }

    private fun hideTip() {
        tipFor = null
        tip.animate().alpha(0f).setDuration(D.FEEDBACK).start()
    }

    /** An app in the dock; a dot tells that it is open, a longer one that it is in front, a pale one that it is put away. */
    private class DockItem(context: Context, private val ui: Ui) : FrameLayout(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val image = ImageView(context)
        private var picture: Any? = null
        private var click: () -> Unit = {}
        private var running = false
        private var resting = false

        /** 0 a dot, 1 drawn out: it is in front. */
        private var front = 0f
        private val light = Glide(this) {
            front = it
            invalidate()
        }

        init {
            setWillNotDraw(false)
            addView(image, LayoutParams(ui.dp(D.APP_ICON + D.FINE), ui.dp(D.APP_ICON + D.FINE), Gravity.CENTER))
            ui.action(this) { click() }
        }

        fun show(title: String, icon: Bitmap?, symbol: Int, window: VdWindow?, inFront: Boolean, click: () -> Unit) {
            this.click = click
            contentDescription = title
            if (picture != (icon ?: symbol)) {
                picture = icon ?: symbol
                image.scaleType = if (icon != null) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER
                image.background = if (icon != null) null else ui.rounded(ui.p.FILL_PRESSED, D.CAPSULE)
                if (icon != null) image.setImageBitmap(icon) else image.setImageDrawable(ui.glyph(symbol))
            }
            running = window != null
            resting = window?.minimized == true
            light.to(if (inFront) 1f else 0f, jump = !isShown)
            invalidate()
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            if (!running) return
            val h = ui.dp(3f).toFloat()
            val w = h + ui.dp(9f) * front.coerceAtLeast(0f)
            paint.color = Toggle.blend(if (resting) ui.p.TEXT_FAINT else ui.p.TEXT_DIM, ui.p.TEXT, front.coerceIn(0f, 1f))
            val y = height - h / 2
            canvas.drawRoundRect((width - w) / 2, y - h / 2, (width + w) / 2, y + h / 2, h / 2, h / 2, paint)
        }
    }

    private companion object {
        const val CELL = 52

        /** What else is on the bar, and the air beside it, dp. */
        const val BESIDE = 330
    }
}
