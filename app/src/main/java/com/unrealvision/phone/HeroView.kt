package com.unrealvision.phone

import android.annotation.SuppressLint
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.View
import com.unrealvision.Scenery
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.Spring
import com.unrealvision.core.motion.Sway
import com.unrealvision.ui.Glass
import com.unrealvision.ui.Motion
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The picture on the phone's main page: the desktop as the glasses show it, windows standing around
 * the viewer in the surroundings of their choice, with the dock below. It leans with the hand that
 * holds the phone, near things more than far ones; it is dim until the glasses are there.
 */
@SuppressLint("ViewConstructor")
class HeroView(private val ui: Ui, scenery: Scenery) : View(ui.context), SensorEventListener, Motion.Moving {
    private var place = HeroPlace(ui, scenery)
    private val panes = listOf(Pane(ui, -1), Pane(ui, 1), Pane(ui, 0))
    private val veil = Paint()
    private val veilPlace = Matrix()
    private val dock = Glass(ui.dp(100).toFloat(), ui.density, 0.5f)
    private val icons = Array(ICONS.size) { Paint(Paint.ANTI_ALIAS_FLAG) }

    private val light = Spring(0.0)
    private val size = Spring(1.0)
    private val low = Spring(0.0)
    private var lit = false

    /** What the windows stand in. */
    var scenery = scenery
        set(value) {
            if (field == value) return
            field = value
            place = HeroPlace(ui, value)
            place.settle(width.toFloat(), height.toFloat())
            shade()
            invalidate()
        }

