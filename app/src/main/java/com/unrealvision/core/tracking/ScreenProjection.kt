package com.unrealvision.core.tracking

import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The optics of showing a screen that hangs in space: the scene is a flat picture one focal
 * length in front of the viewer, and the glasses' display is a window onto it.
 *
 * Scene and display coordinates are pixels with y pointing down. Because the scene sits exactly
 * one focal length away, it is shown pixel for pixel whenever the head faces it squarely.
 */
object ScreenProjection {

    /** Focal length in pixels of a [width]×[height] display that spans [diagonalFovDegrees]. */
    fun focalLength(width: Int, height: Int, diagonalFovDegrees: Float): Double {
        val halfDiagonal = sqrt((width.toDouble() * width + height.toDouble() * height)) / 2.0
        val halfFov = Math.toRadians(diagonalFovDegrees.toDouble().coerceIn(10.0, 120.0)) / 2.0
        return halfDiagonal / tan(halfFov)
    }

    /**
     * Fills [out] with the row-major 3×3 matrix that takes scene pixels to display pixels, for a
     * screen rotated by [relative] (screen-to-head, row-major) against the head.
     *
     * Returns the depth of the scene's nearest corner as a fraction of the focal length: 1 when
     * facing the screen, and zero or less once a corner is level with or behind the viewer, where
     * the projection stops making sense.
     */
    fun sceneToDisplay(
        relative: DoubleArray,
        focal: Double,
        sceneWidth: Int,
        sceneHeight: Int,
        displayWidth: Int,
        displayHeight: Int,
        out: FloatArray,
    ): Double {
        val sceneCx = sceneWidth / 2.0
        val sceneCy = sceneHeight / 2.0
        val displayCx = displayWidth / 2.0
        val displayCy = displayHeight / 2.0
        // The scene pixel (u, v) is the point (u - cx, cy - v, -focal) of the screen's frame;
        // [relative] carries it into the head frame, and dividing by the depth projects it.
        var minDepth = Double.MAX_VALUE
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
            out[column] = ((focal * hx - displayCx * hz) / focal).toFloat()
            out[3 + column] = ((-focal * hy - displayCy * hz) / focal).toFloat()
            depthRow[column] = -hz / focal
            out[6 + column] = depthRow[column].toFloat()
        }
        for (corner in 0 until 4) {
            val u = if (corner and 1 == 0) 0.0 else sceneWidth.toDouble()
            val v = if (corner and 2 == 0) 0.0 else sceneHeight.toDouble()
            minDepth = min(minDepth, depthRow[0] * u + depthRow[1] * v + depthRow[2])
        }
        return minDepth
    }

    /**
     * Finds the scene pixel straight ahead of the viewer and writes it to [out]. With [gain]
     * above 1 the point runs ahead of the head, measured from the scene's centre, so the edges
     * are reached with smaller head movements. Returns false when the viewer looks away.
     */
    fun gazePoint(
        relative: DoubleArray,
        focal: Double,
        sceneWidth: Int,
        sceneHeight: Int,
        gain: Double,
        out: FloatArray,
    ): Boolean {
        // The view axis (0, 0, -1) expressed in the screen's frame is minus the matrix's last row.
        val depth = relative[8]
        if (depth < 0.1) return false
        val right = -relative[6] / depth * focal
        val up = -relative[7] / depth * focal
        out[0] = (sceneWidth / 2.0 + gain * right).toFloat()
        out[1] = (sceneHeight / 2.0 - gain * up).toFloat()
        return true
    }
}
