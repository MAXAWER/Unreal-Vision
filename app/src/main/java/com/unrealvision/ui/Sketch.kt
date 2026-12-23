package com.unrealvision.ui

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A small drawing that shows what a choice does. The one that is chosen takes on the accent. Those
 * that [moves] do so slowly, and only while somebody can see them.
 */
@SuppressLint("ViewConstructor")
abstract class SketchView(protected val ui: Ui, private val moves: Boolean = false) : View(ui.context), Motion.Moving {
    protected val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    protected val box = RectF()
    private val seen = Rect()

    /** Seconds into the loop of [LOOP] seconds. A drawing that must not move shows the most telling moment. */
    protected var time = STILL
        private set

    /** 0 beside the chosen one, 1 when it is the chosen one itself. */
    private var glow = 0f
    private val light = Glide(this) {
        glow = it.coerceIn(0f, 1f)
        invalidate()
    }

    fun lit(on: Boolean) = light.to(if (on) 1f else 0f, jump = !isShown || !isLaidOut)

    /** What the drawing is about: a window, a finger. */
    protected val body: Int get() = Toggle.blend(quiet, ui.p.ACCENT, glow)

    /** What stands around it. */
    protected val line: Int = ui.p.TEXT_FAINT
    private val quiet = if (ui.phone) ui.p.TEXT_FAINT else 0xFF8C9098.toInt()

    protected fun dp(value: Float) = value * ui.density

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && moves && !Motion.still) {
            time = 0f
            Motion.start(this)
        }
    }

    override fun step(dt: Double): Boolean {
        if (!isShown || !isAttachedToWindow) return false
        time = ((time + dt) % LOOP).toFloat()
        // Scrolled out of sight it goes on, but costs nothing.
        if (getLocalVisibleRect(seen)) invalidate()
        return true
    }

    protected companion object {
        const val LOOP = 4.0
        const val STILL = 1.15f
    }
}

/** How much of the view a new window takes, the view being the dashed frame. */
@SuppressLint("ViewConstructor")
class SizeSketch(ui: Ui, private val share: Float) : SketchView(ui) {
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).also {
        it.style = Paint.Style.STROKE
        it.strokeWidth = dp(1.5f)
        it.pathEffect = android.graphics.DashPathEffect(floatArrayOf(dp(3.5f), dp(3f)), 0f)
    }

    override fun onDraw(canvas: Canvas) {
        val w = minOf(width * 0.80f, height * 0.78f * 16 / 9)
        val h = w * 9 / 16
        val x = width / 2f
        val y = height / 2f
        pen.color = body
        box.set(x - w * share / 2, y - h * share / 2, x + w * share / 2, y + h * share / 2)
        val r = dp(4f) * share.coerceAtLeast(0.8f)
        canvas.drawRoundRect(box, r, r, pen)
        box.set(x - w / 2, y - h / 2, x + w / 2, y + h / 2)
        // Over a window that is larger than the view its edge has to be light.
        dash.color = if (share > 1) 0xD9FFFFFF.toInt() else line
        canvas.drawRoundRect(box, dp(5f), dp(5f), dash)
    }
}

/** A head seen from above that looks around, and what the windows before it do. */
@SuppressLint("ViewConstructor")
class FollowSketch(ui: Ui, private val how: How) : SketchView(ui, moves = true) {
    enum class How { ALONG, STAY, GLUED }

    private val nose = Path()

