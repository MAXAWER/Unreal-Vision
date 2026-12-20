package com.unrealvision.core.tracking

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Makes "straight ahead" whatever the head faces when [recenter] was called last: only the
 * heading is taken out, tilt and roll stay as they are, so the horizon stays level.
 *
 * [apply] may run on another thread than [recenter].
 */
class PoseRecenter {
    private val reference = Quat()
    private val forward = DoubleArray(3)
    @Volatile private var pending = true

    /** The next [apply] takes the head's heading as the new front. */
    fun recenter() {
        pending = true
    }

    /** [raw] (head to world, y up) with its heading counted from the front, into [out]. */
    @Synchronized
    fun apply(raw: Quat, out: Quat): Quat {
        if (pending) {
            pending = false
            headingInverse(raw, reference)
        }
        return out.setProduct(reference, raw).normalize()
    }

    private fun headingInverse(q: Quat, out: Quat) {
        forward[0] = 0.0
        forward[1] = 0.0
        forward[2] = -1.0
        q.rotate(forward)
        val heading = atan2(-forward[0], -forward[2])
        out.w = cos(-heading / 2)
        out.x = 0.0
        out.y = sin(-heading / 2)
        out.z = 0.0
    }
}
