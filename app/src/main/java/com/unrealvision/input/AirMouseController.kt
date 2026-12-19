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

    val hasPhoneGyroscope: Boolean get() = gyroscope != null

    val isRunning: Boolean get() = running

    fun applySettings() {
        airMouse.sensitivityX = prefs.gyroSensitivityX
        airMouse.sensitivityY = prefs.gyroSensitivityY
        airMouse.smoothing = prefs.gyroSmoothing
        airMouse.deadZone = prefs.gyroDeadZone
        airMouse.acceleration = prefs.gyroAcceleration
        airMouse.invertX = prefs.gyroInvertX
        airMouse.invertY = prefs.gyroInvertY
        airMouse.rollCompensation = prefs.gyroRollCompensation
        if (running && source != effectiveSource()) {
            stop()
            start()
        }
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
    private fun effectiveSource(): GyroSource =
        if (prefs.gyroSource == GyroSource.GLASSES && usb.isConnected) GyroSource.GLASSES else GyroSource.PHONE

    override fun onSensorChanged(event: SensorEvent) {
        if (!running) return
        when (event.sensor.type) {
            Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER ->
                airMouse.setGravity(event.values[0], event.values[1], event.values[2])
            Sensor.TYPE_GYROSCOPE -> {
                val previous = lastGyroTimestamp
                lastGyroTimestamp = event.timestamp
                if (previous == 0L || paused) return
                val dt = (event.timestamp - previous) / 1e9f
                airMouse.updateFromPhoneGyro(event.values[0], event.values[1], event.values[2], dt)
                engine.moveBy(airMouse.outDx, airMouse.outDy)
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onHeadMotion(yawRate: Float, pitchRate: Float, dtSeconds: Float) {
        if (!running || paused || source != GyroSource.GLASSES) return
        airMouse.updateFromRates(yawRate, pitchRate, dtSeconds)
        engine.moveBy(airMouse.outDx, airMouse.outDy)
    }

    private companion object {
        /** 200 Hz; needs the HIGH_SAMPLING_RATE_SENSORS permission on Android 12+. */
        const val GYRO_PERIOD_US = 5_000
        const val GRAVITY_PERIOD_US = 20_000
    }
}
