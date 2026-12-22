package com.unrealvision.core.layout

/**
 * How the desktop looks at one moment: for every plane of [layout] the matrix (row-major 3×3) that
 * takes the canvas to the pixels of one eye's picture, and how solid it is drawn.
 */
class SpaceFrame {
    var layout: SpaceLayout? = null

    /** As seen from between the eyes: all there is while both get the same picture. */
    val middle = Array(SpaceLayout.MAX_PLANES) { FloatArray(9) }
    val left = Array(SpaceLayout.MAX_PLANES) { FloatArray(9) }
    val right = Array(SpaceLayout.MAX_PLANES) { FloatArray(9) }

    /** 0 for what is out of sight. */
    val alpha = FloatArray(SpaceLayout.MAX_PLANES)

    /** The eyes see each their own picture. */
    var stereo = false

    /** The planes as eye [index] sees them (0 left, 1 right). */
    fun eye(index: Int): Array<FloatArray> = if (!stereo) middle else if (index == 0) left else right
}
