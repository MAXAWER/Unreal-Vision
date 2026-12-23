package com.unrealvision.core.desk

import com.unrealvision.core.Size
import com.unrealvision.core.layout.Heading
import com.unrealvision.core.tracking.ScreenProjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DeskPointerTest {
    private val focal = ScreenProjection.focalLength(1920, 1080, 46f)
    private val desk = Desk<DeskWindow>().also {
        it.metrics = DeskMetrics(Size(1920, 1080), focal)
        it.shell = ShellState(home = false)
        it.layOut()
    }
    private val pointer = DeskPointer(desk)
    private var keys = 1

    private fun open(look: Double = 0.0) = DeskWindow(keys++).also { desk.open(it, look) }

    private fun putOn(window: DeskWindow, shareX: Float = 0.5f, shareY: Float = 0.5f) {
        val b = window.bounds
        pointer.put(b.left + b.width * shareX, b.top + b.height * shareY)
        assertEquals(window.slot, pointer.plane)
    }

    /** Pushes it on in small steps and returns what it was over on the way. */
    private fun push(dx: Float, dy: Float, steps: Int): List<Int> {
        val met = ArrayList<Int>()
        repeat(steps) {
            pointer.push(pointer.x + dx, pointer.y + dy)
            if (met.lastOrNull() != pointer.key) met += pointer.key
        }
        return met
    }

    @Test
    fun `it goes from window to window and down to the dock`() {
        val middle = open()
        val right = open()
        putOn(middle)
        assertEquals(listOf(middle, right).map { Desk.WINDOWS + it.key }, push(25f, 0f, 60))
        putOn(middle)
        assertEquals(listOf(Desk.WINDOWS + middle.key, Desk.DOCK), push(0f, 20f, 60))
        assertTrue("it stays there", pointer.over)
    }

    @Test
    fun `where there is nothing further it stays at the edge`() {
        val only = open()
        putOn(only)
        push(-40f, 0f, 100)
        assertEquals(Desk.WINDOWS + only.key, pointer.key)
        assertEquals(only.bounds.left.toFloat(), pointer.x, 0.5f)
    }

    @Test
    fun `it goes onto a window that lies across its way`() {
        val behind = open()
        val front = open()
        desk.setSize(front, 600, 400)
        front.yaw = 0.25
        front.pitch = 0.0
        desk.layOut()
        putOn(behind, 0.3f)
        assertEquals(listOf(behind, front).map { Desk.WINDOWS + it.key }, push(12f, 0f, 70))
        val heading = pointer.heading
        pointer.push(pointer.x + 1f, pointer.y)
        assertTrue("no jump at the edge", abs(pointer.heading.around - heading.around) < 0.01)
    }

    @Test
    fun `closing the window under it leaves it hanging where it was`() {
        val left = open()
        val right = open()
        putOn(right, 0.9f, 0.1f)
        val aim = pointer.heading
        val before = desk.layout
        desk.remove(right)
        pointer.follow(before)
        assertFalse(pointer.over)
        assertEquals(-1, pointer.key)
        assertEquals(aim.around, pointer.heading.around, 1e-3)
        assertEquals(aim.rise, pointer.heading.rise, 1e-3)
        // From there it is free to go back to what is left, by the straight way.
        assertEquals(listOf(-1, Desk.WINDOWS + left.key), push(-20f, 0f, 80))
        assertTrue(pointer.heading.rise > 0.05)
    }

    @Test
    fun `in the air it is not pushed out of sight of everything`() {
        open()
        val right = open()
        putOn(right)
        val before = desk.layout
        desk.remove(right)
        pointer.follow(before)
        push(40f, 0f, 200)
        assertTrue("${Math.toDegrees(pointer.heading.around)}", pointer.heading.around < Math.toRadians(45.0))
    }

    @Test
    fun `a window that grows under it or comes in front of it is met there`() {
        val window = open()
        desk.setSize(window, 800, 500)
        putOn(window, 0.8f, 0.3f)
        val aim = pointer.heading
        var before = desk.layout
        desk.toggleFill(window)
        pointer.follow(before)
        assertEquals(Desk.WINDOWS + window.key, pointer.key)
        assertEquals(aim.around, pointer.heading.around, 1e-3)
        before = desk.layout
        val other = open()
        other.yaw = 0.0
        desk.layOut()
        pointer.follow(before)
        assertEquals(Desk.WINDOWS + other.key, pointer.key)
        assertEquals(aim.around, pointer.heading.around, 1e-3)
    }

    @Test
    fun `turning the space takes it along, and the dock keeps it`() {
        val window = open()
        open()
        putOn(window, 0.25f, 0.75f)
        val share = (pointer.x - window.bounds.left) / window.bounds.width
        var before = desk.layout
        desk.frontYaw = 0.4
        desk.layOut()
        pointer.follow(before)
        assertEquals(Desk.WINDOWS + window.key, pointer.key)
        assertEquals(share, (pointer.x - window.bounds.left) / window.bounds.width, 1e-3f)

        val dock = desk.layout.rect(desk.layout.indexOf(Desk.DOCK))
        pointer.put(dock.left + 40f, dock.top + 30f)
        before = desk.layout
        desk.frontYaw = 0.0
        desk.layOut()
        pointer.follow(before)
        assertEquals(Desk.DOCK, pointer.key)
        assertEquals(40f, pointer.x - desk.layout.rect(pointer.plane).left, 0.5f)
    }

    @Test
    fun `what is pressed keeps it, over its edges and through a new layout`() {
        val window = open()
        val other = open()
        putOn(window, 0.95f)
        repeat(20) { pointer.push(pointer.x + 30f, pointer.y, pressed = true) }
        assertEquals(window.slot, pointer.plane)
        assertTrue("beyond its edge", pointer.x > window.bounds.right)
        val beyond = pointer.x - window.bounds.left
        val before = desk.layout
        open(look = -1.5)
        pointer.follow(before, pressed = true)
        assertEquals(window.slot, pointer.plane)
        assertEquals(beyond, pointer.x - window.bounds.left, 0.5f)
        // Let go, it is where it points: on the neighbour by now.
        pointer.push(pointer.x, pointer.y)
        assertEquals(Desk.WINDOWS + other.key, pointer.key)
    }

    @Test
    fun `on a screen it moves between windows without leaving the plane`() {
        desk.apply(DeskPreset.TWO)
        val (left, right) = desk.screens.sortedBy { it.yaw }
        val a = open(left.yaw)
        desk.setZone(a, Zone.LEFT)
        val b = open(left.yaw)
        putOn(a)
        assertEquals(desk.planeOf(left), pointer.plane)
        assertEquals(listOf(Desk.SCREENS + left.id, Desk.SCREENS + right.id), push(20f, 0f, 90))
        assertEquals(b.slot, desk.planeOf(left))
    }

    @Test
    fun `a pinned window goes with the view and is on top`() {
        val window = open()
        val pinned = open()
        desk.pin(pinned, true)
        assertTrue(pinned.pinned)
        // In the upper right corner, wholly in view and clear of the middle.
        val area = desk.layout.rect(pinned.slot)
        val corner = desk.layout.heading(pinned.slot, area.right.toFloat(), area.top.toFloat())
        assertTrue(corner.around < Math.atan(960 / focal) && corner.rise < 540 / focal)
        val aim = pinned.bounds.let { desk.layout.heading(pinned.slot, (it.left + it.right) / 2f, (it.top + it.bottom) / 2f) }
        assertTrue(aim.around > 0.15 && aim.rise > 0.08)
        desk.focus(window)
        assertEquals("above the window in use", pinned.slot, desk.planeUnder(aim))
        desk.lookAt(0.6, 0.1)
        assertEquals("what was behind it", window.slot, desk.planeUnder(aim))
        assertEquals(pinned.slot, desk.planeUnder(Heading(aim.around + 0.6, aim.rise + 0.12)))
        desk.pin(pinned, false)
        assertEquals(1.0, pinned.zoom, 0.0)
        assertEquals(null, pinned.pitch)
    }

    @Test
    fun `a pinned window is as large and as near the edge at every size of the others`() {
        val pinned = open()
        desk.pin(pinned, true)
        fun seen() = desk.layout.rect(pinned.slot).let { Pair(desk.layout.heading(pinned.slot, it.left.toFloat(), it.top.toFloat()), desk.layout.heading(pinned.slot, it.right.toFloat(), it.bottom.toFloat())) }
        val before = seen()
        for (size in listOf(2.0, 0.5, 1.3)) {
            desk.metrics = desk.metrics.copy(seen = size)
            desk.layOut()
            assertEquals(before.first.around, seen().first.around, 1e-6)
            assertEquals(before.second.around, seen().second.around, 1e-6)
            assertEquals(before.first.rise, seen().first.rise, 1e-6)
        }
    }

    @Test
    fun `a pinned window put onto a screen is one of its windows, not above them for ever`() {
        val pinned = open()
        desk.setSize(pinned, 1000, 600, 1.2)
        desk.pin(pinned, true)
        desk.addScreen(look = 1.0)
        desk.toNextScreen(pinned)
        assertFalse(pinned.pinned)
        val screen = desk.screens.single()
        val next = open(look = screen.yaw)
        assertEquals(screen.id, next.screen)
        val middle = next.bounds.let { desk.windowAt(it.centerX.toFloat(), it.centerY.toFloat()) }
        assertEquals(next.key, middle?.key)
        desk.toSpace(pinned)
        assertEquals("as large as before it was pinned", 1.2, pinned.zoom, 0.0)
    }

    @Test
    fun `a pinned window is moved about the view with the keyboard and the pointer`() {
        desk.metrics = desk.metrics.copy(seen = 1.4)
        val pinned = open()
        desk.pin(pinned, true)
        desk.send(pinned, Direction.LEFT)
        assertEquals(0.0, pinned.yaw, 1e-9)
        desk.send(pinned, Direction.LEFT)
        assertTrue(pinned.yaw < -0.15)
        desk.send(pinned, Direction.DOWN)
        desk.send(pinned, Direction.DOWN)
        assertTrue(requireNotNull(pinned.pitch) < -0.08)
        desk.lookAt(-0.5, 0.05)
        desk.aim(pinned, Heading(-0.5 + 0.1, 0.05), 100f, 100f)
        desk.layOut()
        val held = desk.layout.rect(pinned.slot).let { desk.layout.heading(pinned.slot, it.left + 100f, it.top + 100f) }
        assertEquals(-0.4, held.around, 1e-3)
        assertEquals(0.05, held.rise, 1e-3)
        // Looking far down it still goes exactly with the pointer.
        desk.lookAt(0.3, -0.7)
        desk.aim(pinned, Heading(0.38, -0.8), 200f, 50f)
        desk.layOut()
        val low = desk.layout.rect(pinned.slot).let { desk.layout.heading(pinned.slot, it.left + 200f, it.top + 50f) }
        assertEquals(0.38, low.around, 1e-3)
        assertEquals(-0.8, low.rise, 1e-3)
        // However far it is carried, it does not leave the view.
        desk.aim(pinned, Heading(0.9, 0.9), 0f, 0f)
        desk.layOut()
        assertTrue(abs(pinned.yaw) < Math.atan(960 / focal))
    }
}
