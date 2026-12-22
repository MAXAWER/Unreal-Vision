package com.unrealvision.core.tracking

import kotlin.math.max

/**
 * Position and velocity from an accelerometer that is always there and a camera that is late,
 * noisy and sometimes gone.
 *
 * A Kalman filter per axis with position, velocity and the accelerometer's slowly changing error
 * (its own offset and, mostly, gravity leaking in through a slightly wrong tilt). The camera's
 * fixes belong to the past: the filter goes back to the moment of the picture, corrects itself
 * there, and runs the accelerometer samples since then again.
 *
 * The axes are those of a frame that does not move, metres and seconds. Not synchronised.
 */
class PositionFilter {
    /** How far the accelerometer is trusted: m/s² of error per √Hz. Large values make the camera lead. */
    var accelNoise = 0.05

    /** How fast the accelerometer's error may wander: m/s² per √s. */
    var biasDrift = 0.03

    /** Position, velocity and accelerometer error, three axes each. */
    private val state = DoubleArray(9)

    /** Per axis the covariance pp, pv, pb, vv, vb, bb. */
    private val cov = DoubleArray(18)

    private var newest = -1
    private var filled = 0
    private val times = LongArray(SLOTS)
    private val inputs = DoubleArray(SLOTS * 3)
    private val states = DoubleArray(SLOTS * 9)
    private val covs = DoubleArray(SLOTS * 18)

    var started = false
        private set

    /** Fixes refused in a row because they did not fit. */
    var refused = 0
        private set

    /** The last fix's squared distance from what was expected, in variances (3 on average). */
    var surprise = 0.0
        private set

    fun reset() {
        started = false
        newest = -1
        filled = 0
        refused = 0
    }

    /** Starts at rest at ([x], [y], [z]). */
    fun start(nanos: Long, x: Double, y: Double, z: Double, variance: DoubleArray) {
        state.fill(0.0)
        state[0] = x
        state[1] = y
        state[2] = z
        for (a in 0 until 3) {
            val c = a * 6
            cov[c] = variance[a]
            cov[c + 1] = 0.0
            cov[c + 2] = 0.0
            cov[c + 3] = 0.05
            cov[c + 4] = 0.0
            cov[c + 5] = 0.04
        }
        newest = -1
        filled = 0
        refused = 0
        started = true
        push(nanos, 0.0, 0.0, 0.0)
    }

    /** One step of the accelerometer: acceleration in m/s² with gravity taken out. */
    fun predict(nanos: Long, ax: Double, ay: Double, az: Double) {
        if (!started) return
        val dt = (nanos - times[newest]) / 1e9
        if (dt <= 0.0) return
        advance(dt.coerceAtMost(0.05), ax, ay, az)
        push(nanos, ax, ay, az)
    }

    /**
     * A fix of the camera, taken at [nanos], with its [variance] per axis in m². Returns false when
     * it was refused: too old, or too far from what is possible.
     */
    fun correct(nanos: Long, fix: DoubleArray, variance: DoubleArray): Boolean {
        if (!started) {
            start(nanos, fix[0], fix[1], fix[2], variance)
            return true
        }
        // The last step taken before the picture was.
        var back = 0
        while (back < filled && times[slot(back)] > nanos) back++
        if (back >= filled) return false
        val base = slot(back)
        System.arraycopy(state, 0, keptState, 0, 9)
        System.arraycopy(cov, 0, keptCov, 0, 18)
        restore(base)
        val partial = (nanos - times[base]) / 1e9
        if (back > 0) {
            val next = slot(back - 1) * 3
            if (partial > 0) advance(partial, inputs[next], inputs[next + 1], inputs[next + 2])
        }

        var distance = 0.0
        for (a in 0 until 3) {
            val innovation = fix[a] - state[a]
            distance += innovation * innovation / (cov[a * 6] + variance[a])
        }
        surprise = distance
        if (distance > REFUSE) {
            refused++
            System.arraycopy(keptState, 0, state, 0, 9)
            System.arraycopy(keptCov, 0, cov, 0, 18)
            return false
        }
        refused = 0
        // A fix that fits badly counts for less rather than not at all.
        val doubt = max(1.0, distance / DOUBT)
        for (a in 0 until 3) update(a, fix[a], variance[a] * doubt)

        var from = nanos
        if (back == 0) {
            // Newer than every sample: it becomes the newest step.
            push(nanos, 0.0, 0.0, 0.0)
            return true
        }
        for (i in back - 1 downTo 0) {
            val s = slot(i)
            val dt = (times[s] - from) / 1e9
            from = times[s]
            advance(dt, inputs[s * 3], inputs[s * 3 + 1], inputs[s * 3 + 2])
            save(s)
        }
        return true
    }

