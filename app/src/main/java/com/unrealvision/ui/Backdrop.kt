package com.unrealvision.ui

import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/** A view group that shows panes of [Glass] in front of a picture of its own. */
interface GlassStage {
    /** Null where Android cannot blur (before 12): the panes are then painted, not ground. */
    val backdrop: Backdrop?

    /**
     * Draws what lies behind the glass of [level], in the stage's own pixels. Never anything with
     * glass of the same or a higher level in it: a pane cannot stand behind itself.
     */
    fun drawBehind(canvas: Canvas, level: Int)

    /** Which picture is behind the glass within the stage's direct child [child]: 0, 1 or 2; -1 for none. */
    fun levelBehind(child: View): Int

    /** The animation matrix [view] is drawn through, if the stage has given it one. */
    fun planeOf(view: View): Matrix?

    /** The part of the stage that is on the display. */
    fun visibleArea(out: RectF)
}

/**
 * What lies behind the glass, blurred, once per frame for all panes and for both eyes.
 *
 * Per level that is asked for:
 *
 *     clear     a layer a quarter of the display wide and high: the same render nodes of the
 *               same views (a TextureView's picture included) drawn once more, small
 *     blurred   clear seen through colour and blur
 *     held      blurred, kept in a layer of its own; without it every pane, with a clip of its own,
 *               would have the blur computed again
 *
 * and per pane:
 *
 *     lens      a layer half as wide and high as the pane, twice over: held, moved so that it
 *               stands where it stands on the display, and clear below it for the rim; seen
 *               through the lens program (which is fixed for a size)
 *     skin      no layer: body, rim and highlight, drawn straight into the frame
 *
 * All of it is refreshed just before a frame is drawn, and only while a pane is to be seen. What
 * is recorded is a dozen commands; the picture itself is made on the render thread.
 */
@RequiresApi(Build.VERSION_CODES.S)
class Backdrop(private val stage: View, private val behind: GlassStage) : ViewTreeObserver.OnPreDrawListener {
    private class Level {
        val clear = RenderNode("uv behind glass")
        val blurred = RenderNode("uv behind glass, blurring")
        val held = RenderNode("uv behind glass, blurred")
        var frame = -1L
    }

    private val levels = Array(LEVELS) { Level() }
    private val panes = ArrayList<GlassPane>()
    private val area = RectF()
    private var frame = 0L
    private var blurFor = 0f

    /** Compiled for the first pane that is shown; null before Android 13. */
    internal val shaders: GlassShaders? by lazy(LazyThreadSafetyMode.NONE) { if (Build.VERSION.SDK_INT >= 33 && !plain) GlassShaders() else null }

    /** How soft: the blur's radius in dp, and what a dp is here. */
    var radius = 24f
    var density = 1f

    /** Milky glass for a light page with dark text on it, instead of dusky glass for white text. */
    var bright = false

    /**
     * Where the lamp stands that the rims reflect, in the stage's pixels. It belongs to the room:
     * moved against the head it makes the highlights glide along the edges.
     */
    var lampX = 0f
        private set
    var lampY = 0f
        private set

    /** The head looks [yaw] / [pitch] radians right / up of the front; [focal] pixels are a radian. */
    fun look(yaw: Double, pitch: Double, focal: Double) {
        behind.visibleArea(area)
        lampX = area.left + area.width() * LAMP_X - (yaw * focal * LAMP_GAIN).toFloat()
        lampY = area.top + area.height() * LAMP_Y + (pitch * focal * LAMP_GAIN).toFloat()
    }

    fun attach() {
        stage.viewTreeObserver.removeOnPreDrawListener(this)
        stage.viewTreeObserver.addOnPreDrawListener(this)
    }

    fun detach() {
        stage.viewTreeObserver.removeOnPreDrawListener(this)
        for (pane in panes) pane.release()
        panes.clear()
        for (level in levels) {
            level.clear.discardDisplayList()
            level.blurred.discardDisplayList()
            level.held.discardDisplayList()
            level.frame = -1L
        }
    }

    override fun onPreDraw(): Boolean {
        frame++
        // Out of sight, as behind the VR player, nothing is recorded.
        if (panes.isEmpty() || !stage.isShown) return true
        var i = panes.size
        while (--i >= 0) {
            val pane = panes[i]
            // A pane whose view went away stays away until it is drawn again.
            if (!pane.owner.isAttachedToWindow) {
                pane.release()
                panes.removeAt(i)
            } else if (pane.locate(behind, stage)) {
                refresh(pane)
            }
        }
        return true
    }

    /** Called while [pane] is being drawn: from now on it is kept up to date. */
    internal fun show(pane: GlassPane): Boolean {
        if (pane !in panes) panes.add(pane)
        if (pane.frame == frame) return true
        if (!pane.locate(behind, stage)) return false
        refresh(pane)
        return true
    }

    private fun refresh(pane: GlassPane) {
        val level = levels[pane.level]
        if (level.frame != frame) {
            level.frame = frame
            record(level, pane.level)
        }
        pane.frame = frame
        pane.record(level.held, level.clear, area, SMALL, this)
    }

