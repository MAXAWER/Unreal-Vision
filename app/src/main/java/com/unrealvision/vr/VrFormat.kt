package com.unrealvision.vr

/** What the video's picture is projected onto. */
enum class VrProjection {
    /** A flat film on a cinema screen in front of the viewer. */
    FLAT,

    /** The whole sphere around the viewer (equirectangular). */
    SPHERE_360,

    /** The front half of the sphere (VR180, equirectangular). */
    SPHERE_180,
}

/** How the two eyes' pictures are packed into one frame. */
enum class VrStereo { MONO, SIDE_BY_SIDE, TOP_BOTTOM }

/**
 * A video's VR layout. [fullFrame] matters for flat 3D films only: each eye's picture has the
 * frame's own aspect ratio squeezed into half of it (false), or keeps its aspect (true).
 */
data class VrFormat(val projection: VrProjection, val stereo: VrStereo, val fullFrame: Boolean = false) {

    /**
     * The part of the frame, as `u0, v0, u1, v1` (0..1, v down), holding [eye]'s picture
     * (0 left, 1 right). A mono video gives the whole frame to both eyes.
     */
    fun eyeRect(eye: Int): FloatArray {
        val second = eye == 1
        return when (stereo) {
            VrStereo.MONO -> floatArrayOf(0f, 0f, 1f, 1f)
            VrStereo.SIDE_BY_SIDE -> if (second) floatArrayOf(0.5f, 0f, 1f, 1f) else floatArrayOf(0f, 0f, 0.5f, 1f)
            VrStereo.TOP_BOTTOM -> if (second) floatArrayOf(0f, 0.5f, 1f, 1f) else floatArrayOf(0f, 0f, 1f, 0.5f)
        }
    }

    /** Width over height of one eye's picture as it is meant to be seen, for a flat film. */
    fun eyeAspect(frameWidth: Int, frameHeight: Int): Float {
        if (frameWidth <= 0 || frameHeight <= 0) return 16f / 9f
        val aspect = frameWidth.toFloat() / frameHeight
        if (!fullFrame) return aspect
        return when (stereo) {
            VrStereo.MONO -> aspect
            VrStereo.SIDE_BY_SIDE -> aspect / 2f
            VrStereo.TOP_BOTTOM -> aspect * 2f
        }
    }

    /** Both eyes see different pictures: only then the glasses have to be in 3D. */
    val isStereo: Boolean get() = stereo != VrStereo.MONO

    companion object {
        val FLAT_2D = VrFormat(VrProjection.FLAT, VrStereo.MONO)

        /** The formats offered to choose from, with their names. */
        val CHOICES: List<Pair<String, VrFormat>> = listOf(
            "Обычное" to FLAT_2D,
            "3D, кадры рядом" to VrFormat(VrProjection.FLAT, VrStereo.SIDE_BY_SIDE),
            "3D, рядом, полной ширины" to VrFormat(VrProjection.FLAT, VrStereo.SIDE_BY_SIDE, fullFrame = true),
            "3D, один над другим" to VrFormat(VrProjection.FLAT, VrStereo.TOP_BOTTOM),
            "360°" to VrFormat(VrProjection.SPHERE_360, VrStereo.MONO),
            "360° в 3D, один над другим" to VrFormat(VrProjection.SPHERE_360, VrStereo.TOP_BOTTOM),
            "360° в 3D, рядом" to VrFormat(VrProjection.SPHERE_360, VrStereo.SIDE_BY_SIDE),
            "180° в 3D, рядом" to VrFormat(VrProjection.SPHERE_180, VrStereo.SIDE_BY_SIDE),
            "180° в 3D, один над другим" to VrFormat(VrProjection.SPHERE_180, VrStereo.TOP_BOTTOM),
            "180°" to VrFormat(VrProjection.SPHERE_180, VrStereo.MONO),
        )

        private val token = Regex("[^a-z0-9]+")

        /**
         * A guess from the file's [name] and the frame size: the usual tags in names (`_360`,
         * `_180`, `vr180`, `_tb`, `_ou`, `_lr`, `_sbs`, `3d`, `_fsbs`), then the shape of the frame.
         */
        fun guess(name: String, width: Int, height: Int): VrFormat {
            val words = token.split(name.lowercase()).filter { it.isNotEmpty() }.toSet()
            fun has(vararg tags: String) = tags.any { it in words }
            val aspect = if (height > 0) width.toFloat() / height else 0f
            val projection = when {
                has("180", "vr180", "180x180", "180sbs", "180lr") -> VrProjection.SPHERE_180
                has("360", "vr360", "360tb", "360ou", "360sbs", "pano", "panorama", "equirect") -> VrProjection.SPHERE_360
                else -> null
            }
            val stereo = when {
                has("tb", "ou", "overunder", "topbottom", "360tb", "360ou", "htb", "hou") -> VrStereo.TOP_BOTTOM
                has("sbs", "lr", "rl", "fsbs", "hsbs", "180sbs", "180lr", "360sbs", "3dsbs") -> VrStereo.SIDE_BY_SIDE
                else -> null
            }
            val full = has("fsbs", "full", "fullsbs", "ftb", "fou")
            if (projection != null) {
                // VR180 is nearly always side by side; 360 3D nearly always top-bottom.
                val packed = stereo ?: when {
                    projection == VrProjection.SPHERE_180 && aspect >= 1.9f -> VrStereo.SIDE_BY_SIDE
                    projection == VrProjection.SPHERE_360 && aspect in 0.9f..1.1f -> VrStereo.TOP_BOTTOM
                    else -> VrStereo.MONO
                }
                return VrFormat(projection, packed)
            }
            if (stereo != null) return VrFormat(VrProjection.FLAT, stereo, full)
            if (has("3d")) return VrFormat(VrProjection.FLAT, VrStereo.SIDE_BY_SIDE, aspect >= 3f)
            return when {
                // A 2:1 frame without tags is most likely a mono 360 video, 32:9 a full SBS film.
                aspect in 1.95f..2.05f && width >= 2880 -> VrFormat(VrProjection.SPHERE_360, VrStereo.MONO)
                aspect >= 3.4f -> VrFormat(VrProjection.FLAT, VrStereo.SIDE_BY_SIDE, fullFrame = true)
                else -> FLAT_2D
            }
        }
    }
}
