package com.unrealvision.session

import com.unrealvision.Prefs
import com.unrealvision.Stabilization
import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import com.unrealvision.core.desk.Desk
import com.unrealvision.core.glasses.ImuSample
import com.unrealvision.core.input.OneEuroFilter
import com.unrealvision.core.layout.Heading
import com.unrealvision.core.layout.Hold
import com.unrealvision.core.layout.SpaceFrame
import com.unrealvision.core.layout.SpaceLayout
import com.unrealvision.core.layout.Viewpoint
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.Spring
import com.unrealvision.core.tracking.HeadPosition
import com.unrealvision.core.tracking.HeadTracker
import com.unrealvision.core.tracking.NeckModel
import com.unrealvision.core.tracking.PlaneShift
import com.unrealvision.core.tracking.PoseRecenter
import com.unrealvision.core.tracking.Quat
import com.unrealvision.core.tracking.ScreenAnchor
import com.unrealvision.core.tracking.ScreenProjection
import com.unrealvision.core.tracking.WalkDetector
import com.unrealvision.glasses.NrealAirUsb
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Hangs the desktop in space: reads the head's orientation from the glasses' IMU and, frame by
 * frame, works out how every plane has to be drawn so that it appears to stay where it is while the
 * head moves. Also knows what the head points at, and whether the wearer walks.
 *
 * Planes have a real distance. The eyes swing about the neck as the head turns, each sees its own
 * picture, and with [position] the head may lean and move as well: near things then shift against
 * far ones, as they do in a room.
 */
class SpaceController(private val prefs: Prefs, private val usb: NrealAirUsb) : NrealAirUsb.ImuListener {
    val tracker = HeadTracker()

    /** Where the head has moved to, when a camera watches it. */
    val position = HeadPosition()

    /** Feeds [position]; only while a camera is there to correct it. */
    @Volatile var followPosition = false
        set(value) {
            if (field == value) return
            position.reset()
            field = value
        }

    private val anchor = ScreenAnchor()
    private val walk = WalkDetector()
    private val rawHead = Quat()
    private val head = Quat()
    private var hasPrevious = false
    private var speed = 0.0
    private val filterX = OneEuroFilter(GAZE_MIN_CUTOFF, GAZE_BETA)
    private val filterY = OneEuroFilter(GAZE_MIN_CUTOFF, GAZE_BETA)
    private val bias = FloatArray(3)
    private val rates = DoubleArray(3)

    private var listening = false
    private var savedRevision = 0
    private var lastSave = 0L
    private var pointing = false
    private var smoothing = 0
    private var display = Size(0, 0)

    // Read on the sensor's thread.
    @Volatile private var signPitch = 1f
    @Volatile private var signYaw = 1f
    @Volatile private var signRoll = 1f

    /** Where one plane is on its way to its place. */
    private class Motion(turn: Double, aside: Double, pitch: Double, scale: Double, near: Double) {
        /** Which way its wall is turned, and how far it lies to the side on that wall. */
        val turn = Spring(turn)
        val aside = Spring(aside)
        val pitch = Spring(pitch)
        val scale = Spring(scale)
        val near = Spring(near)
        val alpha = Spring(0.0)
        var seen = 0
    }

    private val motions = HashMap<Int, Motion>()
    private var pass = 0
    private val shell = Spring(0.0)
    private var shellTarget = 0.0
    private val pinYaw = Spring(0.0)
    private val pinPitch = Spring(0.0)

    /** What the last [frame] worked out. */
    val picture = SpaceFrame()

    /** The key of a plane held by the pointer: it goes where it is put, without a spring. */
    var heldPlane = -1

    /** How far up the view is to look while there is no head to do it, radians. */
    var nod = 0.0
    private val nodding = Spring(0.0)
    private val nodded = DoubleArray(9)

    /** Where the view looks within the space, radians right and up of its front. */
    var lookYaw = 0.0
        private set
    var lookPitch = 0.0
        private set

