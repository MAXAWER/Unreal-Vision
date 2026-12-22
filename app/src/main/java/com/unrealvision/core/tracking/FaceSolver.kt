package com.unrealvision.core.tracking

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Where a face is, from where its points are seen in a camera's picture.
 *
 * Camera frame: x to the right in the picture, y up, z towards the photographer's back, so the
 * scene is at negative z. Points of the picture are given as tangents: x/−z and y/−z.
 *
 * With the head's rotation known (the glasses' gyroscope knows it far better than a picture
 * does) the position is a linear problem, and a face seen half from the side or half hidden by
 * dark glasses still gives a steady answer ([locate]). [turn] finds the rotation as well; it is
 * only needed to learn how the camera stands to the gyroscope's world.
 */
class FaceSolver(private val model: DoubleArray = FaceModel.POINTS) {
    private val count = model.size / 3
    private val weight = DoubleArray(count)
    private val residual = DoubleArray(count)
    private val turned = DoubleArray(count * 3)
    private val sorted = DoubleArray(count)

    /** How badly the points fit after the last call: the median miss, as a tangent. */
    var miss = 0.0
        private set

    /**
     * The face's origin in metres into [out], for a face rotated by [rotation] (face to camera,
     * row-major). [seen] holds x and y tangents of each point of the model.
     */
    fun locate(seen: DoubleArray, rotation: DoubleArray, out: DoubleArray): Boolean {
        for (i in 0 until count) {
            val px = model[i * 3]
            val py = model[i * 3 + 1]
            val pz = model[i * 3 + 2]
            for (r in 0 until 3) turned[i * 3 + r] = rotation[r * 3] * px + rotation[r * 3 + 1] * py + rotation[r * 3 + 2] * pz
        }
        weight.fill(1.0)
        for (pass in 0 until PASSES) {
            // x·(−Z) = X with X = Q + t gives two lines per point: t.x + x·t.z = −x·Q.z − Q.x, same for y.
            var n = 0.0
            var sx = 0.0
            var sy = 0.0
            var sq = 0.0
            var bx = 0.0
            var by = 0.0
            var bz = 0.0
            for (i in 0 until count) {
                val w = weight[i]
                val x = seen[i * 2]
                val y = seen[i * 2 + 1]
                val rx = -x * turned[i * 3 + 2] - turned[i * 3]
                val ry = -y * turned[i * 3 + 2] - turned[i * 3 + 1]
                n += w
                sx += w * x
                sy += w * y
                sq += w * (x * x + y * y)
                bx += w * rx
                by += w * ry
                bz += w * (x * rx + y * ry)
            }
            // [n 0 sx; 0 n sy; sx sy sq]·t = b
            val det = sq - (sx * sx + sy * sy) / n
            if (n < 4 || det < 1e-9) return false
            out[2] = (bz - (sx * bx + sy * by) / n) / det
            out[0] = (bx - sx * out[2]) / n
            out[1] = (by - sy * out[2]) / n
            if (!weigh(seen, out)) return false
        }
        return true
    }

