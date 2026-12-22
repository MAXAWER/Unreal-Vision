package com.unrealvision.phone

import android.app.Activity
import android.os.Bundle
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.ScreensPanel
import com.unrealvision.ui.Ui

/** The choice of screens on the phone; the same page is on Home on the glasses. */
class ScreensActivity : Activity() {
    private lateinit var panel: ScreensPanel
    private val listener: () -> Unit = { panel.refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VisionSession.init(this)
        val ui = Ui.forPhone(this)
        val root = ui.column()
        root.setPadding(ui.dp(D.SPACE), ui.dp(D.INSET), ui.dp(D.SPACE), 0)
        val header = ui.header("Экраны") { finishAfterTransition() }
        header.getChildAt(0).transitionName = "panelTitle"
        root.addView(header, ui.lp(Ui.MATCH, left = D.TINY, right = D.TINY, bottom = D.SPACE))
        panel = ScreensPanel(this, ui)
        panel.id = android.R.id.list
        root.addView(panel, ui.lp(Ui.MATCH, 0, 1f))
        ui.install(this, root)
    }

    override fun onStart() {
        super.onStart()
        VisionSession.addListener(listener)
        panel.refresh()
    }

    override fun onStop() {
        VisionSession.removeListener(listener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        VisionSession.setPhoneActivity(this)
    }
}