    /** True while planes are drawn through the head's pose. */
    var stabilizing = false
        private set

    /** The space's rotation against the head used for drawing: the anchor's, or none. */
    private var view: DoubleArray = IDENTITY
    private val turned = DoubleArray(9)
    private val combined = DoubleArray(9)

    // The head's own movement this frame, as the shift it gives to everything (head frame, metres).
    private val moved = DoubleArray(3)
    private val shift = DoubleArray(3)
    private val back = Quat()

    // Where the view's centre meets every plane.
    private val gazes = Array(SpaceLayout.MAX_PLANES) { FloatArray(2) }
    private val gazeMeets = BooleanArray(SpaceLayout.MAX_PLANES)

    /** True when [gazePlane], [gazeX] and [gazeY] hold what the head points at. */
    var gazeValid = false
        private set
    var gazePlane = -1
        private set
    var gazeX = 0f
        private set
    var gazeY = 0f
        private set

    /** The direction the head points in. */
    val gaze: Heading get() = Heading(lookYaw, tan(lookPitch))

    /** The plane nearest to the middle of the view, or -1 while that is not known. */
    var facing = -1
        private set

    /** True while fresh samples arrive, i.e. the head's pose is known. */
    val tracking: Boolean
        get() = tracker.hasPose && System.nanoTime() - tracker.lastSampleNanos < STALE_NANOS

    /** The wearer is walking (only known while samples arrive). */
    val walking: Boolean get() = tracking && walk.walking

    /** The head's rotation rates (rad/s): pitch up, yaw left, roll; zero while not tracking. */
    fun headRates(out: DoubleArray) {
        if (tracking) tracker.rates(out) else out.fill(0.0)
    }

    // ------------------------------------------------------------ the glasses' sensor

    /** Starts or stops the stream of samples from the glasses. */
    fun setListening(on: Boolean) {
        if (on == listening) return
        listening = on
        if (on) {
            tracker.reset()
            walk.reset()
            position.reset()
            prefs.gyroBias?.let { tracker.setBias(it[0], it[1], it[2]) }
            savedRevision = tracker.biasRevision
            anchor.recenter()
            hasPrevious = false
            usb.setImuListener(this)
        } else {
            usb.setImuListener(null)
            saveBias()
        }
    }

    override fun onImuSample(sample: ImuSample, dtSeconds: Float, arrivalNanos: Long) {
        // From the sensor's axes to the head's: x right, y up, z back. In that frame the rates are
        // pitch (up), yaw (left) and roll, and gravity reads +1 on y while the head is upright.
        // An axis turned the other way by the user also turns the part of gravity it sees, so
        // that the two sensors keep agreeing.
        val ax = -sample.accelX * signRoll
        val ay = sample.accelZ
        val az = sample.accelY * signPitch
        tracker.update(
            sample.pitchRate * signPitch, sample.yawRate * signYaw, sample.rollRate * signRoll,
            ax, ay, az, dtSeconds, arrivalNanos,
        )
        walk.update(ax.toDouble(), ay.toDouble(), az.toDouble(), dtSeconds.toDouble())
        if (followPosition) {
            tracker.predict(0.0, sinkPose)
            position.sample(sinkPose, ax.toDouble(), ay.toDouble(), az.toDouble(), arrivalNanos)
        }
        val sink = headSink ?: return
        if (arrivalNanos - lastSinkNanos < SINK_INTERVAL_NANOS) return
        lastSinkNanos = arrivalNanos
        tracker.predict(0.0, sinkPose)
        tracker.rates(sinkRates)
        sink.onHeadSample(sinkPose, sinkRates, ax, ay, az, arrivalNanos)
    }

    /** Receives the head's state on the sensor's thread, a few hundred times a second. */
    fun interface HeadSink {
        /**
         * [pose] head to world (y up), [rates] rad/s about the head's x, y, z axes, the
         * acceleration in g along them (gravity reads +1 on y while upright).
         */
        fun onHeadSample(pose: Quat, rates: DoubleArray, ax: Float, ay: Float, az: Float, nanos: Long)
    }

