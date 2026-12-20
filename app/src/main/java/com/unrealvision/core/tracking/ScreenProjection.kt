package com.unrealvision.core.tracking

import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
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
    ): Double = sceneToDisplay(relative, focal, focal, sceneWidth, sceneHeight, displayWidth, displayHeight, out)

    /**
     * [sceneToDisplay] for a scene whose pixels lie [sceneFocal] pixels away while the display
     * projects with [displayFocal]: a smaller [sceneFocal] brings the screen nearer, so that it
     * looks larger by [displayFocal] / [sceneFocal].
     */
    fun sceneToDisplay(
        relative: DoubleArray,
        sceneFocal: Double,
        displayFocal: Double,
        sceneWidth: Int,
        sceneHeight: Int,
        displayWidth: Int,
        displayHeight: Int,
        out: FloatArray,
    ): Double {
        planeToDisplay(relative, sceneFocal, displayFocal, sceneWidth / 2.0, sceneHeight / 2.0, displayWidth, displayHeight, out)
        return minDepth(out, 0.0, 0.0, sceneWidth.toDouble(), sceneHeight.toDouble())
    }

    /**
     * Like [sceneToDisplay], for a flat screen whose centre is the scene pixel ([planeCx],
     * [planeCy]) and which is rotated by [relative] against the head: one of several screens
     * that share the scene's pixels but hang in space each on its own.
     */
    fun planeToDisplay(
        relative: DoubleArray,
        focal: Double,
        planeCx: Double,
        planeCy: Double,
        displayWidth: Int,
        displayHeight: Int,
        out: FloatArray,
    ) = planeToDisplay(relative, focal, focal, planeCx, planeCy, displayWidth, displayHeight, out)

    /** [planeToDisplay] with the plane [sceneFocal] pixels away, projected with [displayFocal]. */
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

    /** How squarely the view faces a screen rotated by [relative]: 1 head-on, 0 side-on. */
    fun facing(relative: DoubleArray): Double = relative[8]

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
    ): Boolean = gazeOnPlane(relative, focal, sceneWidth / 2.0, sceneHeight / 2.0, gain, out)

    /** [gazePoint] for a screen whose centre is the scene pixel ([planeCx], [planeCy]). */
    fun gazeOnPlane(
        relative: DoubleArray,
        focal: Double,
        planeCx: Double,
        planeCy: Double,
        gain: Double,
        out: FloatArray,
    ): Boolean {
        // The view axis (0, 0, -1) expressed in the screen's frame is minus the matrix's last row.
        val depth = relative[8]
        if (depth < 0.1) return false
        val right = -relative[6] / depth * focal
        val up = -relative[7] / depth * focal
        out[0] = (planeCx + gain * right).toFloat()
        out[1] = (planeCy - gain * up).toFloat()
        return true
    }
}
