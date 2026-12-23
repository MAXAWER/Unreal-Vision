package com.unrealvision.session

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.unrealvision.a11y.VisionAccessibilityService

/**
 * A black window over everything on the phone, at the lowest brightness: a dark screen that keeps
 * its power. On an AMOLED panel black gives off no light at all. It is gone with the process.
 *
 * [onHold]: three fingers rested on it, the way to light the phone without any button.
 */
class BlackScreen(private val context: Context, private val onHold: () -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private val hold = Runnable { onHold() }
    private var view: View? = null
    private var manager: WindowManager? = null

    /** Android lets this app draw over others. */
    val possible: Boolean get() = VisionAccessibilityService.instance != null || Settings.canDrawOverlays(context)

    val shown: Boolean get() = view != null

    /**
     * Returns false when Android refuses it. [takeTouches]: whatever touches the phone ends here;
     * otherwise it goes to what is below. [rate] is asked of the panel, which the glasses' picture
     * may have to keep in step with.
     */
    @SuppressLint("ClickableViewAccessibility")
    fun show(takeTouches: Boolean, rate: Float): Boolean {
        val params = params(takeTouches, rate)
        try {
            view?.let {
                manager?.updateViewLayout(it, params)
                return true
            }
        } catch (t: Throwable) {
            // The accessibility service it belonged to has come or gone: made anew.
            Log.w(TAG, "the black screen is gone: $t")
            hide()
        }
        if (!possible) return false
        try {
            val base = VisionAccessibilityService.instance ?: context
            val display = base.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return false
            val windowContext = base.createDisplayContext(display).createWindowContext(params.type, null)
            val black = View(windowContext)
            black.setBackgroundColor(Color.BLACK)
            black.setOnTouchListener { _, event ->
                if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount == HOLD_FINGERS) {
                    handler.postDelayed(hold, HOLD_MS)
                } else if (event.actionMasked != MotionEvent.ACTION_MOVE) {
                    handler.removeCallbacks(hold)
                }
                true
            }
            val windows = windowContext.getSystemService(WindowManager::class.java)
            windows.addView(black, params)
            view = black
            manager = windows
            return true
        } catch (t: Throwable) {
            Log.w(TAG, "no black screen: $t")
            hide()
            return false
        }
    }

    fun hide() {
        handler.removeCallbacks(hold)
        val shown = view ?: return
        view = null
        try {
            manager?.removeViewImmediate(shown)
        } catch (t: Throwable) {
            Log.w(TAG, "the black screen was gone already: $t")
        }
        manager = null
    }

    private fun params(takeTouches: Boolean, rate: Float): WindowManager.LayoutParams {
        // As an accessibility overlay it also covers the status bar.
        val type = if (VisionAccessibilityService.instance != null) {
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        } else {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        }
        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (!takeTouches) flags = flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        val match = WindowManager.LayoutParams.MATCH_PARENT
        return WindowManager.LayoutParams(match, match, type, flags, PixelFormat.OPAQUE).apply {
            title = "Unreal Vision black"
            screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_OFF
            preferredRefreshRate = phoneRate(context, rate)
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            setFitInsetsTypes(0)
        }
    }

    private companion object {
        const val TAG = "UnrealVision"
        const val HOLD_FINGERS = 3
        const val HOLD_MS = 700L
    }
}
