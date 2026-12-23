package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui

/** Something short to read, on a capsule of glass; where the user can do something about it, with a button for that. */
@SuppressLint("ViewConstructor")
class MessageCapsule(context: Context, private val ui: Ui) : LinearLayout(context) {
    private val words = ui.label("", D.LEAD)
    private var act: () -> Unit = {}
    private val button = ui.label("", D.BODY, ON_LIT, bold = true)

    init {
        gravity = Gravity.CENTER_VERTICAL
        background = ui.glass(ROUND)
        clipChildren = false
        minimumHeight = ui.dp(HIGH)
        addView(words, ui.lp(top = D.INSET, bottom = D.INSET))
        button.gravity = Gravity.CENTER
        ui.pad(button, D.GUTTER, 0)
        button.background = ui.pressable(LIT, LIT_PRESSED, D.CAPSULE)
        ui.action(button) { act() }
        Touch.lively(button, hover = 1.03f)
        addView(button, ui.lp(Ui.WRAP, D.ACTION, left = D.GUTTER))
    }

    fun show(text: String, actionTitle: String?, widest: Int, action: () -> Unit) {
        val acts = actionTitle != null
        act = action
        button.say(actionTitle.orEmpty())
        button.contentDescription = actionTitle
        button.show(acts)
        // The button lies in the round end, as far from its edge on every side.
        setPadding(ui.dp(D.SECTION), 0, ui.dp(if (acts) D.DENSE else D.SECTION), 0)
        words.maxWidth = widest
        words.gravity = if (acts) Gravity.START else Gravity.CENTER
        words.say(text)
    }

    private companion object {
        const val ROUND = 32f
        const val HIGH = 64
    }
}
