package com.unrealvision.input

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.Looper
import com.unrealvision.GyroSource
import com.unrealvision.Prefs
import com.unrealvision.core.input.AirMouse
import com.unrealvision.core.input.PointerArbiter
import com.unrealvision.glasses.NrealAirUsb

/**
 * Feeds the air mouse: either the phone's gyroscope (the phone is waved like a remote) or the
 * glasses' own IMU (the cursor follows the head).
 */
class AirMouseController(
    context: Context,
    private val prefs: Prefs,
    private val usb: NrealAirUsb,
    private val engine: CursorEngine,
) : SensorEventListener, NrealAirUsb.HeadMotionListener {

    private val sensors = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gyroscope: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val gravity: Sensor? = sensors.getDefaultSensor(Sensor.TYPE_GRAVITY)
        ?: sensors.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val handler = Handler(Looper.getMainLooper())
    private val airMouse = AirMouse()

    private var running = false
    private var source = GyroSource.PHONE
    private var lastGyroTimestamp = 0L

    /** The pointer is frozen while true, e.g. to re-aim the phone without moving the cursor. */
    var paused = false
        set(value) {
            field = value
            if (!value) airMouse.reset()
        }

    /**
     * The head is the pointer (control without hands): only the glasses' own sensor counts, and a
     * phone that may well be in a pocket is never used instead.
     */
    var headOnly = false
        set(value) {
            if (field == value) return
            field = value
            if (running && source != effectiveSource()) restart()
        }

    /** Movement is dropped while true: something else is placing the cursor right now. */
    var muted = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) airMouse.reset()
        }

    /** The phone is put away (pocket) or dark: its own gyroscope must not move the cursor. */
    var phoneLocked = false
        set(value) {
            if (field == value) return
            field = value
            if (!value) airMouse.reset()
        }

    /** True while the cursor follows the glasses' sensor rather than the phone's. */
    val usesGlasses: Boolean get() = running && source == GyroSource.GLASSES

    val hasPhoneGyroscope: Boolean get() = gyroscope != null

    val isRunning: Boolean get() = running

    fun applySettings() {
        // The cursor's one speed counts here as well; these two are about how the hand turns.
        airMouse.sensitivityX = prefs.gyroSensitivityX * prefs.cursorSpeed
        airMouse.sensitivityY = prefs.gyroSensitivityY * prefs.cursorSpeed
        airMouse.smoothing = prefs.gyroSmoothing
        airMouse.deadZone = prefs.gyroDeadZone
        airMouse.acceleration = prefs.gyroAcceleration
        airMouse.invertX = prefs.gyroInvertX
        airMouse.invertY = prefs.gyroInvertY
        airMouse.rollCompensation = prefs.gyroRollCompensation
        if (running && source != effectiveSource()) restart()
    }

    private fun restart() {
        stop()
        start()
    }

    fun start() {
        if (running) return
        applySettings()
        source = effectiveSource()
        airMouse.reset()
        lastGyroTimestamp = 0L
        running = true
        if (source == GyroSource.GLASSES) {
            usb.startHeadTracking(this)
        } else {
            val gyro = gyroscope ?: run {
                running = false
                return
            }
            sensors.registerListener(this, gyro, GYRO_PERIOD_US, handler)
            gravity?.let { sensors.registerListener(this, it, GRAVITY_PERIOD_US, handler) }
        }
    }

    fun stop() {
        if (!running) return
        running = false
        if (source == GyroSource.GLASSES) usb.stopHeadTracking() else sensors.unregisterListener(this)
    }

    /** The glasses' IMU is only an option while their control interface is open. */
    private fun effectiveSource(): GyroSource = when {
        // Without a link the stream simply starts once the glasses are connected.
        headOnly -> GyroSource.GLASSES
        prefs.gyroSource == GyroSource.GLASSES && usb.isConnected -> GyroSource.GLASSES
        else -> GyroSource.PHONE
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!running) return
        when (event.sensor.type) {
            Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER ->
                airMouse.setGravity(event.values[0], event.values[1], event.values[2])
            Sensor.TYPE_GYROSCOPE -> {
                val previous = lastGyroTimestamp
                lastGyroTimestamp = event.timestamp
                if (previous == 0L || paused || muted || phoneLocked) return
                val dt = (event.timestamp - previous) / 1e9f
                airMouse.updateFromPhoneGyro(event.values[0], event.values[1], event.values[2], dt)
                engine.pointedBy(PointerArbiter.Source.TOUCHPAD)
                engine.moveBy(airMouse.outDx, airMouse.outDy)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onHeadMotion(yawRate: Float, pitchRate: Float, dtSeconds: Float) {
        if (!running || paused || muted || source != GyroSource.GLASSES) return
        airMouse.updateFromRates(yawRate, pitchRate, dtSeconds)
        engine.pointedBy(PointerArbiter.Source.HEAD)
        engine.moveBy(airMouse.outDx, airMouse.outDy)
    }

    private companion object {
        /** 200 Hz; needs the HIGH_SAMPLING_RATE_SENSORS permission on Android 12+. */
        const val GYRO_PERIOD_US = 5_000
        const val GRAVITY_PERIOD_US = 20_000
    }
}
