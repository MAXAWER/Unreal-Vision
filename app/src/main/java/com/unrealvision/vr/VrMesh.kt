package com.unrealvision.vr

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Triangle meshes for the VR player, as interleaved `x, y, z, u, v` floats with triangle-list
 * indices. Coordinates are OpenGL's: x right, y up, z towards the viewer; the viewer looks
 * along −z. Texture v runs downwards, as in a video frame.
 */
class VrMesh(val vertices: FloatArray, val indices: ShortArray) {
    val vertexCount: Int get() = vertices.size / STRIDE

    companion object {
        const val STRIDE = 5

        /**
         * Part of a sphere of [radius] around the viewer, seen from inside: [spanDegrees] of
         * longitude centred straight ahead (360 for a full panorama, 180 for VR180) and the full
         * height. The frame's left edge is at the left end of that span.
         */
        fun sphere(radius: Float, spanDegrees: Float, columns: Int = 64, rows: Int = 32): VrMesh {
            val span = Math.toRadians(spanDegrees.toDouble())
            val vertices = FloatArray((columns + 1) * (rows + 1) * STRIDE)
            var k = 0
            for (row in 0..rows) {
                val v = row.toFloat() / rows
                val latitude = PI / 2 - v * PI
                for (column in 0..columns) {
                    val u = column.toFloat() / columns
                    // Longitude 0 is straight ahead (−z); positive turns to the right (+x).
                    val longitude = -span / 2 + u * span
                    vertices[k++] = (radius * cos(latitude) * sin(longitude)).toFloat()
                    vertices[k++] = (radius * sin(latitude)).toFloat()
                    vertices[k++] = (-radius * cos(latitude) * cos(longitude)).toFloat()
                    vertices[k++] = u
                    vertices[k++] = v
                }
            }
            return VrMesh(vertices, grid(columns, rows))
        }

        /** A flat rectangle [width] × [height] facing the viewer at distance [distance]. */
        fun screen(width: Float, height: Float, distance: Float): VrMesh {
            val x = width / 2
            val y = height / 2
            val vertices = floatArrayOf(
                -x, y, -distance, 0f, 0f,
                x, y, -distance, 1f, 0f,
                -x, -y, -distance, 0f, 1f,
                x, -y, -distance, 1f, 1f,
            )
            return VrMesh(vertices, shortArrayOf(0, 2, 1, 1, 2, 3))
        }

        private fun grid(columns: Int, rows: Int): ShortArray {
            val indices = ShortArray(columns * rows * 6)
            var k = 0
            for (row in 0 until rows) {
                for (column in 0 until columns) {
                    val a = row * (columns + 1) + column
                    val b = a + columns + 1
                    indices[k++] = a.toShort()
                    indices[k++] = b.toShort()
                    indices[k++] = (a + 1).toShort()
                    indices[k++] = (a + 1).toShort()
                    indices[k++] = b.toShort()
                    indices[k++] = (b + 1).toShort()
                }
            }
            return indices
        }
    }
}
