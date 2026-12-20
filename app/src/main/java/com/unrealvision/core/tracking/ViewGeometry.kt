package com.unrealvision.core.tracking

import kotlin.math.tan

/**
 * The screen as a real object: a diagonal in inches seen from a distance in metres.
 *
 * Both glasses' panels show the display at a fixed angle (the diagonal field of view). A screen
 * of another angular size is drawn scaled by [sizeFactor]; a screen at another distance than
 * where the two eyes' pictures meet is given depth by shifting each eye's picture sideways
 * ([disparityPixels]).
 */
object ViewGeometry {
    const val MIN_SIZE_FACTOR = 0.25
    const val MAX_SIZE_FACTOR = 3.0
    private const val METRES_PER_INCH = 0.0254

    /**
     * How much larger than the glasses' own picture a [diagonalInches] screen looks from
     * [distanceMetres], for glasses with a diagonal field of view of [fovDegrees]; 1 means the
     * picture as the glasses show it, pixel for pixel.
     */
    fun sizeFactor(diagonalInches: Float, distanceMetres: Float, fovDegrees: Float): Double {
        val halfTan = diagonalInches * METRES_PER_INCH / 2.0 / distanceMetres.coerceAtLeast(0.05f)
        val glasses = tan(Math.toRadians(fovDegrees.toDouble().coerceIn(10.0, 120.0)) / 2.0)
        return (halfTan / glasses).coerceIn(MIN_SIZE_FACTOR, MAX_SIZE_FACTOR)
    }

    /** The diagonal, in inches, that gives [factor] at [distanceMetres]; for showing the setting. */
    fun diagonalFor(factor: Double, distanceMetres: Float, fovDegrees: Float): Double {
        val glasses = tan(Math.toRadians(fovDegrees.toDouble().coerceIn(10.0, 120.0)) / 2.0)
        return factor * glasses * 2.0 * distanceMetres / METRES_PER_INCH
    }

    /** The focal length at which scene pixels lie for a screen [factor] times the display's size. */
    fun sceneFocal(displayFocal: Double, factor: Double): Double = displayFocal / factor

    /**
     * How far, in display pixels, each eye's picture is shifted so that both eyes see the screen
     * at [distanceMetres]: the left eye's picture to the right and the right eye's to the left by
     * this amount (negative: the other way). [zeroMetres] is where the glasses' optics make the
     * two unshifted pictures meet; [ipdMillimetres] the distance between the eyes.
     */
    fun disparityPixels(displayFocal: Double, ipdMillimetres: Float, distanceMetres: Float, zeroMetres: Float): Double {
        val halfIpd = ipdMillimetres / 2000.0
        return displayFocal * halfIpd * (1.0 / distanceMetres.coerceAtLeast(0.1f) - 1.0 / zeroMetres.coerceAtLeast(0.1f))
    }
}
