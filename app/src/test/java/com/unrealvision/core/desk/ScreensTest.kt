package com.unrealvision.core.desk

import com.unrealvision.core.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ScreensTest {
    private val focal = 2595.0
    private val base = Size(1600, 900)
    private val gap = Math.toRadians(2.0)

    private fun screens(preset: DeskPreset): List<DeskScreen> {
        val rows = preset.rows(base)
        val all = rows.flatten().mapIndexed { i, size -> DeskScreen(i + 1, size.width, size.height) }
        return Placing.arrange(all, rows.map { it.size }, focal, gap, 0.02)
    }

    private fun half(s: DeskScreen) = Placing.angle(s.width * s.zoom, focal) / 2

    @Test
    fun `no preset lets screens overlap`() {
        for (preset in DeskPreset.entries) {
            val all = screens(preset)
            for ((i, a) in all.withIndex()) for (b in all.drop(i + 1)) {
                val aside = abs(a.yaw - b.yaw) - half(a) - half(b)
                val above = abs(a.pitch - b.pitch) - Placing.angle(a.height * 1.0, focal) / 2 - Placing.angle(b.height * 1.0, focal) / 2
                assertTrue("$preset: $a $b", aside > gap * 0.99 || above > gap * 0.99)
            }
        }
    }

    @Test
    fun `three screens stand left, ahead and right at the height asked for`() {
        val (left, middle, right) = screens(DeskPreset.THREE)
        assertEquals(0.0, middle.yaw, 1e-9)
        assertEquals(-left.yaw, right.yaw, 1e-9)
        assertTrue(left.yaw < 0)
        assertEquals(0.02, middle.pitch, 1e-9)
    }

    @Test
    fun `two rows stand one above the other around eye level`() {
        val all = screens(DeskPreset.FOUR)
        assertEquals(4, all.size)
        assertTrue(all[0].pitch > all[2].pitch)
        assertEquals(0.02, (all[0].pitch + all[2].pitch) / 2, 1e-9)
    }

    @Test
    fun `a preset is recognised by its screens and forgotten once one was changed`() {
        for (preset in DeskPreset.entries) assertEquals(preset, DeskPreset.of(screens(preset), base))
        val pulled = screens(DeskPreset.TWO).toMutableList().also { it[1] = it[1].resized(Size(1800, 900)) }
        assertNull(DeskPreset.of(pulled, base))
        val row = List(4) { DeskScreen(it + 1, base.width, base.height, yaw = it * 0.7) }
        assertNull("four in a row are not two times two", DeskPreset.of(row, base))
    }

    @Test
    fun `a new thing goes where one looks when there is room`() {
        assertEquals(0.3, Placing.spot(emptyList(), 0.2, 0.1, 0.0, gap, 0.3, 2.0), 0.0)
    }

    @Test
    fun `a new thing goes beside what is there, on the nearer side`() {
        val one = Placing.Taken(0.0, 0.0, 0.3, 0.15)
        assertEquals(0.5 + gap, Placing.spot(listOf(one), 0.2, 0.1, 0.0, gap, 0.1, 2.0), 1e-9)
        assertEquals(-0.5 - gap, Placing.spot(listOf(one), 0.2, 0.1, 0.0, gap, -0.1, 2.0), 1e-9)
        assertEquals("to the right when both are as far", 0.5 + gap, Placing.spot(listOf(one), 0.2, 0.1, 0.0, gap, 0.0, 2.0), 1e-9)
        // Something far above does not stand in the way.
        val above = Placing.Taken(0.0, 1.0, 0.3, 0.15)
        assertEquals(0.1, Placing.spot(listOf(above), 0.2, 0.1, 0.0, gap, 0.1, 2.0), 0.0)
    }

    @Test
    fun `a gap too small for it is passed over`() {
        val row = listOf(Placing.Taken(-0.4, 0.0, 0.3, 0.1), Placing.Taken(0.4, 0.0, 0.3, 0.1))
        val yaw = Placing.spot(row, 0.2, 0.1, 0.0, gap, 0.0, 2.0)
        assertEquals(0.9 + gap, yaw, 1e-9)
    }

    @Test
    fun `sizes pulled by hand come out in a usual shape when they are close to one`() {
        assertEquals(Size(1600, 900), DeskShape.snap(Size(1622, 900), 40))
        assertEquals(Size(2100, 900), DeskShape.snap(Size(2080, 900), 40))
        assertEquals(Size(1750, 900), DeskShape.snap(Size(1750, 900), 40))
    }

    @Test
    fun `the screen looked at is the one a window opens on`() {
        val all = screens(DeskPreset.THREE)
        assertEquals(all[2], Placing.facing(all, focal, all[2].yaw + 0.1, 0.0, 0.1))
        assertNull(Placing.facing(all, focal, 2.5, 0.0, 0.1))
        assertNull(Placing.facing(emptyList(), focal, 0.0, 0.0, 1.0))
    }
}
