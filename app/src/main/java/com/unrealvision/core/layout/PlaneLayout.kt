package com.unrealvision.core.layout

import com.unrealvision.core.IRect
import com.unrealvision.core.Size

/**
 * Several flat planes standing in space (screens, windows, panels), each of which is also a
 * rectangle of its own on one flat canvas: drawing, touches and the cursor live on the canvas,
 * and every plane is shown through the matrix of its place in space.
 */
interface PlaneLayout {
    val count: Int
    val canvas: Size

    /** Plane [index] on the canvas. */
    fun rect(index: Int): IRect

    /** The plane at ([x], [y]) of the canvas that the cursor may be on, or -1. */
    fun screenAt(x: Float, y: Float): Int

    /** The plane nearest to ([x], [y]) that the cursor may be on. */
    fun nearest(x: Float, y: Float): Int

    /** Where a cursor on plane [from] goes when moved to ([x], [y]), beyond its edges too. */
    fun transport(from: Int, x: Float, y: Float): Pair<Float, Float>

    companion object {
        /** The most planes any layout has. */
        const val MAX_PLANES = 32
    }
}
