package com.unrealvision.core.desk

import com.unrealvision.core.IRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ZoneTest {
    private val screen = IRect.ofSize(100, 50, 1600, 900)

    @Test
    fun `halves meet in the middle with the gap between them`() {
        val left = Zone.LEFT.of(screen, 8)
        val right = Zone.RIGHT.of(screen, 8)
        assertEquals(100, left.left)
        assertEquals(1700, right.right)
        assertEquals(8, right.left - left.right)
        assertEquals(900, left.height)
        assertEquals(left.width, right.width)
    }

    @Test
    fun `the offered places cover the screen, the whole of it comes first`() {
        for ((width, height) in listOf(1600 to 900, 2560 to 1080, 900 to 1600, 1200 to 1200)) {
            val places = Zone.places(width, height)
            assertEquals(Zone.FULL, places.first())
            assertEquals(places.size, places.toSet().size)
            // For every part of the screen something other than the whole is offered.
            for (x in 0..9) for (y in 0..9) {
                assertTrue("$width x $height at $x $y", places.drop(1).any { x / 10f + 0.05f in it.left..it.right && y / 10f + 0.05f in it.top..it.bottom })
            }
        }
        // On an upright screen halves lie one above the other.
        assertEquals(listOf(Zone.FULL, Zone.TOP, Zone.BOTTOM), Zone.places(900, 1600))
    }

    @Test
    fun `sizes are even because pictures need them to be`() {
        for (zone in Zone.places(1600, 900) + Zone.places(2560, 1080)) {
            val rect = zone.of(IRect.ofSize(3, 7, 1595, 893), 7)
            assertEquals(0, rect.width % 2)
            assertEquals(0, rect.height % 2)
            assertTrue(rect.right <= 1598 && rect.bottom <= 900)
        }
    }

    @Test
    fun `letting go at an edge fills the part that lies there`() {
        assertEquals(Zone.FULL, Zone.at(900f, 52f, screen, 20f))
        assertEquals(Zone.LEFT, Zone.at(105f, 500f, screen, 20f))
        assertEquals(Zone.RIGHT, Zone.at(1698f, 500f, screen, 20f))
        assertEquals(Zone.TOP_LEFT, Zone.at(105f, 90f, screen, 20f))
        assertEquals(Zone.TOP_RIGHT, Zone.at(1660f, 55f, screen, 20f))
        assertEquals(Zone.BOTTOM_RIGHT, Zone.at(1698f, 940f, screen, 20f))
        assertNull(Zone.at(900f, 500f, screen, 20f))
        assertNull("the lower edge is the dock's side", Zone.at(900f, 948f, screen, 20f))
    }

    @Test
    fun `an upright screen is divided one above the other`() {
        val tall = IRect.ofSize(0, 0, 900, 1600)
        assertEquals(Zone.FULL, Zone.at(400f, 5f, tall, 20f))
        assertEquals(Zone.TOP, Zone.at(5f, 300f, tall, 20f))
        assertEquals(Zone.BOTTOM, Zone.at(895f, 1200f, tall, 20f))
        assertEquals(Zone.BOTTOM, Zone.at(400f, 1595f, tall, 20f))
    }

    @Test
    fun `the rest of a half is the other half`() {
        assertEquals(Zone.RIGHT, Zone.LEFT.rest())
        assertEquals(Zone.LEFT, Zone.RIGHT.rest())
        assertEquals(Zone.BOTTOM, Zone.TOP.rest())
        assertEquals(Zone.RIGHT_THIRD, Zone.LEFT_TWO_THIRDS.rest())
        assertNull(Zone.FULL.rest())
        assertNull(Zone.TOP_LEFT.rest())
    }

    @Test
    fun `keyboard moves go the way they do on a desktop`() {
        assertEquals(Step.To(Zone.LEFT), Zone.moved(null, Direction.LEFT))
        assertEquals(Step.To(Zone.TOP_LEFT), Zone.moved(Zone.LEFT, Direction.UP))
        assertEquals(Step.To(Zone.FULL), Zone.moved(null, Direction.UP))
        assertEquals(Step.Loose, Zone.moved(Zone.FULL, Direction.DOWN))
        assertEquals(Step.Minimize, Zone.moved(null, Direction.DOWN))
        assertEquals(Step.NextScreen, Zone.moved(Zone.RIGHT, Direction.RIGHT))
        assertEquals(Step.To(Zone.LEFT), Zone.moved(Zone.TOP_LEFT, Direction.DOWN))
        // Up twice from a half ends at a quarter, and from there nothing is lost: it fills.
        assertEquals(Step.To(Zone.FULL), Zone.moved(Zone.TOP_LEFT, Direction.UP))
    }

    @Test
    fun `moving the line between windows takes all that touch it along`() {
        val zones = listOf(Zone.LEFT, Zone.TOP_RIGHT, Zone.BOTTOM_RIGHT)
        val moved = Divider.move(zones, 0, Direction.RIGHT, 0.7f)
        assertEquals(0.7f, moved[0].right, 1e-5f)
        assertEquals(0.7f, moved[1].left, 1e-5f)
        assertEquals(0.7f, moved[2].left, 1e-5f)
        // The line between the two on the right is theirs alone.
        val lower = Divider.move(moved, 1, Direction.DOWN, 0.3f)
        assertEquals(1f, lower[0].bottom, 1e-5f)
        assertEquals(0.3f, lower[1].bottom, 1e-5f)
        assertEquals(0.3f, lower[2].top, 1e-5f)
    }

    @Test
    fun `no window is squeezed away and the screen's own edge stays`() {
        val zones = listOf(Zone.LEFT, Zone.RIGHT)
        assertEquals(0.85f, Divider.move(zones, 0, Direction.RIGHT, 5f)[0].right, 1e-5f)
        assertEquals(0.15f, Divider.move(zones, 1, Direction.LEFT, -5f)[1].left, 1e-5f)
        assertEquals(zones, Divider.move(zones, 0, Direction.LEFT, 0.2f))
    }
}
