package com.unrealvision.core.scenery

import com.unrealvision.Scenery
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Paints the surroundings of the spatial desktop: a strip that goes once around the viewer and a
 * quarter turn up and down, whose left edge continues at its right one. Everything is computed,
 * so there are no pictures to ship, and any size can be painted.
 *
 * The scenes keep the middle, where windows stand, calm and rather dark: on see-through glasses
 * bright means opaque, and text has to read in front of it.
 */
object SceneryPainter {
    const val WIDTH = 4096
    const val HEIGHT = 1024

    /** The row at eye level. */
    const val HORIZON = 560

    fun paint(kind: Scenery, width: Int, height: Int): IntArray {
        val out = IntArray(width * height)
        when (kind) {
            Scenery.ROOM -> {}
            Scenery.DUSK -> dusk(out, width, height)
            Scenery.AURORA -> aurora(out, width, height)
            Scenery.NIGHT -> night(out, width, height)
            Scenery.STUDIO -> studio(out, width, height)
        }
        return out
    }

    /** Every row is painted on its own, on as many processors as there are. */
    private fun rows(count: Int, paint: (Int) -> Unit) = java.util.stream.IntStream.range(0, count).parallel().forEach { paint(it) }

    // ------------------------------------------------------------ scenes

    /** Height above the horizon, 0 at eye level, 1 at the top; negative below. */
    private fun altitude(y: Int, height: Int): Double {
        val horizon = HORIZON.toDouble() / HEIGHT * height
        return if (y < horizon) (horizon - y) / horizon else (horizon - y) / (height - horizon)
    }

    private fun dusk(out: IntArray, w: Int, h: Int) {
        val ridges = listOf(
            Ridge(w, 11, 5, 0.155, 0.10, rgb(0.42, 0.25, 0.36), 0.62),
            Ridge(w, 23, 9, 0.095, 0.085, rgb(0.24, 0.15, 0.27), 0.40),
            Ridge(w, 37, 15, 0.035, 0.07, rgb(0.11, 0.075, 0.16), 0.20),
            Ridge(w, 53, 24, -0.045, 0.055, rgb(0.035, 0.028, 0.065), 0.05),
        )
        rows(h) { y ->
            val c = DoubleArray(3)
            val a = altitude(y, h)
            for (x in 0 until w) {
                val u = x.toDouble() / w
                // The light comes from ahead.
                val side = abs(u - 0.5) * 2
                val warmth = exp(-side * side * 5.5)
                ramp(
                    c, max(a, 0.0),
                    0.0, 0.62 * (0.42 + 0.58 * warmth), 0.30 * (0.5 + 0.5 * warmth), 0.22,
                    0.12, 0.50 * (0.5 + 0.5 * warmth), 0.20, 0.27,
                    0.34, 0.19, 0.11, 0.27,
                    1.0, 0.028, 0.035, 0.11,
                )
                val glow = exp(-((side * 7).pow(2) + (max(a, 0.0) * 6.0).pow(2)))
                add(c, glow * 0.40, glow * 0.21, glow * 0.07)
                // Thin bars of cloud that catch the last light.
                val cloud = smooth(0.56, 0.80, fbm(u, a * 9 + 3, 3, 4, 91)) * bell(a, 0.27, 0.15)
                add(c, cloud * 0.22 * (0.4 + warmth), cloud * 0.10 * (0.4 + warmth), cloud * 0.10)
                for (ridge in ridges) ridge.over(c, x, a, h, 0.62 * (0.35 + 0.65 * warmth), 0.30, 0.27)
                out[y * w + x] = pack(c, x, y)
            }
        }
    }

