package com.unrealvision.core.layout

/** How a 3D video packs the two eyes' pictures into one frame. */
enum class Video3d {
    OFF,

    /** Side by side, each half squeezed to half width (the usual "3D SBS" upload). */
    SBS_HALF,

    /** Side by side at full resolution: a 32:9 frame, letterboxed in a 16:9 window. */
    SBS_FULL,

    /** One above the other, each squeezed to half height. */
    TB_HALF,

    /** One above the other at full resolution: an 8:9 frame, pillarboxed in a 16:9 window. */
    TB_FULL,
}

object Stereo3d {
    const val LEFT = 0
    const val RIGHT = 1

    /**
     * The part of the window, as fractions `left, top, right, bottom` of its width and height,
     * that holds [eye]'s picture in a [format] frame; with [swap] the halves are taken the other
     * way round. Stretched over the whole window, it is what that eye sees.
     */
    fun sourceRect(format: Video3d, eye: Int, swap: Boolean): FloatArray {
        val second = (eye == RIGHT) != swap
        val a = if (second) 0.5f else 0f
        return when (format) {
            Video3d.OFF -> floatArrayOf(0f, 0f, 1f, 1f)
            Video3d.SBS_HALF -> floatArrayOf(a, 0f, a + 0.5f, 1f)
            Video3d.SBS_FULL -> floatArrayOf(a, 0.25f, a + 0.5f, 0.75f)
            Video3d.TB_HALF -> floatArrayOf(0f, a, 1f, a + 0.5f)
            Video3d.TB_FULL -> floatArrayOf(0.25f, a, 0.75f, a + 0.5f)
        }
    }
}
