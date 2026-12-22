package com.unrealvision.core.tracking

import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A head that turns and leans before a camera, seen through sensors as imperfect as the real
 * ones: feeds [HeadTracker] and [HeadPosition] just as the app does and keeps the truth beside
 * what they say. World: x right, y up, z back, metres.
 */
class DeskSimulation(seed: Long = 1) {
    val tracker = HeadTracker()
    val position = HeadPosition()
    private val random = Random(seed)

    /** The neck's true place, and the head's true turn (yaw left, pitch up, roll), over time. */
    var neck: (Double) -> DoubleArray = { doubleArrayOf(0.0, 0.0, 0.0) }
    var turn: (Double) -> DoubleArray = { doubleArrayOf(0.0, 0.0, 0.0) }

    // The camera: 0.7 m before the face, a little lower and to the side, looking up at it.
    var cameraYaw = Math.toRadians(20.0)
    var cameraPitch = Math.toRadians(15.0)
    var cameraAt = doubleArrayOf(-0.22, -0.15, -0.68)
    var cameraDelay = 0.070
    var cameraRate = 30.0
    var focalPixels = 500.0
    var pixelNoise = 0.55
    var faceVisible: (Double) -> Boolean = { true }
    var outlierShare = 0.0
    var tiltError = Math.toRadians(0.6)

    // The glasses' sensors.
    var accelNoiseG = 0.0025
    var accelBiasG = doubleArrayOf(0.008, -0.006, 0.010)
    var gyroNoise = 0.004
    var gyroBias = doubleArrayOf(0.0008, -0.0012, 0.0006)

    class Row(val t: Double, val truth: DoubleArray, val shown: DoubleArray, val live: Boolean)

    val rows = ArrayList<Row>()

    /** Sees every sample of the glasses. */
    var onSample: ((Double, Double, Double, Double) -> Unit)? = null
    private var nanos = 1_000_000_000L
    var time = 0.0
        private set
    private val pending = ArrayDeque<Pair<Double, () -> Unit>>()
    private var commonScale = 0.0
    private var commonX = 0.0
    private var commonY = 0.0

    private fun rotation(t: Double): Quat {
        val a = turn(t)
        return Quat().setProduct(
            Quat().setRotationVector(0.0, a[0], 0.0),
            Quat().setProduct(Quat().setRotationVector(a[1], 0.0, 0.0), Quat().setRotationVector(0.0, 0.0, a[2])),
        )
    }

    fun eye(t: Double): DoubleArray {
        val n = neck(t)
        val e = rotation(t).rotate(doubleArrayOf(0.0, NeckModel.UP, -NeckModel.FORWARD))
        return doubleArrayOf(n[0] + e[0], n[1] + e[1], n[2] + e[2])
    }

    private fun noise(sigma: Double) = random.nextGaussian() * sigma

    /** Runs for [seconds]; the origin is the neck's place when tracking first shows something. */
    fun run(seconds: Double, onFrame: (Double) -> Unit = {}) {
        val end = time + seconds
        val dt = 0.001
        val h = 0.002
        var nextPicture = time
        var nextFrame = time
        val out = DoubleArray(3)
        val predicted = Quat()
        while (time < end) {
            val q = rotation(time)
            val inverse = Quat().setConjugate(q)
            // The rate from the true turn, the acceleration from the eye's true path.
            val d = Quat().setProduct(Quat().setConjugate(rotation(time - dt)), q)
            val s = 2 / dt * (if (d.w < 0) -1 else 1)
            val e0 = eye(time - h)
            val e1 = eye(time)
            val e2 = eye(time + h)
            val f = DoubleArray(3) { (e0[it] - 2 * e1[it] + e2[it]) / (h * h) / 9.80665 }
            f[1] += 1.0
            inverse.rotate(f)
            val ax = f[0] + accelBiasG[0] + noise(accelNoiseG)
            val ay = f[1] + accelBiasG[1] + noise(accelNoiseG)
            val az = f[2] + accelBiasG[2] + noise(accelNoiseG)
            tracker.update(
                (d.x * s + gyroBias[0] + noise(gyroNoise)).toFloat(), (d.y * s + gyroBias[1] + noise(gyroNoise)).toFloat(),
                (d.z * s + gyroBias[2] + noise(gyroNoise)).toFloat(), ax.toFloat(), ay.toFloat(), az.toFloat(), dt.toFloat(), nanos,
            )
            tracker.predict(0.0, predicted)
            position.sample(predicted, ax, ay, az, nanos)
            onSample?.invoke(time, ax, ay, az)

            if (time >= nextPicture) {
                nextPicture += 1 / cameraRate
                picture(time, nanos)
            }
            while (pending.isNotEmpty() && pending.first().first <= time) pending.removeFirst().second()

            if (time >= nextFrame) {
                nextFrame += 1 / 120.0
                val ahead = 0.022
                tracker.predict(ahead, predicted)
                position.read(predicted, ahead, nanos, out)
                rows += Row(time, neck(time + ahead), out.copyOf(), position.live(nanos))
                onFrame(time)
            }
            time += dt
            nanos += 1_000_000L
        }
    }

