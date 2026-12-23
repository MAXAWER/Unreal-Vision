package com.unrealvision.scene

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.unrealvision.R
import com.unrealvision.core.workspace.WindowPhase
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui

/**
 * Lies over a window whose app does not draw (yet), or not any more: how it looked last, dimmed and
 * out of focus, with its icon, a word on what is going on and, where that helps, a button.
 */
@SuppressLint("ViewConstructor")
class WindowCover(context: Context, private val ui: Ui, private val window: VdWindow) : FrameLayout(context) {
    private val picture = ImageView(context)
    private val icon = ImageView(context)
    private val word = ui.label("", D.LEAD, Palette.WHITE, bold = true)
    private var act: () -> Unit = {}
    private val middle = ui.column()

    /** Brings the app back; not there while it comes by itself. */
    private val button = ui.button("") { act() }
    private var shown: WindowPhase? = null
    private var symbol: Any? = null

    init {
        setBackgroundColor(BODY)
        picture.scaleType = ImageView.ScaleType.CENTER_CROP
        if (Build.VERSION.SDK_INT >= 31) {
            val radius = ui.dp(14f).toFloat()
            picture.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
        }
        picture.alpha = 0.4f
        addView(picture, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        middle.clipChildren = false
        middle.gravity = Gravity.CENTER
        middle.addView(icon, ui.lp(D.TILE_ICON, D.TILE_ICON))
        word.gravity = Gravity.CENTER
        middle.addView(word, ui.lp(Ui.WRAP, top = D.SPACE))
        button.minimumHeight = ui.dp(D.ACTION)
        ui.pad(button, D.SECTION, 0)
        middle.addView(button, ui.lp(Ui.WRAP, top = D.GUTTER))
        addView(middle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        VisionSession.keeper.loadPicture(window) { picture.setImageBitmap(it) }
    }

    /** The button, when it is at ([x], [y]) of this view. */
    fun controlAt(x: Float, y: Float): View? {
        val left = middle.left + button.left
        val top = middle.top + button.top
        return button.takeIf { it.visibility == View.VISIBLE && x >= left && x < left + it.width && y >= top && y < top + it.height }
    }

    fun sync() {
        val image = window.packageName?.let { AppRepository.find(it)?.icon }
        val next = image ?: R.drawable.uv_window
        if (symbol != next) {
            symbol = next
            if (image != null) icon.setImageBitmap(image) else icon.setImageDrawable(ui.glyph(R.drawable.uv_window, Palette.TEXT_DIM, D.TILE_ICON))
        }
        val phase = window.phase
        val hosting = VisionSession.windows.hosting
        val says = when (phase) {
            WindowPhase.LIVE, WindowPhase.STARTING -> "Открывается…"
            WindowPhase.ASLEEP -> if (hosting) "Ждёт вас" else "Ждёт доступа"
            WindowPhase.FAILED -> "Не открылось"
            WindowPhase.ELSEWHERE -> "Открыто на телефоне"
            WindowPhase.GONE -> "Удалено с телефона"
        }
        if (word.text.toString() != says) word.text = says
        if (shown == phase) return
        shown = phase
        act = if (phase == WindowPhase.GONE) ({ VisionSession.windows.close(window) }) else ({ VisionSession.keeper.wake(window) })
        button.text = when (phase) {
            WindowPhase.LIVE, WindowPhase.STARTING -> ""
            WindowPhase.ASLEEP -> "Открыть"
            WindowPhase.FAILED -> "Ещё раз"
            WindowPhase.ELSEWHERE -> "Перенести сюда"
            WindowPhase.GONE -> "Убрать окно"
        }
        button.contentDescription = button.text
        // Its room stays, so that nothing moves when it comes.
        button.visibility = if (button.text.isEmpty()) View.INVISIBLE else View.VISIBLE
    }

    /** A click beside the button takes the window to the front, no more. */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) VisionSession.windows.focus(window)
        return true
    }

    private companion object {
        /** Dark, but there: black would be a hole. */
        const val BODY = 0xFF1E2027.toInt()
    }
}
