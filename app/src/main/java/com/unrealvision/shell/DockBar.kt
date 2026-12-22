package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.os.BatteryManager
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.unrealvision.R
import com.unrealvision.scene.VdWindow
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Palette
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
    private val overview = ui.icon(R.drawable.uv_overview, "Все окна") { VisionSession.toggleOverview() }
    private val clock = ui.label("", D.BODY, bold = true)
    private val battery = ImageView(context)
    private val status = ui.row()
    private val tip = ui.label("", D.CAPTION, bold = true)
    private val time = SimpleDateFormat("H:mm", Locale.getDefault())
    private var shown: List<Any?> = emptyList()
    private var tipFor: View? = null
    private val tick = object : Runnable {
        override fun run() {
            refreshStatus()
            postDelayed(this, 10_000L)
        }
    }

    init {
        ui.pad(bar, D.GAP)
        bar.background = ui.glass(D.CAPSULE)
        bar.isClickable = true
        bar.addView(home, ui.lp(D.HIT, D.HIT))
        bar.addView(overview, ui.lp(D.HIT, D.HIT, left = D.DENSE))
        bar.addView(rule(), ui.lp(D.HAIR_DP, D.INDENT, left = D.INSET, right = D.INSET))
        bar.addView(apps, ui.lp(Ui.WRAP))
        bar.addView(rule(), ui.lp(D.HAIR_DP, D.INDENT, left = D.INSET, right = D.GAP))

        status.gravity = Gravity.CENTER
        ui.pad(status, D.INSET, 0)
        clock.typeface = D.digits
        status.addView(clock)
        status.addView(battery, ui.lp(left = D.GAP))
        status.background = ui.pressable(0, ui.p.FILL_PRESSED, D.CAPSULE)
        status.contentDescription = "Пункт управления"
        ui.action(status) { VisionSession.toggleControls() }
        Touch.lively(status, hover = 1.03f)
        bar.addView(status, ui.lp(Ui.WRAP, D.HIT))

        // The name of what the pointer is on, above the bar.
        tip.background = ui.glass(D.CAPSULE)
        ui.pad(tip, D.INSET, D.DENSE)
        tip.alpha = 0f
        addView(tip, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.START))
        addView(bar, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).also { it.topMargin = ui.dp(TIP_ZONE) })
        clipChildren = false
        clipToPadding = false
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

    /** Brings the row of apps in line with [windows] (from left to right) and the kept apps. */
    fun sync(windows: List<VdWindow>, focused: VdWindow?, homeShown: Boolean) {
        val prefs = VisionSession.prefs
        val open = windows.filter { it.remote || it.packageName != null }
        val openPackages = open.mapNotNull { it.packageName }.toSet()
        val kept = prefs.dockApps.ifEmpty { prefs.recentApps.take(4) }.filter { it !in openPackages }.mapNotNull { AppRepository.find(it) }.take(MAX_KEPT)
        val next = listOf(open.map { it.key to it.title }, kept.map { it.packageName to (it.icon != null) }, focused?.key, homeShown, AppRepository.version)
        if (next == shown) return
        shown = next
        home.isSelected = homeShown
        home.background = ui.pressable(if (homeShown) ui.p.FILL_PRESSED else ui.p.FILL, ui.p.FILL_PRESSED, D.CAPSULE)
        overview.alpha = if (open.size > 1) 1f else 0.35f
        overview.isEnabled = open.size > 1
        apps.removeAllViews()
        for (entry in kept) apps.addView(item(entry.label, entry.icon, 0, running = false, front = false) { VisionSession.launchApp(entry) })
        for (window in open) {
            val icon = window.packageName?.let { AppRepository.find(it)?.icon }
            val title = window.title.ifEmpty { "Окно" }
            apps.addView(
                item(title, icon, if (window.remote) R.drawable.uv_computer else R.drawable.uv_window, true, window === focused && !homeShown) {
                    VisionSession.activateWindow(window)
                },
            )
        }
        apps.visibility = if (apps.childCount == 0) View.GONE else View.VISIBLE
        bar.getChildAt(2).visibility = apps.visibility
        hideTip()
    }

    private fun item(title: String, icon: android.graphics.Bitmap?, symbol: Int, running: Boolean, front: Boolean, click: () -> Unit): View {
        val cell = DockItem(context, ui, running, front)
        val image = ImageView(context)
        if (icon != null) {
            image.setImageBitmap(icon)
        } else {
            image.scaleType = ImageView.ScaleType.CENTER
            image.background = ui.rounded(ui.p.FILL_PRESSED, D.CAPSULE)
            if (symbol != 0) image.setImageDrawable(ui.glyph(symbol))
        }
        cell.addView(image, LayoutParams(ui.dp(D.APP_ICON), ui.dp(D.APP_ICON), Gravity.CENTER))
        cell.contentDescription = title
        ui.action(cell, click)
        cell.minimumWidth = 0
        cell.layoutParams = LinearLayout.LayoutParams(ui.dp(D.HIT + D.TINY), ui.dp(D.HIT))
        Touch.lively(cell, hover = 1.18f)
        return cell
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
        tip.animate().alpha(1f).setDuration(D.FEEDBACK).start()
    }

    private fun hideTip() {
        tipFor = null
        tip.animate().alpha(0f).setDuration(D.FEEDBACK).start()
    }

    /** An app in the dock; a dot tells that it is open, a longer one that it is in front. */
    private class DockItem(context: Context, private val ui: Ui, private val running: Boolean, private val front: Boolean) : FrameLayout(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            setWillNotDraw(false)
        }

        override fun dispatchDraw(canvas: Canvas) {
            super.dispatchDraw(canvas)
            if (!running) return
            val h = ui.dp(3f).toFloat()
            val w = if (front) ui.dp(12f).toFloat() else h
            paint.color = if (front) Palette.WHITE else ui.p.TEXT_DIM
            val y = height - h / 2
            canvas.drawRoundRect((width - w) / 2, y - h / 2, (width + w) / 2, y + h / 2, h / 2, h / 2, paint)
        }
    }

    private companion object {
        const val TIP_ZONE = 32
        const val MAX_KEPT = 6
    }
}
