package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import com.unrealvision.R
import com.unrealvision.Scenery
import com.unrealvision.core.scenery.SceneryPainter
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Glide
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui
import java.util.concurrent.Executors
import kotlin.math.tan

/**
 * What surrounds the windows: a place painted all the way round, looked around in by turning the
 * head. The room is the default and draws nothing, which on the glasses is the real room.
 */
class SceneryView(context: Context) : View(context) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val placement = Matrix()
    private var shader: BitmapShader? = null
    private var kind = Scenery.ROOM
    private var strength = 0f
    private var yaw = 0.0
    private var pitch = 0.0
    private var focal = 2595.0

    /** Shows [next]; the picture is painted in the background and fades in. */
    fun show(next: Scenery) {
        if (next == kind) return
        kind = next
        if (next == Scenery.ROOM) {
            animateTo(0f)
            return
        }
        paintLater(next) { bitmap ->
            if (kind != next) return@paintLater
            shader = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.CLAMP)
            strength = 0f
            animateTo(1f)
        }
    }

    private var fading: android.animation.ValueAnimator? = null

    private fun animateTo(target: Float) {
        // One that still fades out would take the next picture with it at its end.
        fading?.cancel()
        fading = android.animation.ValueAnimator.ofFloat(strength, target).apply {
            duration = 900L
            addUpdateListener {
                strength = it.animatedValue as Float
                if (strength == 0f && target == 0f) shader = null
                invalidate()
            }
            start()
        }
    }

    /** The view points [yaw] / [pitch] radians right / up of the space's middle. */
    fun look(yaw: Double, pitch: Double, focal: Double) {
        if (shader == null) return
        if (kotlin.math.abs(yaw - this.yaw) < 1e-5 && kotlin.math.abs(pitch - this.pitch) < 1e-5 && focal == this.focal) return
        this.yaw = yaw
        this.pitch = pitch
        this.focal = focal
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val picture = shader ?: return
        // Around the middle of the view an angle is as many pixels as the focal length times it.
        val scale = (2 * Math.PI * focal / SceneryPainter.WIDTH).toFloat()
        val horizon = height / 2f + (tan(pitch) * focal).toFloat()
        placement.setScale(scale, scale)
        placement.postTranslate(
            width / 2f - (yaw * focal).toFloat() - scale * SceneryPainter.WIDTH / 2f,
            horizon - scale * SceneryPainter.HORIZON,
        )
        picture.setLocalMatrix(placement)
        paint.shader = picture
        paint.alpha = (strength * 255).toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }

    companion object {
        private val painter = Executors.newSingleThreadExecutor()
        private var cached: Pair<Scenery, Bitmap>? = null

        private fun paintLater(kind: Scenery, done: (Bitmap) -> Unit) {
            cached?.let { if (it.first == kind) return done(it.second) }
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            painter.execute {
                val bitmap = bitmapOf(kind, SceneryPainter.WIDTH, SceneryPainter.HEIGHT)
                main.post {
                    cached = kind to bitmap
                    done(bitmap)
                }
            }
        }

        private val small = HashMap<Scenery, Bitmap>()

        /** A small picture of [kind] to choose it by, once it is painted. */
        fun paintSmall(kind: Scenery, done: (Bitmap) -> Unit) {
            small[kind]?.let { return done(it) }
            painter.execute {
                val bitmap = bitmapOf(kind, SMALL, SMALL / 2)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    small[kind] = bitmap
                    done(bitmap)
                }
            }
        }

        private const val SMALL = 480

        fun bitmapOf(kind: Scenery, width: Int, height: Int): Bitmap =
            Bitmap.createBitmap(SceneryPainter.paint(kind, width, height), width, height, Bitmap.Config.ARGB_8888)
    }
}

/** The choice of surroundings, as pictures of them. */
@SuppressLint("ViewConstructor")
class SceneryPicker(context: Context, private val ui: Ui) : FrameLayout(context) {
    private val cards = LinkedHashMap<Scenery, SceneryCard>()

