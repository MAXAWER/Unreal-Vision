package com.unrealvision.core.tracking

/**
 * Puts a real distance into the matrices of [ScreenProjection]: moves a plane that hangs
 * `distance` metres away by some centimetres against the head, or an eye against the head.
 *
 * A plane's point is seen at X = R·P + t, with P·z = −distance. In units of the distance only
 * t / distance is left, and as t is the same for all points of the plane it changes nothing but
 * the matrix's last column. The size of the plane in pixels does not matter.
 */
object PlaneShift {
    /** Nothing comes nearer to the eyes than this, metres. */
    const val NEAREST = 0.25

    /**
     * Shifts the plane drawn by [m] (made by [ScreenProjection.planeToDisplay]) by ([tx], [ty],
     * [tz]) metres in the head frame (x right, y up, z back: +z is towards the viewer).
     */
    fun apply(
        m: FloatArray, tx: Double, ty: Double, tz: Double, distance: Double,
        displayFocal: Double, displayWidth: Int, displayHeight: Int,
    ) {
        val d = distance.coerceAtLeast(NEAREST)
        val x = tx / d
        val y = ty / d
        val z = tz.coerceAtMost(d - NEAREST) / d
        m[2] += (displayFocal * x - displayWidth / 2.0 * z).toFloat()
        m[5] += (-displayFocal * y - displayHeight / 2.0 * z).toFloat()
        m[8] += (-z).toFloat()
    }

    /**
     * [m] as seen by an eye [eyeX] metres to the right of the point between the eyes, into [out].
     * [zero] is the distance at which the glasses' optics make the two unshifted pictures meet.
     */
    fun forEye(
        m: FloatArray, eyeX: Double, distance: Double, zero: Double, displayFocal: Double, out: FloatArray,
    ): FloatArray {
        // x' = x − f·(e/d)·w0/w + f·e/zero, w being the point's depth: the first part goes into the
        // last column, the second is a plain shift of the display, i.e. a multiple of the last row.
        val near = (displayFocal * eyeX / distance.coerceAtLeast(NEAREST)).toFloat()
        val far = (displayFocal * eyeX / zero.coerceAtLeast(NEAREST)).toFloat()
        out[0] = m[0] + far * m[6]
        out[1] = m[1] + far * m[7]
        out[2] = m[2] + far * m[8] - near
        for (i in 3 until 9) out[i] = m[i]
        return out
    }

    /**
     * Finds where the view's axis meets a plane whose centre is the canvas pixel ([planeCx],
     * [planeCy]), [focal] pixels away and rotated by [relative], when it is shifted by ([tx], [ty],
     * [tz]) metres, and writes that pixel to [out]. With [gain] above 1 the point runs ahead of the
     * head. Returns false when the viewer looks away.
     */
    fun gaze(
        relative: DoubleArray, focal: Double, planeCx: Double, planeCy: Double, gain: Double,
        tx: Double, ty: Double, tz: Double, distance: Double, out: FloatArray,
    ): Boolean {
        val depth = relative[8]
        if (depth < 0.1) return false
        val d = distance.coerceAtLeast(NEAREST)
        val k = focal / d
        val z = tz.coerceAtMost(d - NEAREST)
        // The eye in the plane's frame is −Rᵀ·t, the view axis minus R's last row.
        val ex = -(relative[0] * tx + relative[3] * ty + relative[6] * z) * k
        val ey = -(relative[1] * tx + relative[4] * ty + relative[7] * z) * k
        val ez = -(relative[2] * tx + relative[5] * ty + relative[8] * z) * k
        val along = (focal + ez) / depth
        out[0] = (planeCx + gain * (ex - relative[6] * along)).toFloat()
        out[1] = (planeCy - gain * (ey - relative[7] * along)).toFloat()
        return true
    }
}
