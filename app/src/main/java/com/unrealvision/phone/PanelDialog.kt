package com.unrealvision.phone

import android.app.Dialog
import android.content.DialogInterface
import android.graphics.drawable.ColorDrawable
import android.view.MotionEvent
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.widget.ScrollView
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Ui

/** Uses the controller's palette and the same proximity gate in this separate window. */
internal class PanelDialog(private val owner: ControllerActivity) : Dialog(owner) {
    private val ui = Ui.forPhone(owner)
    private val stack = ui.column()
    private val actions = ui.flow()
    private var awaitDown = false
    private var list = false

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        stack.background = ui.rounded(ui.p.CARD, D.PLATE, ui.p.STROKE)
        stack.elevation = ui.dp(D.FLOAT).toFloat()
        ui.pad(stack, D.GUTTER)
        setCanceledOnTouchOutside(true)
    }

    fun title(value: String) = apply {
        setTitle(value)
        stack.addView(ui.label(value, D.HEAD, bold = true), ui.lp(Ui.MATCH, bottom = D.INSET))
    }

    fun message(value: String) = apply {
        stack.addView(ui.label(value, D.BODY, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, bottom = D.GAP))
    }

    fun content(v: View, hasList: Boolean = false) = apply {
        list = hasList
        stack.addView(v, ui.lp(Ui.MATCH, Ui.WRAP, if (list) 1f else 0f))
    }

    fun positive(text: String, click: DialogInterface.OnClickListener?) = add(text, DialogInterface.BUTTON_POSITIVE, click)
    fun neutral(text: String, click: DialogInterface.OnClickListener?) = add(text, DialogInterface.BUTTON_NEUTRAL, click)
    fun negative(text: String, click: DialogInterface.OnClickListener?) = add(text, DialogInterface.BUTTON_NEGATIVE, click)

    private fun add(text: String, which: Int, click: DialogInterface.OnClickListener?) = apply {
        val primary = which == DialogInterface.BUTTON_POSITIVE
        val stop = text == "Остановить"
        val action = ui.button(text, primary && !stop, D.SMALL) {
            if (!VisionSession.pocketLocked) {
                dismiss()
                click?.onClick(this, which)
            }
        }
        if (stop) {
            action.setTextColor(ui.p.DANGER)
            action.background = ui.pressable(ui.p.CARD, ui.p.CARD_PRESSED, D.CONTROL, ui.p.DANGER)
        }
        actions.addView(action)
    }

    fun buildPanel() = apply {
        stack.addView(actions, ui.lp(Ui.MATCH, top = D.INSET))
        if (list) setContentView(stack) else setContentView(ScrollView(owner).apply { addView(stack) })
    }

    override fun onStart() {
        super.onStart()
        val width = owner.windowManager.currentWindowMetrics.bounds.width() - ui.dp(D.END)
        window?.setLayout(width.coerceIn(1, ui.dp(D.DIALOG)), Ui.WRAP)
        ui.reveal(stack)
    }

    fun cancelTouch(event: MotionEvent) {
        awaitDown = true
        super.dispatchTouchEvent(event)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (VisionSession.pocketLocked) {
            awaitDown = true
            return true
        }
        if (awaitDown && event.actionMasked != MotionEvent.ACTION_DOWN) return true
        awaitDown = false
        return super.dispatchTouchEvent(event)
    }
}
