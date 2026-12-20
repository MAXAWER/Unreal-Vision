package com.unrealvision.core.tracking

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Turns the glasses' gyroscope and accelerometer into the head's orientation.
 *
 * The gyroscope is integrated at its full rate. The accelerometer slowly pulls pitch and roll
 * back to gravity, so only the heading can drift; that drift is kept small by learning the
 * gyroscope's resting offset whenever the head (or the glasses on a table) is still.
 *
 * Inputs are in the head frame: x to the right, y up, z towards the back of the head. Fed from
 * the USB thread and read from the UI thread, hence the locking.
 */
class HeadTracker {
    /** Head-to-world rotation. The world's y axis points up; its heading is arbitrary. */
    private val orientation = Quat()
    private val step = Quat()

    private var biasX = 0.0
    private var biasY = 0.0
    private var biasZ = 0.0

    /** Smoothed, offset-corrected rotation rate, used to look a few milliseconds ahead. */
    private var rateX = 0.0
    private var rateY = 0.0
    private var rateZ = 0.0

    @Volatile
    private var aligned = false
    private var elapsed = 0.0

    /** Samples stopped for a while; the tilt is taken from the accelerometer anew at the next one. */
    private var realign = false
    private val snap = Quat()

    // Stillness detection: short block averages, judged over a longer window.
    private var blockTime = 0.0
    private var blockCount = 0
    private val blockSum = DoubleArray(6)
    private var windowBlocks = 0
    private val windowSum = DoubleArray(3)
    private val windowMin = DoubleArray(6)
    private val windowMax = DoubleArray(6)

    /** System.nanoTime() of the newest sample, or 0 before the first one. */
    @Volatile
    var lastSampleNanos = 0L
        private set

    /** Counts accepted offset corrections; lets the owner notice that there is something to save. */
    @Volatile
    var biasRevision = 0
        private set

    /** True once the glasses were seen lying completely still, i.e. the offset is trustworthy. */
    @Volatile
    var calibrated = false
        private set

    @Synchronized
    fun reset() {
        orientation.setIdentity()
        rateX = 0.0
        rateY = 0.0
        rateZ = 0.0
        aligned = false
        elapsed = 0.0
        realign = false
        lastSampleNanos = 0L
        resetBlock()
        resetWindow()
    }

    /** Restores an offset learned earlier (rad/s), so tracking starts out steady. */
    @Synchronized
    fun setBias(x: Float, y: Float, z: Float) {
        biasX = x.toDouble().coerceIn(-MAX_BIAS, MAX_BIAS)
        biasY = y.toDouble().coerceIn(-MAX_BIAS, MAX_BIAS)
        biasZ = z.toDouble().coerceIn(-MAX_BIAS, MAX_BIAS)
    }

    @Synchronized
    fun getBias(out: FloatArray) {
        out[0] = biasX.toFloat()
        out[1] = biasY.toFloat()
        out[2] = biasZ.toFloat()
    }

    /**
     * Feeds one sample: rotation rate in rad/s, acceleration in g, [dt] seconds since the previous
     * sample. [arrivalNanos] is the local clock at which the sample was received.
     */
    @Synchronized
    fun update(gx: Float, gy: Float, gz: Float, ax: Float, ay: Float, az: Float, dt: Float, arrivalNanos: Long) {
        // After a gap in the stream (a stall, the glasses reconnecting) the head may have moved
        // without being followed: its tilt is set from gravity again, its heading is kept.
        if (lastSampleNanos != 0L && arrivalNanos - lastSampleNanos > GAP_NANOS && aligned) {
            realign = true
            elapsed = 0.0
        }
        if (dt <= 0f || dt > MAX_STEP) return
        val t = dt.toDouble()
        lastSampleNanos = arrivalNanos
        learnBias(gx.toDouble(), gy.toDouble(), gz.toDouble(), ax.toDouble(), ay.toDouble(), az.toDouble(), t)

        var wx = gx - biasX
        var wy = gy - biasY
        var wz = gz - biasZ
        val smoothing = t / (RATE_SMOOTHING + t)
        rateX += (wx - rateX) * smoothing
        rateY += (wy - rateY) * smoothing
        rateZ += (wz - rateZ) * smoothing

        val accel = sqrt((ax * ax + ay * ay + az * az).toDouble())
        if (accel > 0.5 && accel < 1.5) {
            val ux = ax / accel
            val uy = ay / accel
            val uz = az / accel
            if (!aligned) {
                // Start upright: the measured "up" becomes the world's up, heading stays zero.
                orientation.setArc(ux, uy, uz, 0.0, 1.0, 0.0)
                aligned = true
            } else if (realign) {
                // The smallest turn that puts the expected "up" where gravity is: no heading change.
                val q = orientation
                val ex = 2.0 * (q.x * q.y + q.w * q.z)
                val ey = 1.0 - 2.0 * (q.x * q.x + q.z * q.z)
                val ez = 2.0 * (q.y * q.z - q.w * q.x)
                snap.setArc(ux, uy, uz, ex, ey, ez)
                orientation.setProduct(orientation, snap).normalize()
                realign = false
            } else {
                // Where the current estimate expects "up" to be, in the head frame.
                val q = orientation
                val ex = 2.0 * (q.x * q.y + q.w * q.z)
                val ey = 1.0 - 2.0 * (q.x * q.x + q.z * q.z)
                val ez = 2.0 * (q.y * q.z - q.w * q.x)
                // Trust the accelerometer less the more the head accelerates or spins.
                val steady = (1.0 - abs(accel - 1.0) / ACCEL_TOLERANCE).coerceIn(0.0, 1.0)
                val spin = sqrt(wx * wx + wy * wy + wz * wz)
                val calm = (1.0 - spin / SPIN_LIMIT).coerceIn(0.0, 1.0)
                val gain = (if (elapsed < SETTLE_TIME) SETTLE_GAIN else TILT_GAIN) * steady * calm
                // Rotating by (measured × expected) moves the expected "up" onto the measured one.
                wx += gain * (uy * ez - uz * ey)
                wy += gain * (uz * ex - ux * ez)
                wz += gain * (ux * ey - uy * ex)
            }
        }
        if (!aligned) return

        step.setRotationVector(wx * t, wy * t, wz * t)
        orientation.setProduct(orientation, step).normalize()
        elapsed += t
    }

