package com.unrealvision.phone

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import com.unrealvision.R
import com.unrealvision.core.input.Keys
import com.unrealvision.core.input.LiveText
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Ui

/**
 * A field on the phone whose text appears in the window on the glasses while it is typed, for
 * windows that do not bring up the keyboard by themselves. It mirrors the line that is being
 * written: with enter, or an arrow that leads elsewhere, a new one begins.
 */
@SuppressLint("ViewConstructor")
class TypingBar(
    private val ui: Ui,
    private val edit: (LiveText.Edit) -> Unit,
    private val press: (Int) -> Unit,
    private val done: () -> Unit,
) : LinearLayout(ui.context), TextWatcher {
    private val input: EditText = ui.field(if (ui.compact) "Печатайте здесь" else "Печатайте — текст появится в окне")
    private val live = LiveText()
    private val handler = Handler(Looper.getMainLooper())
    private val send = Runnable { pass() }

    /** The field is being emptied from here: nothing is to be erased in the window for that. */
    private var clearing = false

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        ui.pad(this, D.GAP, D.DENSE)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        input.imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        input.background = ui.rounded(ui.p.FILL, D.GUTTER.toFloat())
        input.setOnEditorActionListener { _, _, _ ->
            key(Keys.ENTER)
            true
        }
        input.addTextChangedListener(this)
        addView(input, ui.lp(0, Ui.WRAP, 1f, right = D.GAP))
        val close = ui.icon(R.drawable.uv_check, "Закончить ввод") { done() }
        addView(close, ui.lp(48, 48))
    }

    /** What was typed but not sent, kept while the remote is built anew for another shape of the screen. */
    var text: String
        get() = input.text.toString()
        set(value) {
            clearing = true
            input.setText(value)
            input.setSelection(value.length)
            live.change(value)
            clearing = false
        }

    fun begin() {
        input.requestFocus()
        input.windowInsetsController?.show(WindowInsets.Type.ime())
    }

    fun end() {
        handler.removeCallbacks(send)
        pass()
        input.windowInsetsController?.hide(WindowInsets.Type.ime())
        input.clearFocus()
    }

    /** One of the keys above the keyboard. */
    fun key(code: Int) {
        if (code == Keys.BACKSPACE && input.length() > 0) {
            // The field and the window lose the same character.
            input.text.delete(input.text.toString().offsetByCodePoints(input.length(), -1), input.length())
            handler.removeCallbacks(send)
            pass()
            return
        }
        handler.removeCallbacks(send)
        pass()
        press(code)
        startAnew()
    }

    /** Another line, or another window: what is in the field belongs to the one before. */
    fun startAnew() {
        handler.removeCallbacks(send)
        clearing = true
        input.text.clear()
        clearing = false
        live.clear()
    }

    private fun pass() {
        val change = live.change(input.text.toString())
        if (!change.isNothing) edit(change)
    }

    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

    override fun afterTextChanged(s: Editable) {
        if (clearing) return
        handler.removeCallbacks(send)
        if (LiveText.endsWord(s.toString())) pass() else handler.postDelayed(send, PAUSE_MS)
    }

    override fun onDetachedFromWindow() {
        handler.removeCallbacks(send)
        super.onDetachedFromWindow()
    }

    private companion object {
        /** A hand that pauses for this long wants to see what it has written. */
        const val PAUSE_MS = 350L
    }
}