    /** No camera: lets the movement die down, and forgets the past. */
    fun settle(dt: Double, seconds: Double) {
        if (!started) return
        val keep = kotlin.math.exp(-dt / seconds)
        for (a in 0 until 3) state[3 + a] *= keep
    }

    /** The position [ahead] seconds after the newest step. */
    fun position(ahead: Double, out: DoubleArray): DoubleArray {
        for (a in 0 until 3) out[a] = state[a] + state[3 + a] * ahead
        return out
    }

    fun velocity(out: DoubleArray): DoubleArray {
        for (a in 0 until 3) out[a] = state[3 + a]
        return out
    }

    /** The expected error of the position along [axis], metres. */
    fun deviation(axis: Int): Double = kotlin.math.sqrt(cov[axis * 6])

    private val keptState = DoubleArray(9)
    private val keptCov = DoubleArray(18)

    private fun advance(dt: Double, ax: Double, ay: Double, az: Double) {
        val h = dt * dt / 2
        val qv = accelNoise * accelNoise * dt
        val qp = qv * dt * dt / 3
        val qc = qv * dt / 2
        val qb = biasDrift * biasDrift * dt
        for (a in 0 until 3) {
            val u = (if (a == 0) ax else if (a == 1) ay else az) - state[6 + a]
            state[a] += state[3 + a] * dt + u * h
            state[3 + a] += u * dt
            // P ← F·P·Fᵀ + Q with F = [1 dt −h; 0 1 −dt; 0 0 1].
            val c = a * 6
            val pp = cov[c]
            val pv = cov[c + 1]
            val pb = cov[c + 2]
            val vv = cov[c + 3]
            val vb = cov[c + 4]
            val bb = cov[c + 5]
            val pvN = pv + dt * vv - h * vb
            val pbN = pb + dt * vb - h * bb
            val vbN = vb - dt * bb
            cov[c] = pp + dt * pv - h * pb + dt * pvN - h * pbN + qp
            cov[c + 1] = pvN - dt * pbN + qc
            cov[c + 2] = pbN
            cov[c + 3] = vv - dt * vb - dt * vbN + qv
            cov[c + 4] = vbN
            cov[c + 5] = bb + qb
        }
    }

    private fun update(a: Int, z: Double, r: Double) {
        val c = a * 6
        val pp = cov[c]
        val pv = cov[c + 1]
        val pb = cov[c + 2]
        val s = pp + r
        val kp = pp / s
        val kv = pv / s
        val kb = pb / s
        val innovation = z - state[a]
        state[a] += kp * innovation
        state[3 + a] += kv * innovation
        state[6 + a] = (state[6 + a] + kb * innovation).coerceIn(-MAX_ERROR, MAX_ERROR)
        cov[c] = pp * (1 - kp)
        cov[c + 1] = pv * (1 - kp)
        cov[c + 2] = pb * (1 - kp)
        cov[c + 3] -= kv * pv
        cov[c + 4] -= kv * pb
        cov[c + 5] -= kb * pb
    }

    private fun slot(back: Int): Int = (newest - back + SLOTS) % SLOTS

    private fun push(nanos: Long, ax: Double, ay: Double, az: Double) {
        newest = (newest + 1) % SLOTS
        if (filled < SLOTS) filled++
        times[newest] = nanos
        inputs[newest * 3] = ax
        inputs[newest * 3 + 1] = ay
        inputs[newest * 3 + 2] = az
        save(newest)
    }

    private fun save(slot: Int) {
        System.arraycopy(state, 0, states, slot * 9, 9)
        System.arraycopy(cov, 0, covs, slot * 18, 18)
    }

    private fun restore(slot: Int) {
        System.arraycopy(states, slot * 9, state, 0, 9)
        System.arraycopy(covs, slot * 18, cov, 0, 18)
    }

    private companion object {
        /** Steps kept: half a second at 250 per second. */
        const val SLOTS = 128
        const val DOUBT = 9.0
        const val REFUSE = 64.0

        /** The most the accelerometer may be wrong, m/s²: gravity through eight degrees of tilt. */
        const val MAX_ERROR = 1.4
    }
}
