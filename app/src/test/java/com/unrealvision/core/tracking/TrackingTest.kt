package com.unrealvision.core.tracking

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

class TrackingTest {
    private fun rad(degrees: Double) = Math.toRadians(degrees)

    private fun yaw(degrees: Double) = Quat().setRotationVector(0.0, rad(degrees), 0.0)

    private fun pitch(degrees: Double) = Quat().setRotationVector(rad(degrees), 0.0, 0.0)

    private fun roll(degrees: Double) = Quat().setRotationVector(0.0, 0.0, rad(degrees))

    private fun forward(q: Quat) = q.rotate(doubleArrayOf(0.0, 0.0, -1.0))

    /** Feeds [seconds] of 1 kHz samples. */
    private fun feed(
        tracker: HeadTracker,
        seconds: Double,
        gx: Float = 0f, gy: Float = 0f, gz: Float = 0f,
        ax: Float = 0f, ay: Float = 1f, az: Float = 0f,
    ) {
        val steps = (seconds * 1000).toInt()
        for (i in 0 until steps) tracker.update(gx, gy, gz, ax, ay, az, 0.001f, 1L + i)
    }

    private fun pose(tracker: HeadTracker): Quat = Quat().also { tracker.predict(0.0, it) }

    // ------------------------------------------------------------ Quat

    @Test
    fun yawTurnsForwardToTheLeft() {
        val f = forward(yaw(90.0))
        assertEquals(-1.0, f[0], 1e-9)
        assertEquals(0.0, f[2], 1e-9)
    }

    @Test
    fun pitchTurnsForwardUp() {
        val f = forward(pitch(30.0))
        assertEquals(0.5, f[1], 1e-9)
    }

    @Test
    fun productAppliesTheRightFactorFirst() {
        // Pitch in the head's own frame, then yaw the result in the world.
        val f = forward(Quat().setProduct(yaw(90.0), pitch(30.0)))
        assertEquals(-cos(rad(30.0)), f[0], 1e-9)
        assertEquals(0.5, f[1], 1e-9)
    }

    @Test
    fun matrixMatchesRotate() {
        val q = Quat().setProduct(yaw(37.0), Quat().setProduct(pitch(-12.0), roll(55.0)))
        val m = q.toMatrix(DoubleArray(9))
        val v = doubleArrayOf(0.3, -0.7, 0.2)
        val expected = q.rotate(v.copyOf())
        for (row in 0 until 3) {
            val value = m[row * 3] * v[0] + m[row * 3 + 1] * v[1] + m[row * 3 + 2] * v[2]
            assertEquals(expected[row], value, 1e-9)
        }
    }

    @Test
    fun arcTurnsOneVectorIntoTheOther() {
        val q = Quat().setArc(0.0, 0.0, -1.0, 1.0, 0.0, 0.0)
        val f = forward(q)
        assertEquals(1.0, f[0], 1e-9)
        val opposite = Quat().setArc(0.0, 1.0, 0.0, 0.0, -1.0, 0.0).rotate(doubleArrayOf(0.0, 1.0, 0.0))
        assertEquals(-1.0, opposite[1], 1e-9)
    }

    // ------------------------------------------------------------ HeadTracker

    @Test
    fun restingUprightIsTheIdentity() {
        val tracker = HeadTracker()
        assertFalse(tracker.hasPose)
        feed(tracker, 0.5)
        assertTrue(tracker.hasPose)
        val f = forward(pose(tracker))
        assertEquals(0.0, f[0], 1e-6)
        assertEquals(0.0, f[1], 1e-6)
        assertEquals(-1.0, f[2], 1e-6)
    }

    @Test
    fun gyroscopeYawIsIntegrated() {
        val tracker = HeadTracker()
        feed(tracker, 0.1)
        feed(tracker, 0.5, gy = 1f)
        val f = forward(pose(tracker))
        assertEquals(-sin(0.5), f[0], 2e-3)
        assertEquals(-cos(0.5), f[2], 2e-3)
        assertEquals(0.0, f[1], 2e-3)
    }

