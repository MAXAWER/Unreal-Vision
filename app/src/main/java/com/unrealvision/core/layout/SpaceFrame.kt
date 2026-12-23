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

    // What it was when [changed] was last asked.
    private var askedLayout: SpaceLayout? = null
    private var askedStereo = false
    private val asked = FloatArray(SpaceLayout.MAX_PLANES * (1 + 3 * 9))

    /** Whether it is another picture than when this was last asked: one that is not need not be painted again. */
    fun changed(): Boolean {
        val now = layout
        var other = now !== askedLayout || stereo != askedStereo
        askedLayout = now
        askedStereo = stereo
        var at = 0
        fun compare(value: Float) {
            if (asked[at] != value) {
                asked[at] = value
                other = true
            }
            at++
        }
        for (index in 0 until minOf(now?.count ?: 0, SpaceLayout.MAX_PLANES)) {
            compare(alpha[index])
            for (value in middle[index]) compare(value)
            if (!stereo) continue
            for (value in left[index]) compare(value)
            for (value in right[index]) compare(value)
        }
        return other
    }
}
