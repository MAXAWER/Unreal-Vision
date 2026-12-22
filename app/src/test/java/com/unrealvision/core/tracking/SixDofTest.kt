package com.unrealvision.core.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class SixDofTest {
    private val focal = ScreenProjection.focalLength(1920, 1080, 46f)
    private val w = 1920
    private val h = 1080

    private fun turned(yaw: Double, pitch: Double = 0.0) = ScreenProjection.turned(Math.toRadians(yaw), Math.toRadians(pitch), DoubleArray(9))

    /** Where a pinhole eye at the origin sees the plane's pixel (u, v), done the long way in metres. */
    private fun pinhole(r: DoubleArray, u: Double, v: Double, cx: Double, cy: Double, planeFocal: Double, d: Double, t: DoubleArray, eyeX: Double, zero: Double): DoubleArray {
        val metre = d / planeFocal
        val p = doubleArrayOf((u - cx) * metre, (cy - v) * metre, -d)
        val x = DoubleArray(3) { r[it * 3] * p[0] + r[it * 3 + 1] * p[1] + r[it * 3 + 2] * p[2] + t[it] }
        x[0] -= eyeX
        return doubleArrayOf(w / 2.0 + focal * x[0] / -x[2] + focal * eyeX / zero, h / 2.0 - focal * x[1] / -x[2])
    }

    private fun map(m: FloatArray, u: Double, v: Double): DoubleArray {
        val z = m[6] * u + m[7] * v + m[8]
        return doubleArrayOf((m[0] * u + m[1] * v + m[2]) / z, (m[3] * u + m[4] * v + m[5]) / z)
    }

    @Test
    fun aShiftedPlaneIsSeenWhereAPinholeSeesIt() {
        val m = FloatArray(9)
        val eye = FloatArray(9)
        for (yaw in listOf(-35.0, 0.0, 20.0)) for (d in listOf(0.7, 1.5, 4.0)) for (scale in listOf(1.0, 0.6)) {
            val r = turned(yaw, 8.0)
            val t = doubleArrayOf(0.08, -0.05, 0.12)
            val planeFocal = focal / scale
            ScreenProjection.planeToDisplay(r, planeFocal, focal, 700.0, 400.0, w, h, m)
            PlaneShift.apply(m, t[0], t[1], t[2], d, focal, w, h)
            for (eyeX in listOf(0.0, -0.0315, 0.0315)) {
                PlaneShift.forEye(m, eyeX, d, 3.0, focal, eye)
                for ((u, v) in listOf(0.0 to 0.0, 1392.0 to 784.0, 700.0 to 100.0)) {
                    val want = pinhole(r, u, v, 700.0, 400.0, planeFocal, d, t, eyeX, 3.0)
                    val got = map(eye, u, v)
                    assertEquals(want[0], got[0], 0.02)
                    assertEquals(want[1], got[1], 0.02)
                }
            }
        }
    }

    @Test
    fun facedSquarelyTheEyesArePartedByWhatTheDistanceSays() {
        val m = FloatArray(9)
        ScreenProjection.planeToDisplay(turned(0.0), focal, focal, 960.0, 540.0, w, h, m)
        val left = PlaneShift.forEye(m, -0.0315, 1.5, 3.0, focal, FloatArray(9))
        assertEquals(960.0 + focal * 0.0315 * (1 / 1.5 - 1 / 3.0), map(left, 960.0, 540.0)[0], 0.01)
    }

    @Test
    fun theGazeMeetsThePixelInTheMiddleOfTheView() {
        val m = FloatArray(9)
        val out = FloatArray(2)
        val r = turned(17.0, -6.0)
        ScreenProjection.planeToDisplay(r, focal, focal, 700.0, 400.0, w, h, m)
        PlaneShift.apply(m, 0.06, 0.04, 0.2, 1.2, focal, w, h)
        assertTrue(PlaneShift.gaze(r, focal, 700.0, 400.0, 1.0, 0.06, 0.04, 0.2, 1.2, out))
        val back = map(m, out[0].toDouble(), out[1].toDouble())
        assertEquals(960.0, back[0], 0.05)
        assertEquals(540.0, back[1], 0.05)
    }

    @Test
    fun theNeckDoesNothingToAPlaneFacedSquarelyAndMovesTheOthers() {
        val t = NeckModel.shift(turned(0.0), DoubleArray(3))
        for (v in t) assertEquals(0.0, v, 1e-12)
        // The head has turned 30° to the left: the plane is 30° to the right of the view, and the eyes
        // went left and back, so it is shifted to the right and away.
        NeckModel.shift(turned(30.0), t)
        assertEquals(0.080 * 0.5, t[0], 1e-9)
        assertEquals(0.0, t[1], 1e-9)
        assertEquals(0.080 * (1 - sqrt(3.0) / 2), t[2], 1e-9)
    }

    @Test
    fun aFaceIsFoundWhereItIs() {
        val solver = FaceSolver()
        val r = Quat().setProduct(Quat().setRotationVector(0.0, PI + 0.4, 0.0), Quat().setRotationVector(0.15, 0.0, 0.05)).toMatrix(DoubleArray(9))
        val at = doubleArrayOf(0.08, -0.03, -0.66)
        val seen = DoubleArray(FaceModel.INDEX.size * 2)
        for (i in FaceModel.INDEX.indices) {
            val p = DoubleArray(3) { k -> at[k] + (0 until 3).sumOf { r[k * 3 + it] * FaceModel.POINTS[i * 3 + it] } }
            seen[i * 2] = p[0] / -p[2]
            seen[i * 2 + 1] = p[1] / -p[2]
        }
        val out = DoubleArray(3)
        assertTrue(solver.locate(seen, r, out))
        for (k in 0 until 3) assertEquals(at[k], out[k], 1e-6)
        val guess = Quat().setRotationVector(0.0, PI, 0.0).toMatrix(DoubleArray(9))
        assertTrue(solver.turn(seen, guess, out))
        for (k in 0 until 9) assertEquals(r[k], guess[k], 1e-4)
        for (k in 0 until 3) assertEquals(at[k], out[k], 1e-5)
    }

    @Test
    fun thePhoneKnowsWhichWayIsUpInItsPicture() {
        val up = DoubleArray(3)
        // Upright, leaning back by 20°: the screen looks up a little, gravity shows on y and z.
        CameraPlace.upInCamera(0.0, 9.2, 3.4, true, 0, up)
        assertEquals(0, CameraPlace.turnsFor(up[0], up[1]))
        val place = CameraPlace()
        assertTrue(place.setUp(up[0], up[1], up[2]))
        // The camera's own direction (0, 0, −1) points upwards in the level frame.
        assertTrue(-place.toLevel[5] > 0.3)
        // On its left side: the picture has to be turned.
        CameraPlace.upInCamera(9.2, 0.0, 3.4, true, 0, up)
        val turns = CameraPlace.turnsFor(up[0], up[1])
        CameraPlace.upInCamera(9.2, 0.0, 3.4, true, turns, up)
        assertTrue(up[1] > 9.0 && abs(up[0]) < 1e-9)
        // Flat on its back it sees the ceiling.
        CameraPlace.upInCamera(0.0, 0.0, 9.8, true, 0, up)
        assertFalse(place.setUp(up[0], up[1], up[2]))
    }

    // ------------------------------------------------------------ the whole way, simulated

    private fun lean(t: Double): DoubleArray {
        val s = DeskSimulation.sway(t)
        fun ease(a: Double, b: Double) = DeskSimulation.ease(t, a, b)
        s[2] -= 0.20 * (ease(6.0, 6.9) - ease(9.0, 10.0))
        s[0] += 0.12 * (ease(12.0, 12.7) - 2 * ease(14.0, 15.0) + ease(16.5, 17.2))
        return s
    }

    private fun look(t: Double) = doubleArrayOf(
        if (t < 6) 0.0 else 0.45 * sin(2 * PI * 0.21 * (t - 6)), if (t < 6) 0.0 else 0.12 * sin(2 * PI * 0.3 * (t - 6)), 0.03 * sin(0.7 * t),
    )

    private fun simulation(seed: Long, set: DeskSimulation.() -> Unit = {}) = DeskSimulation(seed).apply {
        neck = ::lean
        turn = ::look
        set()
        setUp()
    }

    private fun assertBelow(limit: Double, values: DoubleArray) =
        assertTrue(values.joinToString { "%.4f".format(it) }, values.all { it < limit })

    @Test
    fun leaningIsFollowedWithinACentimetre() {
        for (seed in 1L..4L) {
            val s = simulation(seed)
            s.run(18.0)
            assertBelow(0.0025, s.error(3.0, 6.0, centred = true))
            assertBelow(0.012, s.error(6.0, 18.0, centred = true))
            assertTrue(abs(CameraPlace.wrap(s.position.place.heading - PI - s.cameraYaw)) < Math.toRadians(3.0))
        }
    }

    @Test
    fun thePhoneMayStandToTheSide() {
        for (degrees in listOf(-45.0, -20.0, 0.0, 30.0, 45.0)) {
            val a = Math.toRadians(degrees)
            val s = simulation(1) {
                cameraYaw = a
                cameraAt = doubleArrayOf(-0.66 * sin(a), -0.15, -0.08 - 0.66 * kotlin.math.cos(a))
                turn = { doubleArrayOf(0.0, 0.0, 0.0) }
            }
            s.run(18.0)
            assertTrue("$degrees", s.rows.first { it.live }.t < 2.0)
            assertBelow(0.012, s.error(6.0, 18.0, centred = true))
        }
    }

    @Test
    fun atRestThePictureStands() {
        for (seed in 1L..6L) {
            val s = simulation(seed)
            s.run(5.95)
            // Seen on a window 1.5 m away a tenth of a millimetre is a sixth of a pixel.
            assertTrue(s.usualStep(3.0, 5.95).toString(), s.usualStep(3.0, 5.95) < 0.0001)
            assertTrue(s.largestStep(3.0, 5.95).toString(), s.largestStep(3.0, 5.95) < 0.0012)
        }
    }

    @Test
    fun wildFixesAreRefused() {
        val s = simulation(3) { outlierShare = 0.05 }
        s.run(18.0)
        assertBelow(0.014, s.error(6.0, 18.0, centred = true))
    }

    @Test
    fun aLostFaceLeavesThePictureWhereItIsAndComesBackSoftly() {
        // The face is gone from 7.5 s to 10.5 s; in between the head goes back by 20 cm.
        val s = simulation(5) { faceVisible = { it !in 7.5..10.5 } }
        s.run(12.0)
        val held = s.rows.first { it.t >= 8.2 }.shown
        val later = s.rows.last { it.t < 10.4 }.shown
        for (a in 0 until 3) assertEquals(held[a], later[a], 0.004)
        assertTrue(held[2] < -0.15)
        assertTrue(s.largestStep(7.5, 12.0).toString(), s.largestStep(7.5, 12.0) < 0.008)
        assertBelow(0.02, s.error(11.6, 12.0))
    }

    @Test
    fun recentringCountsFromHere() {
        val s = simulation(2)
        s.run(8.0)
        s.position.recenter()
        s.run(0.5)
        for (a in 0 until 3) assertEquals(0.0, s.rows.last().shown[a], 0.01)
    }

    @Test
    fun aMovedPhoneIsLearntAnewWithoutAJump() {
        val s = simulation(6)
        s.run(8.0)
        s.position.cameraMoved()
        s.cameraYaw = Math.toRadians(-15.0)
        s.cameraAt = doubleArrayOf(0.17, -0.1, -0.7)
        s.setUp()
        s.run(3.5)
        assertTrue(s.position.live(1_000_000_000L + (s.time * 1e9).toLong()))
        assertTrue(s.largestStep(8.0, 11.5).toString(), s.largestStep(8.0, 11.5) < 0.008)
    }

    @Test
    fun withoutACameraNothingMoves() {
        val s = simulation(1) { faceVisible = { false } }
        s.run(12.0)
        assertTrue(s.rows.all { row -> row.shown.all { it == 0.0 } })
    }
}
