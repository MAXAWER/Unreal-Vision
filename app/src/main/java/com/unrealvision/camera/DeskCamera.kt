package com.unrealvision.camera

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.ImageFormat
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.util.Size
import com.unrealvision.core.tracking.CameraPlace
import com.unrealvision.core.tracking.FaceModel
import com.unrealvision.core.tracking.FacePicture
import com.unrealvision.core.tracking.HeadPosition
import com.unrealvision.core.tracking.YuvPicture
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The phone standing on the desk watches the wearer's face with its front camera and tells
 * [position] where it is. Small pictures (640×480), 30 a second, everything on one thread of its
 * own; no picture leaves this class.
 */
class DeskCamera(private val context: Context, private val position: HeadPosition) : SensorEventListener {
    enum class State { OFF, STARTING, SEARCHING, FOLLOWING, BLOCKED }

    /** Called on the camera's thread. */
    var onState: ((State, String?) -> Unit)? = null
    @Volatile var state = State.OFF
        private set

    private val manager = context.getSystemService(CameraManager::class.java)
    private val sensors = context.getSystemService(SensorManager::class.java)
    private var thread: HandlerThread? = null
    private lateinit var handler: Handler
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var reader: ImageReader? = null
    private var net: FaceNet? = null

    private var front = true
    private var sensorTurns = 0
    private var bootClock = false
    private var focal = 500.0
    private var centreX = 320.0
    private var centreY = 240.0
    private var midExposure = 0L

    private val picture = YuvPicture()
    private val points = DoubleArray(FacePicture.LANDMARKS * 2)
    private val seen = DoubleArray(FaceModel.INDEX.size * 2)
    private var searchedAt = 0L

    // How the phone stands.
    private val up = DoubleArray(3)
    private var upKnown = false
    private val standing = DoubleArray(3)
    private var turns = 0
    private var stillSince = 0L
    private val upInCamera = DoubleArray(3)

    // For the log.
    private var frames = 0
    private var fixes = 0
    private var spent = 0f
    private var loggedAt = 0L

