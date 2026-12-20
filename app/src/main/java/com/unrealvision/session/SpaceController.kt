package com.unrealvision.session

import android.graphics.Rect
import com.unrealvision.Prefs
import com.unrealvision.Stabilization
import com.unrealvision.core.Size
import com.unrealvision.core.glasses.ImuSample
import com.unrealvision.core.input.OneEuroFilter
import com.unrealvision.core.layout.DesktopLayout
import com.unrealvision.core.tracking.HeadTracker
import com.unrealvision.core.tracking.Quat
import com.unrealvision.core.tracking.ScreenAnchor
import com.unrealvision.core.tracking.ScreenProjection
import com.unrealvision.core.tracking.WalkDetector
import com.unrealvision.glasses.NrealAirUsb
import com.unrealvision.scene.GlassesScene
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.tan

/**
 * Hangs the scene in space: reads the head's orientation from the glasses' IMU and, frame by
 * frame, tells the scene how to draw itself so that it appears to stay where it is while the
 * head moves. Also knows which point of the scene the head points at, and whether the wearer
 * walks.
 *
 * Two arrangements: one screen (which may be larger than the display), or several desktops,
 * each a screen of its own standing around the wearer.
 */
class SpaceController(private val prefs: Prefs, private val usb: NrealAirUsb) : NrealAirUsb.ImuListener {
    val tracker = HeadTracker()
    private val anchor = ScreenAnchor()
    private val walk = WalkDetector()
    private val rawHead = Quat()
    private val head = Quat()
    private val previousRaw = Quat()
    private var hasPrevious = false
    private var speed = 0.0
    private val matrix = FloatArray(9)
    private val point = FloatArray(2)
    private val filterX = OneEuroFilter(GAZE_MIN_CUTOFF, GAZE_BETA)
    private val filterY = OneEuroFilter(GAZE_MIN_CUTOFF, GAZE_BETA)
    private val bias = FloatArray(3)
    private val clip = Rect()

    private var listening = false
    private var savedRevision = 0
    private var lastSave = 0L
    private var pointing = false
    private var smoothing = 0

    // Read on the sensor's thread.
    @Volatile private var signPitch = 1f
    @Volatile private var signYaw = 1f
    @Volatile private var signRoll = 1f
    private var appliedScene = Size(0, 0)
    private var appliedDisplay = Size(0, 0)

    // Desktops.
    private var desktops: DesktopLayout? = null
    private var frontDesktop = 0
    private var arcYaw = 0.0
    private var arcPitch = 0.0
    private val turned = DoubleArray(9)
    private val combined = DoubleArray(9)
    private val planeMatrices = Array(DesktopLayout.MAX_COUNT) { FloatArray(9) }
    private val planeVisible = BooleanArray(DesktopLayout.MAX_COUNT)
    private var shownMatrices: Array<FloatArray> = emptyArray()

    /** True while the scene is being drawn through the head's pose. */
    var stabilizing = false
        private set

    /** True when [gazeX] / [gazeY] hold the scene pixel the head points at. */
    var gazeValid = false
        private set
    var gazeX = 0f
        private set
    var gazeY = 0f
        private set

    /** Desktops: the one the head faces most squarely, or -1 while that is not known. */
    var facingDesktop = -1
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

