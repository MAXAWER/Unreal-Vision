package com.unrealvision.core.tracking

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Where the head has moved to, from the glasses' accelerometer and a camera that sees the face.
 *
 * What is followed is the point between the eyes; what is handed out is how far the neck's pivot
 * has moved from where it was at the last [recenter], as [NeckModel] already accounts for the
 * eyes swinging about it, and with the gyroscope's speed. So the camera's delay only ever
 * concerns leaning, which is slow.
 *
 * The camera is meant to stand still ("on the desk"). When it loses the face the last place is
 * kept, and given up slowly if the face does not come back; when it finds it again, or the
 * filter has to start anew, the picture glides over and does not jump.
 *
 * Fed from the sensor's and the camera's threads, read from the UI thread.
 */
class HeadPosition {
    val place = CameraPlace()
    private val filter = PositionFilter()
    private val solver = FaceSolver()

    /** Strengthens (or weakens) the movement: 1 is true to life. */
    @Volatile var gain = 1.0

    // The head's rotation over the last half second, for looking up the moment of a picture.
    private val poseTimes = LongArray(POSES)
    private val poses = Array(POSES) { Quat() }
    private var poseAt = -1
    private var poseCount = 0

    // Accelerometer samples are averaged into steps of STEP_NANOS.
    private val sum = DoubleArray(3)
    private var sumCount = 0
    private var stepStart = 0L

    private val head = Quat()
    private val headMatrix = DoubleArray(9)
    private val faceMatrix = DoubleArray(9)
    private val faceTurn = DoubleArray(9)
    private val faceAt = DoubleArray(3)
    private val scratch = DoubleArray(3)
    private val eyes = DoubleArray(3)
    private val variance = DoubleArray(3)

    /** The neck's place in the level frame that counts as "not moved". */
    private val origin = DoubleArray(3)
    private var originSet = false
    private var setOrigin = false

    /** What is still to be glided over, world frame. */
    private val glide = DoubleArray(3)
    private val shown = DoubleArray(3)
    private val target = DoubleArray(3)

    /** The neck's last known place, level frame. */
    private val neck = DoubleArray(3)
    private var presence = 0.0
    private var lastSeen = 0L
    private var lastRead = 0L

    /** Seconds since the face was last seen; large before the first time. */
    fun lostSeconds(nanos: Long): Double = if (lastSeen == 0L) 1e9 else (nanos - lastSeen) / 1e9

    /** The camera's fixes are arriving and are used. */
    @Synchronized
    fun live(nanos: Long): Boolean = filter.started && lostSeconds(nanos) < LOST_SECONDS

    @Synchronized
    fun reset() {
        filter.reset()
        place.reset()
        originSet = false
        glide.fill(0.0)
        shown.fill(0.0)
        presence = 0.0
        lastSeen = 0L
        lastRead = 0L
        poseCount = 0
        poseAt = -1
        sumCount = 0
        stepStart = 0L
    }

    /** What is seen now becomes the place everything is counted from (with the windows re-centred). */
    @Synchronized
    fun recenter() {
        setOrigin = true
        glide.fill(0.0)
        shown.fill(0.0)
    }

    /** The windows are gliding back before the head: a share of the way ([keep] 1 = none) is forgotten. */
    @Synchronized
    fun forget(keep: Double) {
        if (!originSet) return
        // The origin moves towards where the neck is: in the level frame, by what is shown.
        for (i in 0 until 3) scratch[i] = shown[i] / gain.coerceAtLeast(0.1) * (1 - keep)
        place.worldToLevel(scratch)
        for (i in 0 until 3) {
            origin[i] += scratch[i]
            shown[i] *= keep
            glide[i] *= keep
        }
    }

