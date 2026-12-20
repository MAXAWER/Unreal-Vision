package com.unrealvision.vr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class VrMeshTest {

    @Test
    fun theSphereLiesAtItsRadiusAndFitsShortIndices() {
        val mesh = VrMesh.sphere(10f, 360f)
        assertEquals(65 * 33, mesh.vertexCount)
        assertTrue(mesh.vertexCount < Short.MAX_VALUE)
        for (i in 0 until mesh.vertexCount) {
            val x = mesh.vertices[i * 5]
            val y = mesh.vertices[i * 5 + 1]
            val z = mesh.vertices[i * 5 + 2]
            assertEquals(10f, sqrt(x * x + y * y + z * z), 1e-3f)
        }
        assertEquals(64 * 32 * 6, mesh.indices.size)
    }

    @Test
    fun theMiddleOfTheFrameIsStraightAhead() {
        val mesh = VrMesh.sphere(1f, 180f, columns = 2, rows = 2)
        // Row 1 (equator), column 1 (middle of the frame): u = v = 0.5.
        val i = (1 * 3 + 1) * 5
        assertEquals(0f, mesh.vertices[i], 1e-6f)
        assertEquals(0f, mesh.vertices[i + 1], 1e-6f)
        assertEquals(-1f, mesh.vertices[i + 2], 1e-6f)
        assertEquals(0.5f, mesh.vertices[i + 3], 0f)
        assertEquals(0.5f, mesh.vertices[i + 4], 0f)
    }

    @Test
    fun theLeftEdgeOfAVr180FrameIsToTheLeft() {
        val mesh = VrMesh.sphere(1f, 180f, columns = 2, rows = 2)
        val i = (1 * 3 + 0) * 5
        assertEquals(-1f, mesh.vertices[i], 1e-6f)
        assertEquals(0f, mesh.vertices[i + 3], 0f)
    }

    @Test
    fun theScreenFacesTheViewer() {
        val mesh = VrMesh.screen(4f, 2.25f, 3f)
        assertEquals(4, mesh.vertexCount)
        for (i in 0 until 4) assertEquals(-3f, mesh.vertices[i * 5 + 2], 0f)
        assertEquals(-2f, mesh.vertices[0], 0f)
        assertEquals(1.125f, mesh.vertices[1], 0f)
    }
}

class VrRendererMathTest {
    private fun apply(m: FloatArray, x: Float, y: Float, z: Float): FloatArray =
        floatArrayOf(
            m[0] * x + m[4] * y + m[8] * z,
            m[1] * x + m[5] * y + m[9] * z,
            m[2] * x + m[6] * y + m[10] * z,
        )

    @Test
    fun lookingStraightAheadChangesNothing() {
        val m = FloatArray(16)
        VrRenderer.headRotation(floatArrayOf(1f, 0f, 0f, 0f), m)
        val p = apply(m, 0.3f, -0.2f, -1f)
        assertEquals(0.3f, p[0], 1e-6f)
        assertEquals(-0.2f, p[1], 1e-6f)
        assertEquals(-1f, p[2], 1e-6f)
    }

    @Test
    fun turningTheHeadLeftBringsWhatWasOnTheLeftInFront() {
        val half = Math.toRadians(45.0)
        val m = FloatArray(16)
        VrRenderer.headRotation(floatArrayOf(kotlin.math.cos(half).toFloat(), 0f, kotlin.math.sin(half).toFloat(), 0f), m)
        val p = apply(m, -1f, 0f, 0f)
        assertEquals(0f, p[0], 1e-6f)
        assertEquals(-1f, p[2], 1e-6f)
    }
}
