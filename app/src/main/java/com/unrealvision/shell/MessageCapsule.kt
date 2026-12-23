package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui

/**
 * Something short to read, on a capsule of glass; where the user can do something about it, with a
 * button for that. One of the phone's notifications comes with its app's picture and its sender.
 */
@SuppressLint("ViewConstructor")
class MessageCapsule(context: Context, private val ui: Ui) : LinearLayout(context) {
    private val picture = ImageView(context)
    private val sender = ui.singleLine(ui.label("", D.LEAD, bold = true))
    private val words = ui.label("", D.LEAD)
    private var act: () -> Unit = {}
    private val button = ui.label("", D.BODY, ON_LIT, bold = true)

    init {
        gravity = Gravity.CENTER_VERTICAL
        background = ui.glass(ROUND)
        clipChildren = false
        minimumHeight = ui.dp(HIGH)
        addView(picture, ui.lp(PICTURE, PICTURE, right = D.INSET))
        val lines = ui.column()
        lines.addView(sender)
        lines.addView(words)
        words.ellipsize = TextUtils.TruncateAt.END
        addView(lines, ui.lp(top = D.INSET, bottom = D.INSET))
        button.gravity = Gravity.CENTER
        ui.pad(button, D.GUTTER, 0)
        button.background = ui.pressable(LIT, LIT_PRESSED, D.CAPSULE)
        ui.action(button) { act() }
        Touch.lively(button, hover = 1.03f)
        addView(button, ui.lp(Ui.WRAP, D.ACTION, left = D.GUTTER))
    }

    /**
     * [text], at most [widest] pixels wide, with a button called [actionTitle] when there is one.
     * What comes [from] somebody has their name above it, and the [icon] of the app before it.
     */
    fun show(text: String, actionTitle: String?, widest: Int, icon: Bitmap? = null, from: String? = null, action: () -> Unit) {
        val acts = actionTitle != null
        act = action
        button.say(actionTitle.orEmpty())
        button.contentDescription = actionTitle
        button.show(acts)
        picture.setImageBitmap(icon)
        picture.show(icon != null)
        sender.say(from.orEmpty())
        sender.show(from != null)
        // The button and the picture lie in the round ends, as far from the edge on every side.
        setPadding(ui.dp(if (icon != null) D.INSET else D.SECTION), 0, ui.dp(if (acts) D.DENSE else D.SECTION), 0)
        for (line in arrayOf(sender, words)) line.maxWidth = widest
        // A message is there to be read whole; what somebody wrote is only announced.
        words.maxLines = if (from != null) 1 else Int.MAX_VALUE
        words.setTextColor(if (from != null) ui.p.TEXT_DIM else ui.p.TEXT)
        words.gravity = if (acts) Gravity.START else Gravity.CENTER
        words.show(text.isNotEmpty())
        words.say(text)
    }

    private fun View.show(on: Boolean) {
        visibility = if (on) View.VISIBLE else View.GONE
    }

    private companion object {
        const val ROUND = 32f
        const val HIGH = 64
        const val PICTURE = 40
    }
}