    override fun onDraw(canvas: Canvas) {
        val head = height * 0.145f
        val x = width / 2f
        val y = height * 0.80f
        val reach = height * 0.66f
        val look = turn(time)
        val desk = when (how) {
            How.ALONG -> turn(time - LAG)
            How.STAY -> 0f
            How.GLUED -> look
        }
        // What it sees.
        box.set(x - reach, y - reach, x + reach, y + reach)
        pen.style = Paint.Style.FILL
        pen.color = (line and 0xFFFFFF) or 0x22000000
        canvas.drawArc(box, look - 90 - VIEW, 2 * VIEW, true, pen)

        pen.style = Paint.Style.STROKE
        pen.strokeCap = Paint.Cap.ROUND
        pen.strokeWidth = dp(5.5f)
        pen.color = body
        for (i in -1..1) canvas.drawArc(box, desk - 90 + i * APART - WIDE / 2, WIDE, false, pen)

        canvas.save()
        canvas.rotate(look, x, y)
        pen.style = Paint.Style.FILL
        pen.color = Toggle.blend(line, ui.p.TEXT, 0.35f)
        nose.rewind()
        nose.moveTo(x - head * 0.32f, y - head * 0.9f)
        nose.lineTo(x, y - head * 1.38f)
        nose.lineTo(x + head * 0.32f, y - head * 0.9f)
        canvas.drawPath(nose, pen)
        canvas.drawCircle(x, y, head, pen)
        canvas.restore()
    }

    /** Degrees to the right: it looks there, stays a moment, and looks to the other side. */
    private fun turn(at: Float): Float = 27f * (1.45f * sin(at / LOOP.toFloat() * 2 * Math.PI.toFloat())).coerceIn(-1f, 1f)

    private companion object {
        const val VIEW = 23f
        const val WIDE = 25f
        const val APART = 38f
        const val LAG = 0.55f
    }
}

/** A window with text as large as it will be there: the larger, the less of it has room. */
@SuppressLint("ViewConstructor")
class TextSketch(ui: Ui, private val scale: Float) : SketchView(ui) {
    private val lines = ArrayList<String>()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val wide = minOf(w * 0.94f, h * 1.7f)
        box.set((w - wide) / 2, dp(2f), (w + wide) / 2, h - dp(2f))
        pen.typeface = Fonts.get(500, Design.CAPTION)
        pen.textSize = h * 0.165f * scale
        lines.clear()
        var line = ""
        for (word in WORDS) {
            val longer = if (line.isEmpty()) word else "$line $word"
            if (line.isEmpty() || pen.measureText(longer) <= box.width() - 2 * dp(EDGE)) {
                line = longer
            } else {
                lines += line
                line = word
            }
        }
        val room = ((box.height() - 2 * dp(EDGE) + pen.textSize * (SPACING - 1)) / (pen.textSize * SPACING)).toInt()
        while (lines.size > room) lines.removeAt(lines.size - 1)
    }

    override fun onDraw(canvas: Canvas) {
        pen.color = (body and 0xFFFFFF) or 0x2E000000
        canvas.drawRoundRect(box, dp(7f), dp(7f), pen)
        pen.color = Toggle.blend(ui.p.TEXT_DIM, ui.p.TEXT, 0.5f)
        var y = box.centerY() - pen.textSize * SPACING * (lines.size - 1) / 2 + pen.textSize * 0.36f
        for (i in lines.indices) {
            canvas.drawText(lines[i], box.left + dp(EDGE), y, pen)
            y += pen.textSize * SPACING
        }
    }

    private companion object {
        const val EDGE = 6f
        const val SPACING = 1.35f
        val WORDS = "Мы идём в парк у реки, там тепло и тихо, а вечером будем пить чай с пирогом и смотреть новое кино".split(' ')
    }
}

/** The shape of a new window, [wide] by [high]. */
@SuppressLint("ViewConstructor")
class ShapeSketch(ui: Ui, private val wide: Float, private val high: Float) : SketchView(ui) {
    override fun onDraw(canvas: Canvas) {
        val scale = minOf(width * 0.9f / WIDEST, height * 0.94f / HIGHEST)
        val w = wide * scale
        val h = high * scale
        box.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
        pen.color = body
        canvas.drawRoundRect(box, dp(6f), dp(6f), pen)
        pen.color = (Palette.WHITE and 0xFFFFFF) or 0x66000000
        for (i in 0..1) canvas.drawRoundRect(
            box.left + dp(6f), box.top + dp(7f + 7 * i), box.left + w * (if (i == 0) 0.55f else 0.4f), box.top + dp(10f + 7 * i), dp(1.5f), dp(1.5f), pen,
        )
    }

