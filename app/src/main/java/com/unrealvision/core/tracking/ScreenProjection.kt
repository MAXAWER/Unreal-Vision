package com.unrealvision.core.tracking

import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The optics of showing planes that hang in space: each is a flat picture about one focal length
 * in front of the viewer, and the glasses' display is a window onto it.
 *
 * Canvas and display coordinates are pixels with y pointing down. A plane exactly one focal length
 * away is shown pixel for pixel whenever the head faces it squarely.
 */
object ScreenProjection {

    /** Focal length in pixels of a [width]×[height] display that spans [diagonalFovDegrees]. */
    fun focalLength(width: Int, height: Int, diagonalFovDegrees: Float): Double {
        val halfDiagonal = sqrt((width.toDouble() * width + height.toDouble() * height)) / 2.0
        val halfFov = Math.toRadians(diagonalFovDegrees.toDouble().coerceIn(10.0, 120.0)) / 2.0
        return halfDiagonal / tan(halfFov)
    }

    /**
     * Fills [out] with the row-major 3×3 matrix that takes canvas pixels to display pixels, for a flat
     * plane whose centre is the canvas pixel ([planeCx], [planeCy]) and which is rotated by
     * [relative] (plane-to-head, row-major) against the head. The plane lies [sceneFocal] pixels away
     * while the display projects with [displayFocal]: a smaller [sceneFocal] makes it look larger by
     * [displayFocal] / [sceneFocal].
     */
    fun planeToDisplay(
        relative: DoubleArray,
        sceneFocal: Double,
        displayFocal: Double,
        planeCx: Double,
        planeCy: Double,
        displayWidth: Int,
        displayHeight: Int,
        out: FloatArray,
    ) {
        val focal = sceneFocal
        val sceneCx = planeCx
        val sceneCy = planeCy
        val displayCx = displayWidth / 2.0
        val displayCy = displayHeight / 2.0
        // The scene pixel (u, v) is the point (u - cx, cy - v, -focal) of the screen's frame;
        // [relative] carries it into the head frame, and dividing by the depth projects it.
        val depthRow = DoubleArray(3)
        for (column in 0 until 3) {
            val hx: Double
            val hy: Double
            val hz: Double
            when (column) {
                0 -> {
                    hx = relative[0]
                    hy = relative[3]
                    hz = relative[6]
                }
                1 -> {
                    hx = -relative[1]
                    hy = -relative[4]
                    hz = -relative[7]
                }
                else -> {
                    hx = -sceneCx * relative[0] + sceneCy * relative[1] - focal * relative[2]
                    hy = -sceneCx * relative[3] + sceneCy * relative[4] - focal * relative[5]
                    hz = -sceneCx * relative[6] + sceneCy * relative[7] - focal * relative[8]
                }
            }
            out[column] = ((displayFocal * hx - displayCx * hz) / focal).toFloat()
            out[3 + column] = ((-displayFocal * hy - displayCy * hz) / focal).toFloat()
            depthRow[column] = -hz / focal
            out[6 + column] = depthRow[column].toFloat()
        }
    }

    /**
     * The smallest depth, in focal lengths, of the corners of the scene rectangle ([left], [top])
     * – ([right], [bottom]) under the matrix [m] made by [planeToDisplay].
     */
    fun minDepth(m: FloatArray, left: Double, top: Double, right: Double, bottom: Double): Double {
        var depth = Double.MAX_VALUE
        for (corner in 0 until 4) {
            val u = if (corner and 1 == 0) left else right
            val v = if (corner and 2 == 0) top else bottom
            depth = min(depth, m[6] * u + m[7] * v + m[8])
        }
        return depth
    }

    /**
     * The rotation that turns a screen straight ahead into one [yaw] radians to the right and
     * [pitch] radians up, facing the viewer; row-major 3×3 into [out].
     */
    fun turned(yaw: Double, pitch: Double, out: DoubleArray): DoubleArray {
        // Ry(-yaw) · Rx(pitch).
        val cy = cos(-yaw)
        val sy = sin(-yaw)
        val cp = cos(pitch)
        val sp = sin(pitch)
        out[0] = cy
        out[1] = sy * sp
        out[2] = sy * cp
        out[3] = 0.0
        out[4] = cp
        out[5] = -sp
        out[6] = -sy
        out[7] = cy * sp
        out[8] = cy * cp
        return out
    }

    /** [out] = [a] · [b] for row-major 3×3 matrices; [out] must be neither. */
    fun multiply(a: DoubleArray, b: DoubleArray, out: DoubleArray): DoubleArray {
        for (row in 0 until 3) {
            for (column in 0 until 3) {
                out[row * 3 + column] = a[row * 3] * b[column] + a[row * 3 + 1] * b[3 + column] + a[row * 3 + 2] * b[6 + column]
            }
        }
        return out
    }
}
