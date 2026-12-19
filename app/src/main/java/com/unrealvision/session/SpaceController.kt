package com.unrealvision.session

import com.unrealvision.Prefs
import com.unrealvision.Stabilization
import com.unrealvision.core.Size
import com.unrealvision.core.glasses.ImuSample
import com.unrealvision.core.input.OneEuroFilter
import com.unrealvision.core.tracking.HeadTracker
import com.unrealvision.core.tracking.Quat
import com.unrealvision.core.tracking.ScreenAnchor
import com.unrealvision.core.tracking.ScreenProjection
import com.unrealvision.glasses.NrealAirUsb
import com.unrealvision.scene.GlassesScene
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.max
import kotlin.math.tan

/**
 * Hangs the scene in space: reads the head's orientation from the glasses' IMU and, frame by
 * frame, tells the scene how to draw itself so that it appears to stay where it is while the
 * head moves. Also knows which point of the scene the head points at.
 */
class SpaceController(private val prefs: Prefs, private val usb: NrealAirUsb) : NrealAirUsb.ImuListener {
    val tracker = HeadTracker()
    private val anchor = ScreenAnchor()
    private val head = Quat()
    private val matrix = FloatArray(9)
    private val point = FloatArray(2)
    private val filterX = OneEuroFilter(GAZE_MIN_CUTOFF, GAZE_BETA)
    private val filterY = OneEuroFilter(GAZE_MIN_CUTOFF, GAZE_BETA)
    private val bias = FloatArray(3)

    private var listening = false
    private var savedRevision = 0
    private var lastSave = 0L
    private var pointing = false

    // Read on the sensor's thread.
    @Volatile private var signPitch = 1f
    @Volatile private var signYaw = 1f
    @Volatile private var signRoll = 1f
    private var appliedScene = Size(0, 0)
    private var appliedDisplay = Size(0, 0)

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

    /** True while fresh samples arrive, i.e. the head's pose is known. */
    val tracking: Boolean
        get() = tracker.hasPose && System.nanoTime() - tracker.lastSampleNanos < STALE_NANOS

    /** Starts or stops the stream of samples from the glasses. */
    fun setListening(on: Boolean) {
        if (on == listening) return
        listening = on
        if (on) {
            tracker.reset()
            prefs.gyroBias?.let { tracker.setBias(it[0], it[1], it[2]) }
            savedRevision = tracker.biasRevision
            anchor.recenter()
            usb.setImuListener(this)
        } else {
            usb.setImuListener(null)
            saveBias()
        }
    }

    override fun onImuSample(sample: ImuSample, dtSeconds: Float, arrivalNanos: Long) {
        // From the sensor's axes to the head's: x right, y up, z back. In that frame the rates are
        // pitch (up), yaw (left) and roll, and gravity reads +1 on y while the head is upright.
        tracker.update(
            sample.pitchRate * signPitch, sample.yawRate * signYaw, sample.rollRate * signRoll,
            -sample.accelX, sample.accelZ, sample.accelY,
            dtSeconds, arrivalNanos,
        )
    }

    /** Puts the screen straight ahead again. */
    fun recenter() {
        anchor.recenter()
        filterX.reset()
        filterY.reset()
    }

    /**
     * Fits the anchor's behaviour to the settings and to the geometry: a [scene] of that size seen
     * through a [display] of that size, with the head used as a pointer or not.
     */
    fun configure(scene: Size, display: Size, headPointer: Boolean) {
        pointing = headPointer
        signPitch = if (prefs.stabInvertPitch) -1f else 1f
        signYaw = if (prefs.stabInvertYaw) -1f else 1f
        signRoll = if (prefs.stabInvertRoll) -1f else 1f
        if (scene != appliedScene || display != appliedDisplay) {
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
        val halfX = atan(scene.width / 2.0 / focal)
        val halfY = atan(scene.height / 2.0 / focal)
        anchor.screenHalfX = halfX
        anchor.screenHalfY = halfY
        // How far the head can turn before the display's edge reaches the scene's edge.
        val roamX = atan(max(0, scene.width - display.width) / 2.0 / focal)
        val roamY = atan(max(0, scene.height - display.height) / 2.0 / focal)
        val oversized = scene.width > display.width || scene.height > display.height
        when {
            headPointer -> {
                // The screen must hold still while the head points at it; it only comes along
                // once the pointer has reached its edge.
                val gain = pointerGain()
                anchor.recenterOnLeave = false
                anchor.leashX = max(roamX, atan(tan(halfX) / gain))
                anchor.leashY = max(roamY, atan(tan(halfY) / gain))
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
     * Advances one frame. With [wanted] and a known head pose the [scene] is drawn in space;
     * otherwise it is drawn plainly. [refreshRate] is the glasses' current rate.
     */
    fun frame(scene: GlassesScene?, wanted: Boolean, dtSeconds: Double, refreshRate: Float) {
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
        tracker.predict(age / 1e9 + predictionSeconds(refreshRate), head)
        anchor.update(head, dtSeconds)

        val focal = focal(display)
        val depth = ScreenProjection.sceneToDisplay(
            anchor.relative, focal, size.width, size.height, display.width, display.height, matrix,
        )
        // Out of sight once the view has turned further from the screen's centre than the screen
        // and the display reach together; also while a corner is behind the viewer.
        val reachX = anchor.screenHalfX + atan(display.width / 2.0 / focal) + SIGHT_MARGIN
        val reachY = anchor.screenHalfY + atan(display.height / 2.0 / focal) + SIGHT_MARGIN
        val inSight = depth > MIN_DEPTH && abs(anchor.offsetX) < reachX && abs(anchor.offsetY) < reachY
        scene.setWarp(matrix, inSight)
        stabilizing = true

        gazeValid = false
        if (pointing && inSight &&
            ScreenProjection.gazePoint(anchor.relative, focal, size.width, size.height, pointerGain(), point)
        ) {
            val dt = dtSeconds.toFloat().coerceIn(0.001f, 0.1f)
            gazeX = filterX.filter(point[0], dt)
            gazeY = filterY.filter(point[1], dt)
            gazeValid = true
        } else {
            filterX.reset()
            filterY.reset()
        }

        if (now - lastSave > SAVE_INTERVAL_NANOS) {
            lastSave = now
            saveBias()
        }
    }

    private fun stop(scene: GlassesScene?) {
        gazeValid = false
        if (!stabilizing) return
        stabilizing = false
        scene?.setWarp(null, true)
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

        /**
         * Smallest depth of a scene corner, in focal lengths, at which the scene is still drawn.
         * Nearer than that the projection runs away towards infinity.
         */
        const val MIN_DEPTH = 0.08

        // Steadies the head pointer: firm against tremor at rest, light while moving.
        const val GAZE_MIN_CUTOFF = 1.4f
        const val GAZE_BETA = 0.012f
    }
}
