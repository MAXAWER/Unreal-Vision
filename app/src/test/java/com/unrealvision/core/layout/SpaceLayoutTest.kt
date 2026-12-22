package com.unrealvision.core.layout

import com.unrealvision.core.Size
import com.unrealvision.core.tracking.ScreenProjection
import com.unrealvision.core.motion.Spring
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.atan

class SpaceLayoutTest {
    private val view = Size(1920, 1080)
    private val focal = ScreenProjection.focalLength(1920, 1080, 46f)
    private val window = Size(1440, 850)

    private fun row(count: Int, front: Double = 0.0): SpaceLayout {
        val yaws = SpaceArranger.row(List(count) { SpaceArranger.angle(1440.0, focal) }, GAP)
        val dock = SpacePlane(1, Size(900, 96), 0.0, -0.17, hold = Hold.SHELL)
        val planes = listOf(dock) + yaws.mapIndexed { i, yaw -> SpacePlane(10 + i, window, yaw, 0.02) }
        return SpaceLayout(planes, focal, view, front)
    }

    @Test
    fun windowsStandSideBySideWithoutTouching() {
        val width = SpaceArranger.angle(1440.0, focal)
        val yaws = SpaceArranger.row(listOf(width, width, width), GAP)
        assertEquals(0.0, yaws[1], 1e-9)
        assertEquals(width + GAP, yaws[2] - yaws[1], 1e-9)
        assertEquals(-yaws[2], yaws[0], 1e-9)
    }

    @Test
    fun everyPlaneHasItsOwnPlaceOnTheCanvas() {
        val layout = row(6)
        for (a in 0 until layout.count) {
            val ra = layout.rect(a)
            assertTrue(ra.left >= 0 && ra.top >= 0 && ra.right <= layout.canvas.width && ra.bottom <= layout.canvas.height)
            for (b in 0 until a) {
                val rb = layout.rect(b)
                assertFalse(ra.left < rb.right && rb.left < ra.right && ra.top < rb.bottom && rb.top < ra.bottom)
            }
        }
        // The scene is clipped to its canvas, which therefore covers at least the display.
        assertTrue(layout.canvas.width >= view.width && layout.canvas.height >= view.height)
    }

    @Test
    fun theCursorCrossesToTheWindowBesideAtTheSameHeight() {
        val layout = row(3)
        val middle = layout.rect(2)
        val (x, y) = layout.transport(2, middle.right + 5f, middle.top + 200f)
        val right = layout.rect(3)
        assertTrue(right.contains(x, y))
        assertTrue("enters at the near edge", x - right.left < 40)
        assertEquals(200f, y - right.top, 25f)
    }

    @Test
    fun goingDownFromAWindowReachesTheDock() {
        val layout = row(1)
        val rect = layout.rect(1)
        val (x, y) = layout.transport(1, rect.centerX + 100f, rect.bottom + 3f)
        val dock = layout.rect(0)
        assertTrue(dock.contains(x, y))
        assertEquals(100f, x - dock.centerX, 30f)
        val (backX, backY) = layout.transport(0, dock.centerX - 50f, dock.top - 3f)
        assertTrue(layout.rect(1).contains(backX, backY))
    }

    @Test
    fun theDockStaysBeforeTheViewerWhenTheSpaceIsTurned() {
        val yaws = SpaceArranger.row(List(3) { SpaceArranger.angle(1440.0, focal) }, GAP)
        val layout = row(3, front = yaws[2])
        assertEquals(0.0, layout.relativeYaw(0), 1e-9)
        assertEquals(0.0, layout.relativeYaw(3), 1e-9)
        val rect = layout.rect(3)
        val (x, y) = layout.transport(3, rect.centerX.toFloat(), rect.bottom + 2f)
        assertTrue(layout.rect(0).contains(x, y))
    }

    @Test
    fun whereNothingLiesTheCursorStopsAtTheEdge() {
        val layout = row(1)
        val rect = layout.rect(1)
        val (x, y) = layout.transport(1, rect.left - 30f, rect.top + 50f)
        assertEquals(rect.left.toFloat(), x, 0f)
        assertEquals(rect.top + 50f, y, 0f)
    }

