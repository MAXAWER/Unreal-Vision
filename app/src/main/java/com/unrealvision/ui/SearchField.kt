package com.unrealvision.ui

import android.annotation.SuppressLint
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import com.unrealvision.R
import com.unrealvision.ui.Design as D

/** A capsule to type into; [changed] hears every letter. The cross at its end empties it. */
@SuppressLint("ViewConstructor")
class SearchField(ui: Ui, hint: String, private val changed: (String) -> Unit) : LinearLayout(ui.context), TextWatcher {
    private val input = EditText(ui.context)
    private val clear = ui.icon(R.drawable.uv_close, "Очистить", ui.p.TEXT_DIM) { input.setText("") }
    private val clearing = Appear(clear)

    var text: String
        get() = input.text.toString()
        set(value) {
            input.setText(value)
            input.setSelection(value.length)
        }

    init {
        gravity = Gravity.CENTER_VERTICAL
        background = if (ui.phone) ui.card(D.CAPSULE) else ui.rounded(ui.p.FILL, D.CAPSULE)
        ui.pad(this, D.SPACE, 0)
        val glass = ImageView(ui.context)
        glass.setImageDrawable(ui.glyph(R.drawable.uv_search, ui.p.TEXT_DIM, 18))
        addView(glass)
        input.hint = hint
        input.background = null
        input.setPadding(ui.dp(D.COMPACT), 0, 0, 0)
        input.setTextSize(TypedValue.COMPLEX_UNIT_PX, ui.sp(ui.rowSize))
        input.typeface = Fonts.get(400, ui.rowSize)
        input.setTextColor(ui.p.TEXT)
        input.setHintTextColor(ui.p.TEXT_DIM)
        input.setSingleLine()
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        input.imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        input.addTextChangedListener(this)
        input.setOnEditorActionListener { _, _, _ ->
            hideKeyboard()
            true
        }
        addView(input, ui.lp(0, HIGH, 1f))
        clear.background = null
        clear.setImageDrawable(ui.glyph(R.drawable.uv_close, ui.p.TEXT_DIM, 16))
        addView(clear, ui.lp(ui.target, ui.target).also { it.rightMargin = -ui.dp(D.SPACE) })
    }

    fun hideKeyboard() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
        input.clearFocus()
    }

    override fun afterTextChanged(now: Editable) {
        clearing.on(now.isNotEmpty())
        changed(now.toString())
    }

    override fun beforeTextChanged(now: CharSequence?, start: Int, count: Int, after: Int) = Unit

    override fun onTextChanged(now: CharSequence?, start: Int, before: Int, count: Int) = Unit

    private companion object {
        const val HIGH = 52
    }
}
