package com.unrealvision.phone

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.SettingsPanel
import com.unrealvision.ui.Ui

/** All settings on the phone; the same panel is available at Home on the glasses. */
class SettingsActivity : Activity() {
    private lateinit var panel: SettingsPanel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VisionSession.init(this)
        val ui = Ui.forPhone(this)
        val root = ui.column()
        root.setPadding(ui.dp(D.SPACE), ui.dp(D.INSET), ui.dp(D.SPACE), 0)
        val header = ui.header("Настройки") { leave() }
        val title = header.getChildAt(0) as TextView
        title.transitionName = "panelTitle"
        root.addView(header, ui.lp(Ui.MATCH, left = D.TINY, right = D.TINY, bottom = D.SPACE))
        panel = SettingsPanel(this, ui, VisionSession.prefs)
        panel.id = android.R.id.list
        panel.onPage = { page -> title.text = page ?: "Настройки" }
        root.addView(panel, ui.lp(Ui.MATCH, 0, 1f))
        ui.install(this, root)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { leave() }
        }
    }

    private fun leave() {
        if (!panel.back()) finishAfterTransition()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = leave()
}