    /**
     * Refines [rotation] and [position] together (Gauss–Newton), starting from what they hold.
     * Returns false when it runs away.
     */
    fun turn(seen: DoubleArray, rotation: DoubleArray, position: DoubleArray, rounds: Int = 10): Boolean {
        val normal = DoubleArray(36)
        val right = DoubleArray(6)
        val j = Array(2) { DoubleArray(6) }
        val next = DoubleArray(9)
        val step = Quat()
        val stepMatrix = DoubleArray(9)
        repeat(rounds) {
            if (!locate(seen, rotation, position)) return false
            normal.fill(0.0)
            right.fill(0.0)
            for (i in 0 until count) {
                val qx = turned[i * 3]
                val qy = turned[i * 3 + 1]
                val qz = turned[i * 3 + 2]
                val depth = -(qz + position[2])
                if (depth < 0.05) return false
                val x = (qx + position[0]) / depth
                val y = (qy + position[1]) / depth
                // d(point) = δ × q + dt; d(x) = (dX + x·dZ) / depth.
                j[0][0] = (x * qy) / depth
                j[0][1] = (qz - x * qx) / depth
                j[0][2] = -qy / depth
                j[0][3] = 1 / depth
                j[0][4] = 0.0
                j[0][5] = x / depth
                j[1][0] = (-qz + y * qy) / depth
                j[1][1] = -y * qx / depth
                j[1][2] = qx / depth
                j[1][3] = 0.0
                j[1][4] = 1 / depth
                j[1][5] = y / depth
                val errors = doubleArrayOf(seen[i * 2] - x, seen[i * 2 + 1] - y)
                for (e in 0 until 2) for (a in 0 until 6) {
                    right[a] += weight[i] * j[e][a] * errors[e]
                    for (b in 0 until 6) normal[a * 6 + b] += weight[i] * j[e][a] * j[e][b]
                }
            }
            if (!solve6(normal, right)) return false
            val angle = sqrt(right[0] * right[0] + right[1] * right[1] + right[2] * right[2])
            // A first guess far off asks for too much at once.
            val part = if (angle > 0.5) 0.5 / angle else 1.0
            step.setRotationVector(right[0] * part, right[1] * part, right[2] * part).toMatrix(stepMatrix)
            ScreenProjection.multiply(stepMatrix, rotation, next)
            next.copyInto(rotation)
            if (angle < 1e-5) return locate(seen, rotation, position)
        }
        return locate(seen, rotation, position)
    }

    /** [turn] without any idea of the rotation: tries a few and keeps the one that fits best. */
    fun search(seen: DoubleArray, rotation: DoubleArray, position: DoubleArray): Boolean {
        var best = Double.MAX_VALUE
        val tried = DoubleArray(9)
        for (yaw in GUESSES) {
            // Half a turn is a head that looks straight into the camera.
            Quat().setRotationVector(0.0, Math.PI + yaw, 0.0).toMatrix(tried)
            if (!turn(seen, tried, position) || miss >= best) continue
            best = miss
            tried.copyInto(rotation)
        }
        return best < Double.MAX_VALUE && locate(seen, rotation, position)
    }

    /** Points that miss by more than usual count for less from now on. */
    private fun weigh(seen: DoubleArray, t: DoubleArray): Boolean {
        for (i in 0 until count) {
            val depth = -(turned[i * 3 + 2] + t[2])
            if (depth < 0.05) return false
            val ex = seen[i * 2] - (turned[i * 3] + t[0]) / depth
            val ey = seen[i * 2 + 1] - (turned[i * 3 + 1] + t[1]) / depth
            residual[i] = sqrt(ex * ex + ey * ey)
        }
        residual.copyInto(sorted)
        sorted.sort()
        miss = sorted[count / 2]
        val limit = max(1.5 * miss, 1e-6)
        for (i in 0 until count) weight[i] = if (residual[i] <= limit) 1.0 else limit / residual[i]
        return true
    }

    /** Solves the 6×6 system in place; [b] becomes the answer. */
    private fun solve6(m: DoubleArray, b: DoubleArray): Boolean {
        for (c in 0 until 6) {
            var pivot = c
            for (r in c + 1 until 6) if (abs(m[r * 6 + c]) > abs(m[pivot * 6 + c])) pivot = r
            if (abs(m[pivot * 6 + c]) < 1e-12) return false
            if (pivot != c) {
                for (k in 0 until 6) m[c * 6 + k] = m[pivot * 6 + k].also { m[pivot * 6 + k] = m[c * 6 + k] }
                b[c] = b[pivot].also { b[pivot] = b[c] }
            }
            for (r in c + 1 until 6) {
                val f = m[r * 6 + c] / m[c * 6 + c]
                if (f == 0.0) continue
                for (k in c until 6) m[r * 6 + k] -= f * m[c * 6 + k]
                b[r] -= f * b[c]
            }
        }
        for (r in 5 downTo 0) {
            for (k in r + 1 until 6) b[r] -= m[r * 6 + k] * b[k]
            b[r] /= m[r * 6 + r]
        }
        return true
    }

    private companion object {
        const val PASSES = 4
        val GUESSES = doubleArrayOf(0.0, -0.6, 0.6)
    }
}