    @Test
    fun startsWithTheTiltTheAccelerometerShows() {
        // Head pitched up by 30°: gravity's "up" leans towards the face.
        val tracker = HeadTracker()
        feed(tracker, 0.2, ay = cos(rad(30.0)).toFloat(), az = -sin(rad(30.0)).toFloat())
        assertEquals(0.5, forward(pose(tracker))[1], 1e-3)
    }

    @Test
    fun accelerometerPullsTiltBack() {
        val tracker = HeadTracker()
        feed(tracker, 2.0)
        // The gyroscope claims a pitch the accelerometer never sees.
        feed(tracker, 0.4, gx = 1f)
        assertTrue(forward(pose(tracker))[1] > 0.2)
        feed(tracker, 25.0)
        assertEquals(0.0, forward(pose(tracker))[1], 0.02)
    }

    @Test
    fun restingOffsetIsLearned() {
        val tracker = HeadTracker()
        feed(tracker, 8.0, gx = 0.01f, gy = -0.005f, gz = 0.02f)
        val bias = FloatArray(3)
        tracker.getBias(bias)
        assertEquals(0.01f, bias[0], 0.001f)
        assertEquals(-0.005f, bias[1], 0.001f)
        assertEquals(0.02f, bias[2], 0.001f)
        assertTrue(tracker.calibrated)
        assertTrue(tracker.biasRevision > 0)
        // With the offset known the heading holds still.
        val before = forward(pose(tracker))
        feed(tracker, 5.0, gx = 0.01f, gy = -0.005f, gz = 0.02f)
        val after = forward(pose(tracker))
        assertEquals(before[0], after[0], 2e-3)
    }

    @Test
    fun movementIsNotMistakenForAnOffset() {
        val tracker = HeadTracker()
        // A steady turn is far outside what an offset could be.
        feed(tracker, 4.0, gy = 0.5f)
        val bias = FloatArray(3)
        tracker.getBias(bias)
        assertEquals(0f, bias[1], 1e-6f)
        assertFalse(tracker.calibrated)
    }

    @Test
    fun predictionLooksAhead() {
        val tracker = HeadTracker()
        feed(tracker, 0.1)
        feed(tracker, 0.3, gy = 1f)
        val now = forward(pose(tracker))
        val ahead = forward(Quat().also { tracker.predict(0.02, it) })
        // Turning left: the predicted direction is further left by about rate × time.
        assertEquals(0.02, now[0] - ahead[0], 0.004)
    }

    // ------------------------------------------------------------ ScreenAnchor

    private fun settle(anchor: ScreenAnchor, head: Quat, seconds: Double) {
        val steps = (seconds * 120).toInt()
        for (i in 0 until steps) anchor.update(head, 1.0 / 120)
    }

    @Test
    fun screenStartsStraightAhead() {
        val anchor = ScreenAnchor()
        anchor.update(yaw(40.0), 0.01)
        assertEquals(0.0, anchor.offsetX, 1e-9)
        assertEquals(0.0, anchor.offsetY, 1e-9)
        assertEquals(1.0, anchor.relative[0], 1e-9)
        assertEquals(1.0, anchor.relative[8], 1e-9)
    }

    @Test
    fun smallHeadMovementLeavesTheScreenInPlace() {
        val anchor = ScreenAnchor()
        anchor.update(Quat(), 0.01)
        // Head turns left by 3°: the screen is now 3° to the right of the view centre.
        settle(anchor, yaw(3.0), 0.1)
        assertEquals(rad(3.0), anchor.offsetX, rad(0.1))
        assertFalse(anchor.catchingUp)
        settle(anchor, pitch(3.0), 0.1)
        assertTrue(anchor.offsetY < -rad(2.5))
    }

    @Test
    fun turningAwayBringsTheScreenAlong() {
        val anchor = ScreenAnchor()
        anchor.update(Quat(), 0.01)
        anchor.update(yaw(20.0), 1.0 / 120)
        assertTrue(anchor.catchingUp)
        settle(anchor, yaw(20.0), 3.0)
        assertEquals(0.0, anchor.offsetX, rad(0.3))
        assertFalse(anchor.catchingUp)
    }

