package com.unrealvision.scene

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import android.widget.ImageView
import com.unrealvision.core.workspace.WindowPhase
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui

/**
 * Lies over a window whose app does not draw (yet): how it looked last, out of focus, with the
 * app's icon and a word on what is going on. A click asks for the app.
 */
@SuppressLint("ViewConstructor")
class WindowCover(context: Context, ui: Ui, private val window: VdWindow) : FrameLayout(context) {
    private val picture = ImageView(context)
    private val icon = ImageView(context)
    private val title = ui.label("", D.LEAD, Palette.WHITE, bold = true)
    private val note = ui.label("", D.SMALL, Palette.TEXT_DIM)

    init {
        setBackgroundColor(0xFF15161B.toInt())
        picture.scaleType = ImageView.ScaleType.CENTER_CROP
        if (Build.VERSION.SDK_INT >= 31) {
            val radius = ui.dp(14f).toFloat()
            picture.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
        }
        picture.alpha = 0.6f
        addView(picture, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val middle = ui.column()
        middle.gravity = Gravity.CENTER
        middle.addView(icon, ui.lp(D.TILE_ICON, D.TILE_ICON))
        title.gravity = Gravity.CENTER
        note.gravity = Gravity.CENTER
        middle.addView(title, ui.lp(Ui.WRAP, top = D.INSET))
        middle.addView(note, ui.lp(Ui.WRAP, top = D.TINY))
        addView(middle, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        VisionSession.keeper.loadPicture(window) { picture.setImageBitmap(it) }
    }

    fun sync() {
        window.packageName?.let { AppRepository.find(it)?.icon }?.let { icon.setImageBitmap(it) }
        title.text = window.title
        val text = when (window.phase) {
            WindowPhase.LIVE, WindowPhase.STARTING -> ""
            WindowPhase.ASLEEP -> if (VisionSession.windows.hosting) "" else "Откроется, когда запустится доступ"
            WindowPhase.FAILED -> "Закрылось. Нажмите, чтобы открыть снова"
            WindowPhase.ELSEWHERE -> "Открыто на телефоне. Нажмите, чтобы перенести сюда"
            WindowPhase.GONE -> "Удалено с телефона"
        }
        note.text = text
        note.visibility = if (text.isEmpty()) GONE else VISIBLE
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) VisionSession.windows.focus(window)
        if (event.actionMasked == MotionEvent.ACTION_UP) VisionSession.keeper.wake(window)
        return true
    }
}