    private companion object {
        const val WIDEST = 1392f
        const val HIGHEST = 1040f
    }
}

/** What fingers do on the phone, and where. */
@SuppressLint("ViewConstructor")
class GestureSketch(ui: Ui, private val kind: Kind) : SketchView(ui, moves = true) {
    enum class Kind { SCROLL, BACK, HOME, WINDOWS, OTHER, DRAG }

    init {
        lit(true)
    }

    override fun onDraw(canvas: Canvas) {
        val h = height - dp(4f)
        val w = h * 0.52f
        val left = (width - w) / 2
        val top = dp(2f)
        box.set(left, top, left + w, top + h)
        pen.style = Paint.Style.FILL
        pen.color = (line and 0xFFFFFF) or 0x24000000
        canvas.drawRoundRect(box, dp(8f), dp(8f), pen)
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = dp(1.5f)
        pen.color = line
        canvas.drawRoundRect(box, dp(8f), dp(8f), pen)
        pen.style = Paint.Style.FILL

        // Two times in a loop: the fingers come, go their way, and lift.
        // Each a little after the one before it, or all six would blink at once.
        val part = (time / LOOP.toFloat() * 2 + 1 - kind.ordinal * 0.11f) % 1f
        val way = smooth((part - 0.18f) / if (kind == Kind.WINDOWS) 0.3f else 0.5f)
        val touch = smooth(part / 0.12f) * (1 - smooth((part - 0.80f) / 0.14f))
        val x = left + w / 2
        val y = top + h / 2
        when (kind) {
            Kind.SCROLL -> for (i in -1..1 step 2) finger(canvas, x + i * dp(6f), y + h * 0.2f, 0f, -h * 0.4f * way, touch)
            Kind.BACK -> finger(canvas, left + dp(1f), y, w * 0.62f * way, 0f, touch)
            Kind.HOME -> finger(canvas, x, top + h - dp(1f), 0f, -h * 0.5f * way, touch)
            Kind.WINDOWS -> {
                finger(canvas, x, top + h - dp(1f), 0f, -h * 0.42f * way, touch)
                pause(canvas, x, top + h - dp(1f) - h * 0.42f, smooth((part - 0.48f) / 0.28f), touch)
            }
            Kind.OTHER -> for (i in -1..1) finger(canvas, x - w * 0.24f, y + i * dp(10f), w * 0.48f * way, 0f, touch)
            Kind.DRAG -> {
                val moved = smooth((part - 0.42f) / 0.34f)
                finger(canvas, x - w * 0.2f, y + h * 0.12f, w * 0.4f * moved, -h * 0.24f * moved, touch)
                pause(canvas, x - w * 0.2f + w * 0.4f * moved, y + h * 0.12f - h * 0.24f * moved, smooth((part - 0.12f) / 0.24f), touch)
            }
        }
    }

    /** A fingertip that came from ([x], [y]) by ([dx], [dy]), with its trail. */
    private fun finger(canvas: Canvas, x: Float, y: Float, dx: Float, dy: Float, there: Float) {
        val r = dp(4.5f)
        val base = body and 0xFFFFFF
        if (abs(dx) + abs(dy) > 1f) {
            pen.style = Paint.Style.STROKE
            pen.strokeCap = Paint.Cap.ROUND
            pen.strokeWidth = 2 * r
            pen.color = base or ((0x40 * there).toInt() shl 24)
            canvas.drawLine(x, y, x + dx, y + dy, pen)
            pen.style = Paint.Style.FILL
        }
        pen.color = base or ((0xFF * there).toInt() shl 24)
        canvas.drawCircle(x + dx, y + dy, r * (0.7f + 0.3f * there), pen)
    }

    /** The finger stays: a circle closes around it. */
    private fun pause(canvas: Canvas, x: Float, y: Float, done: Float, there: Float) {
        val r = dp(9f)
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = dp(2f)
        pen.color = (body and 0xFFFFFF) or ((0xFF * there).toInt() shl 24)
        canvas.drawArc(x - r, y - r, x + r, y + r, -90f, 360f * done, false, pen)
        pen.style = Paint.Style.FILL
    }

