package com.unrealvision.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.widget.HorizontalScrollView
import com.unrealvision.R
import com.unrealvision.Scenery
import com.unrealvision.shell.SceneryPicker
import com.unrealvision.shell.SceneryView
import com.unrealvision.ui.Design as D
import java.util.EnumMap
import java.util.concurrent.Executors

/** The surroundings as a row of pictures that is pushed sideways; the ring lies around the present one. */
@SuppressLint("ViewConstructor")
class SceneryStrip(private val ui: Ui, pick: (Scenery) -> Unit) : HorizontalScrollView(ui.context) {
    private val choices = SceneryPicker.TITLES
    private val cards = PictureCards(ui, choices.map { (scenery, name) -> Look(scenery, name) { ScenerySketch(it, scenery) } }, HIGH) { pick(choices[it].first) }

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        clipToPadding = false
        clipChildren = false
        cards.minimumWidth = ui.dp(choices.size * CARD + (choices.size - 1) * D.INSET)
        addView(cards, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    fun show(scenery: Scenery) = cards.choose(choices.indexOfFirst { it.first == scenery })

    private companion object {
        const val CARD = 128
        const val HIGH = 72
    }
}

/** One of the surroundings, painted small; the room is what the glasses let through. */
@SuppressLint("ViewConstructor")
class ScenerySketch(ui: Ui, private val scenery: Scenery) : SketchView(ui) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val place = Matrix()
    private val part = RectF(WIDE * 0.25f, HIGH * 0.23f, WIDE * 0.75f, 0f)
    private val glasses = if (scenery == Scenery.ROOM) ui.glyph(R.drawable.uv_glasses, ui.p.TEXT_DIM, 30) else null

    init {
        if (scenery != Scenery.ROOM) pictureOf(scenery) {
            paint.shader = BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            settle()
            invalidate()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = settle()

    /** The part around the horizon, where these pictures live. */
    private fun settle() {
        if (width == 0) return
        part.bottom = part.top + part.width() * height / width
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        place.setRectToRect(part, box, Matrix.ScaleToFit.FILL)
        paint.shader?.setLocalMatrix(place)
    }

    override fun onDraw(canvas: Canvas) {
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        val r = dp(D.PLATE - 6)
        if (paint.shader == null) paint.color = ui.p.FILL
        canvas.drawRoundRect(box, r, r, paint)
        glasses?.let {
            canvas.translate((width - it.bounds.width()) / 2f, (height - it.bounds.height()) / 2f)
            it.draw(canvas)
        }
    }

    private companion object {
        const val WIDE = 320
        const val HIGH = 160
        val painter = Executors.newSingleThreadExecutor()
        val painted = EnumMap<Scenery, Bitmap>(Scenery::class.java)

        /** Painted once, away from the main thread, and kept: all four are not even a megabyte. */
        fun pictureOf(scenery: Scenery, done: (Bitmap) -> Unit) {
            painted[scenery]?.let { return done(it) }
            val main = Handler(Looper.getMainLooper())
            painter.execute {
                val bitmap = SceneryView.bitmapOf(scenery, WIDE, HIGH)
                main.post {
                    painted[scenery] = bitmap
                    done(bitmap)
                }
            }
        }
    }
}