    @Test
    fun hiddenPlanesAreNotEntered() {
        val planes = listOf(
            SpacePlane(1, window, 0.0, 0.0),
            SpacePlane(2, window, 0.7, 0.0, reachable = false),
        )
        val layout = SpaceLayout(planes, focal, view, 0.0)
        val rect = layout.rect(0)
        val (x, _) = layout.transport(0, rect.right + 10f, rect.top + 50f)
        assertEquals(rect.right - 1f, x, 0f)
        assertEquals(0, layout.nearest(layout.rect(1).centerX.toFloat(), layout.rect(1).centerY.toFloat()))
        assertEquals(-1, layout.screenAt(layout.rect(1).centerX.toFloat(), layout.rect(1).centerY.toFloat()))
    }

    @Test
    fun theOverviewFitsEveryWindowIntoTheView() {
        for (count in 1..8) {
            val places = SpaceArranger.overview(List(count) { window }, 1800.0, 860.0, focal)
            assertEquals(count, places.size)
            val halfX = atan(900.0 / focal)
            for ((i, place) in places.withIndex()) {
                assertTrue(place.scale in 0.1..0.8)
                val half = window.width * place.scale / 2 / focal
                assertTrue("$count: window $i leaves the view", abs(place.yaw) + atan(half) <= halfX + 0.01)
            }
            // None lies over another.
            for (a in places.indices) for (b in 0 until a) {
                val dx = abs(places[a].yaw - places[b].yaw)
                val dy = abs(places[a].pitch - places[b].pitch)
                val w = window.width * places[a].scale / focal
                val h = window.height * places[a].scale / focal
                assertTrue(dx > w * 0.98 || dy > h * 0.98)
            }
        }
    }

    @Test
    fun lookingAtAWindowTurnsTheSpaceNoMoreThanNeeded() {
        // In view already: nothing moves.
        assertEquals(0.0, SpaceArranger.turnToShow(0.05, 0.1, 0.35), 1e-9)
        // Sticking out on the right by 0.1: turned by that much.
        assertEquals(0.1, SpaceArranger.turnToShow(0.35, 0.1, 0.35), 1e-9)
        assertEquals(-0.1, SpaceArranger.turnToShow(-0.35, 0.1, 0.35), 1e-9)
        // Wider than the view: its middle comes to the middle.
        assertEquals(0.5, SpaceArranger.turnToShow(0.5, 0.6, 0.35), 1e-9)
    }

    @Test
    fun aSpringArrivesWithoutOvershooting() {
        val spring = Spring(0.0)
        var highest = 0.0
        repeat(120) {
            spring.step(1.0, 1.0 / 120, 0.35)
            highest = maxOf(highest, spring.value)
        }
        assertEquals(1.0, spring.value, 1e-3)
        assertTrue(highest <= 1.0 + 1e-9)
        // The same however long the frames are.
        val coarse = Spring(0.0)
        repeat(12) { coarse.step(1.0, 1.0 / 60, 0.35) }
        val fine = Spring(0.0)
        repeat(48) { fine.step(1.0, 1.0 / 240, 0.35) }
        assertEquals(fine.value, coarse.value, 1e-9)
    }

    private companion object {
        val GAP = Math.toRadians(2.0)
    }

    @Test
    fun `a point of one plane is found again on another in the same direction`() {
        val layout = SpaceLayout(
            listOf(
                SpacePlane(1, Size(1600, 900), -0.4, 0.05),
                SpacePlane(2, Size(900, 700), 0.35, -0.02, scale = 1.3),
                SpacePlane(3, Size(700, 100), 0.1, -0.17, hold = Hold.SHELL),
            ),
            2595.0, Size(1920, 1080), 0.1,
        )
        layout.shellYaw = 0.2
        for (from in 0 until 3) for (to in 0 until 3) {
            val rect = layout.rect(from)
            val x = rect.left + rect.width * 0.8f
            val y = rect.top + rect.height * 0.3f
            val seen = layout.heading(from, x, y)
            val (u, v) = requireNotNull(layout.pointAt(to, seen))
            val back = layout.heading(to, u, v)
            assertEquals(seen.around, back.around, 1e-5)
            assertEquals(seen.rise, back.rise, 1e-5)
            if (from == to) {
                assertEquals(x, u, 0.05f)
                assertEquals(y, v, 0.05f)
            }
        }
        // The middle of a window is seen in the direction it was put.
        val middle = layout.rect(0)
        assertEquals(-0.5, layout.heading(0, (middle.left + middle.right) / 2f, (middle.top + middle.bottom) / 2f).around, 1e-6)
        assertTrue(layout.covers(0, layout.heading(0, middle.left + 5f, middle.top + 5f)))
        assertFalse(layout.covers(1, layout.heading(0, middle.left + 5f, middle.top + 5f)))
    }
}
