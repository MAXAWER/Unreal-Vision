package com.unrealvision.core.tracking

import kotlin.math.tan

/**
 * A screen as a real object: a diagonal in inches seen from a distance in metres. Both glasses'
 * panels show the display at a fixed angle, the diagonal field of view.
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
}