    val permitted: Boolean
        get() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    fun start() {
        if (thread != null) return
        if (!permitted) return report(State.BLOCKED, "no CAMERA permission")
        val worker = HandlerThread("desk-camera", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
        thread = worker
        handler = Handler(worker.looper)
        report(State.STARTING, null)
        handler.post {
            try {
                net = FaceNet(context)
                sensors.registerListener(this, sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), 20_000, handler)
                sensors.registerListener(this, sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE), 20_000, handler)
                open()
            } catch (t: Throwable) {
                Log.w(TAG, "desk camera could not start", t)
                report(State.BLOCKED, t.toString())
            }
        }
    }

    fun stop() {
        val worker = thread ?: return
        thread = null
        handler.post {
            sensors.unregisterListener(this)
            try {
                session?.close()
                device?.close()
            } catch (ignored: Exception) {
            }
            reader?.close()
            net?.close()
            session = null
            device = null
            reader = null
            net = null
            report(State.OFF, null)
            worker.quitSafely()
        }
    }

    // ------------------------------------------------------------ the camera

    @SuppressLint("MissingPermission")
    private fun open() {
        val id = manager.cameraIdList.firstOrNull {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT
        } ?: return report(State.BLOCKED, "no front camera")
        val info = manager.getCameraCharacteristics(id)
        val size = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
            .getOutputSizes(ImageFormat.YUV_420_888)
            .filter { it.width * 3 == it.height * 4 && it.width >= 640 }
            .minByOrNull { it.width } ?: Size(640, 480)
        sensorTurns = (info.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270) / 90
        bootClock = info.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
        measure(info, size)
        val made = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
        made.setOnImageAvailableListener({ r -> r.acquireLatestImage()?.use(::onPicture) }, handler)
        reader = made
        val fps = info.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.filter { it.upper <= 30 }?.maxWithOrNull(compareBy({ it.upper }, { it.lower }))
        Log.i(TAG, "desk camera $id $size fps $fps focal $focal px, turned $sensorTurns, boot clock $bootClock")
        manager.openCamera(id, object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) {
                device = camera
                configure(camera, made, fps, info)
            }

            override fun onDisconnected(camera: CameraDevice) = failed(camera, "taken away")

            override fun onError(camera: CameraDevice, error: Int) = failed(camera, "error $error")
        }, handler)
    }

    /** Another app took the camera, or Android closed it for us: try again a little later. */
    private fun failed(camera: CameraDevice, why: String) {
        Log.w(TAG, "desk camera: $why")
        camera.close()
        device = null
        session = null
        reader?.close()
        reader = null
        report(State.BLOCKED, why)
        if (thread != null) handler.postDelayed({
            if (thread != null && device == null) try {
                open()
            } catch (t: Throwable) {
                report(State.BLOCKED, t.toString())
            }
        }, RETRY_MS)
    }

    private fun configure(camera: CameraDevice, target: ImageReader, fps: Range<Int>?, info: CameraCharacteristics) {
        val request = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(target.surface)
            if (fps != null) set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps)
            // Whatever moves the picture by itself would be taken for the head moving.
            set(CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE, CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
            if (info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF) == true) {
                set(CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE, CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF)
            }
            set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_FAST)
            set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_FAST)
            // The picture as the sensor sees it, however windows are turned.
            if (Build.VERSION.SDK_INT >= 31 &&
                info.get(CameraCharacteristics.SCALER_AVAILABLE_ROTATE_AND_CROP_MODES)?.contains(CameraMetadata.SCALER_ROTATE_AND_CROP_NONE) == true
            ) {
                set(CaptureRequest.SCALER_ROTATE_AND_CROP, CameraMetadata.SCALER_ROTATE_AND_CROP_NONE)
            }
            val af = info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
            if (af?.contains(CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO) == true) {
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            }
        }
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(created: CameraCaptureSession) {
                if (device !== camera) return
                session = created
                report(State.SEARCHING, null)
                created.setRepeatingRequest(request.build(), object : CameraCaptureSession.CaptureCallback() {
                    override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
                        // The face is seen in the middle of the exposure and of the readout.
                        midExposure = ((result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: 16_000_000L) +
                            (result.get(CaptureResult.SENSOR_ROLLING_SHUTTER_SKEW) ?: 16_000_000L)) / 2
                    }
                }, handler)
            }

            override fun onConfigureFailed(s: CameraCaptureSession) = failed(camera, "could not be configured")
        }
        camera.createCaptureSession(
            SessionConfiguration(SessionConfiguration.SESSION_REGULAR, listOf(OutputConfiguration(target.surface)), Executor { handler.post(it) }, callback),
        )
    }

    /** The focal length and the middle in pixels of the stream (as the sensor delivers it). */
    private fun measure(info: CameraCharacteristics, size: Size) {
        val array = info.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)!!
        // The stream is the largest part of the array with its own shape.
        val scale = maxOf(size.width.toDouble() / array.width(), size.height.toDouble() / array.height())
        centreX = size.width / 2.0
        centreY = size.height / 2.0
        val calibration = info.get(CameraCharacteristics.LENS_INTRINSIC_CALIBRATION)
        val full = if (calibration != null && calibration[0] > 100f) {
            calibration[0].toDouble()
        } else {
            val millimetres = info.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)!![0]
            val physical = info.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)!!
            val pixels = info.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)!!
            (millimetres / physical.width * pixels.width).toDouble()
        }
        focal = full * scale
        // A front camera sees 60 to 90 degrees across; anything else is a mistake in its description.
        if (focal < 0.45 * size.width || focal > 1.1 * size.width) {
            Log.w(TAG, "desk camera: implausible focal length $focal for $size")
            focal = 0.72 * size.width
        }
    }

    // ------------------------------------------------------------ pictures

    private fun onPicture(image: Image) {
        val face = net ?: return
        val now = System.nanoTime()
        if (!upKnown || now - stillSince < STILL_NANOS) return
        if (state == State.SEARCHING && now - searchedAt < SEARCH_NANOS) return
        searchedAt = now
        fill(image)
        val found = face.find(picture, points)
        frames++
        spent += face.millis
        if (found) {
            val cx = if (picture.turns and 1 == 0) centreX else centreY
            val cy = if (picture.turns and 1 == 0) centreY else centreX
            FacePicture.tangents(points, focal, cx, cy, seen)
            if (position.face(seen, taken(image) + midExposure, 1.0 / focal)) fixes++
        }
        val next = if (found) State.FOLLOWING else State.SEARCHING
        if (next != state) report(next, null)
        if (now - loggedAt > LOG_NANOS) {
            if (loggedAt != 0L && frames > 0) {
                Log.i(TAG, "desk camera: %d looks, %d used, %.1f ms each, late by %.0f ms, heading %.1f°".format(
                    frames, fixes, spent / frames,
                    (now - taken(image)) / 1e6,
                    Math.toDegrees(position.place.heading),
                ))
            }
            loggedAt = now
            frames = 0
            fixes = 0
            spent = 0f
        }
    }

    /**
     * When [image] was begun, on the clock of System.nanoTime(), which stamps the glasses' samples.
     * A camera may count from the boot, time asleep included, or leave its clock unsaid; then it is
     * the one of the two clocks by which the picture is a little old.
     */
    private fun taken(image: Image): Long {
        val now = System.nanoTime()
        val boot = image.timestamp + now - SystemClock.elapsedRealtimeNanos()
        val plausible = 0L..500_000_000L
        return when {
            bootClock && now - boot in plausible -> boot
            now - image.timestamp in plausible -> image.timestamp
            now - boot in plausible -> boot
            else -> now - USUAL_DELAY
        }
    }

    private fun fill(image: Image) {
        val planes = image.planes
        picture.y = planes[0].buffer
        picture.u = planes[1].buffer
        picture.v = planes[2].buffer
        picture.yStride = planes[0].rowStride
        picture.uvStride = planes[1].rowStride
        picture.uvStep = planes[1].pixelStride
        picture.rawWidth = image.width
        picture.rawHeight = image.height
        picture.turns = (sensorTurns + turns) and 3
    }

    // ------------------------------------------------------------ how the phone stands

    override fun onSensorChanged(event: SensorEvent) {
        val now = System.nanoTime()
        if (event.sensor.type == Sensor.TYPE_GYROSCOPE) {
            val rate = sqrt(event.values[0] * event.values[0] + event.values[1] * event.values[1] + event.values[2] * event.values[2])
            if (rate > MOVED_RATE) moved(now)
            return
        }
        val v = event.values
        if (!upKnown) for (i in 0 until 3) up[i] = v[i].toDouble()
        for (i in 0 until 3) up[i] += (v[i] - up[i]) * 0.1
        if (upKnown) {
            val dot = (up[0] * standing[0] + up[1] * standing[1] + up[2] * standing[2]) / (length(up) * length(standing))
            if (acos(min(1.0, abs(dot))) > MOVED_ANGLE) moved(now)
            return
        }
        // Standing still for a moment: this is how the camera looks at the wearer now.
        if (stillSince == 0L) stillSince = now
        if (now - stillSince < STILL_NANOS) return
        up.copyInto(standing)
        CameraPlace.upInCamera(up[0], up[1], up[2], front, 0, upInCamera)
        turns = CameraPlace.turnsFor(upInCamera[0], upInCamera[1])
        CameraPlace.upInCamera(up[0], up[1], up[2], front, turns, upInCamera)
        upKnown = position.place.setUp(upInCamera[0], upInCamera[1], upInCamera[2])
        if (!upKnown) {
            // It lies on its back or on its face: nothing to be seen from there.
            stillSince = now
            report(State.BLOCKED, "the phone lies flat")
        } else {
            Log.i(TAG, "desk camera stands at ${standing.joinToString { "%.2f".format(it) }}, picture turned $turns")
            if (state == State.BLOCKED && session != null) report(State.SEARCHING, null)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun moved(now: Long) {
        stillSince = now
        if (!upKnown) return
        upKnown = false
        net?.forget()
        position.cameraMoved()
        Log.i(TAG, "desk camera: the phone was moved")
    }

    private fun length(v: DoubleArray) = sqrt(v[0] * v[0] + v[1] * v[1] + v[2] * v[2])

    private fun report(next: State, why: String?) {
        state = next
        onState?.invoke(next, why)
    }

    private companion object {
        const val TAG = "UnrealVision"
        const val RETRY_MS = 3000L

        /** From the exposure to here when the camera's clock is of no use. */
        const val USUAL_DELAY = 50_000_000L

        /** Without a face to follow it is looked for this often. */
        const val SEARCH_NANOS = 120_000_000L
        const val STILL_NANOS = 400_000_000L
        const val LOG_NANOS = 10_000_000_000L

        /** rad/s and radians: a desk shaken by typing stays well below. */
        const val MOVED_RATE = 0.25f
        val MOVED_ANGLE = Math.toRadians(1.5)
    }
}