    /** The smoothed rotation rates (rad/s, bias removed): pitch up, yaw left, roll. */
    @Synchronized
    fun rates(out: DoubleArray) {
        out[0] = rateX
        out[1] = rateY
        out[2] = rateZ
    }

    /** True once an orientation is available. */
    val hasPose: Boolean get() = lastSampleNanos != 0L && aligned

    /** Writes the orientation expected [aheadSeconds] from the newest sample into [out]. */
    @Synchronized
    fun predict(aheadSeconds: Double, out: Quat) {
        val ahead = aheadSeconds.coerceIn(0.0, MAX_PREDICTION)
        step.setRotationVector(rateX * ahead, rateY * ahead, rateZ * ahead)
        out.setProduct(orientation, step).normalize()
    }

    // ------------------------------------------------------------ offset learning

    private fun learnBias(gx: Double, gy: Double, gz: Double, ax: Double, ay: Double, az: Double, dt: Double) {
        blockSum[0] += gx
        blockSum[1] += gy
        blockSum[2] += gz
        blockSum[3] += ax
        blockSum[4] += ay
        blockSum[5] += az
        blockCount++
        blockTime += dt
        if (blockTime < BLOCK_SECONDS) return

        // Averaging over a block takes the sensor noise out, so what is left is real movement.
        for (i in 0 until 6) {
            val mean = blockSum[i] / blockCount
            if (windowBlocks == 0) {
                windowMin[i] = mean
                windowMax[i] = mean
            } else {
                windowMin[i] = min(windowMin[i], mean)
                windowMax[i] = max(windowMax[i], mean)
            }
            if (i < 3) windowSum[i] += mean
        }
        windowBlocks++
        resetBlock()
        if (windowBlocks < WINDOW_BLOCKS) return

        var gyroSpread = 0.0
        var accelSpread = 0.0
        for (i in 0 until 3) gyroSpread = max(gyroSpread, windowMax[i] - windowMin[i])
        for (i in 3 until 6) accelSpread = max(accelSpread, windowMax[i] - windowMin[i])
        val meanX = windowSum[0] / windowBlocks
        val meanY = windowSum[1] / windowBlocks
        val meanZ = windowSum[2] / windowBlocks
        resetWindow()

        val plausible = abs(meanX) < MAX_BIAS && abs(meanY) < MAX_BIAS && abs(meanZ) < MAX_BIAS
        if (!plausible) return
        if (gyroSpread < REST_GYRO_SPREAD && accelSpread < REST_ACCEL_SPREAD) {
            // Lying on a table or held perfectly still: what the gyroscope reports is its offset.
            blendBias(meanX, meanY, meanZ, REST_BLEND)
            calibrated = true
        } else if (gyroSpread < QUIET_GYRO_SPREAD && accelSpread < QUIET_ACCEL_SPREAD &&
            abs(meanX - biasX) < QUIET_MAX_CHANGE && abs(meanY - biasY) < QUIET_MAX_CHANGE &&
            abs(meanZ - biasZ) < QUIET_MAX_CHANGE
        ) {
            // A head that is merely quiet: follow the offset slowly, in case it wanders with warmth.
            blendBias(meanX, meanY, meanZ, QUIET_BLEND)
        }
    }

    private fun blendBias(x: Double, y: Double, z: Double, weight: Double) {
        biasX += (x - biasX) * weight
        biasY += (y - biasY) * weight
        biasZ += (z - biasZ) * weight
        biasRevision++
    }

    private fun resetBlock() {
        blockTime = 0.0
        blockCount = 0
        blockSum.fill(0.0)
    }

    private fun resetWindow() {
        windowBlocks = 0
        windowSum.fill(0.0)
    }

    private companion object {
        const val MAX_STEP = 0.1f

        /** A pause in the samples longer than this makes the tilt be taken from gravity anew. */
        const val GAP_NANOS = 200_000_000L
        const val MAX_PREDICTION = 0.1

        /** rad/s per unit of tilt error: pitch and roll return to gravity within a few seconds. */
        const val TILT_GAIN = 0.25
        const val SETTLE_GAIN = 4.0
        const val SETTLE_TIME = 1.0
        const val ACCEL_TOLERANCE = 0.08
        const val SPIN_LIMIT = 1.2
        const val RATE_SMOOTHING = 0.012

        const val BLOCK_SECONDS = 0.02
        const val WINDOW_BLOCKS = 50
        const val MAX_BIAS = 0.08

        // rad/s and g, peak to peak over one window of block averages.
        const val REST_GYRO_SPREAD = 0.006
        const val REST_ACCEL_SPREAD = 0.012
        const val REST_BLEND = 0.5
        const val QUIET_GYRO_SPREAD = 0.026
        const val QUIET_ACCEL_SPREAD = 0.04
        const val QUIET_MAX_CHANGE = 0.009
        const val QUIET_BLEND = 0.05
    }
}