    private fun record(level: Level, index: Int) {
        behind.visibleArea(area)
        val width = ceil(area.width() * SMALL).toInt().coerceAtLeast(1)
        val height = ceil(area.height() * SMALL).toInt().coerceAtLeast(1)
        val blur = radius * density * SMALL
        if (blur != blurFor) {
            blurFor = blur
            val effect = effect(blur)
            for (each in levels) {
                each.clear.setUseCompositingLayer(true, null)
                each.blurred.setRenderEffect(effect)
                each.held.setUseCompositingLayer(true, null)
            }
        }
        level.clear.setPosition(0, 0, width, height)
        val canvas = level.clear.beginRecording()
        try {
            canvas.scale(SMALL, SMALL)
            canvas.translate(-area.left, -area.top)
            behind.drawBehind(canvas, index)
        } finally {
            level.clear.endRecording()
        }
        wrap(level.blurred, level.clear, width, height)
        wrap(level.held, level.blurred, width, height)
    }

    private fun wrap(outer: RenderNode, inner: RenderNode, width: Int, height: Int) {
        outer.setPosition(0, 0, width, height)
        val canvas = outer.beginRecording()
        try {
            canvas.drawRenderNode(inner)
        } finally {
            outer.endRecording()
        }
    }

    /** More colour first, then the blur: glass gathers the light of what is behind it. */
    private fun effect(radius: Float): RenderEffect {
        val colours = ColorMatrix().apply { setSaturation(SATURATION) }
        // Without the lens program nothing holds bright pictures back later on.
        if (shaders == null && !bright) colours.postConcat(ColorMatrix().apply { setScale(0.5f, 0.5f, 0.5f, 1f) })
        return RenderEffect.createBlurEffect(
            radius, radius, RenderEffect.createColorFilterEffect(ColorMatrixColorFilter(colours)), Shader.TileMode.CLAMP,
        )
    }

    companion object {
        private const val LEVELS = 3
        private const val SMALL = 0.25f
        private const val SATURATION = 1.7f
        private const val LAMP_X = 0.30f
        private const val LAMP_Y = -0.12f

        /** The lamp hangs well beyond the windows, so it moves less than the room does. */
        private const val LAMP_GAIN = 1.6

        /** Painted glass everywhere, or no programs: for comparing, and for a phone that stumbles over them. */
        @JvmStatic var off = false
        @JvmStatic var plain = false

        /** The stage [view] stands on. */
        fun stageOf(view: View): GlassStage? {
            var at: Any? = view.parent
            while (at is View) {
                if (at is GlassStage) return at
                at = at.parent
            }
            return null
        }
    }
}

/** One pane of ground glass: the nodes behind a [Glass] drawable. */
@RequiresApi(Build.VERSION_CODES.S)
internal class GlassPane(val owner: View, private val radius: Float, private val dp: Float, private val body: Int) {
    private val lens = RenderNode("uv glass")
    private val skin = RenderNode("uv glass skin")
    private val paint = Paint()
    private val toStage = Matrix()
    private val fromStage = Matrix()
    private val lamp = FloatArray(2)
    private val outline = Outline()

    var left = 0
        private set
    var top = 0
        private set
    private var width = 0
    private var height = 0
    private var resized = true
    private var share = 1f

    /** Height of the pane in the lens's layer. */
    private var sheet = 0
    private var litX = Float.NaN
    private var litY = Float.NaN

    /** Which picture is behind it, and the frame it was last brought up to date for. */
    var level = 0
        private set
    var frame = -1L

    fun setBounds(left: Int, top: Int, right: Int, bottom: Int) {
        this.left = left
        this.top = top
        if (right - left == width && bottom - top == height) return
        width = right - left
        height = bottom - top
        resized = true
    }

    fun setAlpha(alpha: Float) {
        lens.alpha = alpha
        skin.alpha = alpha
    }

    fun release() {
        lens.discardDisplayList()
        skin.discardDisplayList()
        frame = -1L
        litX = Float.NaN
    }

    /** Works out where on the stage the pane stands; false while there is nothing of it to be seen. */
    fun locate(behind: GlassStage, stage: View): Boolean {
        if (width <= 0 || height <= 0) return false
        toStage.setTranslate(left.toFloat(), top.toFloat())
        var view = owner
        while (true) {
            if (view.visibility != View.VISIBLE || view.alpha <= 0f) return false
            toStage.postConcat(view.matrix)
            behind.planeOf(view)?.let { toStage.postConcat(it) }
            val parent = view.parent as? View ?: return false
            toStage.postTranslate((view.left - parent.scrollX).toFloat(), (view.top - parent.scrollY).toFloat())
            if (parent === stage) break
            view = parent
        }
        level = behind.levelBehind(view)
        return level >= 0 && toStage.invert(fromStage)
    }

