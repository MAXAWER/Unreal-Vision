package com.unrealvision.phone

import android.app.Activity
import android.os.Bundle
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.PhonePage
import com.unrealvision.ui.ScreensPanel
import com.unrealvision.ui.Ui
import com.unrealvision.ui.spread

/** The choice of screens on the phone; the same panel is on Home on the glasses. */
class ScreensActivity : Activity() {
    private lateinit var panel: ScreensPanel
    private val listener: () -> Unit = { panel.refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VisionSession.init(this)
        val ui = Ui.forPhone(this)
        val page = PhonePage(ui, "Экраны") { finishAfterTransition() }
        panel = ScreensPanel(this, ui)
        page.column.addView(panel, ui.lp(Ui.MATCH))
        ui.spread(this, page)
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