    /** Where the words begin that lie over the picture: the windows stand above them. */
    var wordsTop = 0
        set(value) {
            if (field == value) return
            val first = field == 0
            field = value
            if (first || Motion.still) low.snap(value.toDouble()) else Motion.start(this)
            invalidate()
        }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        shade()
    }

    private fun shade() {
        veil.shader = LinearGradient(
            0f, 0f, 0f, 1f,
            intArrayOf(place.dark and 0xFFFFFF, (place.dark and 0xFFFFFF) or (0x9E shl 24), (place.dark and 0xFFFFFF) or (0xE0 shl 24)),
            floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
        )
    }

    /** The glasses are there, or gone: the windows light up, or grow dim. */
    fun light(on: Boolean) {
        if (on == lit) return
        lit = on
        if (Motion.still || !isLaidOut) {
            light.snap(if (on) 1.0 else 0.0)
            invalidate()
            return
        }
        // Plugged in: the desktop comes a little closer, as if drawing a breath.
        if (on) size.velocity += BREATH
        Motion.start(this)
    }

    override fun step(dt: Double): Boolean {
        val target = if (lit) 1.0 else 0.0
        light.step(target, dt, 0.7)
        size.step(1.0, dt, 0.62, 0.42)
        low.step(wordsTop.toDouble(), dt, Feel.PLACE.response, Feel.PLACE.damping)
        val rests = light.rests(target, 0.004) && size.rests(1.0, 0.0008) && low.rests(wordsTop.toDouble(), 0.3) || !isAttachedToWindow
        if (rests) {
            light.snap(target)
            size.snap(1.0)
            low.snap(wordsTop.toDouble())
        }
        invalidate()
        return !rests
    }

    // ------------------------------------------------------------ leaning with the hand

    private val sway = Sway()
    private val sensors = context.getSystemService(SensorManager::class.java)
    private var felt = 0L

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        sensors?.unregisterListener(this)
        if (!isVisible || Motion.still) return
        sway.rest()
        felt = 0L
        sensors?.getDefaultSensor(Sensor.TYPE_GRAVITY)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val dt = if (felt == 0L) 0.02 else ((event.timestamp - felt) / 1e9).coerceIn(0.0, 0.1)
        felt = event.timestamp
        val x = event.values[0].toDouble()
        val y = event.values[1].toDouble()
        val z = event.values[2].toDouble()
        if (sway.feel(if (ui.landscape) -y else x, z, sqrt(x * x + y * y + z * z), dt)) invalidate()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // ------------------------------------------------------------ drawing

    private var high = 0f

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        place.settle(w.toFloat(), h.toFloat())
        high = minOf(w * 0.38f, ui.dp(200).toFloat())
        for (pane in panes) pane.settle(high)
        val dot = high * DOT
        ICONS.forEachIndexed { i, (from, to) ->
            icons[i].shader = LinearGradient(0f, -dot, 0f, dot, from, to, Shader.TileMode.CLAMP)
        }
        dock.setBounds(
            (-dot * (STEP * (ICONS.size - 1) / 2 + 1.75f)).toInt(), (-dot * 1.72f).toInt(),
            (dot * (STEP * (ICONS.size - 1) / 2 + 1.75f)).toInt(), (dot * 1.72f).toInt(),
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val leanX = (sway.x * ui.density * LEAN).toFloat()
        val leanY = (sway.y * ui.density * LEAN).toFloat()
        place.draw(canvas, -leanX * 0.8f, leanY * 0.8f)

        // The desktop stands in the middle of the room there is above the words.
        val room = (if (low.value > 0) low.value.toFloat() else h) - ui.dp(4)
        val fit = (room * 0.82f / (high * WHOLE)).coerceAtMost(1f) * size.value.toFloat()
        val glow = light.value.toFloat().coerceIn(0f, 1f)
        val save = canvas.save()
        canvas.translate(w / 2, room / 2 - high * fit * (WHOLE / 2 - 0.5f) + ui.dp(3))
        canvas.scale(fit, fit)
        for (pane in panes) pane.draw(canvas, glow, leanX * pane.near, -leanY * pane.near)

        canvas.translate(leanX * 1.2f, -leanY * 1.2f + high * DOCK)
        val dim = (255 * (0.45f + 0.55f * glow)).toInt()
        dock.alpha = dim
        dock.draw(canvas)
        val dot = high * DOT
        for (i in ICONS.indices) {
            val x = (i - (ICONS.size - 1) / 2f) * dot * STEP
            icons[i].alpha = dim
            canvas.translate(x, 0f)
            canvas.drawCircle(0f, 0f, dot, icons[i])
            canvas.translate(-x, 0f)
        }
        canvas.restoreToCount(save)

        // Under the words it grows dark, so that they are easy to read.
        if (low.value > 0) {
            val top = low.value.toFloat() - ui.dp(48)
            veilPlace.setScale(1f, ui.dp(104).toFloat())
            veilPlace.postTranslate(0f, top)
            veil.shader.setLocalMatrix(veilPlace)
            canvas.drawRect(0f, top, w, h, veil)
        }
    }

    private companion object {
        /** How far the nearest thing leans, dp. */
        const val LEAN = 3.0
        const val BREATH = 0.62

        /** In heights of the front window: from its middle to the dock's, and the desktop in all. */
        const val DOCK = 0.80f
        const val WHOLE = 1.44f
        const val DOT = 0.082f
        const val STEP = 2.75f
        val ICONS = listOf(
            0xFFFF7A6E.toInt() to 0xFFE5443A.toInt(), 0xFFFFD66B.toInt() to 0xFFF2A51E.toInt(), 0xFF7BE3A0.toInt() to 0xFF2FB866.toInt(),
            0xFF7DB9FF.toInt() to 0xFF2F7BF0.toInt(), 0xFFB99BFF.toInt() to 0xFF7E55EE.toInt(),
        )
    }
}

