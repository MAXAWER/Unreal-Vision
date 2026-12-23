package com.unrealvision.ui.settings

import com.unrealvision.ui.Form
import com.unrealvision.ui.Ui

/** What a search has found: the rows themselves, to be used right there, each under the name of its page. */
class SettingsResults(private val ui: Ui, private val host: SettingsHost) {
    private val form = Form(ui)
    val view = form.column

    /** What is shown now; the rows stay as they are while the same is found. */
    private var shown: List<Setting>? = null

    fun find(query: String) {
        val found = Settings.find(query, ui.phone)
        if (found == shown) return
        shown = found
        form.clear()
        if (found.isEmpty()) {
            form.add(ui.label("Ничего не нашлось. Попробуйте другое слово.", ui.rowSize, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, left = 4, top = 8))
            return
        }
        val rows = Rows(ui, form, host)
        for ((page, settings) in found.groupBy { it.page }) {
            form.heading(page.title)
            for (setting in settings) setting.build(rows)
        }
    }

    fun refresh() = form.refresh()
}
