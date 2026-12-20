package com.unrealvision.scene

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.R
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The taskbar at the bottom of a screen of the multi-display mode, as on a desktop: the start
 * button (the launcher, opened on this screen), a button for every open window, and on the right
 * centring, the multi-display settings and the time.
 */
@SuppressLint("ViewConstructor")
class TaskbarView(context: Context, private val ui: Ui, val screen: Int) : LinearLayout(context) {
    private val apps = LinearLayout(context)
    private val clock = ui.label("", D.CAPTION, Palette.TEXT)
    private val time = SimpleDateFormat("HH:mm", Locale.getDefault())
    private val tick = object : Runnable {
        override fun run() {
            clock.text = time.format(Date())
            postDelayed(this, CLOCK_INTERVAL_MS)
        }
    }
    private var shown: List<Pair<Int, String>> = emptyList()
    private var shownFocus = -1

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply { setColor(Palette.BACKDROP) }
        setPadding(ui.dp(D.DENSE), 0, ui.dp(D.COMPACT), 0)
        // Clicks on the bar itself must not reach the windows behind it.
        isClickable = true

        val strip = ui.row()
        val start = button("Пуск", accent = true) { VisionSession.openLauncherOn(screen) }
        start.setCompoundDrawables(ui.glyph(R.drawable.uv_apps, Palette.INK, D.SPACE), null, null, null)
        start.compoundDrawablePadding = ui.dp(D.GAP)
        start.contentDescription = "Экран ${screen + 1} · Пуск"
        strip.addView(start, lp())
        val number = ui.label((screen + 1).toString().padStart(2, '0'), D.SMALL, Palette.ACCENT)
        number.typeface = D.digits
        strip.addView(number, ui.lp(left = D.TINY, right = D.INSET))
        apps.orientation = HORIZONTAL
        apps.gravity = Gravity.CENTER_VERTICAL
        strip.addView(apps, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, 1f))
        strip.addView(ui.icon(R.drawable.uv_focus, "Центрировать") { VisionSession.recenterView() }, lp())
        strip.addView(ui.icon(R.drawable.uv_displays, "Экраны") { VisionSession.openMultiDisplaySetup(context) }, lp())
        clock.typeface = D.digits
        strip.addView(clock, ui.lp(left = D.GAP))
        addView(ui.rail(strip), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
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

    /** Shows a button for each of [windows]; [focused] is drawn as the active one. */
    fun sync(windows: List<VdWindow>, focused: VdWindow?) {
        // Always the same order, whatever is raised: as they were opened.
        val ordered = windows.sortedBy { it.key }
        val next = ordered.map { it.key to label(it) }
        val focus = focused?.key ?: -1
        if (next == shown && focus == shownFocus) return
        shown = next
        shownFocus = focus
        apps.removeAllViews()
        for (window in ordered) {
            val active = window.key == focus
            val view = button(label(window), selected = active) { VisionSession.activateWindow(window) }
            view.maxWidth = ui.dp(D.TASK_MAX)
            apps.addView(view, lp())
        }
    }

    /** A window on another screen carries that screen's number. */
    private fun label(window: VdWindow): String {
        val title = window.title.ifEmpty { "Окно" }
        return if (window.slot == screen) title else "${window.slot + 1}·$title"
    }

    private fun button(text: String, accent: Boolean = false, selected: Boolean = false, onClick: () -> Unit): TextView {
        val view = ui.label(text, D.CAPTION, if (accent) Palette.INK else if (selected) Palette.TEXT else Palette.TEXT_DIM)
        view.isSingleLine = true
        view.ellipsize = TextUtils.TruncateAt.END
        view.gravity = Gravity.CENTER
        view.setPadding(ui.dp(D.COMPACT), 0, ui.dp(D.COMPACT), 0)
        view.background = ui.pressable(
            when {
                accent -> Palette.ACCENT
                selected -> Palette.CARD_PRESSED
                else -> 0
            },
            if (accent) ui.p.DOWN else Palette.STROKE, D.CUT,
        )
        view.minimumWidth = ui.dp(D.HIT)
        view.isClickable = true
        view.setOnClickListener { onClick() }
        return view
    }

    private fun lp(): LayoutParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).also {
            it.topMargin = ui.dp(D.TINY)
            it.bottomMargin = ui.dp(D.TINY)
            it.rightMargin = ui.dp(D.TINY)
        }

    private companion object {
        /** Not black: black is see-through on the glasses, and the bar must be seen. */
        const val CLOCK_INTERVAL_MS = 20_000L
    }
}

/** What a screen of the multi-display mode shows behind its windows: its outline, and when empty, how to fill it. */
@SuppressLint("ViewConstructor")
class ScreenFrameView(context: Context, ui: Ui, val screen: Int) : TextView(context) {
    init {
        gravity = Gravity.CENTER
        setTextColor(Palette.TEXT_DIM)
        textSize = 0f
        background = ui.rounded(FRAME, D.CONTROL, Palette.STROKE)
        isClickable = true
        setOnClickListener { VisionSession.openLauncherOn(screen) }
    }

    fun sync(empty: Boolean, density: Float) {
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, D.LEAD * density)
        val next = when {
            !empty -> ""
            !VisionSession.prefs.desktopTaskbar -> "Экран ${screen + 1}\nОткрыть здесь"
            else -> "Экран ${screen + 1}\nНажмите «⊞ Пуск» внизу — приложение откроется здесь"
        }
        if (text.toString() != next) text = next
        // Only an empty screen opens the launcher when clicked; beside a window it is just background.
        isClickable = empty
        visibility = View.VISIBLE
    }

    private companion object {
        /** A faint dark grey: enough to see where the screen is, while the world shows through. */
        const val FRAME = Palette.FRAME
    }
}
