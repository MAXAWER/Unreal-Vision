package com.unrealvision.core.tracking

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A rotation as a unit quaternion: a vector is rotated as v' = q·v·q⁻¹, and (a ⊗ b) applies b
 * first. Mutable, so the tracking loop does not allocate.
 *
 * Frames used throughout the tracking code are right handed with x to the right, y up and z
 * towards the viewer, so "forward" is -z.
 */
class Quat(var w: Double = 1.0, var x: Double = 0.0, var y: Double = 0.0, var z: Double = 0.0) {

    fun set(other: Quat): Quat {
        w = other.w
        x = other.x
        y = other.y
        z = other.z
        return this
    }

    fun setIdentity(): Quat {
        w = 1.0
        x = 0.0
        y = 0.0
        z = 0.0
        return this
    }

    /** this = a ⊗ b. Either argument may be this. */
    fun setProduct(a: Quat, b: Quat): Quat {
        val nw = a.w * b.w - a.x * b.x - a.y * b.y - a.z * b.z
        val nx = a.w * b.x + a.x * b.w + a.y * b.z - a.z * b.y
        val ny = a.w * b.y - a.x * b.z + a.y * b.w + a.z * b.x
        val nz = a.w * b.z + a.x * b.y - a.y * b.x + a.z * b.w
        w = nw
        x = nx
        y = ny
        z = nz
        return this
    }

    /** this = a⁻¹ for a unit quaternion. */
    fun setConjugate(a: Quat): Quat {
        w = a.w
        x = -a.x
        y = -a.y
        z = -a.z
        return this
    }

    fun normalize(): Quat {
        val length = sqrt(w * w + x * x + y * y + z * z)
        if (length < 1e-12) return setIdentity()
        w /= length
        x /= length
        y /= length
        z /= length
        return this
    }

    /** The rotation by |r| radians about the axis r = ([rx], [ry], [rz]). */
    fun setRotationVector(rx: Double, ry: Double, rz: Double): Quat {
        val angleSquared = rx * rx + ry * ry + rz * rz
        if (angleSquared < 1e-12) {
            // First terms of the series; exact enough far beyond what a gyroscope can resolve.
            w = 1.0 - angleSquared / 8.0
            val k = 0.5 - angleSquared / 48.0
            x = rx * k
            y = ry * k
            z = rz * k
        } else {
            val angle = sqrt(angleSquared)
            val k = sin(angle / 2.0) / angle
            w = cos(angle / 2.0)
            x = rx * k
            y = ry * k
            z = rz * k
        }
        return this
    }

    /** The shortest rotation that turns unit vector a into unit vector b. */
    fun setArc(ax: Double, ay: Double, az: Double, bx: Double, by: Double, bz: Double): Quat {
        val dot = ax * bx + ay * by + az * bz
        if (dot < -0.999999) {
            // Opposite vectors: half a turn about any axis perpendicular to a.
            if (abs(ax) < 0.9) {
                x = 0.0
                y = -az
                z = ay
            } else {
                x = az
                y = 0.0
                z = -ax
            }
            w = 0.0
            return normalize()
        }
        w = 1.0 + dot
        x = ay * bz - az * by
        y = az * bx - ax * bz
        z = ax * by - ay * bx
        return normalize()
    }

    /** Rotates the vector in [v] (three components) in place. */
    fun rotate(v: DoubleArray): DoubleArray {
        val vx = v[0]
        val vy = v[1]
        val vz = v[2]
        // v' = v + 2w(u × v) + 2u × (u × v), with u the vector part.
        val cx = y * vz - z * vy
        val cy = z * vx - x * vz
        val cz = x * vy - y * vx
        v[0] = vx + 2.0 * (w * cx + y * cz - z * cy)
        v[1] = vy + 2.0 * (w * cy + z * cx - x * cz)
        v[2] = vz + 2.0 * (w * cz + x * cy - y * cx)
        return v
    }

    /** Writes the rotation as a row-major 3×3 matrix into [out]. */
    fun toMatrix(out: DoubleArray): DoubleArray {
        out[0] = 1.0 - 2.0 * (y * y + z * z)
        out[1] = 2.0 * (x * y - w * z)
        out[2] = 2.0 * (x * z + w * y)
        out[3] = 2.0 * (x * y + w * z)
        out[4] = 1.0 - 2.0 * (x * x + z * z)
        out[5] = 2.0 * (y * z - w * x)
        out[6] = 2.0 * (x * z - w * y)
        out[7] = 2.0 * (y * z + w * x)
        out[8] = 1.0 - 2.0 * (x * x + y * y)
        return out
    }

    override fun toString(): String = "Quat($w, $x, $y, $z)"
}
