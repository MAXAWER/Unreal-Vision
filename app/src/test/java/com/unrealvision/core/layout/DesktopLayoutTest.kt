package com.unrealvision.core.layout

import com.unrealvision.core.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DesktopLayoutTest {
    private val display = Size(1920, 1080)

    @Test
    fun oneRowLiesSideBySide() {
        val layout = DesktopLayout(3, 1, display, 40)
        assertEquals(3, layout.columns)
        assertEquals(Size(3 * 1920 + 2 * 40, 1080), layout.canvas)
        assertEquals(1960, layout.rect(1).left)
        assertEquals(1920, layout.rect(2).width)
    }

    @Test
    fun twoRowsFillRowByRow() {
        val layout = DesktopLayout(5, 2, display, 20)
        assertEquals(3, layout.columns)
        assertEquals(2, layout.usedRows)
        assertEquals(1, layout.row(3))
        assertEquals(0, layout.column(3))
        assertEquals(1080 + 20, layout.rect(4).top)
    }

    @Test
    fun nearestFindsTheDesktopUnderOrNextToAPoint() {
        val layout = DesktopLayout(3, 1, display, 40)
        assertEquals(1, layout.nearest(2500f, 500f))
        // In the gap between the first two: the nearer one.
        assertEquals(0, layout.nearest(1925f, 500f))
        assertEquals(2, layout.nearest(99999f, -50f))
    }

    @Test
    fun arcIsCentredAndEvenlySpaced() {
        val layout = DesktopLayout(3, 1, display, 40)
        val focal = 2594.0
        val gap = Math.toRadians(3.0)
        assertEquals(0.0, layout.yaw(1, focal, gap), 1e-9)
        assertEquals(-layout.yaw(0, focal, gap), layout.yaw(2, focal, gap), 1e-9)
        // Neighbours are one desktop's width plus the gap apart, so they never overlap.
        assertEquals(layout.angularWidth(focal) + gap, layout.yaw(2, focal, gap) - layout.yaw(1, focal, gap), 1e-9)
        assertTrue(abs(layout.pitch(0, focal, gap)) < 1e-9)
        assertEquals(layout.halfSpanX(focal, gap), abs(layout.yaw(0, focal, gap)) + layout.angularWidth(focal) / 2, 1e-9)
    }

    @Test
    fun upperRowLooksUp() {
        val layout = DesktopLayout(4, 2, display, 40)
        val focal = 2594.0
        assertTrue(layout.pitch(0, focal, 0.05) > 0)
        assertTrue(layout.pitch(2, focal, 0.05) < 0)
    }

    @Test
    fun carryKeepsThePlaceOnTheOtherDesktop() {
        val layout = DesktopLayout(3, 1, display, 40)
        val (x, y) = layout.carry(100f, 200f, 0, 2)
        assertEquals(layout.rect(2).left + 100f, x, 1e-3f)
        assertEquals(200f, y, 1e-3f)
    }
}
