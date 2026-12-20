package com.unrealvision.scene

import android.app.Activity
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Palette

/**
 * The app's home on the glasses' display. In direct mode it is the launcher that apps start on
 * top of; in the virtual-display modes it stays in front and draws the app windows itself.
 */
class GlassesActivity : Activity(), SceneHost {
    private var scene: GlassesScene? = null
    private var preferredModeId = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(ColorDrawable(Palette.BLACK))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val attributes = window.attributes
        attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        window.attributes = attributes
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)

        if (!onGlasses()) {
            // Some phones refuse to start activities on the external display and put it on the
            // phone instead. Let the session fall back to a presentation window.
            finish()
            VisionSession.onSceneMisplaced()
            return
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                VisionSession.goBack()
            }
        }
        val created = GlassesScene(this)
        setContentView(StereoFrame(this, created))
        scene = created
        VisionSession.attachScene(created, this)
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        scene?.let { VisionSession.onSceneFront(it, true) }
    }

    override fun onPause() {
        scene?.let { VisionSession.onSceneFront(it, false) }
        super.onPause()
    }

    override fun onDestroy() {
        scene?.let { VisionSession.detachScene(it) }
        scene = null
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (scene != null && !onGlasses()) {
            // The glasses were unplugged and Android moved this task to the phone's screen.
            finish()
            return
        }
        VisionSession.onSceneConfigurationChanged()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        VisionSession.goBack()
    }

    private fun onGlasses(): Boolean = VisionSession.isGlassesDisplay(display)

    private fun hideSystemBars() {
        val controller = window.insetsController ?: return
        controller.hide(WindowInsets.Type.systemBars())
        controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    // ------------------------------------------------------------ SceneHost

    override fun setPreferredDisplayMode(modeId: Int) {
        if (modeId == preferredModeId) return
        preferredModeId = modeId
        val attributes = window.attributes
        attributes.preferredDisplayModeId = modeId
        window.attributes = attributes
    }

    override fun yieldToApps() {}

    /** The session restarts this activity to bring it forward; a running instance cannot. */
    override fun bringToFront(): Boolean = false

    override fun close() {
        finish()
    }
}
