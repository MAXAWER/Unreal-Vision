package com.unrealvision.scene

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RectF
import android.view.Gravity
import android.widget.FrameLayout
import com.unrealvision.core.layout.Stereo3d
import com.unrealvision.core.layout.Video3d
import com.unrealvision.ui.Palette

/**
 * The scene's parent on the glasses' display, and what gives it depth.
 *
 * With the glasses in side-by-side mode the display is twice as wide as one eye's picture: the
 * scene is laid out for one eye and drawn twice, once per eye, each copy shifted sideways by
 * the disparity of the chosen viewing distance. The scene's view tree is recorded once; only the
 * few drawing operations here differ between the eyes.
 *
 * For a 3D video the focused window's picture is split as well: each eye gets its half of it,
 * stretched over the window. That split has to happen before the head-tracking warp, so while it
 * is on the scene hands its warp to this view ([setSceneWarp]) instead of drawing through it.
 */
@SuppressLint("ViewConstructor")
class StereoFrame(context: Context, val scene: GlassesScene) : FrameLayout(context) {

    /** The display holds two eyes' pictures side by side. */
    var stereo = false
        private set

    /** Pixels each eye's picture is moved: the left one right, the right one left. */
    private var shift = 0f

    private var split = Video3d.OFF
    private var swap = false
    private val content = RectF()
    private var sceneWarp: Matrix? = null
    private val plain = Matrix()
    private val splitMatrix = Matrix()
    private val source = RectF()
    private val location = IntArray(2)

    /** Something drawn over the whole display instead of the scene (the VR player). */
    private var immersive: android.view.View? = null

    /** Shows [view] over the whole display, both eyes, in place of the scene; null for the scene. */
    fun setImmersive(view: android.view.View?) {
        if (immersive === view) return
        immersive?.let { removeView(it) }
        immersive = view
        if (view != null) addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        scene.visibility = if (view != null) INVISIBLE else VISIBLE
    }

    /** True while the scene's warp is drawn here rather than by the scene itself. */
    val takesWarp: Boolean get() = splitting && !onPlane

    private val splitting: Boolean get() = split != Video3d.OFF && !content.isEmpty

    /** The split window hangs on a plane of its own, drawn through [plane] by the scene. */
    private var onPlane = false
    private val plane = Matrix()
    private val unplane = Matrix()
    private val outline = android.graphics.Path()

    /** Where the split window's plane is this frame: canvas pixels to display pixels. */
    fun setPlane(values: FloatArray) {
        if (!onPlane || !splitting) return
        plane.setValues(values)
        invalidate()
    }

