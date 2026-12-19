package com.unrealvision.core.tracking

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Decides where the virtual screen hangs in space, given where the head points.
 *
 * The screen has its own frame, like the head's: x right, y up, the viewer on its +z side. While
 * that frame coincides with the head's, the screen sits dead centre in the glasses.
 *
 * Two behaviours:
 *  - [Mode.FOLLOW]: the screen stays put against small head movement (so shake is taken out), and
 *    comes along when the head turns away from it.
 *  - [Mode.FIXED]: the screen stays where it was placed until it is re-centred.
 */
class ScreenAnchor {
    enum class Mode { FOLLOW, FIXED }

    var mode = Mode.FOLLOW

    /** How far (radians) the view may wander from the screen centre before the screen reacts. */
    var leashX = Math.toRadians(6.0)
    var leashY = Math.toRadians(6.0)

    /**
     * FOLLOW only. True: leaving the leash makes the screen glide back to the centre of the view.
     * False: the screen is merely dragged along at the leash, which lets the head roam over a
     * screen larger than the glasses can show, or point at things on it.
     */
    var recenterOnLeave = true

    /** Seconds the screen takes to catch up with the head. */
    var followTime = 0.3

    /** Keep the screen level with the horizon instead of tilting it with the head. */
    var horizonLock = true

    /** FIXED only: re-centre by itself after the view left the screen for this long; 0 = never. */
    var autoRecenterSeconds = 2.5

    /** Half the screen's angular size, for deciding that the view has left it. */
    var screenHalfX = Math.toRadians(20.0)
    var screenHalfY = Math.toRadians(12.0)

    /** Where the screen centre is relative to the view centre, radians; positive is right / up. */
    var offsetX = 0.0
        private set
    var offsetY = 0.0
        private set

    /** True while the screen is on its way back to the centre of the view. */
    var catchingUp = false
        private set

    /** Screen-to-head rotation as a row-major 3×3 matrix, valid after [update]. */
    val relative = DoubleArray(9)

    private val anchor = Quat()
    private val rel = Quat()
    private val inverseHead = Quat()
    private val scratch = Quat()
    private val direction = DoubleArray(3)
    private var placed = false
    private var awaySeconds = 0.0

    init {
        rel.toMatrix(relative)
    }

    /** Puts the screen straight ahead at the next [update]. */
    fun recenter() {
        placed = false
    }

    /** Glides the screen back to the centre of the view instead of jumping there. */
    fun recenterSmoothly() {
        if (placed) catchingUp = true
    }

