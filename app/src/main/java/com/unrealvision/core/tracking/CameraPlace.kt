package com.unrealvision.core.tracking

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How the camera that watches the head stands in the head tracker's world, learnt without asking.
 *
 * Its tilt comes from the phone's own accelerometer. What is left is one angle, the heading: the
 * tracker's heading is arbitrary and drifts by a degree now and then. It is the difference
 * between how far the face is turned in the picture and how far the glasses say the head is
 * turned, averaged for long, as a single picture is wrong by a degree or two.
 *
 * "Level" is the camera's frame with the tilt taken out: x to the right in the picture, y up, z
 * horizontally towards the camera's back. It is where positions are filtered.
 */
class CameraPlace {
    /** Camera to level, row-major. */
    val toLevel = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)

    /** Heading of the level frame in the tracker's world: a level vector turned by this is a world vector. */
    var heading = 0.0
        private set

    /** The heading is known well enough to use. */
    val known: Boolean get() = looks >= ENOUGH

    private var looks = 0.0
    private var sumSin = 0.0
    private var sumCos = 0.0
    private var last = 0L

    fun reset() {
        looks = 0.0
        sumSin = 0.0
        sumCos = 0.0
        last = 0L
    }

    /** Takes the tilt from the direction of "up" in the camera's frame (any length). */
    fun setUp(x: Double, y: Double, z: Double): Boolean {
        val length = sqrt(x * x + y * y + z * z)
        if (length < 1e-6) return false
        val ux = x / length
        val uy = y / length
        val uz = z / length
        // The level frame's back is the camera's back without its vertical part.
        val bx = -uz * ux
        val by = -uz * uy
        val bz = 1 - uz * uz
        val flat = sqrt(bx * bx + by * by + bz * bz)
        if (flat < 0.35) return false // It looks at the ceiling or at the table.
        toLevel[6] = bx / flat
        toLevel[7] = by / flat
        toLevel[8] = bz / flat
        toLevel[3] = ux
        toLevel[4] = uy
        toLevel[5] = uz
        // right = up × back
        toLevel[0] = uy * toLevel[8] - uz * toLevel[7]
        toLevel[1] = uz * toLevel[6] - ux * toLevel[8]
        toLevel[2] = ux * toLevel[7] - uy * toLevel[6]
        return true
    }

    /**
     * One look at the face: [face] is its rotation in the camera's frame, [head] the head's in the
     * tracker's world at the same moment, both row-major to the outside.
     */
    fun see(face: DoubleArray, head: DoubleArray, nanos: Long) {
        ScreenProjection.multiply(toLevel, face, level)
        // Turned away from the camera the face's points mislead by some degrees.
        // Facing the camera is half a turn away from the camera's own direction.
        val yaw = atan2(-level[2], -level[8])
        val pitch = kotlin.math.asin(level[5].coerceIn(-1.0, 1.0))
        val aside = max(abs(yaw), abs(pitch)) / USABLE
        if (aside >= 1) return
        val weight = (1 - aside * aside) * (1 - aside * aside)
        // head · level⁻¹, whose turn about the vertical is the heading.
        val m02 = head[0] * level[6] + head[1] * level[7] + head[2] * level[8]
        val m20 = head[6] * level[0] + head[7] * level[1] + head[8] * level[2]
        val m00 = head[0] * level[0] + head[1] * level[1] + head[2] * level[2]
        val m22 = head[6] * level[6] + head[7] * level[7] + head[8] * level[8]
        val angle = atan2(m02 - m20, m00 + m22)
        // A mean over the last half minute; the straighter the look, the more it says.
        val keep = if (last == 0L) 1.0 else exp(-((nanos - last) / 1e9).coerceIn(0.0, 1.0) / FOLLOW_SECONDS)
        sumSin = sumSin * keep + sin(angle) * weight
        sumCos = sumCos * keep + cos(angle) * weight
        looks = looks * keep + weight
        heading = atan2(sumSin, sumCos)
        last = nanos
    }

    /** Something else turned the tracker's world by [angle] (it was corrected): follow at once. */
    fun turnWorld(angle: Double) {
        heading = wrap(heading + angle)
        val length = hypot(sumSin, sumCos)
        sumSin = length * sin(heading)
        sumCos = length * cos(heading)
    }

    /** A head-to-world rotation as a head-to-camera one, for [FaceSolver.locate]. */
    fun headInCamera(head: DoubleArray, out: DoubleArray): DoubleArray {
        headInLevel(head, level)
        // toLevel⁻¹ · level
        for (r in 0 until 3) for (c in 0 until 3) {
            out[r * 3 + c] = toLevel[r] * level[c] + toLevel[3 + r] * level[3 + c] + toLevel[6 + r] * level[6 + c]
        }
        return out
    }

    fun headInLevel(head: DoubleArray, out: DoubleArray): DoubleArray {
        val c = cos(heading)
        val s = sin(heading)
        for (k in 0 until 3) {
            val x = head[k]
            val z = head[6 + k]
            out[k] = c * x - s * z
            out[3 + k] = head[3 + k]
            out[6 + k] = s * x + c * z
        }
        return out
    }

    /** A vector of the world in the level frame, in place. */
    fun worldToLevel(v: DoubleArray) = turn(v, -heading)

    fun levelToWorld(v: DoubleArray) = turn(v, heading)

    private fun turn(v: DoubleArray, angle: Double) {
        val c = cos(angle)
        val s = sin(angle)
        val x = v[0]
        v[0] = c * x + s * v[2]
        v[2] = -s * x + c * v[2]
    }

    private val level = DoubleArray(9)

    companion object {
        /** Looks needed before the heading is used: a quarter of a second straight at the camera. */
        private const val ENOUGH = 6.0
        private const val FOLLOW_SECONDS = 30.0
        private val USABLE = Math.toRadians(60.0)

        fun wrap(angle: Double): Double {
            var a = angle
            while (a > PI) a -= 2 * PI
            while (a < -PI) a += 2 * PI
            return a
        }

        /**
         * "Up" as the phone's accelerometer gives it (device axes) in the frame of its camera, for a
         * picture turned upright by [turns] quarter turns against the device's natural position.
         * The front camera looks out of the screen, so its picture's right is the device's left.
         */
        fun upInCamera(ax: Double, ay: Double, az: Double, front: Boolean, turns: Int, out: DoubleArray): DoubleArray {
            var x = if (front) -ax else ax
            var y = ay
            repeat(turns and 3) {
                // A quarter turn of the picture clockwise carries its up to its right.
                val before = x
                x = y
                y = -before
            }
            out[0] = x
            out[1] = y
            out[2] = if (front) -az else az
            return out
        }

        /** The quarter turns that bring "up" of an unturned picture nearest to the picture's top. */
        fun turnsFor(x: Double, y: Double): Int = when {
            hypot(x, y) < 1e-6 -> 0
            abs(y) >= abs(x) -> if (y >= 0) 0 else 2
            else -> if (x >= 0) 3 else 1
        }
    }
}
