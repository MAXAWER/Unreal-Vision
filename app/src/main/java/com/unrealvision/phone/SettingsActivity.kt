package com.unrealvision.phone

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Palette
import com.unrealvision.ui.SettingsPanel
import com.unrealvision.ui.Ui

/** All settings on the phone; the same panel is available inside the launcher on the glasses. */
class SettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = Ui.forPhone(this)
        val root = ui.column()
        root.setBackgroundColor(Palette.PANEL)
        root.fitsSystemWindows = true
        root.setPadding(ui.dp(14), ui.dp(14), ui.dp(6), 0)

        val header = ui.row()
        header.addView(ui.label("Настройки", 22f, bold = true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        header.addView(ui.button("Готово", size = 14f) { finish() }, ui.lp(right = 8))
        root.addView(header, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        root.addView(SettingsPanel(this, ui, VisionSession.prefs), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        setContentView(root)
    }
}