    private fun picture(t: Double, at: Long) {
        if (!faceVisible(t)) return
        val seen = project(t, true)
        val spread = 1 / focalPixels
        pending += (t + cameraDelay + abs(noise(0.008))) to { position.face(seen, at, spread) }
    }

    /** The camera's true rotation (camera to world). */
    private fun camera(): Quat = Quat().setProduct(
        // It looks from the desk at the wearer, who faces -z: half a turn, then its own angles.
        Quat().setRotationVector(0.0, PI + cameraYaw, 0.0), Quat().setRotationVector(cameraPitch, 0.0, 0.0),
    )

    fun setUp() {
        val up = Quat().setConjugate(camera()).rotate(doubleArrayOf(0.0, 1.0, 0.0))
        // The phone's accelerometer is a little off, too.
        Quat().setRotationVector(tiltError, 0.0, -tiltError).rotate(up)
        check(position.place.setUp(up[0], up[1], up[2]))
    }

    fun project(t: Double, withNoise: Boolean): DoubleArray {
        val q = rotation(t)
        val eye = eye(t)
        val c = Quat().setConjugate(camera())
        val yaw = abs(turn(t)[0] - cameraYaw)
        // Errors that all points share and that last for some frames, as the network makes them.
        commonScale = 0.7 * commonScale + noise(0.0022)
        commonX = 0.7 * commonX + noise(0.00025)
        commonY = 0.7 * commonY + noise(0.00035)
        val out = DoubleArray(FaceModel.INDEX.size * 2)
        val outlier = withNoise && random.nextDouble() < outlierShare
        for (i in FaceModel.INDEX.indices) {
            // The wearer's head is not the average one.
            val p = doubleArrayOf(
                FaceModel.POINTS[i * 3] * 1.03, (FaceModel.POINTS[i * 3 + 1] - FaceModel.EYES[1]) * 0.97,
                (FaceModel.POINTS[i * 3 + 2] - FaceModel.EYES[2]) * 1.05,
            )
            q.rotate(p)
            for (k in 0 until 3) p[k] += eye[k] - cameraAt[k]
            c.rotate(p)
            val scale = if (withNoise) 1 + commonScale + 0.035 * yaw else 1.0
            var x = p[0] / -p[2]
            var y = p[1] / -p[2]
            if (withNoise) {
                val cx = eyeTangent(c, eye, 0)
                val cy = eyeTangent(c, eye, 1)
                x = cx + (x - cx) * scale + commonX / 0.7 + noise(pixelNoise / focalPixels)
                y = cy + (y - cy) * scale + commonY / 0.7 + noise(pixelNoise / focalPixels)
                if (outlier) x += 0.25
            }
            out[i * 2] = x
            out[i * 2 + 1] = y
        }
        return out
    }

    private fun eyeTangent(c: Quat, eye: DoubleArray, axis: Int): Double {
        val p = doubleArrayOf(eye[0] - cameraAt[0], eye[1] - cameraAt[1], eye[2] - cameraAt[2])
        c.rotate(p)
        return p[axis] / -p[2]
    }

    /** Errors (RMS, metres) between [from] and [to], after taking out the constant part when [centred]. */
    fun error(from: Double, to: Double, centred: Boolean = false): DoubleArray {
        val part = rows.filter { it.t in from..to }
        val mean = DoubleArray(3) { a -> if (centred) part.sumOf { it.shown[a] - it.truth[a] } / part.size else 0.0 }
        return DoubleArray(3) { a -> sqrt(part.sumOf { val d = it.shown[a] - it.truth[a] - mean[a]; d * d } / part.size) }
    }

    /** The largest change of what is shown between two frames, metres. */
    fun largestStep(from: Double, to: Double): Double = steps(from, to).last()

    fun usualStep(from: Double, to: Double): Double = steps(from, to).let { it[it.size / 2] }

    private fun steps(from: Double, to: Double): List<Double> = rows.filter { it.t in from..to }
        .zipWithNext { a, b -> sqrt((0 until 3).sumOf { val d = b.shown[it] - a.shown[it]; d * d }) }.sorted()

    companion object {
        /** From 0 to 1 between [from] and [to], starting and ending at rest. */
        fun ease(t: Double, from: Double, to: Double): Double {
            val x = ((t - from) / (to - from)).coerceIn(0.0, 1.0)
            return x * x * x * (10 - 15 * x + 6 * x * x)
        }

        /** Breathing and balance: a few millimetres that never stop. */
        fun sway(t: Double) = doubleArrayOf(
            0.0015 * sin(2 * PI * 0.23 * t) + 0.0006 * sin(2 * PI * 0.9 * t + 1), 0.0008 * sin(2 * PI * 0.27 * t),
            0.0020 * sin(2 * PI * 0.25 * t + 2) + 0.0008 * cos(2 * PI * 0.7 * t),
        )
    }
}
