package com.unrealvision.session

import android.graphics.Rect
import com.unrealvision.Prefs
import com.unrealvision.Stabilization
import com.unrealvision.core.Size
import com.unrealvision.core.glasses.ImuSample
import com.unrealvision.core.input.OneEuroFilter
import com.unrealvision.core.layout.PlaneLayout
import com.unrealvision.core.layout.ScreenLayout
import com.unrealvision.core.layout.SpaceLayout
import com.unrealvision.core.layout.Spring
import com.unrealvision.core.tracking.HeadTracker
import com.unrealvision.core.tracking.Quat
import com.unrealvision.core.tracking.ScreenAnchor
import com.unrealvision.core.tracking.ScreenProjection
import com.unrealvision.core.tracking.ViewGeometry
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
import kotlin.math.min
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
    private var desktops: ScreenLayout? = null
    private var gapAngle = Math.toRadians(3.0)
    private var frontDesktop = 0
    private var arcYaw = 0.0
    private var arcPitch = 0.0
    private var arcPlaced = false
    private val turned = DoubleArray(9)
    private val combined = DoubleArray(9)
    private val planeMatrices = Array(ScreenLayout.MAX_SCREENS) { FloatArray(9) }
    private val planeVisible = BooleanArray(ScreenLayout.MAX_SCREENS)
    private val planeMiss = DoubleArray(ScreenLayout.MAX_SCREENS)
    private val rates = DoubleArray(3)
    private var shownMatrices: Array<FloatArray> = emptyArray()

    // The spatial desktop.
    private var spatial: SpaceLayout? = null

    /** Where one plane is on its way to its place. */
    private class Motion(turn: Double, aside: Double, pitch: Double, scale: Double) {
        /** Which way it stands around the viewer, and how far it lies to the side on that wall. */
        val turn = Spring(turn)
        val aside = Spring(aside)
        val pitch = Spring(pitch)
        val scale = Spring(scale)
        val alpha = Spring(0.0)
        var seen = 0
    }

    private val motions = HashMap<Int, Motion>()
    private var pass = 0
    private val spaceMatrices = Array(PlaneLayout.MAX_PLANES) { FloatArray(9) }
    private val spaceAlphas = FloatArray(PlaneLayout.MAX_PLANES)
    private val shell = Spring(0.0)
    private var shellTarget = 0.0

    /** The key of a plane held by the pointer: it goes where it is put, without a spring. */
    var heldPlane = -1

    /** Where the view looks within the space, radians right and up of its front, for the scenery. */
    var lookYaw = 0.0
        private set
    var lookPitch = 0.0
        private set

    /** True while the scene is being drawn through the head's pose. */
    var stabilizing = false
        private set

    /** True while the scene is drawn straight ahead at a size of its own, without the head. */
    private var still = false

    /** The screen's rotation against the head used for drawing: the anchor's, or none. */
    private var view: DoubleArray = anchor.relative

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

    /** Puts the screen straight ahead again (desktops: the one in front, [desktop] if given). */
    fun recenter(desktop: Int = frontDesktop) {
        frontDesktop = desktop.coerceAtLeast(0)
        // The screen asked for stands straight ahead at once, not after a turn.
        arcPlaced = false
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
    /** Whether screen [index] of the multi-display mode is in sight right now. */
    fun screenVisible(index: Int): Boolean {
        spatial?.let { return spaceVisible(it, index) }
        return (!stabilizing && !still) || desktops == null || planeVisible.getOrNull(index) == true
    }

    fun configure(
        scene: Size,
        display: Size,
        headPointer: Boolean,
        desktopLayout: ScreenLayout? = null,
        screenGap: Double = gapAngle,
        spaceLayout: SpaceLayout? = null,
    ) {
        val spatialBefore = spatial
        spatial = spaceLayout
        gapAngle = screenGap
        pointing = headPointer
        signPitch = if (prefs.stabInvertPitch) -1f else 1f
        signYaw = if (prefs.stabInvertYaw) -1f else 1f
        signRoll = if (prefs.stabInvertRoll) -1f else 1f
        smoothing = prefs.stabSmoothing.coerceIn(0, 3)
        val desktopsBefore = desktops
        desktops = desktopLayout
        if (spaceLayout == null) motions.clear()
        if (spaceLayout != null && spatialBefore != null && display == appliedDisplay) {
            // The canvas of the spatial desktop grows and shrinks with every window.
            appliedScene = scene
        } else if (scene != appliedScene || display != appliedDisplay ||
            (desktopLayout == null) != (desktopsBefore == null)
        ) {
            // A scene of another size is another screen: start it out centred.
            appliedScene = scene
            appliedDisplay = display
            anchor.recenter()
        }
        if (display.width <= 0 || display.height <= 0) return
        val focal = focal(display)
        val sceneFocal = sceneFocal(display)
        anchor.mode = if (prefs.stabilization == Stabilization.FIXED) ScreenAnchor.Mode.FIXED else ScreenAnchor.Mode.FOLLOW
        anchor.horizonLock = prefs.stabHorizonLock
        anchor.followTime = prefs.stabFollowTime.toDouble().coerceIn(0.05, 2.0)
        anchor.autoRecenterSeconds = if (prefs.stabAutoRecenter) AUTO_RECENTER_SECONDS else 0.0
        val displayHalfX = atan(display.width / 2.0 / focal)
        val displayHalfY = atan(display.height / 2.0 / focal)
        if (spaceLayout != null) {
            configureSpace(spaceLayout, displayHalfX, displayHalfY, headPointer)
            return
        }
        val halfX: Double
        val halfY: Double
        if (desktopLayout != null) {
            // The arrangement may be turned to bring one desktop to the front; the far side is
            // then further away.
            val front = frontDesktop.coerceIn(0, desktopLayout.count - 1)
            halfX = desktopLayout.halfSpanX(sceneFocal, gapAngle) + abs(desktopLayout.yaw(front, sceneFocal, gapAngle))
            halfY = desktopLayout.halfSpanY(sceneFocal, gapAngle) + abs(desktopLayout.pitch(front, sceneFocal, gapAngle))
        } else {
            halfX = atan(scene.width / 2.0 / sceneFocal)
            halfY = atan(scene.height / 2.0 / sceneFocal)
        }
        anchor.screenHalfX = halfX
        anchor.screenHalfY = halfY
        // How far the head can turn before the display's edge reaches the scene's edge.
        val roamX = max(0.0, halfX - displayHalfX)
        val roamY = max(0.0, halfY - displayHalfY)
        val oversized = desktopLayout != null || scene.width > display.width || scene.height > display.height
        if (desktopLayout != null) {
            // Screens around the user stay where they are while the head looks over them, also
            // up and down; only turning well past their ends brings them along. Nothing re-centres
            // them by itself: they are meant to stay put.
            anchor.recenterOnLeave = false
            anchor.autoRecenterSeconds = 0.0
            anchor.leashX = max(roamX + DESKTOP_ROAM_MARGIN, MIN_DESKTOP_LEASH)
            anchor.leashY = max(roamY + DESKTOP_ROAM_MARGIN, MIN_DESKTOP_LEASH)
            return
        }
        when {
            headPointer -> {
                // The screen must hold still while the head points at it; it only comes along
                // once the pointer has reached its edge.
                val gain = pointerGain()
                val pointX = if (desktopLayout != null) halfX else atan(tan(halfX) / gain)
                val pointY = if (desktopLayout != null) halfY else atan(tan(halfY) / gain)
                anchor.recenterOnLeave = false
                anchor.leashX = cappedLeash(max(roamX, pointX), scene, display, sceneFocal, true)
                anchor.leashY = cappedLeash(max(roamY, pointY), scene, display, sceneFocal, false)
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
    fun frame(
        scene: GlassesScene?,
        wanted: Boolean,
        dtSeconds: Double,
        refreshRate: Float,
        cursorDesktop: Int = 0,
        shaped: Boolean = false,
    ) {
        val now = System.nanoTime()
        val age = now - tracker.lastSampleNanos
        val display = appliedDisplay
        val size = appliedScene
        if (scene == null || display.width <= 0 || size.width <= 0) {
            stop(scene)
            return
        }
        if (!wanted || !tracker.hasPose || age > STALE_NANOS) {
            // Not hung in space; a screen of another size than the glasses' picture is still
            // drawn at that size, straight ahead.
            if (shaped && (sizeChanged || spatial != null)) frameStill(scene, display, size, cursorDesktop, dtSeconds) else stop(scene)
            return
        }
        if (still) {
            still = false
            recenter()
        }
        tracker.predict(age / 1e9 + predictionSeconds(refreshRate), rawHead)
        steady(dtSeconds)
        anchor.update(head, dtSeconds)

        view = anchor.relative
        val focal = focal(display)
        val sceneFocal = sceneFocal(display)
        val layout = desktops
        val around = spatial
        if (around != null) {
            frameSpace(scene, around, focal, display, dtSeconds, cursorDesktop, tracked = true)
        } else if (layout != null) {
            frameDesktops(scene, layout, focal, sceneFocal, display, dtSeconds, cursorDesktop)
        } else {
            frameScreen(scene, focal, sceneFocal, display, size, dtSeconds, anchorInSight = true)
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
        // How fast the head really turns, from the gyroscope: steadier than differences of poses.
        tracker.rates(rates)
        val turn = kotlin.math.sqrt(rates[0] * rates[0] + rates[1] * rates[1] + rates[2] * rates[2])
        speed += (turn - speed) * (1.0 - exp(-dt / SPEED_SECONDS))
        val level = if (walk.walking) 3 else smoothing
        if (level <= 0 || !hasPrevious) {
            head.set(rawHead)
            hasPrevious = true
            return
        }
        // Tremor and vibration are slow and small and are smoothed away; any real turn opens the
        // filter almost at once, so the screens stay fixed in space while the head moves.
        val cutoff = SMOOTH_CUTOFF[level] + SMOOTH_BETA[level] * speed
        val alpha = 1.0 / (1.0 + 1.0 / (2.0 * PI * cutoff * dt))
        head.setSlerp(head, rawHead, alpha)
    }

    /** The screen is larger or smaller than the glasses' picture: [sizeFactor] is not 1. */
    val sizeChanged: Boolean get() = abs(prefs.screenSizeFactor - 1.0) > SIZE_EPSILON

    /** Draws the scene straight ahead at the chosen size, without the head's pose. */
    private fun frameStill(scene: GlassesScene, display: Size, size: Size, cursorDesktop: Int, dtSeconds: Double) {
        if (stabilizing) stop(scene)
        still = true
        arcPlaced = false
        view = IDENTITY
        val focal = focal(display)
        val sceneFocal = sceneFocal(display)
        val layout = desktops
        val around = spatial
        if (around != null) {
            frameSpace(scene, around, focal, display, dtSeconds, cursorDesktop, tracked = false)
        } else if (layout != null) {
            frameDesktops(scene, layout, focal, sceneFocal, display, 0.0, cursorDesktop)
        } else {
            frameScreen(scene, focal, sceneFocal, display, size, 0.0, anchorInSight = false)
        }
        gazeValid = false
    }

    private fun frameScreen(
        scene: GlassesScene,
        focal: Double,
        sceneFocal: Double,
        display: Size,
        size: Size,
        dtSeconds: Double,
        anchorInSight: Boolean,
    ) {
        ScreenProjection.sceneToDisplay(view, sceneFocal, focal, size.width, size.height, display.width, display.height, matrix)
        // Only the part of the scene well in front of the viewer can be drawn: clip the rest away.
        val visible = visiblePart(matrix, size)
        // Out of sight once the view has turned further from the screen's centre than the screen
        // and the display reach together.
        val reachX = anchor.screenHalfX + atan(display.width / 2.0 / focal) + SIGHT_MARGIN
        val reachY = anchor.screenHalfY + atan(display.height / 2.0 / focal) + SIGHT_MARGIN
        val inSight = visible && (!anchorInSight || (abs(anchor.offsetX) < reachX && abs(anchor.offsetY) < reachY))
        scene.setWarp(matrix, inSight, if (clip.width() == size.width && clip.height() == size.height) null else clip)

        gazeValid = false
        if (pointing && inSight && anchorInSight &&
            ScreenProjection.gazePoint(view, sceneFocal, size.width, size.height, pointerGain(), point)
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
        layout: ScreenLayout,
        focal: Double,
        sceneFocal: Double,
        display: Size,
        dtSeconds: Double,
        cursorDesktop: Int,
    ) {
        val count = layout.count
        // Bring the screen asked for to the front: at once after centring, gradually otherwise.
        val front = (if (still) cursorDesktop else frontDesktop).coerceIn(0, count - 1)
        val targetYaw = layout.yaw(front, sceneFocal, gapAngle)
        val targetPitch = layout.pitch(front, sceneFocal, gapAngle)
        if (!arcPlaced) {
            arcYaw = targetYaw
            arcPitch = targetPitch
            arcPlaced = true
        } else {
            val keep = exp(-dtSeconds.coerceIn(0.0, 0.1) / ARC_TURN_SECONDS)
            arcYaw = targetYaw + (arcYaw - targetYaw) * keep
            arcPitch = targetPitch + (arcPitch - targetPitch) * keep
        }

        val reach = atan(hypot(display.width / 2.0, display.height / 2.0) / focal)
        var best = -1
        var bestMiss = Double.MAX_VALUE
        for (index in 0 until count) {
            planeRotation(layout, index, sceneFocal)
            val rect = layout.rect(index)
            val originX = layout.planeOriginX(index)
            val originY = layout.planeOriginY(index)
            val m = planeMatrices[index]
            ScreenProjection.planeToDisplay(combined, sceneFocal, focal, originX, originY, display.width, display.height, m)
            val depth = ScreenProjection.minDepth(m, rect.left.toDouble(), rect.top.toDouble(), rect.right.toDouble(), rect.bottom.toDouble())
            // How far the view's centre is from this screen, in focal lengths: 0 when on it.
            var miss = Double.MAX_VALUE
            if (ScreenProjection.gazeOnPlane(combined, sceneFocal, originX, originY, 1.0, point)) {
                val dx = maxOf(rect.left - point[0], 0f, point[0] - rect.right)
                val dy = maxOf(rect.top - point[1], 0f, point[1] - rect.bottom)
                miss = hypot(dx.toDouble(), dy.toDouble()) / sceneFocal
            }
            planeMiss[index] = miss
            val angleToCentre = viewAngleTo(layout, index, sceneFocal)
            planeVisible[index] = depth > MIN_DEPTH && angleToCentre < reach + screenHalfDiagonal(layout, index, sceneFocal) + SIGHT_MARGIN
            if (miss < bestMiss) {
                bestMiss = miss
                best = index
            }
        }
        // The screen looked at only changes once another one is clearly nearer to the view's
        // centre, so that looking at the gap between two does not flip between them.
        val current = facingDesktop
        if (best < 0 || current !in 0 until count || planeMiss[best] + FACING_MARGIN < planeMiss[current]) facingDesktop = best
        if (shownMatrices.size != count) shownMatrices = Array(count) { planeMatrices[it] }
        scene.setDesktopWarps(shownMatrices, planeVisible, cursorDesktop.coerceIn(0, count - 1))

        gazeValid = false
        // The head points on the screen it faces.
        val target = facingDesktop
        if (pointing && !still && target in 0 until count && planeVisible[target]) {
            planeRotation(layout, target, sceneFocal)
            val rect = layout.rect(target)
            if (ScreenProjection.gazeOnPlane(combined, sceneFocal, layout.planeOriginX(target), layout.planeOriginY(target), pointerGain(), point)) {
                gazeScreen = target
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

    // ------------------------------------------------------------ the spatial desktop

    /** How far the head may roam before the space comes along. */
    private fun configureSpace(layout: SpaceLayout, displayHalfX: Double, displayHalfY: Double, headPointer: Boolean) {
        var reachX = 0.0
        var reachY = 0.0
        var windows = 0
        for (index in 0 until layout.count) {
            val plane = layout.planes[index]
            if (plane.attached || plane.alpha == 0f) continue
            windows++
            reachX = max(reachX, abs(layout.relativeYaw(index)) + layout.halfWidth(index))
            reachY = max(reachY, abs(layout.relativePitch(index)) + layout.halfHeight(index))
        }
        anchor.screenHalfX = max(reachX, displayHalfX)
        anchor.screenHalfY = max(reachY, displayHalfY)
        val roamX = max(0.0, reachX - displayHalfX)
        val roamY = max(0.0, reachY - displayHalfY)
        val slack = Math.toRadians(prefs.stabDeadZone.coerceIn(1, 20).toDouble())
        // With one thing to look at, it glides back before the eyes as soon as they leave it. A row
        // of windows is looked over by turning the head, and only comes along past its ends.
        anchor.recenterOnLeave = windows <= 1 && !headPointer
        anchor.leashX = if (headPointer) max(roamX + slack, displayHalfX) else roamX + slack
        anchor.leashY = if (headPointer) max(roamY + slack, displayHalfY) else roamY + slack
        // Pinned windows stay where they were pinned until they are centred.
        if (anchor.mode == ScreenAnchor.Mode.FIXED) anchor.autoRecenterSeconds = 0.0
    }

    private fun spaceVisible(layout: SpaceLayout, index: Int): Boolean {
        if (index !in 0 until layout.count) return false
        val half = atan(appliedDisplay.width / 2.0 / focal(appliedDisplay))
        val yaw = layout.relativeYaw(index) - lookYaw
        return abs(yaw) + layout.halfWidth(index) * 0.5 < half
    }

    private fun frameSpace(
        scene: GlassesScene,
        layout: SpaceLayout,
        focal: Double,
        display: Size,
        dtSeconds: Double,
        cursorPlane: Int,
        tracked: Boolean,
    ) {
        val dt = dtSeconds.coerceIn(0.0, 0.05)
        pass++
        // Where the view points within the space.
        lookYaw = if (tracked) -anchor.offsetX else 0.0
        lookPitch = if (tracked) -anchor.offsetY else 0.0
        // The dock and what opens from it stay where they are for a glance to the side, and come
        // along once the head has turned to something else.
        if (abs(lookYaw - shellTarget) > SHELL_LEASH) shellTarget = lookYaw
        if (!tracked) shellTarget = 0.0
        shell.step(shellTarget, dt, SHELL_RESPONSE)
        layout.shellYaw = shell.value

        val halfView = atan(hypot(display.width / 2.0, display.height / 2.0) / focal)
        val count = min(layout.count, PlaneLayout.MAX_PLANES)
        var best = -1
        var bestMiss = Double.MAX_VALUE
        for (index in 0 until count) {
            val plane = layout.planes[index]
            // Windows stand around the viewer. What belongs to the shell lies on one flat wall before
            // them, so that it is as sharp and as straight as on a monitor.
            val turn = if (plane.attached) layout.shellYaw else layout.relativeYaw(index)
            val aside = if (plane.attached) plane.yaw else 0.0
            val fresh = motions[plane.key] == null
            val motion = motions.getOrPut(plane.key) { Motion(turn, aside, plane.pitch, plane.scale * ARRIVE_SCALE) }
            motion.seen = pass
            if (plane.key == heldPlane) {
                motion.turn.snap(turn)
                motion.aside.snap(aside)
                motion.pitch.snap(plane.pitch)
                motion.scale.step(plane.scale * HELD_SCALE, dt, PLANE_RESPONSE)
            } else {
                // Something that was not to be seen does not fly in from where it last was.
                if (!fresh && motion.alpha.value < 0.02 && plane.alpha > 0f) {
                    motion.turn.snap(turn)
                    motion.aside.snap(aside)
                    motion.pitch.snap(plane.pitch)
                    motion.scale.snap(plane.scale * ARRIVE_SCALE)
                }
                motion.turn.step(turn, dt, PLANE_RESPONSE)
                motion.aside.step(aside, dt, PLANE_RESPONSE)
                motion.pitch.step(plane.pitch, dt, PLANE_RESPONSE)
                motion.scale.step(plane.scale, dt, PLANE_RESPONSE)
            }
            motion.alpha.step(plane.alpha.toDouble(), dt, FADE_RESPONSE)

            val rect = layout.rect(index)
            val planeFocal = focal / motion.scale.value.coerceAtLeast(0.05)
            val centreX = beside(rect, motion.aside.value, planeFocal)
            // Planes turn towards the viewer sideways only and stand upright at their height, as
            // if on the wall of a round room. One straight ahead is then shown pixel for pixel.
            val centreY = upright(rect, motion.pitch.value, planeFocal)
            ScreenProjection.turned(motion.turn.value, 0.0, turned)
            ScreenProjection.multiply(view, turned, combined)
            val m = spaceMatrices[index]
            ScreenProjection.planeToDisplay(combined, planeFocal, focal, centreX, centreY, display.width, display.height, m)
            val depth = ScreenProjection.minDepth(m, rect.left.toDouble(), rect.top.toDouble(), rect.right.toDouble(), rect.bottom.toDouble())
            // The direction of its middle: (−aside, rise, −focal) on the plane, seen from the head.
            val rise = centreY - (rect.top + rect.bottom) / 2.0
            val over = (rect.left + rect.right) / 2.0 - centreX
            val length = hypot(planeFocal, hypot(rise, over))
            val away = acos(((combined[8] * planeFocal - combined[7] * rise - combined[6] * over) / length).coerceIn(-1.0, 1.0))
            val reach = atan(hypot(rect.width / 2.0, rect.height / 2.0) / planeFocal)
            val shown = depth > MIN_DEPTH && away < halfView + reach + SIGHT_MARGIN
            val alpha = motion.alpha.value.toFloat()
            spaceAlphas[index] = if (!shown || alpha < 0.004f) 0f else alpha.coerceAtMost(1f)

            if (!plane.reachable) continue
            if (heldPlane >= 0 && plane.key != heldPlane) continue
            var miss = Double.MAX_VALUE
            if (ScreenProjection.gazeOnPlane(combined, planeFocal, centreX, centreY, 1.0, point)) {
                val dx = maxOf(rect.left - point[0], 0f, point[0] - rect.right)
                val dy = maxOf(rect.top - point[1], 0f, point[1] - rect.bottom)
                miss = hypot(dx.toDouble(), dy.toDouble()) / planeFocal
                // Of several under the view's centre the shell's come first, being on top.
                if (miss == 0.0 && plane.attached) miss = -1.0
            }
            if (miss < bestMiss) {
                bestMiss = miss
                best = index
            }
        }
        if (motions.size > count) motions.values.removeAll { it.seen != pass }
        facingDesktop = best
        scene.setSpace(layout, spaceMatrices, spaceAlphas, cursorPlane.coerceIn(0, count - 1))

        gazeValid = false
        if (pointing && tracked && best >= 0) {
            val plane = layout.planes[best]
            val rect = layout.rect(best)
            val planeFocal = focal / plane.scale
            ScreenProjection.turned(if (plane.attached) layout.shellYaw else layout.relativeYaw(best), 0.0, turned)
            ScreenProjection.multiply(view, turned, combined)
            val centreX = beside(rect, if (plane.attached) plane.yaw else 0.0, planeFocal)
            if (ScreenProjection.gazeOnPlane(combined, planeFocal, centreX, upright(rect, plane.pitch, planeFocal), 1.0, point)) {
                if (gazeScreen != best) {
                    // Another plane is another place on the canvas: no sliding over from the last.
                    filterX.reset()
                    filterY.reset()
                }
                gazeScreen = best
                if (plane.key == heldPlane) {
                    // Held things follow the gaze beyond their own edges.
                    filterGaze(point[0], point[1], dtSeconds)
                    return
                }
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

    /** The canvas column straight ahead for a plane [rect] whose middle is [aside] radians to the right. */
    private fun beside(rect: com.unrealvision.core.IRect, aside: Double, planeFocal: Double): Double =
        Math.rint((rect.left + rect.right) / 2.0 - tan(aside) * planeFocal)

    /** The canvas row at eye level for a plane [rect] whose middle is [pitch] radians above it. */
    private fun upright(rect: com.unrealvision.core.IRect, pitch: Double, planeFocal: Double): Double =
        Math.rint((rect.top + rect.bottom) / 2.0 + tan(pitch) * planeFocal)

    /** Fills [combined] with screen [index]'s plane as seen from the head. */
    private fun planeRotation(layout: ScreenLayout, index: Int, focal: Double) {
        ScreenProjection.turned(
            layout.planeYaw(index, focal, gapAngle) - arcYaw,
            layout.planePitch(index, focal, gapAngle) - arcPitch,
            turned,
        )
        ScreenProjection.multiply(view, turned, combined)
    }

    /** Angle between the view's centre and the centre of screen [index]. */
    private fun viewAngleTo(layout: ScreenLayout, index: Int, focal: Double): Double {
        // The screen's centre in the arrangement's frame, then in the head's.
        val yaw = layout.yaw(index, focal, gapAngle) - arcYaw
        val pitch = layout.pitch(index, focal, gapAngle) - arcPitch
        val x = kotlin.math.sin(yaw) * kotlin.math.cos(pitch)
        val y = kotlin.math.sin(pitch)
        val z = -kotlin.math.cos(yaw) * kotlin.math.cos(pitch)
        val r = view
        val hz = r[6] * x + r[7] * y + r[8] * z
        return acos((-hz).coerceIn(-1.0, 1.0))
    }

    private fun screenHalfDiagonal(layout: ScreenLayout, index: Int, focal: Double): Double {
        val size = layout.size(index)
        return atan(hypot(size.width / 2.0, size.height / 2.0) / focal)
    }

    /** The screen the head points on while [gazeValid]. */
    var gazeScreen = -1
        private set

    private fun filterGaze(x: Float, y: Float, dtSeconds: Double) {
        val dt = dtSeconds.toFloat().coerceIn(0.001f, 0.1f)
        gazeX = filterX.filter(x, dt)
        gazeY = filterY.filter(y, dt)
        gazeValid = true
    }

    private fun stop(scene: GlassesScene?) {
        gazeValid = false
        facingDesktop = -1
        if (!stabilizing && !still) return
        val wasStabilizing = stabilizing
        stabilizing = false
        still = false
        view = anchor.relative
        scene?.setWarp(null, true)
        scene?.setDesktopWarps(null, null, 0)
        scene?.clearSpace()
        // Whenever tracking picks up again the screen starts out straight ahead.
        if (wasStabilizing) recenter()
    }

    /** Draws [scene] plainly again, e.g. before it is handed to another owner. */
    fun release(scene: GlassesScene?) = stop(scene)

    // ------------------------------------------------------------ the head for VR

    private val poseRaw = Quat()
    private val vrRecenter = com.unrealvision.core.tracking.PoseRecenter()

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

    /** How far away the scene's pixels lie, so that the screen has the size the user chose. */
    private fun sceneFocal(display: Size): Double = ViewGeometry.sceneFocal(focal(display), prefs.screenSizeFactor)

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

        /** Head samples handed on at most every 4 ms (250 per second). */
        const val SINK_INTERVAL_NANOS = 4_000_000L
        const val SIZE_EPSILON = 0.005

        // The spatial desktop: how quickly planes take their places and fade, how small they
        // arrive, and how far the head turns before the dock comes along.
        const val PLANE_RESPONSE = 0.42
        const val FADE_RESPONSE = 0.26
        const val SHELL_RESPONSE = 0.7
        const val ARRIVE_SCALE = 0.9
        const val HELD_SCALE = 1.03
        val SHELL_LEASH = Math.toRadians(16.0)
        val IDENTITY = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0)
        const val SAVE_INTERVAL_NANOS = 20_000_000_000L
        const val AUTO_RECENTER_SECONDS = 2.5
        val MIN_LEASH = Math.toRadians(1.0)
        val SIGHT_MARGIN = Math.toRadians(4.0)

        const val ARC_TURN_SECONDS = 0.18

        /** A screen counts as looked at once the view is this much nearer to it (focal lengths). */
        const val FACING_MARGIN = 0.05

        /** Screens around the user follow only when the head turns this far past their ends. */
        val DESKTOP_ROAM_MARGIN = Math.toRadians(25.0)
        val MIN_DESKTOP_LEASH = Math.toRadians(30.0)

        /**
         * Smallest depth of a scene corner, in focal lengths, at which the scene is still drawn.
         * Nearer than that the projection runs away towards infinity.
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
