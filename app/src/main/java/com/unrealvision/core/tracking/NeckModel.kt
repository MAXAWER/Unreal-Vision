package com.unrealvision.core.tracking

/**
 * Where the eyes are when the head turns: not on its axis but in front of and above the point
 * the neck turns about. The offsets are the ones Google's Cardboard SDK uses.
 *
 * Every plane is thought to stand around the neck, so that one looked at squarely is seen from
 * its full distance, pixel for pixel, whichever way it hangs; while the head turns past it the
 * eyes swing by a few centimetres, and the plane shifts against what lies behind it.
 */
object NeckModel {
    /** Metres from the neck's pivot to the point between the eyes, up and forward. */
    const val UP = 0.075
    const val FORWARD = 0.080

    /**
     * How far (metres, head frame: x right, y up, z back) a plane rotated by [relative]
     * (plane-to-head, row-major) is shifted because the eyes are off the pivot: relative·e − e.
     */
    fun shift(relative: DoubleArray, out: DoubleArray): DoubleArray {
        out[0] = relative[1] * UP - relative[2] * FORWARD
        out[1] = relative[4] * UP - relative[5] * FORWARD - UP
        out[2] = relative[7] * UP - relative[8] * FORWARD + FORWARD
        return out
    }
}