    /** Set while something outside wants every head sample (apps' sensors, a PC headset). */
    @Volatile var headSink: HeadSink? = null
    private var lastSinkNanos = 0L
    private val sinkPose = Quat()
    private val sinkRates = DoubleArray(3)

    /** Remembers the gyroscope's offset once it was learned or refined. */
    fun saveBias() {
        val revision = tracker.biasRevision
        if (revision == savedRevision) return
        savedRevision = revision
        tracker.getBias(bias)
        prefs.gyroBias = bias.copyOf()
    }

    // ------------------------------------------------------------ settings

    /** What the head looks at now becomes the front of the space. */
    fun recenter() {
        anchor.recenter()
        position.recenter()
        hasPrevious = false
        filterX.reset()
        filterY.reset()
    }

    /**
     * Fits the space's behaviour to the settings and to what stands in it: [layout], seen through a
     * [display] of that size, with the head used as a pointer or not.
     */
    fun configure(layout: SpaceLayout, display: Size, headPointer: Boolean) {
        pointing = headPointer
        signPitch = if (prefs.stabInvertPitch) -1f else 1f
        signYaw = if (prefs.stabInvertYaw) -1f else 1f
        signRoll = if (prefs.stabInvertRoll) -1f else 1f
        smoothing = prefs.stabSmoothing.coerceIn(0, 3)
        if (display != this.display) {
            this.display = display
            anchor.recenter()
        }
        if (display.width <= 0 || display.height <= 0) return
        val focal = focal()
        anchor.mode = if (prefs.stabilization == Stabilization.FIXED) ScreenAnchor.Mode.FIXED else ScreenAnchor.Mode.FOLLOW
        anchor.horizonLock = prefs.stabHorizonLock
        anchor.followTime = prefs.stabFollowTime.toDouble().coerceIn(0.05, 2.0)
        val viewX = atan(display.width / 2.0 / focal)
        val viewY = atan(display.height / 2.0 / focal)
        var reachX = 0.0
        var reachY = 0.0
        var things = 0
        for (index in 0 until layout.count) {
            val plane = layout.planes[index]
            if (plane.hold != Hold.SPACE || plane.alpha == 0f) continue
            things++
            reachX = max(reachX, abs(layout.relativeYaw(index)) + layout.halfWidth(index))
            reachY = max(reachY, abs(layout.relativePitch(index)) + layout.halfHeight(index))
        }
        val roamX = max(0.0, reachX - viewX)
        val roamY = max(0.0, reachY - viewY)
        val slack = Math.toRadians(prefs.stabDeadZone.coerceIn(1, 20).toDouble())
        // With one thing to look at, it glides back before the eyes as soon as they leave it. Several
        // are looked over by turning the head, and only come along well past their ends.
        anchor.recenterOnLeave = things <= 1 && !headPointer
        val beyond = if (things > 1) max(slack, ROAM_BEYOND) else slack
        // The head that points gets to the edges of what is larger than the view, too.
        anchor.leashX = if (headPointer) maxOf(roamX + beyond, viewX, reachX) else roamX + beyond
        anchor.leashY = if (headPointer) maxOf(roamY + beyond, viewY, reachY) else roamY + beyond
    }

    // ------------------------------------------------------------ frame by frame

