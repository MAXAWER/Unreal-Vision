package com.unrealvision.phone

import android.app.Activity
import android.os.Bundle
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.MultiDisplayPanel
import com.unrealvision.ui.Ui

/** The multi-display settings on the phone; the same panel opens in the launcher on the glasses. */
class MultiDisplayActivity : Activity() {
    private lateinit var panel: MultiDisplayPanel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VisionSession.init(this)
        val ui = Ui.forPhone(this)
        val root = ui.column()
        root.setPadding(ui.dp(D.SPACE), ui.dp(D.INSET), ui.dp(D.SPACE), 0)
        val header = ui.header("Мониторы") { finishAfterTransition() }
        header.getChildAt(0).transitionName = "panelTitle"
        root.addView(header, ui.lp(Ui.MATCH, left = D.TINY, right = D.TINY, bottom = D.SPACE))
        panel = MultiDisplayPanel(this, ui, VisionSession.prefs)
        panel.selected = savedInstanceState?.getInt("selection", panel.selected) ?: panel.selected
        panel.id = android.R.id.list
        root.addView(panel, ui.lp(Ui.MATCH, 0, 1f))
        ui.install(this, root)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("selection", panel.selected)
        super.onSaveInstanceState(outState)
    }

    override fun onResume() {
        super.onResume()
        VisionSession.setPhoneActivity(this)
    }
}