    private fun aurora(out: IntArray, w: Int, h: Int) {
        val ridges = listOf(
            Ridge(w, 71, 7, 0.085, 0.10, rgb(0.055, 0.115, 0.15), 0.45),
            Ridge(w, 83, 17, 0.005, 0.07, rgb(0.018, 0.04, 0.058), 0.12),
        )
        // The curtains' lower hems wander along the horizon; each is lit above its hem.
        val hems = Array(3) { k -> DoubleArray(w) { x -> 0.26 + 0.13 * k + 0.20 * (noise1(x.toDouble() / w, 5 + 2 * k, 101 + k) - 0.5) + 0.05 * (noise1(x.toDouble() / w, 17, 131 + k) - 0.5) } }
        val rays = Array(3) { k ->
            DoubleArray(w) { x ->
                val u = x.toDouble() / w
                (0.35 + 0.65 * noise1(u, 90 + 20 * k, 151 + k)) * smooth(0.22, 0.75, noise1(u, 4 + k, 171 + k)) * (0.7 + 0.3 * noise1(u, 230, 191 + k))
            }
        }
        rows(h) { y ->
            val c = DoubleArray(3)
            val a = altitude(y, h)
            for (x in 0 until w) {
                ramp(
                    c, max(a, 0.0),
                    0.0, 0.035, 0.105, 0.135,
                    0.3, 0.014, 0.045, 0.085,
                    0.7, 0.008, 0.018, 0.050,
                    1.0, 0.004, 0.010, 0.032,
                )
                star(c, x, y, a, 0.9986)
                for (k in 0 until 3) {
                    val over = a - hems[k][x]
                    if (over < -0.03) continue
                    val rise = smooth(-0.03, 0.025, over)
                    val fall = exp(-max(over, 0.0) * (4.6 - k * 0.5))
                    val light = rise * fall * rays[k][x] * (0.85 - 0.18 * k)
                    // Green at the hem, turning to violet where it fades out.
                    val high = smooth(0.05, 0.42, over)
                    add(c, light * (0.06 + 0.34 * high), light * (0.62 - 0.44 * high), light * (0.36 + 0.10 * high))
                }
                for (ridge in ridges) ridge.over(c, x, a, h, 0.03, 0.12, 0.13)
                out[y * w + x] = pack(c, x, y)
            }
        }
    }

    private fun night(out: IntArray, w: Int, h: Int) {
        val ridges = listOf(
            Ridge(w, 211, 6, 0.055, 0.085, rgb(0.030, 0.036, 0.066), 0.30),
            Ridge(w, 223, 19, -0.015, 0.055, rgb(0.010, 0.012, 0.024), 0.06),
        )
        rows(h) { y ->
            val c = DoubleArray(3)
            val a = altitude(y, h)
            for (x in 0 until w) {
                val u = x.toDouble() / w
                ramp(
                    c, max(a, 0.0),
                    0.0, 0.060, 0.068, 0.125,
                    0.35, 0.022, 0.028, 0.068,
                    1.0, 0.006, 0.009, 0.030,
                )
                // The Milky Way, a slanted band with dark lanes in it.
                val centre = 0.52 + 0.24 * sin(2 * PI * (u + 0.08))
                val band = exp(-((a - centre) / 0.15).pow(2))
                val dust = fbm(u, a * 3 + 7, 9, 5, 241)
                val milk = band * max(0.0, dust * 1.35 - 0.38)
                add(c, milk * 0.34, milk * 0.33, milk * 0.44)
                star(c, x, y, a, 0.9972 - 0.0045 * band)
                for (ridge in ridges) ridge.over(c, x, a, h, 0.05, 0.06, 0.11)
                out[y * w + x] = pack(c, x, y)
            }
        }
    }

    private fun studio(out: IntArray, w: Int, h: Int) {
        rows(h) { y ->
            val c = DoubleArray(3)
            val a = altitude(y, h)
            for (x in 0 until w) {
                val u = x.toDouble() / w
                // Black is nothing on the glasses: a dark room has to be grey to be there at all.
                val wall = 0.095 + 0.135 * exp(-((a - 0.18) / 0.42).pow(2)) * (0.72 + 0.28 * cos(2 * PI * (u - 0.5)))
                val floor = 0.135 * exp(a * 2.0) + 0.035
                val mix = smooth(-0.13, 0.015, a)
                val v = floor * (1 - mix) + wall * mix
                c[0] = v * 0.98
                c[1] = v * 1.0
                c[2] = v * 1.07
                out[y * w + x] = pack(c, x, y)
            }
        }
    }

    // ------------------------------------------------------------ parts

    private fun rgb(r: Double, g: Double, b: Double) = doubleArrayOf(r, g, b)

    /** A line of hills once around: [base] and [amount] in altitudes, paler the more [haze]. */
    private class Ridge(w: Int, seed: Int, detail: Int, base: Double, amount: Double, private val colour: DoubleArray, private val haze: Double) {
        private val top = DoubleArray(w) { x ->
            val u = x.toDouble() / w
            var sum = 0.0
            var share = 0.55
            var frequency = detail
            for (octave in 0 until 6) {
                val n = noise1(u, frequency, seed + octave)
                // Folded noise has crests instead of humps.
                sum += share * (1 - abs(2 * n - 1))
                share *= 0.5
                frequency *= 2
            }
            base + amount * (sum - 0.45) * 2
        }