    /**
     * Works out [picture] for the next frame. With [wanted] and a known head pose the desk hangs in
     * space; otherwise it is drawn straight ahead, without the head. [refreshRate] is the glasses'
     * current rate; with [stereo] each eye gets a picture of its own.
     */
    fun frame(desk: Desk<*>, wanted: Boolean, dtSeconds: Double, refreshRate: Float, stereo: Boolean) {
        if (display.width <= 0) return
        val now = System.nanoTime()
        val age = now - tracker.lastSampleNanos
        val tracked = wanted && tracker.hasPose && age <= STALE_NANOS
        moved.fill(0.0)
        if (tracked) {
            // Whenever tracking picks up again things start out straight ahead.
            if (!stabilizing) recenter()
            val ahead = age / 1e9 + predictionSeconds(refreshRate)
            tracker.predict(ahead, rawHead)
            steady(dtSeconds)
            anchor.update(head, dtSeconds)
            view = anchor.relative
            if (followPosition) {
                position.read(head, ahead, now, moved)
                if (anchor.catchingUp) position.forget(exp(-dtSeconds / anchor.followTime))
                back.setConjugate(head).rotate(moved)
                for (i in 0 until 3) moved[i] = -moved[i]
            }
            if (now - lastSave > SAVE_INTERVAL_NANOS) {
                lastSave = now
                saveBias()
            }
            nodding.snap(0.0)
        } else {
            view = ScreenProjection.turned(0.0, -nodding.step(nod, dtSeconds.coerceIn(0.0, 0.05), Feel.PLACE.response), nodded)
        }
        stabilizing = tracked
        place(desk, dtSeconds.coerceIn(0.0, 0.05), stereo)
    }

    /** Works [picture] out again for a [desk] that was laid out anew since the last frame. */
    fun refresh(desk: Desk<*>) {
        if (display.width > 0 && picture.layout != null) place(desk, 0.0, picture.stereo)
    }

    /** Nothing is shown for now; the next frame starts anew. */
    fun rest() {
        gazeValid = false
        facing = -1
        stabilizing = false
        view = IDENTITY
    }

    /**
     * Takes tremor and vibration out of the head's movement: small fast motions are smoothed
     * away, real turns pass with little delay. Stronger while walking.
     */
    private fun steady(dtSeconds: Double) {
        val dt = dtSeconds.coerceIn(0.001, 0.1)
        // How fast the head really turns, from the gyroscope: steadier than differences of poses.
        tracker.rates(rates)
        val turn = sqrt(rates[0] * rates[0] + rates[1] * rates[1] + rates[2] * rates[2])
        speed += (turn - speed) * (1.0 - exp(-dt / SPEED_SECONDS))
        val level = if (walk.walking) 3 else smoothing
        if (level <= 0 || !hasPrevious) {
            head.set(rawHead)
            hasPrevious = true
            return
        }
        // Tremor and vibration are slow and small and are smoothed away; any real turn opens the
        // filter almost at once, so the windows stay fixed in space while the head moves.
        val cutoff = SMOOTH_CUTOFF[level] + SMOOTH_BETA[level] * speed
        val alpha = 1.0 / (1.0 + 1.0 / (2.0 * PI * cutoff * dt))
        head.setSlerp(head, rawHead, alpha)
    }

    /** Whether plane [index] of [layout] is in sight, by half at least. */
    fun visible(layout: SpaceLayout, index: Int): Boolean {
        if (index !in 0 until layout.count || display.width <= 0) return false
        val half = atan(display.width / 2.0 / focal())
        return abs(layout.relativeYaw(index) - lookYaw) + layout.halfWidth(index) * 0.5 < half
    }