    fun record(held: RenderNode, clear: RenderNode, area: RectF, small: Float, backdrop: Backdrop) {
        val shaders = backdrop.shaders
        if (resized) {
            resized = false
            litX = Float.NaN
            share = if (shaders == null) 1f else if (max(width, height) > FULL_UP_TO * dp) 0.5f else 1f
            sheet = ceil(height * share).toInt()
            lens.setPosition(0, 0, ceil(width * share).toInt(), if (shaders == null) sheet else 2 * sheet)
            skin.setPosition(0, 0, width, height)
            if (Build.VERSION.SDK_INT >= 33 && shaders != null) {
                grind(shaders, backdrop.bright)
            } else {
                val r = minOf(radius, minOf(width, height) / 2f)
                outline.setRoundRect(0, 0, width, height, r)
                lens.setOutline(outline)
                lens.clipToOutline = true
            }
        }
        // Drawn through the inverse of its own place, the picture stands still behind the pane.
        val canvas = lens.beginRecording()
        try {
            project(canvas, held, area, small, 0)
            if (shaders != null) project(canvas, clear, area, small, sheet)
        } finally {
            lens.endRecording()
        }
        if (Build.VERSION.SDK_INT >= 33 && shaders != null) light(shaders, backdrop)
    }

    /** Draws [picture] of the stage as seen from the pane, [down] pixels down in the lens's layer. */
    private fun project(canvas: Canvas, picture: RenderNode, area: RectF, small: Float, down: Int) {
        val save = canvas.save()
        canvas.clipRect(0, down, lens.width, down + sheet)
        canvas.translate(0f, down.toFloat())
        canvas.scale(share, share)
        canvas.concat(fromStage)
        canvas.translate(area.left, area.top)
        canvas.scale(1 / small, 1 / small)
        canvas.drawRenderNode(picture)
        canvas.restoreToCount(save)
    }

    /** What stays the same as long as the pane keeps its size. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun grind(shaders: GlassShaders, bright: Boolean) {
        val short = minOf(width, height).toFloat()
        val reach = GlassShaders.reach(radius, short)
        val band = minOf(BAND * dp, short * 0.42f) * share
        with(shaders.lens) {
            setFloatUniform("size", width * share, height * share)
            setFloatUniform("corner", reach * share, GlassShaders.exponent(radius, short, reach))
            setFloatUniform("sheet", sheet.toFloat())
            setFloatUniform("band", band)
            setFloatUniform("bend", band * BEND)
            if (bright) setFloatUniform("tone", 1f, 1000f, 0f) else setFloatUniform("tone", TONE_GAIN, TONE_TOP, 1f)
            lens.setRenderEffect(RenderEffect.createRuntimeShaderEffect(this, "content"))
        }
    }

    /** The skin is drawn again only when the highlight has moved far enough to be seen. */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun light(shaders: GlassShaders, backdrop: Backdrop) {
        lamp[0] = backdrop.lampX
        lamp[1] = backdrop.lampY
        fromStage.mapPoints(lamp)
        val x = lamp[0] - width / 2f
        // However low the pane hangs, its lamp is near enough above it to make a spot, not a haze.
        val y = lamp[1].coerceIn(-LAMP_FAR * dp, -LAMP_NEAR * dp) - height / 2f
        if (abs(x - litX) < STEP * dp && abs(y - litY) < STEP * dp) return
        litX = x
        litY = y
        val short = minOf(width, height).toFloat()
        val reach = GlassShaders.reach(radius, short)
        with(shaders.skin) {
            setFloatUniform("size", width.toFloat(), height.toFloat())
            setFloatUniform("corner", reach, GlassShaders.exponent(radius, short, reach))
            setFloatUniform("light", x, y)
            setFloatUniform("dp", dp)
            setFloatUniform("shine", 1f)
            setFloatUniform(
                "body", (body shr 16 and 0xFF) / 255f, (body shr 8 and 0xFF) / 255f, (body and 0xFF) / 255f, (body ushr 24) / 255f,
            )
            paint.shader = this
        }
        val canvas = skin.beginRecording()
        try {
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        } finally {
            skin.endRecording()
        }
    }

    fun draw(canvas: Canvas) {
        val save = canvas.save()
        canvas.translate(left.toFloat(), top.toFloat())
        val inner = canvas.save()
        canvas.clipRect(0, 0, width, height)
        canvas.scale(1 / share, 1 / share)
        canvas.drawRenderNode(lens)
        canvas.restoreToCount(inner)
        if (skin.hasDisplayList()) canvas.drawRenderNode(skin)
        canvas.restoreToCount(save)
    }

    /** True when the skin has to be painted by the drawable, for want of programs. */
    val bare: Boolean get() = !skin.hasDisplayList()

    private companion object {
        /** Panes longer than this many dp are looked through at half their resolution. */
        const val FULL_UP_TO = 220f

        /** The ground rim in dp, and how much farther in it looks than it is wide. */
        const val BAND = 18f
        const val BEND = 1.25f

        /** Dark and middling light comes through this much brighter, nothing brighter than that much. */
        const val TONE_GAIN = 1.25f
        const val TONE_TOP = 0.42f
        const val LAMP_NEAR = 60f
        const val LAMP_FAR = 150f
        const val STEP = 0.75f
    }
}