    @Test
    fun leashDragsTheScreenWithoutCentring() {
        val anchor = ScreenAnchor()
        anchor.recenterOnLeave = false
        anchor.leashX = rad(10.0)
        anchor.update(Quat(), 0.01)
        settle(anchor, yaw(8.0), 2.0)
        assertEquals(rad(8.0), anchor.offsetX, rad(0.05))
        settle(anchor, yaw(25.0), 2.0)
        assertEquals(rad(10.0), anchor.offsetX, rad(0.05))
        assertFalse(anchor.catchingUp)
    }

    @Test
    fun fixedScreenStaysUntilTheViewLeavesIt() {
        val anchor = ScreenAnchor()
        anchor.mode = ScreenAnchor.Mode.FIXED
        anchor.update(Quat(), 0.01)
        settle(anchor, yaw(15.0), 6.0)
        assertEquals(rad(15.0), anchor.offsetX, rad(0.01))
        // Far beyond the screen's edge: after the grace period it comes over.
        settle(anchor, yaw(60.0), 1.0)
        assertEquals(rad(60.0), anchor.offsetX, rad(0.01))
        settle(anchor, yaw(60.0), 5.0)
        assertEquals(0.0, anchor.offsetX, rad(0.3))
    }

    @Test
    fun fixedScreenCanBeToldToStay() {
        val anchor = ScreenAnchor()
        anchor.mode = ScreenAnchor.Mode.FIXED
        anchor.autoRecenterSeconds = 0.0
        anchor.update(Quat(), 0.01)
        settle(anchor, yaw(60.0), 8.0)
        assertEquals(rad(60.0), anchor.offsetX, rad(0.01))
        anchor.recenter()
        anchor.update(yaw(60.0), 0.01)
        assertEquals(0.0, anchor.offsetX, 1e-9)
    }

    @Test
    fun horizonLockKeepsTheScreenLevel() {
        val anchor = ScreenAnchor()
        anchor.update(Quat(), 0.01)
        val head = roll(20.0)
        settle(anchor, head, 0.5)
        // The screen's right-hand vector, taken to the world, has no vertical part.
        val right = doubleArrayOf(anchor.relative[0], anchor.relative[3], anchor.relative[6])
        head.rotate(right)
        assertEquals(0.0, right[1], 1e-6)
        assertEquals(1.0, right[0], 1e-6)
    }

    @Test
    fun withoutHorizonLockTheScreenTiltsWithTheHead() {
        val anchor = ScreenAnchor()
        anchor.horizonLock = false
        anchor.update(Quat(), 0.01)
        settle(anchor, roll(20.0), 0.5)
        assertEquals(1.0, anchor.relative[0], 1e-6)
        assertEquals(0.0, anchor.relative[3], 1e-6)
    }

    @Test
    fun lookingStraightUpStaysSane() {
        val anchor = ScreenAnchor()
        anchor.update(Quat(), 0.01)
        for (angle in 0..90 step 2) settle(anchor, pitch(angle.toDouble()), 0.05)
        settle(anchor, pitch(90.0), 2.0)
        for (value in anchor.relative) assertTrue(value.isFinite())
        assertEquals(0.0, anchor.offsetX, rad(0.5))
        assertEquals(0.0, anchor.offsetY, rad(0.5))
        // Upright relative to the head, since there is no horizon to level against.
        assertEquals(1.0, anchor.relative[0], 0.01)
    }

    // ------------------------------------------------------------ ScreenProjection

    private val focal = ScreenProjection.focalLength(1920, 1080, 46f)

    private fun project(h: FloatArray, u: Double, v: Double): DoubleArray {
        val w = h[6] * u + h[7] * v + h[8]
        return doubleArrayOf((h[0] * u + h[1] * v + h[2]) / w, (h[3] * u + h[4] * v + h[5]) / w)
    }

    @Test
    fun focalLengthMatchesTheFieldOfView() {
        assertEquals(2595.0, focal, 1.0)
    }

