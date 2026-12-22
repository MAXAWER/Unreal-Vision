package com.unrealvision.core.tracking

// A single picture of its own size before the viewer, as the tests of head and optics look at it.

/** The matrix for a [width] × [height] picture hanging in space, and the depth of its nearest corner. */
internal fun ScreenProjection.sceneToDisplay(
    relative: DoubleArray, focal: Double, width: Int, height: Int, displayWidth: Int, displayHeight: Int, out: FloatArray,
): Double {
    planeToDisplay(relative, focal, focal, width / 2.0, height / 2.0, displayWidth, displayHeight, out)
    return minDepth(out, 0.0, 0.0, width.toDouble(), height.toDouble())
}

/** The pixel of it straight ahead of the viewer; false when that looks away. */
internal fun ScreenProjection.gazePoint(relative: DoubleArray, focal: Double, width: Int, height: Int, gain: Double, out: FloatArray): Boolean =
    PlaneShift.gaze(relative, focal, width / 2.0, height / 2.0, gain, 0.0, 0.0, 0.0, 2.0, out)