    init {
        clipChildren = false
        val column = ui.column()
        column.clipChildren = false
        column.gravity = Gravity.CENTER_HORIZONTAL
        val title = ui.label("Окружение", D.TITLE - 4, bold = true)
        title.standOut(ui)
        column.addView(title, ui.lp())
        val hint = ui.label("«Комната» прозрачна: вокруг остаётся настоящий мир.", D.LEAD)
        hint.standOut(ui)
        column.addView(hint, ui.lp(top = D.GAP, bottom = D.SECTION))
        for (line in TITLES.chunked(FIRST_ROW)) {
            val row = ui.row()
            row.clipChildren = false
            for ((scenery, name) in line) {
                val card = SceneryCard(context, ui, scenery, name)
                ui.action(card) {
                    VisionSession.prefs.scenery = scenery
                    refresh()
                }
                Touch.lively(card, hover = 1.04f)
                cards[scenery] = card
                row.addView(card, ui.lp(SceneryCard.WIDE, SceneryCard.HIGH, left = D.GAP, right = D.GAP))
            }
            column.addView(row, ui.lp(bottom = D.SPACE))
        }
        addView(column, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        refresh()
    }

    fun refresh() {
        for ((scenery, card) in cards) card.isSelected = VisionSession.prefs.scenery == scenery
    }

    companion object {
        private const val FIRST_ROW = 3

        val TITLES = listOf(
            Scenery.ROOM to "Комната", Scenery.DUSK to "Закат", Scenery.AURORA to "Сияние",
            Scenery.NIGHT to "Ночь", Scenery.STUDIO to "Студия",
        )
    }
}

/** A piece of the surroundings around the horizon, where these pictures live; the ring marks the chosen one. */
@SuppressLint("ViewConstructor")
private class SceneryCard(context: Context, private val ui: Ui, private val scenery: Scenery, name: String) : FrameLayout(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG)
    private var picture: Bitmap? = null
    private var ring = 0f
    private val glide = Glide(this) {
        ring = it.coerceIn(0f, 1f)
        invalidate()
    }

    init {
        setWillNotDraw(false)
        line.style = Paint.Style.STROKE
        val symbol = ImageView(context)
        if (scenery == Scenery.ROOM) {
            symbol.setImageDrawable(ui.glyph(R.drawable.uv_glasses, ui.p.TEXT_DIM, 40))
            addView(symbol, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        }
        val label = ui.label(name, D.LEAD, bold = true)
        ui.pad(label, D.GUTTER, D.SPACE)
        label.standOut(ui)
        addView(label, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.START))
        contentDescription = name
        fill.color = ui.p.FILL
        if (scenery != Scenery.ROOM) SceneryView.paintSmall(scenery) {
            picture = it
            fit()
        }
    }

    override fun setSelected(selected: Boolean) {
        if (selected == isSelected) return
        super.setSelected(selected)
        glide.to(if (selected) 1f else 0f, jump = !isShown)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fit()
    }

    private fun fit() {
        val shown = picture ?: return
        if (width == 0) return
        val shader = BitmapShader(shown, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        val part = Matrix()
        part.setRectToRect(RectF(120f, 55f, 360f, 55f + 240f * height / width), RectF(0f, 0f, width.toFloat(), height.toFloat()), Matrix.ScaleToFit.FILL)
        shader.setLocalMatrix(part)
        fill.shader = shader
        // The colour underneath was there only to wait on.
        fill.color = Palette.BLACK
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val r = ui.dp(D.PLATE).toFloat()
        val room = ui.dp(4f).toFloat()
        canvas.drawRoundRect(room, room, width - room, height - room, r, r, fill)
        line.strokeWidth = ui.density
        line.color = EDGE
        canvas.drawRoundRect(room, room, width - room, height - room, r, r, line)
        if (ring == 0f) return
        line.strokeWidth = ui.dp(2.5f).toFloat()
        line.color = ui.p.ACCENT
        line.alpha = (255 * ring).toInt()
        // It comes in from a little outside.
        val at = line.strokeWidth / 2 - (1 - ring) * room
        canvas.drawRoundRect(at, at, width - at, height - at, r + room - at, r + room - at, line)
    }

    companion object {
        const val WIDE = 240
        const val HIGH = 144
        private const val EDGE = 0x33FFFFFF
    }
}