    private fun smooth(t: Float): Float = t.coerceIn(0f, 1f).let { it * it * (3 - 2 * it) }
}

/** A gamepad with the names of its buttons on them. */
@SuppressLint("ViewConstructor")
class PadSketch(ui: Ui) : SketchView(ui) {
    private val shell = Path().apply {
        moveTo(66f, 24f)
        lineTo(174f, 24f)
        cubicTo(204f, 24f, 216f, 48f, 223f, 84f)
        cubicTo(229f, 116f, 230f, 138f, 211f, 141f)
        cubicTo(194f, 144f, 186f, 124f, 168f, 108f)
        lineTo(72f, 108f)
        cubicTo(54f, 124f, 46f, 144f, 29f, 141f)
        cubicTo(10f, 138f, 11f, 116f, 17f, 84f)
        cubicTo(24f, 48f, 36f, 24f, 66f, 24f)
        close()
    }

    override fun onDraw(canvas: Canvas) {
        val scale = minOf(width / WIDE, height / HIGH)
        canvas.translate((width - WIDE * scale) / 2, (height - HIGH * scale) / 2)
        canvas.scale(scale, scale)
        pen.style = Paint.Style.FILL
        pen.color = ui.p.FILL_PRESSED
        canvas.drawRoundRect(48f, 9f, 92f, 34f, 9f, 9f, pen)
        canvas.drawRoundRect(148f, 9f, 192f, 34f, 9f, 9f, pen)
        pen.color = if (ui.phone) ui.p.FILL else 0xFF3A3C42.toInt()
        canvas.drawPath(shell, pen)
        pen.style = Paint.Style.STROKE
        pen.strokeWidth = 1.2f
        pen.color = line
        canvas.drawPath(shell, pen)
        pen.style = Paint.Style.FILL
        pen.typeface = Fonts.get(700, Design.CAPTION)
        pen.textAlign = Paint.Align.CENTER
        word(canvas, "LB", 70f, 17f, 7.5f, ui.p.TEXT)
        word(canvas, "RB", 170f, 17f, 7.5f, ui.p.TEXT)
        stick(canvas, 64f, 56f)
        stick(canvas, 145f, 86f)
        // The cross: arrows for the app.
        pen.color = ui.p.FILL_PRESSED
        canvas.drawRoundRect(89f, 74f, 99f, 98f, 3f, 3f, pen)
        canvas.drawRoundRect(82f, 81f, 106f, 91f, 3f, 3f, pen)
        canvas.drawRoundRect(103f, 53f, 113f, 58f, 2.5f, 2.5f, pen)
        canvas.drawRoundRect(127f, 53f, 137f, 58f, 2.5f, 2.5f, pen)
        for (i in NAMES.indices) {
            val angle = Math.PI / 2 * i
            val x = 176f + 15.5f * sin(angle).toFloat()
            val y = 56f - 15.5f * cos(angle).toFloat()
            pen.color = ui.p.KEY
            canvas.drawCircle(x, y, 8f, pen)
            word(canvas, NAMES[i], x, y, 9f, Palette.WHITE)
        }
    }

    private fun stick(canvas: Canvas, x: Float, y: Float) {
        pen.color = ui.p.FILL_PRESSED
        canvas.drawCircle(x, y, 14f, pen)
        pen.color = ui.p.KEY
        canvas.drawCircle(x, y, 9f, pen)
    }

    private fun word(canvas: Canvas, text: String, x: Float, y: Float, size: Float, color: Int) {
        pen.color = color
        pen.textSize = size
        canvas.drawText(text, x, y - (pen.ascent() + pen.descent()) / 2, pen)
    }

    private companion object {
        const val WIDE = 240f
        const val HIGH = 150f

        /** Clockwise from the top. */
        val NAMES = listOf("Y", "B", "A", "X")
    }
}
