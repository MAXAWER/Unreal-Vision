package com.unrealvision.core.input

import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Air mouse: turns the angular velocity of a hand held phone (or of the head, when fed from the
 * glasses' IMU) into cursor movement.
 *
 * The phone is held like a remote, its top edge pointing at the virtual screen. Turning it left
 * or right is a rotation about the vertical, tipping it up or down a rotation about the horizontal
 * axis across the pointing direction. Both are measured against gravity, not against the phone's
 * own axes, so the cursor still moves straight when the wrist is rolled.
 */
class AirMouse {
    /** Cursor pixels per radian of rotation at sensitivity 1. */
    var pixelsPerRadian: Float = 2600f
    var sensitivityX: Float = 1f
    var sensitivityY: Float = 1f
    var invertX: Boolean = false
    var invertY: Boolean = false

    /** Angular speed, rad/s, below which movement is treated as tremor or sensor drift. */
    var deadZone: Float = 0.012f

    /** 0 = raw, 1 = heaviest smoothing. */
    var smoothing: Float = 0.5f
        set(value) {
            field = value.coerceIn(0f, 1f)
            applySmoothing()
        }

    /** Extra gain for fast swings, 0 = linear. */
    var acceleration: Float = 0.3f

    /** Measure rotation against gravity instead of the phone's own axes. */
    var rollCompensation: Boolean = true

    var outDx: Float = 0f
        private set
    var outDy: Float = 0f
        private set

    private var upX = 0f
    private var upY = 0f
    private var upZ = 1f

    private val filterX = OneEuroFilter()
    private val filterY = OneEuroFilter()
    private var positionX = 0f
    private var positionY = 0f
    private var filteredX = 0f
    private var filteredY = 0f

    init {
        applySmoothing()
    }

    /** Forgets the filter history, e.g. after the stream was paused. */
    fun reset() {
        filterX.reset()
        filterY.reset()
        positionX = 0f
        positionY = 0f
        filteredX = 0f
        filteredY = 0f
        outDx = 0f
        outDy = 0f
    }

    /**
     * Latest gravity reading in phone coordinates (Android's TYPE_GRAVITY: the vector points away
     * from the ground, so a phone lying face up reports +Z).
     */
    fun setGravity(x: Float, y: Float, z: Float) {
        val norm = sqrt(x * x + y * y + z * z)
        if (norm < 1e-3f) return
        upX = x / norm
        upY = y / norm
        upZ = z / norm
    }

    /**
     * Feeds a gyroscope reading in phone coordinates (rad/s) taken [dt] seconds after the previous
     * one, and updates [outDx]/[outDy].
     */
    fun updateFromPhoneGyro(wx: Float, wy: Float, wz: Float, dt: Float) {
        var yaw = wz
        var pitch = wx
        if (rollCompensation) {
            // Horizontal axis across the pointing direction: (top edge of the phone) x (up).
            val hx = upZ
            val hz = -upX
            val hNorm = sqrt(hx * hx + hz * hz)
            if (hNorm > MIN_HORIZONTAL_NORM) {
                yaw = wx * upX + wy * upY + wz * upZ
                pitch = (wx * hx + wz * hz) / hNorm
            }
        }
        updateFromRates(yaw, pitch, dt)
    }

    /**
     * Feeds ready-made rates: [yawRate] positive when turning left, [pitchRate] positive when
     * tipping up, both in rad/s.
     */
    fun updateFromRates(yawRate: Float, pitchRate: Float, dt: Float) {
        if (dt <= 0f || dt > MAX_DT) {
            outDx = 0f
            outDy = 0f
            return
        }
        val yaw = shape(yawRate)
        val pitch = shape(pitchRate)
        var dx = -yaw * dt * pixelsPerRadian * sensitivityX
        var dy = -pitch * dt * pixelsPerRadian * sensitivityY
        if (invertX) dx = -dx
        if (invertY) dy = -dy

        positionX += dx
        positionY += dy
        val newX = filterX.filter(positionX, dt)
        val newY = filterY.filter(positionY, dt)
        outDx = newX - filteredX
        outDy = newY - filteredY
        filteredX = newX
        filteredY = newY

        // Keep the integrator near zero so float precision never degrades over a long session.
        if (abs(positionX) > RECENTER_LIMIT || abs(positionY) > RECENTER_LIMIT) {
            recenter()
        }
    }

    /** Applies the dead zone (without a jump at its edge) and the speed dependent gain. */
    private fun shape(rate: Float): Float {
        val magnitude = abs(rate)
        if (magnitude <= deadZone) return 0f
        val live = magnitude - deadZone
        val gain = 1f + acceleration * (live / ACCELERATION_REFERENCE_RATE).coerceAtMost(1f)
        return (if (rate < 0f) -live else live) * gain
    }

    /** Moves the origin to the current filtered position; relative output is unaffected. */
    private fun recenter() {
        positionX -= filteredX
        positionY -= filteredY
        filterX.shift(-filteredX)
        filterY.shift(-filteredY)
        filteredX = 0f
        filteredY = 0f
    }

    private fun applySmoothing() {
        val cutoff = MAX_CUTOFF_HZ + (MIN_CUTOFF_HZ - MAX_CUTOFF_HZ) * smoothing
        filterX.minCutoff = cutoff
        filterY.minCutoff = cutoff
        filterX.beta = FILTER_BETA
        filterY.beta = FILTER_BETA
    }

    private companion object {
        const val MIN_HORIZONTAL_NORM = 0.2f
        const val MAX_DT = 0.25f
        const val ACCELERATION_REFERENCE_RATE = 2f
        const val RECENTER_LIMIT = 100_000f
        const val MAX_CUTOFF_HZ = 25f
        const val MIN_CUTOFF_HZ = 0.8f
        const val FILTER_BETA = 0.02f
    }
}
