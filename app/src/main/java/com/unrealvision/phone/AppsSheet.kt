package com.unrealvision.phone

import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppEntry
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.GlassFrame
import com.unrealvision.ui.Ui

/** All apps on a sheet of the remote, those used last first, to be opened on the glasses. */
class AppsSheet(private val ui: Ui, host: GlassFrame, private val open: (AppEntry) -> Unit) {
    val sheet = Sheet(ui, host, "Приложения")
    private val field = ui.field("Найти")
    private val state = ui.label("", D.SMALL, ui.p.TEXT_DIM)
    private val grid = GridView(ui.context)
    private val icons = Icons()
    private var all: List<AppEntry> = emptyList()
    private var loaded = false

    init {
        val content = ui.column()
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        field.background = ui.rounded(ui.p.FILL, D.CAPSULE)
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(s: Editable) = filter()
        })
        content.addView(field, ui.lp(Ui.MATCH, left = D.GUTTER, right = D.GUTTER, bottom = D.GAP))
        state.gravity = Gravity.CENTER
        ui.action(state) { if (AppRepository.failed) load() }
        state.minimumHeight = ui.dp(D.ACTION)
        content.addView(state, ui.lp(Ui.MATCH))
        grid.numColumns = GridView.AUTO_FIT
        grid.columnWidth = ui.dp(if (ui.compact) 92 else 80)
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.isVerticalScrollBarEnabled = false
        grid.isVerticalFadingEdgeEnabled = true
        grid.setFadingEdgeLength(ui.dp(D.SECTION))
        grid.clipToPadding = false
        grid.selector = ui.rounded(0)
        ui.pad(grid, D.INSET, D.TINY)
        grid.adapter = icons
        grid.setOnItemClickListener { _, view, position, _ ->
            ui.feedback(view)
            sheet.leave()
            open(icons.getItem(position))
        }
        content.addView(grid, ui.lp(Ui.MATCH, 0, 1f))
        load()
        sheet.show(content)
    }

    private fun load() {
        loaded = false
        filter()
        AppRepository.load(ui.context) { found ->
            loaded = true
            all = AppRepository.withRecentFirst(found, VisionSession.prefs.recentApps)
            filter()
        }
    }

    private fun filter() {
        val asked = field.text.toString().trim().lowercase()
        icons.show(if (asked.isEmpty()) all else all.filter { asked in it.label.lowercase() })
        state.visibility = if (icons.count == 0) View.VISIBLE else View.GONE
        state.text = when {
            !loaded -> "Собираю приложения…"
            AppRepository.failed -> "Не получилось. Нажмите, чтобы попробовать ещё раз."
            all.isEmpty() -> "Приложений пока нет."
            else -> "Ничего не нашлось."
        }
    }

    private inner class Icons : BaseAdapter() {
        private var shown: List<AppEntry> = emptyList()

        fun show(next: List<AppEntry>) {
            if (next == shown) return
            shown = next
            notifyDataSetChanged()
        }

        override fun getCount() = shown.size

        override fun getItem(position: Int) = shown[position]

        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, before: View?, parent: ViewGroup): View {
            val cell = before as? LinearLayout ?: ui.column().also {
                it.gravity = Gravity.CENTER_HORIZONTAL
                ui.pad(it, D.TINY, D.COMPACT)
                it.addView(ImageView(ui.context), ui.lp(ICON, ICON))
                val name = ui.singleLine(ui.label("", D.CAPTION))
                name.gravity = Gravity.CENTER
                it.addView(name, ui.lp(Ui.MATCH, top = D.GAP))
                give(it)
            }
            val app = shown[position]
            (cell.getChildAt(0) as ImageView).setImageBitmap(app.icon)
            (cell.getChildAt(1) as TextView).text = app.label
            cell.contentDescription = app.label
            return cell
        }
    }

    private companion object {
        const val ICON = 56
    }
}
