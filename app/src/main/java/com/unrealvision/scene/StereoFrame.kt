package com.unrealvision.scene

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import com.unrealvision.ui.Palette

/**
 * The scene's parent on the glasses' display. With the glasses in side-by-side mode the display is
 * twice as wide as one eye's picture: the scene is laid out for one eye, on the left half, and
 * paints both. Something else can take its place over the whole display (the VR player).
 */
@SuppressLint("ViewConstructor")
class StereoFrame(context: Context, val scene: GlassesScene) : FrameLayout(context) {
    /** The display holds two eyes' pictures side by side. */
    var stereo = false
        set(value) {
            if (field == value) return
            field = value
            requestLayout()
        }

    private var immersive: View? = null

    init {
        setBackgroundColor(Palette.BLACK)
        // The scene paints where its planes are seen, which has nothing to do with its own bounds.
        clipChildren = false
        addView(scene, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
    }

    /** Shows [view] over the whole display, both eyes, in place of the scene; null for the scene. */
    fun setImmersive(view: View?) {
        if (immersive === view) return
        immersive?.let { removeView(it) }
        immersive = view
        if (view != null) addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        scene.visibility = if (view != null) INVISIBLE else VISIBLE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val eye = if (stereo) width / 2 else width
        val params = scene.layoutParams
        scene.measure(
            MeasureSpec.makeMeasureSpec(if (params.width >= 0) params.width else eye, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(if (params.height >= 0) params.height else height, MeasureSpec.EXACTLY),
        )
        immersive?.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        // Centred on the only eye's picture, or on the left one's.
        val eye = if (stereo) (right - left) / 2 else right - left
        val childLeft = (eye - scene.measuredWidth) / 2
        val childTop = (bottom - top - scene.measuredHeight) / 2
        scene.layout(childLeft, childTop, childLeft + scene.measuredWidth, childTop + scene.measuredHeight)
        immersive?.layout(0, 0, right - left, bottom - top)
    }
}