    private fun place(desk: Desk<*>, dt: Double, stereo: Boolean) {
        val focal = focal()
        pass++
        // Where the view points within the space.
        lookYaw = if (stabilizing) -anchor.offsetX else 0.0
        lookPitch = if (stabilizing) -anchor.offsetY else nodding.value
        // The dock and what opens from it stay where they are for a glance to the side, and come
        // along once the head has turned to something else.
        if (abs(lookYaw - shellTarget) > SHELL_LEASH) shellTarget = lookYaw
        if (!stabilizing) shellTarget = 0.0
        desk.shellYaw = shell.step(shellTarget, dt, SHELL_RESPONSE)
        // What is pinned to the view lags a little behind it, as something light on a string would.
        val distance = prefs.windowDistanceCm / 100.0
        desk.lookAt(pinYaw.step(lookYaw, dt, PIN_RESPONSE), pinPitch.step(lookPitch, dt, PIN_RESPONSE), if (stabilizing) viewpoint(distance) else null)

        val layout = desk.layout
        val halfIpd = if (prefs.stereoDepth) prefs.ipdMm / 2000.0 else 0.0
        val zero = prefs.stereoZeroCm / 100.0
        val halfView = atan(hypot(display.width / 2.0, display.height / 2.0) / focal)
        val count = min(layout.count, SpaceLayout.MAX_PLANES)
        var nearest = -1
        var nearestMiss = Double.MAX_VALUE
        for (index in 0 until count) {
            val plane = layout.planes[index]
            val motion = move(layout, index, dt)
            val rect = layout.rect(index)
            val planeFocal = focal / motion.scale.value.coerceAtLeast(0.05)
            // Planes turn towards the viewer sideways only and stand upright at their height, as
            // if on the wall of a round room. One straight ahead is then shown pixel for pixel.
            val centreX = Math.rint((rect.left + rect.right) / 2.0 - tan(motion.aside.value) * planeFocal)
            val centreY = Math.rint((rect.top + rect.bottom) / 2.0 + tan(motion.pitch.value) * planeFocal)
            if (plane.hold == Hold.VIEW) {
                ScreenProjection.turned(pinYaw.value - lookYaw, pinPitch.value - lookPitch, combined)
                shift.fill(0.0)
            } else {
                ScreenProjection.turned(motion.turn.value, 0.0, turned)
                ScreenProjection.multiply(view, turned, combined)
                if (stabilizing) NeckModel.shift(combined, shift) else shift.fill(0.0)
                for (i in 0 until 3) shift[i] += moved[i]
            }
            val away = (distance * motion.near.value).coerceAtLeast(PlaneShift.NEAREST)
            val m = picture.middle[index]
            ScreenProjection.planeToDisplay(combined, planeFocal, focal, centreX, centreY, display.width, display.height, m)
            PlaneShift.apply(m, shift[0], shift[1], shift[2], away, focal, display.width, display.height)

            val depth = ScreenProjection.minDepth(m, rect.left.toDouble(), rect.top.toDouble(), rect.right.toDouble(), rect.bottom.toDouble())
            val shown = depth > MIN_DEPTH && offCentre(rect, centreX, centreY, planeFocal, away) <
                halfView + atan(hypot(rect.width / 2.0, rect.height / 2.0) / planeFocal) + SIGHT_MARGIN
            val alpha = motion.alpha.value.toFloat()
            picture.alpha[index] = if (!shown || alpha < 0.004f) 0f else alpha.coerceAtMost(1f)
            if (stereo) {
                PlaneShift.forEye(m, -halfIpd, away, zero, focal, picture.left[index])
                PlaneShift.forEye(m, halfIpd, away, zero, focal, picture.right[index])
            }

            // Where the view's centre meets it.
            val spot = gazes[index]
            gazeMeets[index] = plane.reachable &&
                PlaneShift.gaze(combined, planeFocal, centreX, centreY, 1.0, shift[0], shift[1], shift[2], away, spot)
            if (!gazeMeets[index]) continue
            val dx = maxOf(rect.left - spot[0], 0f, spot[0] - rect.right)
            val dy = maxOf(rect.top - spot[1], 0f, spot[1] - rect.bottom)
            val miss = hypot(dx.toDouble(), dy.toDouble()) / planeFocal
            if (miss < nearestMiss) {
                nearestMiss = miss
                nearest = index
            }
        }
        if (motions.size > count) motions.values.removeAll { it.seen != pass }
        picture.layout = layout
        picture.stereo = stereo

        // Of several under the view's centre it is the uppermost.
        val under = desk.planeUnder { index, out ->
            if (index !in 0 until count || !gazeMeets[index]) return@planeUnder false
            out[0] = gazes[index][0]
            out[1] = gazes[index][1]
            true
        }
        facing = if (under >= 0) under else nearest
        if (dt > 0) look(layout, dt)
    }