    /**
     * One sample of the glasses: the head's rotation [pose] (head to world) and the acceleration
     * in g along the head's axes, gravity included.
     */
    @Synchronized
    fun sample(pose: Quat, ax: Double, ay: Double, az: Double, nanos: Long) {
        scratch[0] = ax
        scratch[1] = ay
        scratch[2] = az
        pose.rotate(scratch)
        sum[0] += scratch[0]
        sum[1] += scratch[1] - 1.0
        sum[2] += scratch[2]
        sumCount++
        if (stepStart == 0L) stepStart = nanos
        if (nanos - stepStart < STEP_NANOS) return
        poseAt = (poseAt + 1) % POSES
        if (poseCount < POSES) poseCount++
        poseTimes[poseAt] = nanos
        poses[poseAt].set(pose)

        for (i in 0 until 3) scratch[i] = sum[i] / sumCount * G
        sum.fill(0.0)
        sumCount = 0
        val dt = (nanos - stepStart) / 1e9
        stepStart = nanos
        place.worldToLevel(scratch)
        if (lostSeconds(nanos) < COAST_SECONDS) {
            filter.predict(nanos, scratch[0], scratch[1], scratch[2])
        } else if (filter.started) {
            // Without the camera the accelerometer alone would carry the head away.
            filter.settle(dt, 0.1)
            filter.predict(nanos, 0.0, 0.0, 0.0)
        }
    }

    /**
     * The face as a camera saw it at [nanos] (the middle of the exposure, on the samples' clock).
     * [seen]: x and y tangents of [FaceModel.INDEX]'s points; [spread]: how far, as a tangent, such
     * a point is off by chance (about one pixel).
     */
    @Synchronized
    fun face(seen: DoubleArray, nanos: Long, spread: Double): Boolean {
        if (!poseAt(nanos, head)) return false
        head.toMatrix(headMatrix)

        // The camera's heading, from the face's own rotation in the picture.
        val solved = if (place.known) {
            place.headInCamera(headMatrix, faceTurn)
            solver.turn(seen, faceTurn, faceAt)
        } else {
            solver.search(seen, faceTurn, faceAt)
        }
        if (solved) place.see(faceTurn, headMatrix, nanos)
        if (!place.known) return false

        // The place, with the glasses' rotation.
        place.headInCamera(headMatrix, faceMatrix)
        if (!solver.locate(seen, faceMatrix, faceAt) || faceAt[2] > -0.15 || faceAt[2] < -2.5) return false
        val e = FaceModel.EYES
        for (r in 0 until 3) {
            faceAt[r] += faceMatrix[r * 3] * e[0] + faceMatrix[r * 3 + 1] * e[1] + faceMatrix[r * 3 + 2] * e[2]
        }
        val distance = -faceAt[2]
        val l = place.toLevel
        for (r in 0 until 3) eyes[r] = l[r * 3] * faceAt[0] + l[r * 3 + 1] * faceAt[1] + l[r * 3 + 2] * faceAt[2]
        // Across the picture a face is placed to a fraction of a millimetre; its distance comes
        // from its size and is ten times worse.
        val across = distance * spread * ACROSS
        val along = distance * distance * spread * ALONG
        for (r in 0 until 3) {
            variance[r] = (l[r * 3] * l[r * 3] + l[r * 3 + 1] * l[r * 3 + 1]) * across * across + l[r * 3 + 2] * l[r * 3 + 2] * along * along
        }

        val now = if (poseCount > 0) poseTimes[poseAt] else nanos
        val gone = lostSeconds(now) > COAST_SECONDS
        if (!filter.started || gone || filter.refused >= REFUSALS) {
            // The first sight, or the first after a while: start here and glide over.
            filter.start(nanos, eyes[0], eyes[1], eyes[2], variance)
            restarted = true
        } else if (!filter.correct(nanos, eyes, variance)) {
            return false
        }
        lastSeen = now
        return true
    }

    private var restarted = false

    /** The phone was moved: where the camera stands has to be learnt again, without a jump. */
    @Synchronized
    fun cameraMoved() {
        filter.reset()
        place.reset()
        originSet = false
        lastSeen = 0L
    }

