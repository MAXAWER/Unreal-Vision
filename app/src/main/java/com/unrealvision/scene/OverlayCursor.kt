package com.unrealvision.scene

import android.content.Context
import android.graphics.PixelFormat
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import com.unrealvision.input.Dock
import com.unrealvision.input.DockAction
import com.unrealvision.session.VisionSession

/**
 * Draws the cursor and the hands-free dock above other apps on the glasses, for when an app runs
 * there directly and our own scene is covered.
 *
 * The window never takes input. As an accessibility overlay it is trusted by the system; as an
 * ordinary overlay it has to stay translucent enough, or Android would block touches under it.
 * While it is up it also holds the display at the wanted refresh rate.
 */
class OverlayCursor(baseContext: Context, display: Display, private val trusted: Boolean) {
    private val type = if (trusted) {
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
    } else {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    }
    private val windowContext: Context = baseContext.createDisplayContext(display).createWindowContext(type, null)
    private val windowManager = windowContext.getSystemService(WindowManager::class.java)
    private val root = FrameLayout(windowContext)
    private val dockView = DockView(windowContext)
    private val cursor = CursorView(windowContext)
    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        type,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        PixelFormat.TRANSLUCENT,
    )
    private var attached = false
    private val location = IntArray(2)

    val displayId: Int = display.displayId
    val isTrusted: Boolean get() = trusted

    init {
        params.gravity = Gravity.TOP or Gravity.START
        params.title = "Unreal Vision cursor"
        if (!trusted) params.alpha = UNTRUSTED_ALPHA
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        params.setFitInsetsTypes(0)
        root.addView(dockView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        cursor.visibility = View.INVISIBLE
        root.addView(cursor, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT))
    }

    /** Adds the window. Returns false when the system refused it (missing permission). */
    fun attach(): Boolean {
        if (attached) return true
        return try {
            windowManager.addView(root, params)
            attached = true
            true
        } catch (t: Throwable) {
            Log.w(TAG, "could not add the cursor overlay: $t")
            false
        }
    }

    fun update(x: Float, y: Float, visible: Boolean, pressed: Boolean, size: Int, progress: Float) {
        if (!attached) return
        if (!visible) {
            if (cursor.visibility == View.VISIBLE) cursor.visibility = View.INVISIBLE
            return
        }
        root.getLocationOnScreen(location)
        cursor.setSize(size)
        cursor.arrowShape = VisionSession.prefs.cursorArrow
        cursor.setPressed(pressed, redraw = true)
        cursor.setProgress(progress)
        cursor.translationX = x - location[0] - cursor.hotSpotInset
        cursor.translationY = y - location[1] - cursor.hotSpotInset
        if (cursor.visibility != View.VISIBLE) cursor.visibility = View.VISIBLE
    }

    /** Shows [dock] (or nothing, with null), with the [active] actions drawn as switched on. */
    fun showDock(dock: Dock?, active: Set<DockAction>) {
        if (!attached) return
        root.getLocationOnScreen(location)
        dockView.dock = dock
        dockView.active = active
        dockView.originX = -location[0].toFloat()
        dockView.originY = -location[1].toFloat()
        dockView.invalidate()
    }

    fun setPreferredDisplayMode(modeId: Int) {
        if (params.preferredDisplayModeId == modeId) return
        params.preferredDisplayModeId = modeId
        if (attached) {
            try {
                windowManager.updateViewLayout(root, params)
            } catch (t: Throwable) {
                Log.w(TAG, "could not update the cursor overlay: $t")
            }
        }
    }

    fun remove() {
        if (!attached) return
        attached = false
        try {
            windowManager.removeViewImmediate(root)
        } catch (t: Throwable) {
            Log.w(TAG, "could not remove the cursor overlay: $t")
        }
    }

    private companion object {
        const val TAG = "UnrealVision"

        /** Android lets touches through an untrusted overlay only up to this opacity. */
        const val UNTRUSTED_ALPHA = 0.8f
    }
}