/** One window of the picture, in front ([side] 0) or turned towards the viewer at the left (-1) or right (1). */
private class Pane(private val ui: Ui, private val side: Int) {
    private val turned = Matrix()
    private val box = RectF()
    private val shape = Path()
    private val body = Paint(Paint.ANTI_ALIAS_FLAG)
    private val part = Paint(Paint.ANTI_ALIAS_FLAG)
    private val picture = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).also { it.style = Paint.Style.STROKE }
    private val hill = Path()
    private var unit = 1f

    /** How much of the leaning it takes part in. */
    val near = if (side == 0) 1f else 0.6f

    fun settle(high: Float) {
        val h = if (side == 0) high else high * 0.94f
        val wide = h * 1.6f
        unit = h / 20
        val turn = Math.toRadians(side * -36.0)
        val cx = side * wide
        // Seen from the middle: the edge that is turned towards the viewer stands taller.
        val away = h * 4.2f
        val half = (wide / 2 * cos(turn)).toFloat()
        val left = away / (away - (wide / 2 * sin(turn)).toFloat())
        val right = away / (away + (wide / 2 * sin(turn)).toFloat())
        turned.setPolyToPoly(
            floatArrayOf(0f, 0f, wide, 0f, wide, h, 0f, h), 0,
            floatArrayOf(
                cx - half * left, -h / 2 * left, cx + half * right, -h / 2 * right,
                cx + half * right, h / 2 * right, cx - half * left, h / 2 * left,
            ),
            0, 4,
        )
        box.set(0f, 0f, wide, h)
        Glass.smoothRect(shape, box, h * 0.105f)
        edge.strokeWidth = ui.density
        edge.color = 0x59FFFFFF
        val (from, to) = when (side) {
            0 -> 0xFFFFFFFF.toInt() to 0xFFF1F2F7.toInt()
            1 -> 0xFFFDFBF4.toInt() to 0xFFF0EDE4.toInt()
            else -> 0xFF23263A.toInt() to 0xFF151727.toInt()
        }
        body.shader = LinearGradient(0f, 0f, 0f, h, from, to, Shader.TileMode.CLAMP)
        picture.shader = if (side == 0) {
            LinearGradient(0f, 5.2f * unit, 0f, 14f * unit, intArrayOf(0xFF6FA8FF.toInt(), 0xFFB7A6FF.toInt(), 0xFFFFC9A8.toInt()), null, Shader.TileMode.CLAMP)
        } else {
            LinearGradient(0f, 0f, 0f, h, intArrayOf(0xFF3B2C68.toInt(), 0xFFB2527E.toInt(), 0xFFFFA876.toInt()), null, Shader.TileMode.CLAMP)
        }
        hill.reset()
        val base = if (side == 0) 14f else 20f
        hill.moveTo(0f, base * unit)
        hill.lineTo(0f, (base - 3.2f) * unit)
        hill.cubicTo(6f * unit, (base - 7f) * unit, 9f * unit, (base - 2.4f) * unit, 14f * unit, (base - 3.6f) * unit)
        hill.cubicTo(19f * unit, (base - 5f) * unit, 23f * unit, (base - 8.4f) * unit, 32f * unit, (base - 3f) * unit)
        hill.lineTo(32f * unit, base * unit)
        hill.close()
    }

    /** [glow] 0: only a trace of a window, 1: a lit one. */
    fun draw(canvas: Canvas, glow: Float, dx: Float, dy: Float) {
        val save = canvas.save()
        canvas.translate(dx, dy)
        canvas.concat(turned)
        val layer = if (glow < 0.99f) canvas.saveLayerAlpha(box, (255 * (0.26f + 0.74f * glow)).toInt()) else -1
        canvas.drawPath(shape, body)
        canvas.clipPath(shape)
        when (side) {
            0 -> page(canvas)
            1 -> notes(canvas)
            else -> film(canvas)
        }
        if (layer >= 0) canvas.restoreToCount(layer)
        canvas.drawPath(shape, edge)
        canvas.restoreToCount(save)
    }

    private fun block(canvas: Canvas, x: Float, y: Float, w: Float, h: Float, colour: Int, round: Float = h / 2) {
        part.color = colour
        canvas.drawRoundRect(x * unit, y * unit, (x + w) * unit, (y + h) * unit, round * unit, round * unit, part)
    }

    private fun page(canvas: Canvas) {
        block(canvas, 1.8f, 1.7f, 7.5f, 1.5f, 0xFF23252E.toInt())
        block(canvas, 22.6f, 1.7f, 7.6f, 1.5f, 0xFFE1E3EB.toInt())
        val save = canvas.save()
        canvas.clipRect(0f, 5.2f * unit, 32 * unit, 14f * unit)
        canvas.drawRect(0f, 5.2f * unit, 32 * unit, 14f * unit, picture)
        part.color = 0xFFFFF1DC.toInt()
        canvas.drawCircle(17.5f * unit, 8.6f * unit, 1.3f * unit, part)
        part.color = 0xFF7D78CC.toInt()
        canvas.drawPath(hill, part)
        canvas.restoreToCount(save)
        block(canvas, 1.8f, 15.6f, 13f, 1f, 0xFFC4C7D2.toInt())
        block(canvas, 1.8f, 17.5f, 9f, 1f, 0xFFDBDDE5.toInt())
        block(canvas, 23.6f, 15.5f, 6.6f, 3f, 0xFF3B82F6.toInt())
    }

    private fun notes(canvas: Canvas) {
        block(canvas, 2f, 2.4f, 11f, 1.7f, 0xFF2B2A26.toInt())
        for (i in 0..3) {
            val y = 6.6f + i * 3f
            part.color = if (i < 2) 0xFFF2B63C.toInt() else 0xFFDAD6C9.toInt()
            canvas.drawCircle(2.9f * unit, (y + 0.55f) * unit, 0.85f * unit, part)
            block(canvas, 5.4f, y, 17f - i * 2.6f, 1.1f, if (i < 2) 0xFFCFCABB.toInt() else 0xFFA9A596.toInt())
        }
    }

    private fun film(canvas: Canvas) {
        canvas.drawRect(box, picture)
        part.color = 0xFFFFE3C2.toInt()
        canvas.drawCircle(21f * unit, 11f * unit, 2f * unit, part)
        part.color = 0xB02A1B40.toInt()
        canvas.drawPath(hill, part)
        block(canvas, 2f, 16.9f, 28f, 0.7f, 0x66FFFFFF)
        block(canvas, 2f, 16.9f, 12f, 0.7f, 0xFFFFFFFF.toInt())
        part.color = Palette.WHITE
        canvas.drawCircle(14f * unit, 17.25f * unit, 0.8f * unit, part)
    }
}