    /**
     * How far the neck has moved from the origin, metres in the tracker's world, [ahead] seconds
     * after the newest sample. Call once per frame, with the head's [pose] for that frame.
     */
    @Synchronized
    fun read(pose: Quat, ahead: Double, nanos: Long, out: DoubleArray): DoubleArray {
        val dt = if (lastRead == 0L) 0.0 else ((nanos - lastRead) / 1e9).coerceIn(0.0, 0.1)
        lastRead = nanos
        val lost = lostSeconds(nanos)
        val want = if (filter.started && lost < GIVE_UP_SECONDS) 1.0 else 0.0
        presence += (want - presence) * (1 - exp(-dt / (if (want > 0) 0.4 else 1.2)))
        var speed = 0.0
        if (filter.started) {
            filter.velocity(scratch)
            speed = sqrt(scratch[0] * scratch[0] + scratch[1] * scratch[1] + scratch[2] * scratch[2])
            filter.position(if (lost < COAST_SECONDS) ahead.coerceIn(0.0, 0.06) else 0.0, target)
            if (lost < COAST_SECONDS || restarted) {
                // From the eyes back to the neck.
                pose.toMatrix(headMatrix)
                place.headInLevel(headMatrix, faceTurn)
                for (r in 0 until 3) {
                    target[r] -= faceTurn[r * 3 + 1] * NeckModel.UP - faceTurn[r * 3 + 2] * NeckModel.FORWARD
                }
                target.copyInto(neck)
            } else {
                // Without the camera it is the neck that is taken to stay, not the eyes.
                neck.copyInto(target)
            }
            if (!originSet || setOrigin) {
                // Whatever is shown at this moment stays: the origin is put where that is right.
                for (i in 0 until 3) scratch[i] = if (setOrigin) 0.0 else shown[i] / gain.coerceAtLeast(0.1)
                place.worldToLevel(scratch)
                for (i in 0 until 3) origin[i] = target[i] - scratch[i]
                originSet = true
                setOrigin = false
                glide.fill(0.0)
                presence = 1.0
                restarted = false
            }
            for (i in 0 until 3) target[i] = target[i] - origin[i]
            place.levelToWorld(target)
        } else {
            for (i in 0 until 3) target[i] = 0.0
            if (setOrigin) setOrigin = false
        }
        val length = sqrt(target[0] * target[0] + target[1] * target[1] + target[2] * target[2]) * gain
        val scale = gain * presence * (if (length > REACH) REACH / length else 1.0)
        for (i in 0 until 3) target[i] *= scale
        if (restarted) {
            for (i in 0 until 3) glide[i] = shown[i] - target[i]
            restarted = false
        }
        val keep = exp(-dt / GLIDE_SECONDS)
        // At rest the remaining tremble of the fixes is smoothed away; any real movement opens this.
        val cutoff = REST_CUTOFF + OPEN_PER_SPEED * (speed - REST_SPEED).coerceAtLeast(0.0)
        val follow = if (dt <= 0.0) 1.0 else 1.0 / (1.0 + 1.0 / (2.0 * PI * cutoff * dt))
        for (i in 0 until 3) {
            glide[i] *= keep
            shown[i] += (target[i] + glide[i] - shown[i]) * follow
            out[i] = shown[i]
        }
        return out
    }

    /** The rotation at [nanos], between the two kept ones around it. */
    private fun poseAt(nanos: Long, out: Quat): Boolean {
        if (poseCount == 0) return false
        var later = poseAt
        if (nanos >= poseTimes[later]) {
            out.set(poses[later])
            return nanos - poseTimes[later] < 100_000_000L
        }
        for (back in 1 until poseCount) {
            val i = (poseAt - back + POSES) % POSES
            if (poseTimes[i] <= nanos) {
                val part = (nanos - poseTimes[i]).toDouble() / (poseTimes[later] - poseTimes[i])
                out.setSlerp(poses[i], poses[later], part)
                return true
            }
            later = i
        }
        return false
    }

    private companion object {
        const val G = 9.80665
        const val POSES = 128
        const val STEP_NANOS = 3_900_000L

        /** So long the accelerometer bridges a gap between two fixes. */
        const val COAST_SECONDS = 0.35
        const val LOST_SECONDS = 0.5

        /** So long the last place is kept without a face. */
        const val GIVE_UP_SECONDS = 20.0
        const val REFUSALS = 6
        const val GLIDE_SECONDS = 0.35

        /** The furthest the head's place is followed, metres. */
        const val REACH = 0.6

        // Metres per tangent of a point's scatter, measured with dark glasses drawn on a face:
        // 0.3–0.4 mm across and 3 mm along at 70 cm with 1/500 rad per pixel; errors of
        // neighbouring frames are alike, so they count for more than that.
        const val ACROSS = 0.7
        const val ALONG = 6.0

        // Smoothing of what is shown: cut-off at rest (Hz), and how it opens per m/s beyond the speed
        // that the filter reports of a head at rest.
        const val REST_CUTOFF = 0.5
        const val OPEN_PER_SPEED = 70.0
        const val REST_SPEED = 0.06
    }
}
