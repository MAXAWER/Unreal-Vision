package com.unrealvision.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.Build
import android.view.View
import android.widget.FrameLayout

/**
 * A page of the phone with glass floating over it: [page] fills the frame, what is put in with
 * [float] lies above it and may have [Ui.floating] as its background, through which the page is
 * seen blurred. [bright] for the light theme, where the glass is milky and the text on it dark.
 */
@SuppressLint("ViewConstructor")
open class GlassFrame(context: Context, private val page: View, bright: Boolean, density: Float) : FrameLayout(context), GlassStage {
    override val backdrop: Backdrop? = if (Build.VERSION.SDK_INT >= 31 && !Backdrop.off) {
        Backdrop(this, this).also {
            it.bright = bright
            it.density = density
        }
    } else {
        null
    }

    /** What the page itself lies on, when that is not this frame's own background. */
    var ground: Drawable? = null

    init {
        addView(page, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun float(view: View, params: LayoutParams) = addView(view, params)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (Build.VERSION.SDK_INT >= 31) backdrop?.attach()
    }

    override fun onDetachedFromWindow() {
        if (Build.VERSION.SDK_INT >= 31) backdrop?.detach()
        super.onDetachedFromWindow()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        if (Build.VERSION.SDK_INT >= 31) backdrop?.look(0.0, 0.0, 1.0)
    }

    override fun drawBehind(canvas: Canvas, level: Int) {
        // What the page lies on has to shine through the glass as well.
        (ground ?: background)?.draw(canvas)
        drawChild(canvas, page, drawingTime)
    }

    override fun levelBehind(child: View): Int = if (child === page) -1 else 1

    override fun planeOf(view: View): Matrix? = null

    override fun visibleArea(out: RectF) = out.set(0f, 0f, width.toFloat(), height.toFloat())
}