/** What the windows stand in: the surroundings the user has chosen, seen small and soft. */
private class HeroPlace(private val ui: Ui, private val scenery: Scenery) {
    private class Ridge(val far: Float, val colour: Int) {
        val path = Path()
    }

    private class Light(val x: Float, val y: Float, val reach: Float, val colour: Int) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    }

    private val sky = Paint(Paint.DITHER_FLAG)
    private val flat = Paint(Paint.ANTI_ALIAS_FLAG)
    private val floor = Paint(Paint.DITHER_FLAG)
    private val colours: IntArray = when (scenery) {
        Scenery.ROOM -> intArrayOf(0xFF1C2946.toInt(), 0xFF2C3E66.toInt(), 0xFF4A5480.toInt(), 0xFF1B2036.toInt())
        Scenery.DUSK -> intArrayOf(0xFF1B1636.toInt(), 0xFF54305E.toInt(), 0xFFC96A5C.toInt(), 0xFF3A1F3C.toInt())
        Scenery.AURORA -> intArrayOf(0xFF061722.toInt(), 0xFF0B2F3C.toInt(), 0xFF125049.toInt(), 0xFF08202A.toInt())
        Scenery.NIGHT -> intArrayOf(0xFF060A1C.toInt(), 0xFF101A3D.toInt(), 0xFF22336B.toInt(), 0xFF0A1026.toInt())
        Scenery.STUDIO -> intArrayOf(0xFF22242B.toInt(), 0xFF3A3D47.toInt(), 0xFF565A66.toInt(), 0xFF1E2027.toInt())
    }

    /** What the picture fades into under the words. */
    val dark: Int = when (scenery) {
        Scenery.ROOM -> 0xFF0E1428.toInt()
        Scenery.DUSK -> 0xFF150D22.toInt()
        Scenery.AURORA -> 0xFF041118.toInt()
        Scenery.NIGHT -> 0xFF050817.toInt()
        Scenery.STUDIO -> 0xFF121318.toInt()
    }

    private val lights: List<Light> = when (scenery) {
        Scenery.ROOM -> listOf(Light(0.08f, 0.10f, 0.75f, 0x80C3A0FF.toInt()), Light(0.95f, 0.22f, 0.80f, 0x8C6FB0FF.toInt()), Light(0.5f, 0.62f, 0.50f, 0x40FFC9B0))
        Scenery.DUSK -> listOf(Light(0.5f, 0.52f, 0.75f, 0xB3FFB27A.toInt()), Light(0.5f, 0.52f, 0.22f, 0x80FFE0B0.toInt()))
        Scenery.AURORA -> listOf(Light(0.20f, 0.18f, 0.5f, 0x8C3DE6A6.toInt()), Light(0.62f, 0.10f, 0.55f, 0x7338C6E0), Light(0.95f, 0.30f, 0.45f, 0x738A6BFF))
        Scenery.NIGHT -> listOf(Light(0.90f, 0.075f, 0.45f, 0x59B9C8FF), Light(0.20f, 0.60f, 0.70f, 0x404C6BD6))
        Scenery.STUDIO -> listOf(Light(0.5f, 0.05f, 0.85f, 0x80DDE3F2.toInt()))
    }

    private val ridges: List<Ridge> = when (scenery) {
        Scenery.ROOM, Scenery.STUDIO -> emptyList()
        Scenery.DUSK -> listOf(Ridge(0.60f, 0xFF7A3F5C.toInt()), Ridge(0.69f, 0xFF45264A.toInt()), Ridge(0.79f, 0xFF231530.toInt()))
        Scenery.AURORA -> listOf(Ridge(0.64f, 0xFF0D3A3C.toInt()), Ridge(0.75f, 0xFF072329.toInt()))
        Scenery.NIGHT -> listOf(Ridge(0.62f, 0xFF16214A.toInt()), Ridge(0.74f, 0xFF0B1230.toInt()))
    }

    /** x, y and size of each star, as parts of the picture. */
    private val stars = if (scenery != Scenery.NIGHT && scenery != Scenery.AURORA) FloatArray(0) else {
        val random = java.util.Random(7)
        FloatArray(STARS * 3) { if (it % 3 == 1) random.nextFloat() * 0.56f else random.nextFloat() }
    }
    private var w = 0f
    private var h = 0f

    fun settle(width: Float, height: Float) {
        w = width
        h = height
        sky.shader = LinearGradient(0f, 0f, 0f, h * 0.92f, colours, floatArrayOf(0f, 0.34f, 0.66f, 1f), Shader.TileMode.CLAMP)
        // Where the wall meets the floor: soft, for a line would lie right behind the words.
        val ground = if (scenery == Scenery.ROOM) 0x4D0E1428 else 0x33101116
        floor.shader = LinearGradient(0f, h * 0.60f, 0f, h * 0.76f, ground and 0xFFFFFF, ground, Shader.TileMode.CLAMP)
        for (light in lights) {
            val clear = light.colour and 0xFFFFFF
            val half = clear or ((light.colour ushr 24) * 2 / 5 shl 24)
            light.paint.shader = RadialGradient(
                w * light.x, h * light.y, (w * light.reach).coerceAtLeast(1f), intArrayOf(light.colour, half, clear), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP,
            )
        }
        ridges.forEachIndexed { index, ridge ->
            val path = ridge.path
            val spare = ui.dp(8).toFloat()
            path.reset()
            path.moveTo(-spare, h + spare)
            var x = -spare
            while (x <= w + spare) {
                val t = x / w * 6.28f
                val rise = sin(t * 1.1f + index * 2.1f) * 0.5f + sin(t * 2.7f + index * 1.3f) * 0.3f + sin(t * 6.1f + index) * 0.12f
                path.lineTo(x, h * ridge.far - rise * h * 0.045f)
                x += ui.dp(3)
            }
            path.lineTo(w + spare, h + spare)
            path.close()
        }
    }

    fun draw(canvas: Canvas, dx: Float, dy: Float) {
        canvas.drawRect(0f, 0f, w, h, sky)
        for (i in 0 until stars.size / 3) {
            flat.color = (((40 + 150 * stars[i * 3 + 2]).toInt()) shl 24) or 0xFFFFFF
            canvas.drawCircle(stars[i * 3] * w + dx * 0.3f, stars[i * 3 + 1] * h + dy * 0.3f, ui.density * (0.5f + stars[i * 3 + 2] * 0.7f), flat)
        }
        for (light in lights) canvas.drawPaint(light.paint)
        if (scenery == Scenery.ROOM || scenery == Scenery.STUDIO) canvas.drawRect(0f, h * 0.60f, w, h, floor)
        ridges.forEachIndexed { index, ridge ->
            val share = 0.4f + 0.3f * index
            canvas.translate(dx * share, dy * share)
            flat.color = ridge.colour
            canvas.drawPath(ridge.path, flat)
            canvas.translate(-dx * share, -dy * share)
        }
    }

    private companion object {
        const val STARS = 70
    }
}
