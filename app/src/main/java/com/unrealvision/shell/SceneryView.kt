package com.unrealvision.shell

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.unrealvision.Scenery
import com.unrealvision.core.scenery.SceneryPainter
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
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

    private fun animateTo(target: Float) {
        android.animation.ValueAnimator.ofFloat(strength, target).apply {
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

        fun bitmapOf(kind: Scenery, width: Int, height: Int): Bitmap =
            Bitmap.createBitmap(SceneryPainter.paint(kind, width, height), width, height, Bitmap.Config.ARGB_8888)
    }
}

/** The choice of surroundings, as pictures of them. */
@SuppressLint("ViewConstructor")
class SceneryPicker(context: Context, private val ui: Ui) : FrameLayout(context) {
    private val names = LinkedHashMap<Scenery, View>()

    init {
        val column = ui.column()
        column.gravity = Gravity.CENTER_HORIZONTAL
        column.addView(ui.label("Окружение", D.TITLE, bold = true), ui.lp(Ui.WRAP))
        val hint = ui.label("Что видно за окнами. «Комната» прозрачна: вокруг остаётся настоящий мир.", D.BODY, ui.p.TEXT_DIM)
        hint.gravity = Gravity.CENTER
        column.addView(hint, ui.lp(Ui.WRAP, top = D.GAP, bottom = D.SECTION))
        var row = ui.row()
        TITLES.forEachIndexed { index, (scenery, name) ->
            if (index == 0 || index == FIRST_ROW) {
                row = ui.row()
                column.addView(row, ui.lp(Ui.WRAP, bottom = D.SPACE))
            }
            val card = SceneryCard(context, ui, scenery, name)
            ui.action(card) {
                VisionSession.prefs.scenery = scenery
                refresh()
            }
            Touch.lively(card, hover = 1.04f)
            names[scenery] = card
            row.addView(card, ui.lp(Ui.WRAP, left = D.GAP, right = D.GAP))
        }
        addView(column, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        refresh()
    }

    fun refresh() {
        for ((scenery, card) in names) card.isSelected = VisionSession.prefs.scenery == scenery
    }

    companion object {
        private const val FIRST_ROW = 3

        val TITLES = listOf(
            Scenery.ROOM to "Комната", Scenery.DUSK to "Закат", Scenery.AURORA to "Сияние",
            Scenery.NIGHT to "Ночь", Scenery.STUDIO to "Студия",
        )
    }
}

@SuppressLint("ViewConstructor")
private class SceneryCard(context: Context, private val ui: Ui, private val scenery: Scenery, name: String) : FrameLayout(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val picture = if (scenery == Scenery.ROOM) null else SceneryView.bitmapOf(scenery, 480, 240)
    private val label: TextView = ui.label(name, D.SMALL, bold = true)

    init {
        setWillNotDraw(false)
        ui.pad(label, D.SPACE, D.INSET)
        if (scenery == Scenery.ROOM) {
            val symbol = android.widget.ImageView(context)
            symbol.setImageDrawable(ui.glyph(com.unrealvision.R.drawable.uv_glasses, ui.p.TEXT_DIM, 40))
            addView(symbol, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        }
        label.setShadowLayer(ui.dp(4).toFloat(), 0f, 0f, 0xAA000000.toInt())
        addView(label, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.START))
        contentDescription = name
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = super.onMeasure(
        MeasureSpec.makeMeasureSpec(ui.dp(236), MeasureSpec.EXACTLY),
        MeasureSpec.makeMeasureSpec(ui.dp(140), MeasureSpec.EXACTLY),
    )

    override fun onDraw(canvas: Canvas) {
        val r = ui.dp(D.PLATE).toFloat()
        val inset = ui.dp(3f).toFloat()
        paint.style = Paint.Style.FILL
        if (picture != null) {
            val shader = BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            val m = Matrix()
            // The part around the horizon, where these pictures live.
            m.setRectToRect(
                android.graphics.RectF(120f, 55f, 360f, 55f + 240f * height / width), android.graphics.RectF(0f, 0f, width.toFloat(), height.toFloat()),
                Matrix.ScaleToFit.FILL,
            )
            shader.setLocalMatrix(m)
            paint.shader = shader
        } else {
            paint.shader = null
            paint.color = ui.p.FILL
        }
        canvas.drawRoundRect(inset, inset, width - inset, height - inset, r, r, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (isSelected) inset else ui.density
        paint.color = if (isSelected) Palette.WHITE else ui.p.STROKE
        canvas.drawRoundRect(inset / 2, inset / 2, width - inset / 2, height - inset / 2, r + inset / 2, r + inset / 2, paint)
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }
}
