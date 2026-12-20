package com.unrealvision.scene

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.session.VisionSession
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
    private val clock = ui.label("", 13f, Palette.TEXT)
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
        background = GradientDrawable().apply { setColor(BAR) }
        setPadding(ui.dp(6), 0, ui.dp(10), 0)
        // Clicks on the bar itself must not reach the windows behind it.
        isClickable = true

        addView(button("⊞  Пуск", accent = true) { VisionSession.openLauncherOn(screen) }, lp())
        apps.orientation = HORIZONTAL
        apps.gravity = Gravity.CENTER_VERTICAL
        addView(apps, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(button("◎") { VisionSession.recenterView() }, lp())
        addView(button("⧉") { VisionSession.openMultiDisplaySetup(context) }, lp())
        addView(clock, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).also { it.leftMargin = ui.dp(8) })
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
            view.maxWidth = ui.dp(170)
            apps.addView(view, lp())
        }
    }

    /** A window on another screen carries that screen's number. */
    private fun label(window: VdWindow): String {
        val title = window.title.ifEmpty { "Окно" }
        return if (window.slot == screen) title else "${window.slot + 1}·$title"
    }

    private fun button(text: String, accent: Boolean = false, selected: Boolean = false, onClick: () -> Unit): TextView {
        val view = ui.label(text, 13f, if (selected || accent) Palette.TEXT else Palette.TEXT_DIM)
        view.isSingleLine = true
        view.ellipsize = TextUtils.TruncateAt.END
        view.gravity = Gravity.CENTER
        view.setPadding(ui.dp(10), 0, ui.dp(10), 0)
        view.background = ui.pressable(
            when {
                accent -> Palette.ACCENT
                selected -> Palette.CARD_PRESSED
                else -> 0
            },
            Palette.STROKE, 8f,
        )
        view.isClickable = true
        view.setOnClickListener { onClick() }
        return view
    }

    private fun lp(): LayoutParams =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT).also {
            it.topMargin = ui.dp(4)
            it.bottomMargin = ui.dp(4)
            it.rightMargin = ui.dp(4)
        }

    private companion object {
        /** Not black: black is see-through on the glasses, and the bar must be seen. */
        const val BAR = 0xF0181B21.toInt()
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
        background = ui.rounded(FRAME, 14f, Palette.STROKE)
        isClickable = true
        setOnClickListener { VisionSession.openLauncherOn(screen) }
    }

    fun sync(empty: Boolean, density: Float) {
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 17f * density)
        val next = if (empty) "Экран ${screen + 1}\nНажмите «⊞ Пуск» внизу — приложение откроется здесь" else ""
        if (text.toString() != next) text = next
        // Only an empty screen opens the launcher when clicked; beside a window it is just background.
        isClickable = empty
        visibility = View.VISIBLE
    }

    private companion object {
        /** A faint dark grey: enough to see where the screen is, while the world shows through. */
        const val FRAME = 0xFF0D1014.toInt()
    }
}
