package com.unrealvision.phone

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import com.unrealvision.core.motion.Spring
import com.unrealvision.core.start.SetupStep
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Fonts
import com.unrealvision.ui.Motion
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Toggle
import com.unrealvision.ui.Ui
import kotlin.math.PI
import kotlin.math.sin

/**
 * What to look for in the phone's settings, drawn: the part of a page with the one row that counts
 * lit, and a finger that shows what to do with it, over and over. Drawn from plain shapes, as the
 * settings look different on every phone.
 */
@SuppressLint("ViewConstructor")
class SetupPicture(private val ui: Ui, private val step: SetupStep) : View(ui.context), Motion.Moving {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val finger = Spring(0.0)
    private val knob = Spring(0.0)
    private var clock = 0.0
    private var running = false
    private val row = ui.dp(56).toFloat()
    private val side = ui.dp(D.SPACE).toFloat()
    private var name = ""
    private val shade = Paint()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        text.typeface = Fonts.get(600, D.SMALL)
        text.textSize = ui.dp(15).toFloat()
        if (Motion.still) clock = RESTING
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        running = isVisible && !Motion.still
        if (running) Motion.start(this)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        name = TextUtils.ellipsize(NAMES[step.ordinal], text, w - side * 2 - ui.dp(if (step == SetupStep.WIRELESS) 84 else 48), TextUtils.TruncateAt.END).toString()
        // Above and below the settings go on, out of sight.
        val card = ui.p.TEXT and 0xFFFFFF
        shade.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(card, card or (0xFF shl 24), card or (0xFF shl 24), card), floatArrayOf(0.02f, 0.40f, 0.60f, 0.98f), Shader.TileMode.CLAMP)
        shade.xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
    }

    override fun step(dt: Double): Boolean {
        clock += dt
        val t = clock % LOOP
        when (step) {
            SetupStep.DEVELOPER -> finger.step(if (tapping(t)) 1.0 else 0.0, dt, 0.14)
            SetupStep.WIRELESS -> {
                finger.step(if (t in 1.0..1.25) 1.0 else 0.0, dt, 0.16)
                knob.step(if (t in 1.15..4.6) 1.0 else 0.0, dt, 0.34, 0.8)
            }
            else -> {}
        }
        invalidate()
        return running && isAttachedToWindow
    }

    /** Seven quick taps, then a rest. */
    private fun tapping(t: Double): Boolean {
        val since = t - TAPS_BEGIN
        return since >= 0 && since < TAPS * TAP_SECONDS && since % TAP_SECONDS < TAP_SECONDS * 0.45
    }

    private val taps: Int
        get() = ((clock % LOOP - TAPS_BEGIN) / TAP_SECONDS + 1).toInt().coerceIn(0, TAPS)

    override fun onDraw(canvas: Canvas) {
        when (step) {
            SetupStep.DEVELOPER, SetupStep.WIRELESS -> settings(canvas)
            SetupStep.CODE -> code(canvas)
            SetupStep.DONE -> done(canvas)
        }
    }

    // ------------------------------------------------------------ a page of settings

    private fun settings(canvas: Canvas) {
        val middle = height / 2f
        val layer = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        val around = (height / 2 / row).toInt() + 1
        for (i in -around..around) if (i != 0) plain(canvas, middle + i * row, i)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shade)
        canvas.restoreToCount(layer)

        // The row that counts, lit and a little larger than the others.
        val press = finger.value.toFloat()
        val inset = ui.dp(D.GAP).toFloat() + ui.dp(2) * press
        box.set(inset, middle - row * 0.56f + ui.dp(1) * press, width - inset, middle + row * 0.56f - ui.dp(1) * press)
        paint.color = if (ui.p === Palette.day) Palette.WHITE else 0xFF2A2E3A.toInt()
        val round = ui.dp(D.SPACE).toFloat()
        canvas.drawRoundRect(box, round, round, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = ui.dp(2).toFloat()
        paint.color = ui.p.ACCENT
        canvas.drawRoundRect(box, round, round, paint)
        paint.style = Paint.Style.FILL
        text.color = ui.p.TEXT
        val left = side + ui.dp(D.GAP)
        val developer = step == SetupStep.DEVELOPER
        canvas.drawText(name, left, middle - (text.ascent() + text.descent()) / 2 - if (developer) ui.dp(9) else 0, text)
        if (developer) {
            // As many dots as taps, seven in all.
            for (i in 0 until TAPS) {
                paint.color = if (i < taps) ui.p.ACCENT else ui.p.FILL_PRESSED
                canvas.drawCircle(left + ui.dp(3) + i * ui.dp(12), middle + ui.dp(12), ui.dp(3.5f).toFloat(), paint)
            }
        } else {
            toggle(canvas, width - side - ui.dp(D.GAP) - ui.dp(48), middle)
        }
        val x = if (developer) width * 0.72f else width - side - ui.dp(D.GAP) - ui.dp(24)
        touch(canvas, x, middle + ui.dp(4), press)
    }

    private fun plain(canvas: Canvas, y: Float, seed: Int) {
        val left = side + ui.dp(D.GAP)
        paint.color = ui.p.FILL_PRESSED
        val thick = ui.dp(5).toFloat()
        canvas.drawRoundRect(left, y - ui.dp(12), left + width * (0.30f + 0.07f * ((seed + 30) % 3)), y - ui.dp(12) + thick * 1.6f, thick, thick, paint)
        paint.color = ui.p.FILL
        canvas.drawRoundRect(left, y + ui.dp(5), left + width * (0.46f - 0.05f * ((seed + 31) % 3)), y + ui.dp(5) + thick * 1.4f, thick, thick, paint)
    }

    private fun toggle(canvas: Canvas, x: Float, y: Float) {
        val on = knob.value.toFloat()
        val w = ui.dp(48).toFloat()
        val h = ui.dp(28).toFloat()
        paint.color = Toggle.blend(ui.p.FILL_PRESSED, ui.p.ACCENT, on.coerceIn(0f, 1f))
        canvas.drawRoundRect(x, y - h / 2, x + w, y + h / 2, h / 2, h / 2, paint)
        paint.color = Palette.WHITE
        val r = h / 2 - ui.dp(3)
        canvas.drawCircle(x + h / 2 + (w - h) * on, y, r, paint)
    }

    /** A fingertip: a soft disc, brighter and smaller while it presses. */
    private fun touch(canvas: Canvas, x: Float, y: Float, press: Float) {
        val r = ui.dp(19) - ui.dp(4) * press
        paint.color = (ui.p.TEXT and 0xFFFFFF) or ((34 + 46 * press).toInt() shl 24)
        canvas.drawCircle(x, y, r, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = ui.dp(1.5f).toFloat()
        paint.color = (ui.p.TEXT and 0xFFFFFF) or (0x55 shl 24)
        canvas.drawCircle(x, y, r, paint)
        paint.style = Paint.Style.FILL
    }

    // ------------------------------------------------------------ the code

    /** Below, the phone's window with the code; above, this app's notification, into which it wanders. */
    private fun code(canvas: Canvas) {
        val t = clock % LOOP
        val left = ui.dp(D.SPACE).toFloat()
        val right = width - left
        val round = ui.dp(D.SPACE).toFloat()
        val light = ui.p === Palette.day
        // The notification.
        val upper = ui.dp(NOTICE).toFloat()
        val lower = ui.dp(WINDOW).toFloat()
        val both = upper + lower + ui.dp(D.SECTION)
        // Drawn smaller where the words leave little room.
        val fit = ((height - left * 2) / both).coerceAtMost(1f)
        canvas.scale(fit, fit, width / 2f, height / 2f)
        val start = (height - both) / 2
        box.set(left, start, right, start + upper)
        paint.color = if (light) Palette.WHITE else 0xFF2A2E3A.toInt()
        canvas.drawRoundRect(box, round, round, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = ui.dp(2).toFloat()
        paint.color = ui.p.ACCENT
        canvas.drawRoundRect(box, round, round, paint)
        paint.style = Paint.Style.FILL
        text.color = ui.p.TEXT
        canvas.drawText("Unreal Vision", left + side, box.top + ui.dp(24), text)
        val slot = (right - left - side * 2) / 6
        val typed = ((t - 1.0) / 0.32).toInt().coerceIn(0, 6)
        val middle = box.bottom - ui.dp(24)
        for (i in 0 until 6) digit(canvas, left + side + slot * (i + 0.5f), middle, slot, i, shown = i < typed, strong = true)

        // The window with the code.
        box.set(left + ui.dp(18), height - start - lower, right - ui.dp(18), height - start)
        paint.color = ui.p.FILL
        canvas.drawRoundRect(box, round, round, paint)
        paint.color = ui.p.FILL_PRESSED
        val thick = ui.dp(4).toFloat()
        canvas.drawRoundRect(box.left + side, box.top + ui.dp(17), box.left + side + box.width() * 0.52f, box.top + ui.dp(17) + thick * 2, thick, thick, paint)
        val small = (box.width() - side * 2) / 6
        for (i in 0 until 6) digit(canvas, box.left + side + small * (i + 0.5f), box.bottom - ui.dp(26), small, i, shown = true, strong = false)
    }

    private fun digit(canvas: Canvas, x: Float, y: Float, slot: Float, index: Int, shown: Boolean, strong: Boolean) {
        if (strong) {
            paint.color = ui.p.FILL
            val half = minOf(slot * 0.43f, ui.dp(17).toFloat())
            canvas.drawRoundRect(x - half, y - ui.dp(16), x + half, y + ui.dp(16), ui.dp(D.GAP).toFloat(), ui.dp(D.GAP).toFloat(), paint)
        }
        if (!shown) return
        text.color = ui.p.TEXT
        val size = text.textSize
        text.textSize = ui.dp(20).toFloat()
        val wide = text.measureText(CODE, index, index + 1)
        canvas.drawText(CODE, index, index + 1, x - wide / 2, y - (text.ascent() + text.descent()) / 2, text)
        text.textSize = size
    }

    // ------------------------------------------------------------ done

    /** A tick in a disc of light that breathes. */
    private fun done(canvas: Canvas) {
        val size = (height / ui.dp(260f).toFloat()).coerceIn(0.8f, 1.5f)
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(size, size)
        val x = 0f
        val y = 0f
        val breath = (0.5 + 0.5 * sin(clock * 2 * PI / 3.4)).toFloat()
        for (i in 3 downTo 1) {
            paint.color = (ui.p.OK and 0xFFFFFF) or ((14 + 8 * (3 - i)) shl 24)
            canvas.drawCircle(x, y, ui.dp(34) + ui.dp(14f * i) * (0.86f + 0.14f * breath), paint)
        }
        paint.color = ui.p.OK
        canvas.drawCircle(x, y, ui.dp(36).toFloat(), paint)
        paint.color = Palette.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = ui.dp(5.5f).toFloat()
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawLine(x - ui.dp(15), y + ui.dp(1), x - ui.dp(4), y + ui.dp(12), paint)
        canvas.drawLine(x - ui.dp(4), y + ui.dp(12), x + ui.dp(16), y - ui.dp(11), paint)
        paint.style = Paint.Style.FILL
    }

    private companion object {
        const val LOOP = 5.0
        const val TAPS = 7
        const val TAPS_BEGIN = 0.8
        const val TAP_SECONDS = 0.36

        /** The moment to show while nothing moves. */
        const val RESTING = 3.9
        const val CODE = "482915"

        /** Heights of the notification and of the window with the code, dp. */
        const val NOTICE = 92
        const val WINDOW = 96
        val NAMES = arrayOf("Номер сборки", "Отладка по Wi‑Fi", "", "")
    }
}