    /** Where the turned head and its own movement have taken the eyes, in the frame of the space's front. */
    private fun viewpoint(distance: Double): Viewpoint {
        val x = -moved[0]
        val y = NeckModel.UP - moved[1]
        val z = -NeckModel.FORWARD - moved[2]
        return Viewpoint(
            view[0] * x + view[3] * y + view[6] * z, view[1] * x + view[4] * y + view[7] * z, view[2] * x + view[5] * y + view[8] * z, distance,
        )
    }

    /** Brings plane [index] of [layout] a step nearer to its place. */
    private fun move(layout: SpaceLayout, index: Int, dt: Double): Motion {
        val plane = layout.planes[index]
        val turn = layout.turn(index)
        val aside = layout.aside(index)
        val fresh = motions[plane.key] == null
        val motion = motions.getOrPut(plane.key) { Motion(turn, aside, plane.pitch, plane.scale * ARRIVE_SCALE, plane.near) }
        motion.seen = pass
        if (plane.key == heldPlane) {
            carry(motion.turn, turn, dt)
            carry(motion.aside, aside, dt)
            carry(motion.pitch, plane.pitch, dt)
            // Taken in hand, it comes a little nearer.
            motion.scale.step(plane.scale * HELD_SCALE, dt, Feel.HOVER.response, Feel.HOVER.damping)
            motion.near.step(plane.near * HELD_NEAR, dt, Feel.PLACE.response)
        } else {
            // Something that was not to be seen does not fly in from where it last was.
            if (!fresh && motion.alpha.value < 0.02 && plane.alpha > 0f) {
                motion.turn.snap(turn)
                motion.aside.snap(aside)
                motion.pitch.snap(plane.pitch)
                motion.scale.snap(plane.scale * ARRIVE_SCALE)
                motion.near.snap(plane.near)
            }
            val place = Feel.PLACE
            motion.turn.step(turn, dt, place.response, place.damping)
            motion.aside.step(aside, dt, place.response, place.damping)
            motion.pitch.step(plane.pitch, dt, place.response, place.damping)
            motion.scale.step(plane.scale, dt, place.response, place.damping)
            motion.near.step(plane.near, dt, place.response)
        }
        motion.alpha.step(plane.alpha.toDouble(), dt, Feel.FADE.response)
        return motion
    }

    /** Puts a held plane's [spring] at [place] and keeps its speed, so that let go it swings to rest. */
    private fun carry(spring: Spring, place: Double, dt: Double) {
        val before = spring.velocity
        val kept = if (dt > 0) before + ((place - spring.value) / dt - before) * CARRY_SHARE else before
        spring.snap(place)
        spring.velocity = kept.coerceIn(-CARRY_MAX, CARRY_MAX)
    }

    /** The angle between the view's centre and the middle of plane [rect], turned by [combined] and shifted by [shift]. */
    private fun offCentre(rect: IRect, centreX: Double, centreY: Double, planeFocal: Double, away: Double): Double {
        val metres = away / planeFocal
        val x = ((rect.left + rect.right) / 2.0 - centreX) * metres
        val y = (centreY - (rect.top + rect.bottom) / 2.0) * metres
        val z = -away
        val hx = combined[0] * x + combined[1] * y + combined[2] * z + shift[0]
        val hy = combined[3] * x + combined[4] * y + combined[5] * z + shift[1]
        val hz = combined[6] * x + combined[7] * y + combined[8] * z + shift[2]
        val length = sqrt(hx * hx + hy * hy + hz * hz).coerceAtLeast(1e-6)
        return acos((-hz / length).coerceIn(-1.0, 1.0))
    }

