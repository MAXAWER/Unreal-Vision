package com.unrealvision.scene

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import com.unrealvision.R
import com.unrealvision.core.desk.DeskScreen
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Ui

/**
 * A monitor of the desktop: a pane of glass that windows lie on, with the bar to move it by
 * below. While nothing lies on it, it says what it is there for.
 */
@SuppressLint("ViewConstructor")
class ScreenView(context: Context, private val ui: Ui, private val controller: WindowController) : FrameLayout(context) {
    var screenId = 0
        private set

    private val plate = View(context)
    private val hint = ui.column()
    private val name = ui.label("", D.HEAD, ui.p.TEXT_DIM, bold = true)
    private val handle = HandleBar(
        context, ui,
        left = emptyList(),
        right = listOf(HandleBar.Button(R.drawable.uv_more, "Настроить экран") { VisionSession.desktop.openScreenMenu(screenId) }),
        doubleClick = { VisionSession.desktop.turnToScreen(screenId) },
        hold = { VisionSession.desktop.holdScreen(screenId, it) },
    )

    init {
        clipChildren = false
        plate.background = ui.glass(D.PLATE, body = 0.2f)
        addView(plate, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        hint.gravity = Gravity.CENTER
        name.gravity = Gravity.CENTER
        hint.addView(name)
        hint.addView(
            ui.label("Откройте приложение или перетащите сюда окно", D.SMALL, ui.p.TEXT_FAINT).also { it.gravity = Gravity.CENTER },
            ui.lp(top = D.GAP),
        )
        addView(hint, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        addView(handle, LayoutParams(LayoutParams.MATCH_PARENT, 0, Gravity.BOTTOM))
    }

    fun sync(screen: DeskScreen) {
        screenId = screen.id
        val strip = controller.desk.metrics.handle
        for (view in arrayOf<View>(plate, hint)) {
            val params = view.layoutParams as LayoutParams
            if (params.bottomMargin != strip) {
                params.bottomMargin = strip
                view.layoutParams = params
            }
        }
        if (handle.layoutParams.height != strip) handle.layoutParams = handle.layoutParams.also { it.height = strip }
        val windows = controller.desk.on(screen.id)
        // Behind a window that fills it the glass would only cost time.
        plate.visibility = if (windows.any { it.fills }) INVISIBLE else VISIBLE
        hint.visibility = if (windows.isEmpty()) VISIBLE else INVISIBLE
        val number = controller.desk.screens.sortedBy { it.yaw }.indexOfFirst { it.id == screen.id } + 1
        val title = if (controller.desk.screens.size > 1) "Экран $number" else "Рабочий стол"
        if (name.text.toString() != title) name.text = title
        handle.sync(focused = controller.focused?.screen == screen.id, resizable = true)
    }

    /** What the pointer can press at ([x], [y]) of this view. */
    fun controlAt(x: Float, y: Float): View? = if (y >= handle.top) handle.partAt(x) else null
}
