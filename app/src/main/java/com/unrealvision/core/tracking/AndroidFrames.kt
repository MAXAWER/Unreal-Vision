package com.unrealvision.core.tracking

import kotlin.math.sqrt

/** Between the head tracker's world (y up, heading arbitrary) and Android's sensor world. */
object AndroidFrames {
    private val HALF = sqrt(0.5)

    /**
     * The head-to-world rotation [q] (tracker world: x right, y up, z back) as Android's rotation
     * vector sees a device whose screen faces the wearer: world x east, y north, z up. Writes
     * `x, y, z, w` into [out]. A quarter turn about x takes the tracker's up to Android's.
     */
    fun toAndroidWorld(q: Quat, out: DoubleArray): DoubleArray {
        out[0] = HALF * (q.x + q.w)
        out[1] = HALF * (q.y - q.z)
        out[2] = HALF * (q.z + q.y)
        out[3] = HALF * (q.w - q.x)
        return out
    }
}
