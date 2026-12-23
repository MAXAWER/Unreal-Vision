package com.unrealvision.core.motion

import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * How far a picture leans with the hand that holds the phone: -1..1 to the right ([x]) and
 * upwards ([y]). Only turning counts, not the way the phone is held: a new position becomes the
 * middle within a few seconds.
 */
class Sway {
    var x = 0.0
        private set
    var y = 0.0
        private set
    private var restX = 0.0
    private var restY = 0.0
    private var known = false

    /**
     * What the gravity sensor says, in any unit: to the phone's right ([right]) and out of its
     * screen ([out]), [length] in all. [dt] seconds have gone by. True when the picture moved.
     */
    fun feel(right: Double, out: Double, length: Double, dt: Double): Boolean {
        if (length <= 0.0 || dt <= 0.0) return false
        val nowX = right / length
        val nowY = out / length
        if (!known) {
            known = true
            restX = nowX
            restY = nowY
            return false
        }
        val forget = 1 - exp(-dt / FORGET_SECONDS)
        restX += (nowX - restX) * forget
        restY += (nowY - restY) * forget
        val follow = 1 - exp(-dt / FOLLOW_SECONDS)
        val stepX = (tanh((nowX - restX) * GAIN) - x) * follow
        val stepY = (tanh((nowY - restY) * GAIN) - y) * follow
        x += stepX
        y += stepY
        return sqrt(stepX * stepX + stepY * stepY) > STILL
    }

    /** The next position felt is the middle again. */
    fun rest() {
        known = false
    }

    private companion object {
        const val FORGET_SECONDS = 2.5
        const val FOLLOW_SECONDS = 0.10

        /** A turn by about ten degrees takes the picture most of its way. */
        const val GAIN = 5.0
        const val STILL = 0.0008
    }
}