        fun over(c: DoubleArray, x: Int, a: Double, h: Int, hr: Double, hg: Double, hb: Double) {
            val cover = smooth(-0.6, 0.6, (top[x] - a) * h * 0.55)
            if (cover <= 0) return
            // Mist gathers at the foot.
            val mist = haze * smooth(0.0, 0.16, top[x] - a)
            for (i in 0..2) {
                val air = if (i == 0) hr else if (i == 1) hg else hb
                val body = colour[i] * (1 - mist) + (colour[i] * 0.45 + air * 0.42) * mist
                c[i] = c[i] * (1 - cover) + body * cover
            }
        }
    }

    private fun star(c: DoubleArray, x: Int, y: Int, a: Double, threshold: Double) {
        if (a <= 0) return
        val r = hash(x, y, 401)
        if (r < threshold) return
        val size = (r - threshold) / (1 - threshold)
        val light = (0.14 + 0.75 * size.pow(5)) * smooth(0.0, 0.25, a)
        val tone = hash(x, y, 409)
        add(c, light * (0.86 + 0.14 * tone), light * 0.93, light * (1.0 - 0.12 * tone))
    }

    private fun add(c: DoubleArray, r: Double, g: Double, b: Double) {
        c[0] += r
        c[1] += g
        c[2] += b
    }

    /** Colour stops `at, r, g, b` in rising order, blended softly. */
    private fun ramp(c: DoubleArray, t: Double, vararg s: Double) {
        var i = 0
        while (i + 8 < s.size && t > s[i + 4]) i += 4
        val f = smooth(0.0, 1.0, ((t - s[i]) / (s[i + 4] - s[i])).coerceIn(0.0, 1.0))
        for (k in 0..2) c[k] = s[i + 1 + k] * (1 - f) + s[i + 5 + k] * f
    }

    private fun bell(x: Double, centre: Double, width: Double) = exp(-((x - centre) / width).pow(2))

    private fun smooth(from: Double, to: Double, x: Double): Double {
        val t = ((x - from) / (to - from)).coerceIn(0.0, 1.0)
        return t * t * (3 - 2 * t)
    }

    private fun hash(x: Int, y: Int, seed: Int): Double {
        var n = x * 374761393 + y * 668265263 + seed * 1274126177
        n = (n xor (n ushr 13)) * 1274126177
        return ((n xor (n ushr 16)) and 0x7FFFFFFF) / 2147483647.0
    }

    /** Smooth noise along the strip that joins up at its ends: [cells] of it go around. */
    private fun noise1(u: Double, cells: Int, seed: Int): Double {
        val p = u * cells
        val i = floor(p).toInt()
        val f = p - i
        val t = f * f * (3 - 2 * f)
        return hash(i.mod(cells), 0, seed) * (1 - t) + hash((i + 1).mod(cells), 0, seed) * t
    }

    private fun noise2(u: Double, v: Double, cells: Int, seed: Int): Double {
        val p = u * cells
        val i = floor(p).toInt()
        val fx = p - i
        val j = floor(v).toInt()
        val fy = v - j
        val tx = fx * fx * (3 - 2 * fx)
        val ty = fy * fy * (3 - 2 * fy)
        val a = i.mod(cells)
        val b = (i + 1).mod(cells)
        val top = hash(a, j, seed) * (1 - tx) + hash(b, j, seed) * tx
        val bottom = hash(a, j + 1, seed) * (1 - tx) + hash(b, j + 1, seed) * tx
        return top * (1 - ty) + bottom * ty
    }

    private fun fbm(u: Double, v: Double, cells: Int, octaves: Int, seed: Int): Double {
        var sum = 0.0
        var share = 0.5
        var frequency = 1
        for (octave in 0 until octaves) {
            sum += share * noise2(u, v * frequency, cells * frequency, seed + octave)
            share *= 0.5
            frequency *= 2
        }
        return sum / (1 - share * 2)
    }

    /** To a screen colour, with a little grain so that slow gradients do not show steps. */
    private fun pack(c: DoubleArray, x: Int, y: Int): Int {
        val grain = (hash(x, y, 7) - 0.5) / 255.0 * 1.6
        fun channel(v: Double): Int = (min(max(v + grain, 0.0), 1.0) * 255 + 0.5).toInt()
        return (0xFF shl 24) or (channel(c[0]) shl 16) or (channel(c[1]) shl 8) or channel(c[2])
    }
}