    /** Starts or stops the stream of samples from the glasses. */
    fun setListening(on: Boolean) {
        if (on == listening) return
        listening = on
        if (on) {
            tracker.reset()
            walk.reset()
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
    }

    /** Puts the screen straight ahead again (desktops: the one in front, [desktop] if given). */
    fun recenter(desktop: Int = frontDesktop) {
        frontDesktop = desktop.coerceAtLeast(0)
        anchor.recenter()
        hasPrevious = false
        filterX.reset()
        filterY.reset()
    }

    /**
     * Desktops: turns the whole arrangement so that [desktop] stands straight ahead, for when the
     * head should not have to turn to it. The turn is gradual.
     */
    fun bringToFront(desktop: Int) {
        frontDesktop = desktop.coerceAtLeast(0)
    }

    /**
     * Fits the anchor's behaviour to the settings and to the geometry: a [scene] of that size seen
     * through a [display] of that size, with the head used as a pointer or not, and laid out as
     * [desktopLayout] when that is given.
     */
    fun configure(scene: Size, display: Size, headPointer: Boolean, desktopLayout: DesktopLayout? = null) {
        pointing = headPointer
        signPitch = if (prefs.stabInvertPitch) -1f else 1f
        signYaw = if (prefs.stabInvertYaw) -1f else 1f
        signRoll = if (prefs.stabInvertRoll) -1f else 1f
        smoothing = prefs.stabSmoothing.coerceIn(0, 3)
        val desktopsBefore = desktops
        desktops = desktopLayout
        if (scene != appliedScene || display != appliedDisplay ||
            (desktopLayout == null) != (desktopsBefore == null)
        ) {
            // A scene of another size is another screen: start it out centred.
            appliedScene = scene
            appliedDisplay = display
            anchor.recenter()
        }
        if (display.width <= 0 || display.height <= 0) return
        val focal = focal(display)
        anchor.mode = if (prefs.stabilization == Stabilization.FIXED) ScreenAnchor.Mode.FIXED else ScreenAnchor.Mode.FOLLOW
        anchor.horizonLock = prefs.stabHorizonLock
        anchor.followTime = prefs.stabFollowTime.toDouble().coerceIn(0.05, 2.0)
        anchor.autoRecenterSeconds = if (prefs.stabAutoRecenter) AUTO_RECENTER_SECONDS else 0.0
        val displayHalfX = atan(display.width / 2.0 / focal)
        val displayHalfY = atan(display.height / 2.0 / focal)
        val halfX: Double
        val halfY: Double
        if (desktopLayout != null) {
            // The arrangement may be turned to bring one desktop to the front; the far side is
            // then further away.
            val turnX = abs(desktopLayout.yaw(frontDesktop.coerceIn(0, desktopLayout.count - 1), focal, DESKTOP_GAP))
            halfX = desktopLayout.halfSpanX(focal, DESKTOP_GAP) + turnX
            halfY = desktopLayout.halfSpanY(focal, DESKTOP_GAP)
        } else {
            halfX = atan(scene.width / 2.0 / focal)
            halfY = atan(scene.height / 2.0 / focal)
        }
        anchor.screenHalfX = halfX
        anchor.screenHalfY = halfY
        // How far the head can turn before the display's edge reaches the scene's edge.
        val roamX = max(0.0, halfX - displayHalfX)
        val roamY = max(0.0, halfY - displayHalfY)
        val oversized = desktopLayout != null || scene.width > display.width || scene.height > display.height
        when {
            headPointer -> {
                // The screen must hold still while the head points at it; it only comes along
                // once the pointer has reached its edge.
                val gain = pointerGain()
                val pointX = if (desktopLayout != null) halfX else atan(tan(halfX) / gain)
                val pointY = if (desktopLayout != null) halfY else atan(tan(halfY) / gain)
                anchor.recenterOnLeave = false
                anchor.leashX = cappedLeash(max(roamX, pointX), scene, display, focal, true)
                anchor.leashY = cappedLeash(max(roamY, pointY), scene, display, focal, false)
            }
            oversized -> {
                anchor.recenterOnLeave = false
                anchor.leashX = max(roamX, MIN_LEASH)
                anchor.leashY = max(roamY, MIN_LEASH)
            }
            else -> {
                val deadZone = Math.toRadians(prefs.stabDeadZone.coerceIn(1, 20).toDouble())
                anchor.recenterOnLeave = true
                anchor.leashX = deadZone
                anchor.leashY = deadZone
            }
        }
    }

    /**
     * A big single screen turned too far shows its far side almost edge-on, which cannot be
     * drawn; the head pointer's leash is kept short of that.
     */
    private fun cappedLeash(leash: Double, scene: Size, display: Size, focal: Double, horizontal: Boolean): Double {
        if (desktops != null) return leash
        val half = (if (horizontal) scene.width else scene.height) / 2.0 / focal
        // Turned by a, the far edge (at tan = half) sits at depth cos(a) - half·sin(a).
        var limit = PI / 2
        var a = 0.0
        while (a < PI / 2) {
            if (kotlin.math.cos(a) - half * kotlin.math.sin(a) < MIN_DEPTH * 2) {
                limit = a
                break
            }
            a += 0.005
        }
        return leash.coerceAtMost(limit)
    }

    /**
     * Advances one frame. With [wanted] and a known head pose the [scene] is drawn in space;
     * otherwise it is drawn plainly. [refreshRate] is the glasses' current rate, [cursorDesktop]
     * the desktop the cursor is on (desktops only).
     */
    fun frame(scene: GlassesScene?, wanted: Boolean, dtSeconds: Double, refreshRate: Float, cursorDesktop: Int = 0) {
        val now = System.nanoTime()
        val age = now - tracker.lastSampleNanos
        if (scene == null || !wanted || !tracker.hasPose || age > STALE_NANOS) {
            stop(scene)
            return
        }
        val display = appliedDisplay
        val size = appliedScene
        if (display.width <= 0 || size.width <= 0) {
            stop(scene)
            return
        }
        tracker.predict(age / 1e9 + predictionSeconds(refreshRate), rawHead)
        steady(dtSeconds)
        anchor.update(head, dtSeconds)

        val focal = focal(display)
        val layout = desktops
        if (layout != null) {
            frameDesktops(scene, layout, focal, display, dtSeconds, cursorDesktop)
        } else {
            frameScreen(scene, focal, display, size, dtSeconds)
        }
        stabilizing = true

        if (now - lastSave > SAVE_INTERVAL_NANOS) {
            lastSave = now
            saveBias()
        }
    }

    /**
     * Takes tremor and vibration out of the head's movement: small fast motions are smoothed
     * away, real turns pass with little delay. Stronger while walking.
     */
    private fun steady(dtSeconds: Double) {
        val dt = dtSeconds.coerceIn(0.001, 0.1)
        if (hasPrevious) {
            val turn = previousRaw.angleTo(rawHead) / dt
            speed += (turn - speed) * (1.0 - exp(-dt / SPEED_SECONDS))
        }
        previousRaw.set(rawHead)
        val level = if (walk.walking) 3 else smoothing
        if (level <= 0 || !hasPrevious) {
            head.set(rawHead)
            hasPrevious = true
            return
        }
        val cutoff = SMOOTH_CUTOFF[level] + SMOOTH_BETA[level] * speed
        val alpha = 1.0 / (1.0 + 1.0 / (2.0 * PI * cutoff * dt))
        head.setSlerp(head, rawHead, alpha)
    }

    private fun frameScreen(scene: GlassesScene, focal: Double, display: Size, size: Size, dtSeconds: Double) {
        ScreenProjection.sceneToDisplay(anchor.relative, focal, size.width, size.height, display.width, display.height, matrix)
        // Only the part of the scene well in front of the viewer can be drawn: clip the rest away.
        val visible = visiblePart(matrix, size)
        // Out of sight once the view has turned further from the screen's centre than the screen
        // and the display reach together.
        val reachX = anchor.screenHalfX + atan(display.width / 2.0 / focal) + SIGHT_MARGIN
        val reachY = anchor.screenHalfY + atan(display.height / 2.0 / focal) + SIGHT_MARGIN
        val inSight = visible && abs(anchor.offsetX) < reachX && abs(anchor.offsetY) < reachY
        scene.setWarp(matrix, inSight, if (clip.width() == size.width && clip.height() == size.height) null else clip)

        gazeValid = false
        if (pointing && inSight &&
            ScreenProjection.gazePoint(anchor.relative, focal, size.width, size.height, pointerGain(), point)
        ) {
            filterGaze(point[0], point[1], dtSeconds)
        } else {
            filterX.reset()
            filterY.reset()
        }
    }

    /**
     * Fills [clip] with the part of the scene whose depth stays above [MIN_DEPTH]: the depth
     * changes linearly over the scene, so that part is bounded by a straight line, and the widest
     * rectangle on its good side is kept. Returns false when nothing is left.
     */
    private fun visiblePart(m: FloatArray, size: Size): Boolean {
        val width = size.width.toDouble()
        val height = size.height.toDouble()
        clip.set(0, 0, size.width, size.height)
        if (ScreenProjection.minDepth(m, 0.0, 0.0, width, height) >= MIN_DEPTH) return true
        val a = m[6].toDouble()
        val b = m[7].toDouble()
        val c = m[8].toDouble()
        if (abs(a) * width >= abs(b) * height) {
            // Mostly turned sideways: keep the columns that are deep enough on every row.
            val worst = minOf(0.0, b * height)
            val bound = (MIN_DEPTH - c - worst) / a
            if (a > 0) clip.left = bound.coerceIn(0.0, width).toInt() else clip.right = bound.coerceIn(0.0, width).toInt()
        } else {
            val worst = minOf(0.0, a * width)
            val bound = (MIN_DEPTH - c - worst) / b
            if (b > 0) clip.top = bound.coerceIn(0.0, height).toInt() else clip.bottom = bound.coerceIn(0.0, height).toInt()
        }
        return clip.width() > 0 && clip.height() > 0
    }

    private fun frameDesktops(
        scene: GlassesScene,
        layout: DesktopLayout,
        focal: Double,
        display: Size,
        dtSeconds: Double,
        cursorDesktop: Int,
    ) {
        val count = layout.count
        // Bring the desktop asked for to the front, gradually.
        val front = frontDesktop.coerceIn(0, count - 1)
        val keep = exp(-dtSeconds.coerceIn(0.0, 0.1) / ARC_TURN_SECONDS)
        arcYaw = layout.yaw(front, focal, DESKTOP_GAP) + (arcYaw - layout.yaw(front, focal, DESKTOP_GAP)) * keep
        arcPitch = layout.pitch(front, focal, DESKTOP_GAP) + (arcPitch - layout.pitch(front, focal, DESKTOP_GAP)) * keep

        val reach = atan(hypot(display.width / 2.0, display.height / 2.0) / focal)
        var best = -1
        var bestFacing = -2.0
        var currentFacing = -2.0
        for (index in 0 until count) {
            ScreenProjection.turned(layout.yaw(index, focal, DESKTOP_GAP) - arcYaw, layout.pitch(index, focal, DESKTOP_GAP) - arcPitch, turned)
            ScreenProjection.multiply(anchor.relative, turned, combined)
            val rect = layout.rect(index)
            val m = planeMatrices[index]
            ScreenProjection.planeToDisplay(combined, focal, rect.centerX.toDouble(), rect.centerY.toDouble(), display.width, display.height, m)
            val depth = ScreenProjection.minDepth(m, rect.left.toDouble(), rect.top.toDouble(), rect.right.toDouble(), rect.bottom.toDouble())
            val facing = ScreenProjection.facing(combined)
            val angle = acos(facing.coerceIn(-1.0, 1.0))
            planeVisible[index] = depth > MIN_DEPTH && angle < 2 * reach + SIGHT_MARGIN
            if (facing > bestFacing) {
                bestFacing = facing
                best = index
            }
            if (index == facingDesktop) currentFacing = facing
        }
        // A desktop is only let go of once another one is faced clearly more squarely.
        if (facingDesktop !in 0 until count || bestFacing - currentFacing > FACING_HYSTERESIS) facingDesktop = best
        if (shownMatrices.size != count) shownMatrices = Array(count) { planeMatrices[it] }
        scene.setDesktopWarps(shownMatrices, planeVisible, cursorDesktop.coerceIn(0, count - 1))

        gazeValid = false
        val target = cursorDesktop.coerceIn(0, count - 1)
        if (pointing && planeVisible[target]) {
            ScreenProjection.turned(layout.yaw(target, focal, DESKTOP_GAP) - arcYaw, layout.pitch(target, focal, DESKTOP_GAP) - arcPitch, turned)
            ScreenProjection.multiply(anchor.relative, turned, combined)
            val rect = layout.rect(target)
            if (ScreenProjection.gazeOnPlane(combined, focal, rect.centerX.toDouble(), rect.centerY.toDouble(), pointerGain(), point)) {
                filterGaze(
                    point[0].coerceIn(rect.left.toFloat(), rect.right - 1f),
                    point[1].coerceIn(rect.top.toFloat(), rect.bottom - 1f),
                    dtSeconds,
                )
                return
            }
        }
        filterX.reset()
        filterY.reset()
    }

    private fun filterGaze(x: Float, y: Float, dtSeconds: Double) {
        val dt = dtSeconds.toFloat().coerceIn(0.001f, 0.1f)
        gazeX = filterX.filter(x, dt)
        gazeY = filterY.filter(y, dt)
        gazeValid = true
    }

    private fun stop(scene: GlassesScene?) {
        gazeValid = false
        facingDesktop = -1
        if (!stabilizing) return
        stabilizing = false
        scene?.setWarp(null, true)
        scene?.setDesktopWarps(null, null, 0)
        // Whenever tracking picks up again the screen starts out straight ahead.
        recenter()
    }

    /** Draws [scene] plainly again, e.g. before it is handed to another owner. */
    fun release(scene: GlassesScene?) = stop(scene)

    /** Remembers the gyroscope's offset once it was learned or refined. */
    fun saveBias() {
        val revision = tracker.biasRevision
        if (revision == savedRevision) return
        savedRevision = revision
        tracker.getBias(bias)
        prefs.gyroBias = bias.copyOf()
    }

    private fun focal(display: Size): Double =
        ScreenProjection.focalLength(display.width, display.height, prefs.glassesFov.toFloat())

    private fun pointerGain(): Double = prefs.headPointerGain.toDouble().coerceIn(1.0, 4.0)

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
        const val SAVE_INTERVAL_NANOS = 20_000_000_000L
        const val AUTO_RECENTER_SECONDS = 2.5
        val MIN_LEASH = Math.toRadians(1.0)
        val SIGHT_MARGIN = Math.toRadians(4.0)

        /** Angle between neighbouring desktops. */
        val DESKTOP_GAP = Math.toRadians(3.0)
        const val ARC_TURN_SECONDS = 0.18
        const val FACING_HYSTERESIS = 0.004

        /**
         * Smallest depth of a scene corner, in focal lengths, at which the scene is still drawn.
         * Nearer than that the projection runs away towards infinity.
         */
        const val MIN_DEPTH = 0.08

        // Steadying against tremor, per level: cut-off at rest (Hz), and how much it opens up per
        // radian per second of real head movement.
        val SMOOTH_CUTOFF = doubleArrayOf(0.0, 8.0, 4.0, 2.0)
        val SMOOTH_BETA = doubleArrayOf(0.0, 6.0, 4.0, 2.5)
        const val SPEED_SECONDS = 0.05

        // Steadies the head pointer: firm against tremor at rest, light while moving.
        const val GAZE_MIN_CUTOFF = 1.4f
        const val GAZE_BETA = 0.012f
    }
}
