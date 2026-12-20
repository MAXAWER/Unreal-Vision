package com.unrealvision.scene

import android.app.Presentation
import android.content.Context
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Display
import android.view.WindowManager
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Palette

/**
 * Fallback host for the scene on phones that will not start an activity on the external display:
 * a presentation window, which every Android version allows there.
 *
 * A presentation sits above ordinary apps, so in direct mode it is hidden while an app is used
 * and shown again when the user goes home.
 */
class GlassesPresentation(context: Context, display: Display) : Presentation(context, display), SceneHost {
    private var scene: GlassesScene? = null
    private var preferredModeId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.setBackgroundDrawable(ColorDrawable(Palette.BLACK))
        window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val created = GlassesScene(context)
        setContentView(StereoFrame(context, created))
        scene = created
        setOnDismissListener {
            scene?.let { VisionSession.detachScene(it) }
            scene = null
        }
        VisionSession.attachScene(created, this)
    }

    override fun onStart() {
        super.onStart()
        scene?.let { VisionSession.onSceneFront(it, true) }
    }

    override fun onStop() {
        scene?.let { VisionSession.onSceneFront(it, false) }
        super.onStop()
    }

    override fun setPreferredDisplayMode(modeId: Int) {
        if (modeId == preferredModeId) return
        preferredModeId = modeId
        val target = window ?: return
        val attributes = target.attributes
        attributes.preferredDisplayModeId = modeId
        target.attributes = attributes
    }

    // Hiding and showing a dialog again does not go through onStop and onStart.
    override fun yieldToApps() {
        hide()
        scene?.let { VisionSession.onSceneFront(it, false) }
    }

    override fun bringToFront(): Boolean {
        show()
        scene?.let { VisionSession.onSceneFront(it, true) }
        return true
    }

    override fun close() {
        dismiss()
    }
}