    @Test
    fun facingTheScreenCentresIt() {
        val identity = Quat().toMatrix(DoubleArray(9))
        val h = FloatArray(9)
        val depth = ScreenProjection.sceneToDisplay(identity, focal, 3840, 2160, 1920, 1080, h)
        assertEquals(1.0, depth, 1e-9)
        val centre = project(h, 1920.0, 1080.0)
        assertEquals(960.0, centre[0], 1e-3)
        assertEquals(540.0, centre[1], 1e-3)
        val corner = project(h, 0.0, 0.0)
        assertEquals(-960.0, corner[0], 1e-3)
        assertEquals(-540.0, corner[1], 1e-3)
    }

    @Test
    fun turningLeftMovesTheScreenRight() {
        val anchor = ScreenAnchor()
        anchor.mode = ScreenAnchor.Mode.FIXED
        anchor.update(Quat(), 0.01)
        anchor.update(yaw(10.0), 0.01)
        val h = FloatArray(9)
        ScreenProjection.sceneToDisplay(anchor.relative, focal, 1920, 1080, 1920, 1080, h)
        val centre = project(h, 960.0, 540.0)
        assertEquals(960.0 + focal * tan(rad(10.0)), centre[0], 0.05)
        assertEquals(540.0, centre[1], 0.05)
    }

    @Test
    fun lookingUpMovesTheScreenDown() {
        val anchor = ScreenAnchor()
        anchor.mode = ScreenAnchor.Mode.FIXED
        anchor.update(Quat(), 0.01)
        anchor.update(pitch(5.0), 0.01)
        val h = FloatArray(9)
        ScreenProjection.sceneToDisplay(anchor.relative, focal, 1920, 1080, 1920, 1080, h)
        val centre = project(h, 960.0, 540.0)
        assertEquals(540.0 + focal * tan(rad(5.0)), centre[1], 0.05)
    }

    @Test
    fun gazePointIsWhatTheDisplayCentreShows() {
        val anchor = ScreenAnchor()
        anchor.mode = ScreenAnchor.Mode.FIXED
        anchor.update(Quat(), 0.01)
        anchor.update(Quat().setProduct(yaw(7.0), pitch(-4.0)), 0.01)
        val h = FloatArray(9)
        ScreenProjection.sceneToDisplay(anchor.relative, focal, 1920, 1080, 1920, 1080, h)
        val gaze = FloatArray(2)
        assertTrue(ScreenProjection.gazePoint(anchor.relative, focal, 1920, 1080, 1.0, gaze))
        // Looking left and down: the gaze lands left of and below the screen's centre.
        assertTrue(gaze[0] < 960f)
        assertTrue(gaze[1] > 540f)
        val shown = project(h, gaze[0].toDouble(), gaze[1].toDouble())
        assertEquals(960.0, shown[0], 0.05)
        assertEquals(540.0, shown[1], 0.05)
    }

    @Test
    fun gainStretchesTheGazeAroundTheCentre() {
        val anchor = ScreenAnchor()
        anchor.mode = ScreenAnchor.Mode.FIXED
        anchor.update(Quat(), 0.01)
        anchor.update(yaw(5.0), 0.01)
        val plain = FloatArray(2)
        val boosted = FloatArray(2)
        ScreenProjection.gazePoint(anchor.relative, focal, 1920, 1080, 1.0, plain)
        ScreenProjection.gazePoint(anchor.relative, focal, 1920, 1080, 2.0, boosted)
        assertEquals((plain[0] - 960f) * 2f, boosted[0] - 960f, 0.01f)
    }

    @Test
    fun aScreenBehindTheViewerIsReported() {
        val anchor = ScreenAnchor()
        anchor.mode = ScreenAnchor.Mode.FIXED
        anchor.autoRecenterSeconds = 0.0
        anchor.update(Quat(), 0.01)
        anchor.update(yaw(120.0), 0.01)
        val h = FloatArray(9)
        val depth = ScreenProjection.sceneToDisplay(anchor.relative, focal, 1920, 1080, 1920, 1080, h)
        assertTrue(depth < 0.0)
        assertFalse(ScreenProjection.gazePoint(anchor.relative, focal, 1920, 1080, 1.0, FloatArray(2)))
    }
}