    /** Advances by [dt] seconds with the head at [head] (head-to-world). */
    fun update(head: Quat, dt: Double) {
        if (!placed) place(head)
        inverseHead.setConjugate(head)
        rel.setProduct(inverseHead, anchor)
        readOffsets()
        if (direction[2] > -0.05 && mode == Mode.FOLLOW) {
            // The screen ended up beside or behind the head (tracking jumped): start over.
            place(head)
            rel.setProduct(inverseHead, anchor)
            readOffsets()
        }

        val step = dt.coerceIn(0.0, 0.1)
        var targetX = offsetX
        var targetY = offsetY
        when (mode) {
            Mode.FOLLOW -> {
                if (recenterOnLeave) {
                    if (abs(offsetX) > leashX || abs(offsetY) > leashY) catchingUp = true
                    val time = if (catchingUp) followTime else IDLE_CENTERING_TIME
                    val keep = exp(-step / time)
                    targetX = offsetX * keep
                    targetY = offsetY * keep
                } else {
                    catchingUp = false
                    val keep = exp(-step / (followTime * LEASH_STIFFNESS))
                    val edgeX = offsetX.coerceIn(-leashX, leashX)
                    val edgeY = offsetY.coerceIn(-leashY, leashY)
                    targetX = edgeX + (offsetX - edgeX) * keep
                    targetY = edgeY + (offsetY - edgeY) * keep
                }
            }
            Mode.FIXED -> {
                val away = abs(offsetX) > screenHalfX + AWAY_MARGIN || abs(offsetY) > screenHalfY + AWAY_MARGIN ||
                    direction[2] > -0.05
                awaySeconds = if (away) awaySeconds + step else 0.0
                if (autoRecenterSeconds > 0.0 && awaySeconds > autoRecenterSeconds) catchingUp = true
                if (catchingUp) {
                    if (direction[2] > -0.05) {
                        place(head)
                        rel.setProduct(inverseHead, anchor)
                        readOffsets()
                        targetX = 0.0
                        targetY = 0.0
                    } else {
                        val keep = exp(-step / followTime)
                        targetX = offsetX * keep
                        targetY = offsetY * keep
                    }
                }
            }
        }
        if (catchingUp && hypot(targetX, targetY) < ARRIVED) {
            catchingUp = false
            awaySeconds = 0.0
        }

        if (targetX != offsetX || targetY != offsetY) {
            // Swing the screen, as seen from the head, from its current direction to the new one.
            val nx = sin(targetX) * cos(targetY)
            val ny = sin(targetY)
            val nz = -cos(targetX) * cos(targetY)
            scratch.setArc(direction[0], direction[1], direction[2], nx, ny, nz)
            rel.setProduct(scratch, rel).normalize()
            anchor.setProduct(head, rel).normalize()
        }

        if (horizonLock) {
            if (mode == Mode.FOLLOW || catchingUp) {
                // Level against the world. Looking nearly straight up or down there is no horizon
                // to level against; there the screen eases upright relative to the head instead.
                val certainty = level(anchor, 1.0)
                rel.setProduct(inverseHead, anchor)
                if (certainty < 1.0) {
                    level(rel, (1.0 - certainty) * (1.0 - exp(-step / UPRIGHT_TIME)))
                    anchor.setProduct(head, rel).normalize()
                }
            }
        } else {
            level(rel, 1.0)
            anchor.setProduct(head, rel).normalize()
        }

        rel.normalize()
        readOffsets()
        rel.toMatrix(relative)
    }

    private fun place(head: Quat) {
        anchor.set(head)
        if (horizonLock) level(anchor, 1.0)
        placed = true
        catchingUp = false
        awaySeconds = 0.0
    }

    /** Reads the direction of the screen centre in the head frame out of [rel]. */
    private fun readOffsets() {
        direction[0] = 0.0
        direction[1] = 0.0
        direction[2] = -1.0
        rel.rotate(direction)
        offsetX = atan2(direction[0], -direction[2])
        offsetY = asin(direction[1].coerceIn(-1.0, 1.0))
    }

    /**
     * Rolls [q] about its own forward axis until its right-hand vector lies in the horizontal
     * plane of the frame q maps into. [strength] scales the correction. Returns how well defined
     * "horizontal" was: 1 when looking along the horizon, 0 when looking straight up or down.
     */
    private fun level(q: Quat, strength: Double): Double {
        val rightY = 2.0 * (q.x * q.y + q.w * q.z)
        val upY = 1.0 - 2.0 * (q.x * q.x + q.z * q.z)
        val horizontal = hypot(rightY, upY)
        val certainty = ((horizontal - LEVEL_FROM) / (LEVEL_FULL - LEVEL_FROM)).coerceIn(0.0, 1.0)
        if (certainty <= 0.0 || strength <= 0.0) return certainty
        val roll = atan2(-rightY, upY) * certainty * strength
        scratch.setRotationVector(0.0, 0.0, roll)
        q.setProduct(q, scratch).normalize()
        return certainty
    }

    private companion object {
        /** Inside the leash the screen still drifts to the centre, slowly enough not to be seen. */
        const val IDLE_CENTERING_TIME = 6.0

        /** A dragged screen follows the leash this much tighter than a gliding one. */
        const val LEASH_STIFFNESS = 0.4
        val ARRIVED = Math.toRadians(0.3)
        val AWAY_MARGIN = Math.toRadians(6.0)
        const val UPRIGHT_TIME = 0.5
        const val LEVEL_FROM = 0.2
        const val LEVEL_FULL = 0.45
    }
}
