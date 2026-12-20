package com.unrealvision.phone

import android.app.Activity
import android.os.Bundle
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.SettingsPanel
import com.unrealvision.ui.Ui

/** All settings on the phone; the same panel is available inside the launcher on the glasses. */
class SettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = Ui.forPhone(this)
        val root = ui.column()
        root.setPadding(ui.dp(D.GUTTER), ui.dp(D.INSET), ui.dp(D.GUTTER), 0)
        val header = ui.header("Настройки") { finishAfterTransition() }
        header.getChildAt(0).transitionName = "panelTitle"
        root.addView(header, ui.lp(Ui.MATCH, bottom = D.INSET))
        val panel = SettingsPanel(this, ui, VisionSession.prefs)
        panel.id = android.R.id.list
        root.addView(panel.sectionIndex(), ui.lp(Ui.MATCH))
        root.addView(panel, ui.lp(Ui.MATCH, 0, 1f))
        ui.install(this, root)
    }
}
