package com.unrealvision.phone

import android.app.Activity
import android.os.Bundle
import android.widget.LinearLayout
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.MultiDisplayPanel
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui

/** The multi-display settings on the phone; the same panel opens in the launcher on the glasses. */
class MultiDisplayActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VisionSession.init(this)
        val ui = Ui.forPhone(this)
        val root = ui.column()
        root.setBackgroundColor(Palette.PANEL)
        root.fitsSystemWindows = true
        root.setPadding(ui.dp(14), ui.dp(14), ui.dp(6), 0)

        val header = ui.row()
        header.addView(ui.label("Экраны", 22f, bold = true), LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        header.addView(ui.button("Готово", size = 14f) { finish() }, ui.lp(right = 8))
        root.addView(header, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        root.addView(MultiDisplayPanel(this, ui, VisionSession.prefs), LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        VisionSession.setPhoneActivity(this)
    }
}