    init {
        setBackgroundColor(Palette.BLACK)
        addView(scene, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
    }

    /** Draws one picture per eye ([on]), each moved by [disparityPixels]. */
    fun setStereo(on: Boolean, disparityPixels: Float) {
        val moved = if (on) disparityPixels else 0f
        if (stereo == on && shift == moved) return
        val relayout = stereo != on
        stereo = on
        shift = moved
        if (relayout) requestLayout()
        invalidate()
    }

    /**
     * Shows the window part [rect] (scene pixels; null for none) as a [format] 3D video, the
     * eyes swapped with [swapEyes].
     */
    fun setSplit(format: Video3d, swapEyes: Boolean, rect: RectF?, planar: Boolean = false) {
        val before = takesWarp
        val planeBefore = onPlane
        onPlane = planar
        val target = if (format == Video3d.OFF || rect == null || rect.isEmpty) Video3d.OFF else format
        if (target == split && swapEyes == swap && planeBefore == planar && (rect == null || rect == content)) return
        split = target
        swap = swapEyes
        if (rect == null || target == Video3d.OFF) content.setEmpty() else content.set(rect)
        if (before != takesWarp) scene.onWarpRouteChanged()
        invalidate()
    }

    /** The scene's warp (scene pixels to display pixels), or null to draw it plainly. */
    fun setSceneWarp(values: FloatArray?) {
        if (values == null) {
            if (sceneWarp == null) return
            sceneWarp = null
        } else {
            val matrix = sceneWarp ?: Matrix().also { sceneWarp = it }
            matrix.setValues(values)
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (!stereo) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val eye = width / 2
        val params = scene.layoutParams
        val childWidth = if (params.width >= 0) params.width else eye
        val childHeight = if (params.height >= 0) params.height else height
        scene.measure(
            MeasureSpec.makeMeasureSpec(childWidth, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(childHeight, MeasureSpec.EXACTLY),
        )
        immersive?.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
        setMeasuredDimension(width, height)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        if (!stereo) {
            super.onLayout(changed, left, top, right, bottom)
            return
        }
        // Centred on the left eye's half; the right eye's copy is drawn, not laid out.
        val eye = (right - left) / 2
        val childLeft = (eye - scene.measuredWidth) / 2
        val childTop = (bottom - top - scene.measuredHeight) / 2
        scene.layout(childLeft, childTop, childLeft + scene.measuredWidth, childTop + scene.measuredHeight)
        immersive?.layout(0, 0, right - left, bottom - top)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (immersive != null || (!stereo && !splitting)) {
            super.dispatchDraw(canvas)
            return
        }
        getLocationOnScreen(location)
        if (!stereo) {
            // A 3D video on a 2D picture: one eye's half, without the doubled image.
            drawEye(canvas, Stereo3d.LEFT)
            return
        }
        val eye = width / 2f
        for (index in 0 until 2) {
            val save = canvas.save()
            canvas.clipRect(index * eye, 0f, (index + 1) * eye, height.toFloat())
            canvas.translate(index * eye + if (index == Stereo3d.LEFT) shift else -shift, 0f)
            drawEye(canvas, index)
            canvas.restoreToCount(save)
        }
    }

    /**
     * The window on its plane again, showing only this eye's half of the picture. The scene draws
     * a point p of the canvas at M·p, M being the plane's matrix; the half is wanted at M·S·p, S
     * stretching it over the window. So the whole scene is drawn once more through M·S·M⁻¹, and
     * only where the window is.
     */
    private fun drawPlaneSplit(canvas: Canvas, eye: Int) {
        if (!plane.invert(unplane)) return
        eyeSplit(eye)
        outline.reset()
        outline.addRect(content, android.graphics.Path.Direction.CW)
        outline.transform(plane)
        val save = canvas.save()
        canvas.translate(-location[0].toFloat(), -location[1].toFloat())
        canvas.clipPath(outline)
        canvas.concat(plane)
        canvas.concat(splitMatrix)
        canvas.concat(unplane)
        canvas.translate(location[0].toFloat(), location[1].toFloat())
        drawChild(canvas, scene, drawingTime)
        canvas.restoreToCount(save)
    }

    /** Sets [splitMatrix] to stretch [eye]'s part of the window over all of it. */
    private fun eyeSplit(eye: Int) {
        val part = Stereo3d.sourceRect(split, eye, swap)
        source.set(
            content.left + part[0] * content.width(),
            content.top + part[1] * content.height(),
            content.left + part[2] * content.width(),
            content.top + part[3] * content.height(),
        )
        splitMatrix.setRectToRect(source, content, Matrix.ScaleToFit.FILL)
    }

    private fun drawEye(canvas: Canvas, eye: Int) {
        if (!takesWarp) {
            drawChild(canvas, scene, drawingTime)
            if (splitting) drawPlaneSplit(canvas, eye)
            return
        }
        val warp = sceneWarp ?: plain.also {
            it.setTranslate((location[0] + scene.left).toFloat(), (location[1] + scene.top).toFloat())
        }
        // The whole scene, then the window again on top of itself, split for this eye.
        var save = canvas.save()
        canvas.translate(-location[0].toFloat(), -location[1].toFloat())
        canvas.concat(warp)
        canvas.translate(-scene.left.toFloat(), -scene.top.toFloat())
        drawChild(canvas, scene, drawingTime)
        canvas.restoreToCount(save)

        eyeSplit(eye)
        save = canvas.save()
        canvas.translate(-location[0].toFloat(), -location[1].toFloat())
        canvas.concat(warp)
        canvas.clipRect(content)
        canvas.concat(splitMatrix)
        canvas.clipRect(source)
        canvas.translate(-scene.left.toFloat(), -scene.top.toFloat())
        drawChild(canvas, scene, drawingTime)
        canvas.restoreToCount(save)
    }
}