    /** Follows the head's pointing on the plane it faces. */
    private fun look(layout: SpaceLayout, dt: Double) {
        val on = facing
        gazeValid = pointing && stabilizing && on >= 0
        if (!gazeValid) {
            gazePlane = -1
            filterX.reset()
            filterY.reset()
            return
        }
        if (gazePlane != on) {
            // Another plane is another place on the canvas: no sliding over from the last.
            filterX.reset()
            filterY.reset()
            gazePlane = on
        }
        val rect = layout.rect(on)
        val step = dt.toFloat().coerceIn(0.001f, 0.1f)
        gazeX = filterX.filter(gazes[on][0], step).coerceIn(rect.left.toFloat(), rect.right - 1f)
        gazeY = filterY.filter(gazes[on][1], step).coerceIn(rect.top.toFloat(), rect.bottom - 1f)
    }

    // ------------------------------------------------------------ the head for VR

    private val poseRaw = Quat()
    private val vrRecenter = PoseRecenter()

    /**
     * The head's orientation for the VR player (head to world, x right, y up, z back), looked
     * ahead to when the frame is seen, its heading counted from the last [recenterVr]. Returns
     * false while the head is not tracked.
     */
    fun vrPose(out: Quat, refreshRate: Float): Boolean {
        if (!tracking) return false
        val age = (System.nanoTime() - tracker.lastSampleNanos) / 1e9
        tracker.predict(age + predictionSeconds(refreshRate), poseRaw)
        vrRecenter.apply(poseRaw, out)
        return true
    }

    /** What is straight ahead now becomes the front of the VR picture. */
    fun recenterVr() = vrRecenter.recenter()

    private fun focal(): Double = ScreenProjection.focalLength(display.width, display.height, prefs.glassesFov.toFloat())

    /**
     * How far ahead to predict the head: from now until the frame being prepared is seen, which
     * is about two refresh periods plus the panel's own delay.
     */
    private fun predictionSeconds(refreshRate: Float): Double {
        val chosen = prefs.stabPredictionMs
        if (chosen > 0) return chosen.coerceAtMost(80) / 1000.0
        val period = 1.0 / refreshRate.coerceIn(30f, 240f)
        return (2.0 * period + 0.005).coerceAtMost(0.06)
    }

    private companion object {
        const val STALE_NANOS = 250_000_000L

        /** Head samples handed on at most every 4 ms (250 per second). */
        const val SINK_INTERVAL_NANOS = 4_000_000L
        const val SAVE_INTERVAL_NANOS = 20_000_000_000L

        // How small planes arrive, how what is held comes nearer, and how far the head turns before
        // the dock comes along.
        const val ARRIVE_SCALE = 0.9
        const val HELD_SCALE = 1.03
        const val HELD_NEAR = 0.88
        const val SHELL_RESPONSE = 0.7
        const val PIN_RESPONSE = 0.32
        val SHELL_LEASH = Math.toRadians(16.0)

        /** Share of a held plane's speed taken over each frame, and the most of it, in radians a second. */
        const val CARRY_SHARE = 0.35
        const val CARRY_MAX = 1.5

        /** Several windows follow only when the head turns this far past their ends. */
        val ROAM_BEYOND = Math.toRadians(20.0)
        val SIGHT_MARGIN = Math.toRadians(4.0)
        val IDENTITY = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)

        /**
         * Smallest depth of a corner, in focal lengths, at which a plane is still drawn. Nearer than
         * that the projection runs away towards infinity.
         */
        const val MIN_DEPTH = 0.08

        // Steadying against tremor, per level: cut-off at rest (Hz), and how much it opens up per
        // radian per second of real head movement.
        val SMOOTH_CUTOFF = doubleArrayOf(0.0, 6.0, 3.0, 1.5)
        val SMOOTH_BETA = doubleArrayOf(0.0, 90.0, 60.0, 30.0)
        const val SPEED_SECONDS = 0.015

        // Steadies the head pointer: firm against tremor at rest, light while moving.
        const val GAZE_MIN_CUTOFF = 1.4f
        const val GAZE_BETA = 0.012f
    }
}
