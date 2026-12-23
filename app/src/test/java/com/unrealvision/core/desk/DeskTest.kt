package com.unrealvision.core.desk

import com.unrealvision.core.Size
import com.unrealvision.core.layout.Heading
import com.unrealvision.core.tracking.ScreenProjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class DeskTest {
    private val view = Size(1920, 1080)
    private val focal = ScreenProjection.focalLength(1920, 1080, 46f)
    private var keys = 1

    private fun desk(seen: Double = 1.0) = Desk<DeskWindow>().also {
        it.metrics = DeskMetrics(view, focal, seen)
        it.shell = ShellState(home = false)
        it.layOut()
    }

    private fun Desk<DeskWindow>.open(look: Double = 0.0): DeskWindow = DeskWindow(keys++).also { open(it, look) }

    /** Everything that stands free, as its angles are seen: none may cover another. */
    private fun assertNothingHidden(desk: Desk<DeskWindow>) {
        val all = desk.taken(null)
        for ((i, a) in all.withIndex()) for (b in all.drop(i + 1)) {
            val aside = abs(a.yaw - b.yaw) - a.halfWidth - b.halfWidth
            val above = abs(a.pitch - b.pitch) - a.halfHeight - b.halfHeight
            assertTrue("$a\n$b", aside > -1e-6 || above > -1e-6)
        }
    }

    private fun Desk<DeskWindow>.middle(window: DeskWindow): Heading =
        window.bounds.let { layout.heading(window.slot, (it.left + it.right) / 2f, (it.top + it.bottom) / 2f) }

    // ------------------------------------------------------------ opening

    @Test
    fun `the first window stands straight ahead and the next ones beside it`() {
        val desk = desk()
        val first = desk.open()
        assertEquals(0.0, first.yaw, 1e-9)
        assertNull("at eye level", first.pitch)
        val second = desk.open()
        assertTrue(second.yaw > 0.4)
        val third = desk.open()
        assertTrue(third.yaw < -0.4)
        assertNothingHidden(desk)
        assertSame(third, desk.focused)
        assertEquals(listOf(third, first, second), desk.row)
    }

    @Test
    fun `eight windows find room without covering each other or going behind the back`() {
        val desk = desk()
        repeat(8) { desk.open() }
        assertNothingHidden(desk)
        assertTrue(desk.windows.all { abs(it.yaw) <= Desk.MAX_YAW })
    }

    @Test
    fun `on an empty screen a window fills it, and beside a half the other half`() {
        val desk = desk()
        desk.apply(DeskPreset.ONE)
        val first = desk.open()
        assertEquals(1, first.screen)
        assertEquals(Zone.FULL, first.zone)
        val second = desk.open()
        assertEquals("over the first", Zone.FULL, second.zone)
        desk.setZone(second, Zone.LEFT)
        assertEquals("the one below makes room", Zone.RIGHT, first.zone)
        desk.remove(first)
        val third = desk.open()
        assertEquals(Zone.RIGHT, third.zone)
    }

    @Test
    fun `an app made for a phone held upright opens tall, beside other windows and on a screen`() {
        val desk = desk()
        desk.open()
        val tall = DeskWindow(keys++).also { it.upright = true }
        desk.open(tall)
        assertTrue(tall.height > tall.width * 3 / 2)
        assertNothingHidden(desk)

        val screened = desk().also { it.apply(DeskPreset.ONE) }
        val alone = DeskWindow(keys++).also { it.upright = true }
        screened.open(alone)
        assertNull("it does not fill the screen", alone.zone)
        val frame = screened.frameOnScreen(alone)!!
        assertTrue(frame.height > frame.width)
        assertTrue(frame.top >= 0 && frame.bottom <= screened.screens.first().height)
    }

    @Test
    fun `a window opens on the screen that is looked at, and in space where there is none`() {
        val desk = desk()
        desk.apply(DeskPreset.THREE)
        val right = desk.screens.maxBy { it.yaw }
        assertEquals(right.id, desk.open(look = right.yaw).screen)
        val away = desk.open(look = 2.3)
        assertEquals(0, away.screen)
        assertEquals(2.3, away.yaw, 0.3)
        assertNothingHidden(desk)
    }

    // ------------------------------------------------------------ screens

    @Test
    fun `windows that stood free go onto the first screens there are`() {
        val desk = desk()
        val a = desk.open()
        val b = desk.open()
        val c = desk.open()
        desk.focus(b)
        desk.apply(DeskPreset.TWO)
        assertTrue(listOf(a, b, c).all { it.screen != 0 && it.zone == Zone.FULL })
        assertEquals("spread over both", 2, desk.windows.map { it.screen }.toSet().size)
        assertSame(b, desk.focused)
        assertSame("in front on its screen", b, desk.on(b.screen).last())
    }

    @Test
    fun `changing the number of screens loses no window`() {
        val desk = desk()
        desk.apply(DeskPreset.THREE)
        for (screen in desk.screens) desk.open(look = screen.yaw)
        val before = desk.windows.toList()
        desk.apply(DeskPreset.ONE)
        assertEquals(before.toSet(), desk.windows.toSet())
        assertTrue(desk.windows.all { it.screen == desk.screens.single().id })
        desk.apply(DeskPreset.FREE)
        assertTrue(desk.windows.all { it.screen == 0 })
        assertNothingHidden(desk)
    }

    @Test
    fun `without its screen a window goes to the nearest one, and the last stays where it stood`() {
        val desk = desk()
        desk.apply(DeskPreset.THREE)
        val (left, middle, right) = desk.screens.sortedBy { it.yaw }
        val window = desk.open(look = right.yaw)
        desk.setZone(window, Zone.LEFT)
        desk.removeScreen(right.id)
        assertEquals(middle.id, window.screen)
        assertEquals("the same part of it", Zone.LEFT, window.zone)
        desk.removeScreen(left.id)
        desk.removeScreen(middle.id)
        assertEquals(0, window.screen)
        assertEquals(middle.yaw, window.yaw, 0.2)
    }

    @Test
    fun `screens are added where there is room, up to six`() {
        val desk = desk()
        repeat(DeskScreen.MAX) { assertNotNull(desk.addScreen(look = 0.1)) }
        assertNull(desk.addScreen())
        assertEquals(DeskScreen.MAX, desk.screens.map { it.id }.toSet().size)
        assertNothingHidden(desk)
    }

    @Test
    fun `a loose window is where it was once its screen is large again`() {
        val desk = desk()
        desk.apply(DeskPreset.ONE)
        val screen = desk.screens.single()
        val window = desk.open()
        desk.loosen(window)
        desk.putOnScreen(window, screen.id, null, x = 900f, y = 400f)
        val at = window.bounds
        desk.change(screen.resized(Size(900, 700)))
        assertTrue(desk.screenRect(desk.screens.single()).let { window.bounds.left >= it.left && window.bounds.right <= it.right && window.bounds.bottom <= it.bottom })
        desk.change(screen)
        assertEquals(at, window.bounds)
    }

    @Test
    fun `loose windows stay where they are when one of them goes`() {
        val desk = desk()
        desk.apply(DeskPreset.ONE)
        val tall = List(3) { DeskWindow(keys++).also { it.upright = true; desk.open(it) } }
        val places = tall.map { it.bounds }
        assertEquals(3, places.toSet().size)
        desk.remove(tall[0])
        assertEquals(places.drop(1), tall.drop(1).map { it.bounds })
    }

    @Test
    fun `parts of a screen meet with a gap and stay inside it`() {
        val desk = desk()
        desk.apply(DeskPreset.ONE)
        val a = desk.open()
        val b = desk.open()
        desk.setZone(b, Zone.LEFT_TWO_THIRDS)
        val area = desk.screenRect(desk.screens.single())
        assertEquals(area.left, b.bounds.left)
        assertEquals(area.right, a.bounds.right)
        assertEquals(desk.metrics.zoneGap, a.bounds.left - b.bounds.right)
        assertEquals(area.height, a.bounds.height)
        desk.moveDivider(b, Direction.RIGHT, 0.5f)
        assertEquals(a.bounds.width.toDouble(), b.bounds.width.toDouble(), 4.0)
    }

    // ------------------------------------------------------------ filling, putting away

    @Test
    fun `filling the view fills it at every size, and going back restores everything`() {
        for (seen in listOf(0.7, 1.0, 1.6)) {
            val desk = desk(seen)
            val window = desk.open()
            desk.setSize(window, 1000, 700, 1.2)
            window.pitch = 0.1
            desk.toggleFill(window)
            val scale = desk.layout.planes[window.slot].scale
            assertEquals(view.width.toDouble(), window.width * scale, 1.0)
            assertEquals(view.height.toDouble(), window.height * scale, 1.0)
            desk.toggleFill(window)
            assertEquals(1000, window.width)
            assertEquals(1.2, window.zoom, 0.0)
            assertEquals(0.1, window.pitch!!, 0.0)
        }
    }

    @Test
    fun `a full window on a screen goes back to the part it had`() {
        val desk = desk()
        desk.apply(DeskPreset.ONE)
        val window = desk.open()
        desk.setZone(window, Zone.TOP_RIGHT)
        desk.toggleFill(window)
        assertEquals(Zone.FULL, window.zone)
        desk.toggleFill(window)
        assertEquals(Zone.TOP_RIGHT, window.zone)
    }

    @Test
    fun `the window below on the same screen is next, not one from elsewhere`() {
        val desk = desk()
        desk.apply(DeskPreset.TWO)
        val (left, right) = desk.screens.sortedBy { it.yaw }
        val below = desk.open(look = left.yaw)
        val top = desk.open(look = left.yaw)
        val other = desk.open(look = right.yaw)
        desk.focus(top)
        desk.focus(other)
        desk.focus(top)
        desk.setMinimized(top, true)
        assertSame(below, desk.focused)
        assertEquals(-1, top.slot)
        desk.setMinimized(top, false)
        assertSame(top, desk.focused)
        assertEquals(left.id, top.screen)
        desk.remove(top)
        assertSame(below, desk.focused)
    }

    @Test
    fun `a window taken out of the dock after its screen went stands on its own`() {
        val desk = desk()
        desk.apply(DeskPreset.ONE)
        val window = desk.open()
        desk.setMinimized(window, true)
        desk.apply(DeskPreset.FREE)
        desk.setMinimized(window, false)
        assertEquals(0, window.screen)
        assertTrue(window.slot >= 0)
    }

    @Test
    fun `all windows are shown at once, the ones put away as well`() {
        val desk = desk()
        desk.apply(DeskPreset.TWO)
        repeat(5) { desk.open(look = if (it % 2 == 0) 0.3 else -0.3) }
        desk.open(look = 2.0)
        desk.setMinimized(desk.windows.first(), true)
        desk.shell = desk.shell.copy(overview = true)
        desk.layOut()
        assertEquals(6, desk.windows.map { it.slot }.toSet().size)
        for (window in desk.windows) {
            assertTrue(window.slot >= 0)
            assertEquals(desk.layout.rect(window.slot), window.bounds)
            assertTrue(desk.contentRect(window).height > 0)
        }
        desk.shell = desk.shell.copy(overview = false)
        desk.layOut()
        assertEquals(5, desk.windows.count { it.slot >= 0 })
    }

    // ------------------------------------------------------------ the pointer

    @Test
    fun `the pointer is on what is seen uppermost`() {
        val desk = desk(seen = 1.6)
        val window = desk.open()
        val dock = desk.layout.indexOf(Desk.DOCK)
        val rect = desk.layout.rect(dock)
        val onDock = desk.layout.heading(dock, rect.left + 30f, rect.top + 20f)
        assertTrue("the window reaches behind the dock", desk.layout.covers(window.slot, onDock))
        assertEquals(dock, desk.planeUnder(onDock))
        assertEquals(window.slot, desk.planeUnder(Heading(0.0, 0.05)))
        assertEquals(-1, desk.planeUnder(Heading(2.0, 0.0)))
    }

    @Test
    fun `a free window before a screen takes the pointer, until the screen's own is on top`() {
        val desk = desk()
        desk.apply(DeskPreset.ONE)
        val behind = desk.open()
        val free = desk.open(look = 2.0)
        free.yaw = 0.0
        desk.setSize(free, 700, 500)
        val ahead = desk.middle(free)
        assertEquals(free.slot, desk.planeUnder(ahead))
        desk.focus(behind)
        desk.layOut()
        assertEquals(behind.slot, desk.planeUnder(ahead))
    }

    @Test
    fun `a window taken off its screen stays under the pointer`() {
        val desk = desk()
        desk.apply(DeskPreset.TWO)
        val screen = desk.screens[1]
        val window = desk.open(look = screen.yaw)
        val x = window.bounds.left + window.bounds.width * 0.7f
        val y = window.bounds.top + 20f
        val held = desk.layout.heading(window.slot, x, y)
        val (nx, ny) = desk.lift(window, x, y)
        assertTrue(window.lifted && window.screen == 0)
        assertTrue(window.bounds.contains(nx, ny))
        assertTrue("smaller than its screen", window.width < screen.width)
        val now = desk.layout.heading(window.slot, nx, ny)
        assertEquals(held.around, now.around, 1e-4)
        assertEquals(held.rise, now.rise, 1e-4)
        // Pointed at the other screen's right edge it is meant for that half.
        val other = desk.screens[0]
        val area = desk.screenRect(other)
        val there = desk.layout.heading(desk.planeOf(other), area.right - 5f, area.top + area.height / 2f)
        val target = requireNotNull(desk.targetAt(there))
        assertEquals(other.id, target.screen.id)
        assertEquals(Zone.RIGHT, target.zone)
        desk.putOnScreen(window, target.screen.id, target.zone)
        assertEquals(Zone.RIGHT, window.zone)
        assertFalse(window.lifted)
    }

    @Test
    fun `let go in free space the picture stays where it was seen`() {
        val desk = desk()
        desk.apply(DeskPreset.ONE)
        val window = desk.open()
        desk.lift(window, window.bounds.left + 300f, window.bounds.top + 20f)
        desk.aim(window, Heading(1.2, 0.05), 300f, 20f)
        desk.layOut()
        val before = desk.contentRect(window).let { desk.layout.heading(window.slot, it.left + it.width / 2f, it.top + it.height / 2f) }
        desk.land(window)
        val after = desk.contentRect(window).let { desk.layout.heading(window.slot, it.left + it.width / 2f, it.top + it.height / 2f) }
        assertEquals(before.around, after.around, 1e-4)
        assertEquals(before.rise, after.rise, 2e-3)
        assertFalse(window.titled)
    }

    @Test
    fun `dropped loose it lies with the held point where the pointer is`() {
        val desk = desk()
        desk.apply(DeskPreset.ONE)
        val screen = desk.screens.single()
        val window = desk.open(look = 2.5)
        desk.setSize(window, 640, 480)
        desk.putOnScreen(window, screen.id, null, x = 800f, y = 300f, grabX = 100f, grabY = 20f)
        val area = desk.screenRect(screen)
        assertEquals(area.left + 700, window.bounds.left)
        assertEquals(area.top + 280, window.bounds.top)
        assertEquals(Size(640, 480), desk.contentSize(window))
    }

    @Test
    fun `what is carried close to a neighbour is pulled straight beside it`() {
        val desk = desk()
        val first = desk.open()
        val second = desk.open()
        val away = second.yaw
        val half = Placing.angle(second.width.toDouble(), focal) / 2
        val (yaw, pitch) = desk.magnet(away + 0.012, 0.01, half, 0.17, except = second)
        assertEquals(away, yaw, 1e-3)
        assertEquals(0.0, pitch, 0.0)
        val (far, high) = desk.magnet(away + 0.2, 0.2, half, 0.17, except = second)
        assertEquals(away + 0.2, far, 0.0)
        assertEquals(0.2, high, 0.0)
        assertEquals(0.0, first.yaw, 0.0)
    }

    // ------------------------------------------------------------ keyboard, tidying, size

    @Test
    fun `the arrow keys take a window through its screen and on to the next`() {
        val desk = desk()
        desk.apply(DeskPreset.TWO)
        val (left, right) = desk.screens.sortedBy { it.yaw }
        val window = desk.open(look = left.yaw)
        desk.send(window, Direction.RIGHT)
        assertEquals(Zone.RIGHT, window.zone)
        desk.send(window, Direction.RIGHT)
        assertEquals(right.id, window.screen)
        assertEquals(Zone.LEFT, window.zone)
        desk.send(window, Direction.UP)
        assertEquals(Zone.TOP_LEFT, window.zone)
        desk.send(window, Direction.UP)
        assertEquals(Zone.FULL, window.zone)
        desk.send(window, Direction.DOWN)
        assertNull(window.zone)
        desk.send(window, Direction.DOWN)
        assertTrue(window.minimized)
    }

    @Test
    fun `free windows change places and step onto a screen`() {
        val desk = desk()
        val a = desk.open()
        val b = desk.open()
        val places = a.yaw to b.yaw
        desk.send(a, Direction.RIGHT)
        assertEquals(places.second to places.first, a.yaw to b.yaw)
        desk.addScreen(look = -1.0)
        desk.send(b, Direction.LEFT)
        assertEquals(desk.screens.single().id, b.screen)
    }

    @Test
    fun `everything grows and shrinks without covering each other`() {
        val desk = desk()
        desk.apply(DeskPreset.TWO)
        desk.open(look = 1.2)
        desk.open(look = -1.2)
        assertNothingHidden(desk)
        for (seen in listOf(1.25, 0.75, 1.0)) {
            desk.metrics = desk.metrics.copy(seen = seen)
            desk.layOut()
            assertNothingHidden(desk)
        }
    }

    @Test
    fun `tidying keeps rows of screens and puts the rest beside them`() {
        val desk = desk()
        desk.apply(DeskPreset.FOUR)
        desk.open(look = 2.0)
        desk.open(look = -2.0)
        for (window in desk.windows) window.pitch = 0.4
        val (a, b) = desk.screens
        desk.change(a.copy(yaw = a.yaw - 0.4))
        desk.change(b.copy(yaw = b.yaw + 0.5))
        desk.tidy()
        assertNothingHidden(desk)
        assertEquals("two rows still", 2, desk.screens.map { Math.round(it.pitch * 100) }.toSet().size)
        assertEquals(DeskPreset.FOUR, desk.preset)
        assertTrue(desk.windows.all { it.screen == 0 && it.pitch == null })
    }

    @Test
    fun `tidying does not turn to a window that was put away`() {
        val desk = desk()
        val full = desk.open()
        val used = desk.open()
        desk.toggleFill(full)
        desk.setMinimized(full, true)
        assertSame(used, desk.focused)
        desk.tidy()
        assertSame(used, desk.focused)
        assertFalse(full.fills)
        assertEquals(1392, full.width)
    }

    @Test
    fun `a window that is always in view is not the one put away for want of use`() {
        val desk = desk()
        val pinned = desk.open()
        desk.pin(pinned, true)
        val idle = desk.open()
        desk.open()
        assertSame(idle, desk.idlest())
    }

    @Test
    fun `a window that was put away is not in use, whatever is done to it`() {
        val desk = desk()
        desk.apply(DeskPreset.ONE)
        val away = desk.open()
        val used = desk.open()
        desk.setMinimized(away, true)
        desk.toggleFill(away)
        desk.setZone(away, Zone.LEFT)
        desk.pin(away, true)
        assertTrue(away.minimized)
        assertSame(used, desk.focused)
    }

    @Test
    fun `one that fills the view shrinks under the pointer when it is taken`() {
        for (seen in listOf(0.5, 1.0, 2.0)) {
            val desk = desk()
            desk.metrics = desk.metrics.copy(seen = seen)
            val window = desk.open()
            desk.toggleFill(window)
            val x = window.bounds.left + 300f
            val y = window.bounds.bottom - 20f
            val held = desk.layout.heading(window.slot, x, y)
            val (nextX, nextY) = desk.lift(window, x, y)
            assertFalse(window.fills)
            assertEquals(1392, window.width)
            assertEquals("still held by its bar", window.bounds.bottom - 20f, nextY, 0.5f)
            val now = desk.layout.heading(window.slot, nextX, nextY)
            assertEquals(held.around, now.around, 1e-3)
            assertEquals(held.rise, now.rise, 1e-3)
        }
    }

    @Test
    fun `room is found beside one that fills the view, however small things are seen`() {
        val desk = desk()
        desk.metrics = desk.metrics.copy(seen = 0.5)
        val full = desk.open()
        desk.toggleFill(full)
        val next = desk.open()
        assertTrue(abs(desk.layout.relativeYaw(full.slot) - desk.layout.relativeYaw(next.slot)) > desk.layout.halfWidth(full.slot) + desk.layout.halfWidth(next.slot))
    }

    @Test
    fun `a window brought to the top stays where it is on the canvas`() {
        val desk = desk()
        val windows = List(5) { desk.open() }
        val places = windows.map { it.bounds }
        for (window in windows) {
            desk.focus(window)
            desk.layOut()
            assertEquals(places, windows.map { it.bounds })
        }
    }

    @Test
    fun `alt tab goes back through the windows by last use`() {
        val desk = desk()
        val a = desk.open()
        val b = desk.open()
        val c = desk.open()
        desk.setMinimized(a, true)
        assertSame(c, desk.recent(0))
        assertSame(b, desk.recent(1))
        assertSame(a, desk.recent(2))
        assertSame(c, desk.recent(3))
        assertSame(a, desk.recent(-1))
        assertSame("the one used longest ago", b, desk.idlest())
    }

    // ------------------------------------------------------------ after a restart

    @Test
    fun `the desktop is the same after it was written down and read again`() {
        val desk = desk()
        desk.apply(DeskPreset.SIDES)
        for (screen in desk.screens) desk.open(look = screen.yaw)
        val half = desk.windows[1]
        desk.setZone(half, Zone.LEFT)
        val free = desk.open(look = 2.2)
        free.pitch = -0.1
        val full = desk.open(look = -2.2)
        desk.toggleFill(full)
        desk.setMinimized(desk.windows[0], true)
        desk.focus(half)
        desk.frontYaw = 0.25
        desk.layOut()

        val workspace = Workspace(desk.screens, desk.windows.map { desk.save(it, "app${it.key}/.Main", "t") }, desk.windows.indexOf(desk.focused), desk.frontYaw)
        val read = requireNotNull(Workspace.parse(workspace.format()))
        val again = desk()
        again.restore(read)
        for (saved in read.windows) again.place(DeskWindow(saved.packageName.removePrefix("app").toInt()), saved)
        again.windows.getOrNull(read.focused)?.let { again.focus(it) }
        again.layOut()

        assertEquals(desk.windows.map { it.key }, again.windows.map { it.key })
        assertEquals(desk.focused?.key, again.focused?.key)
        for ((a, b) in desk.windows.zip(again.windows)) {
            assertEquals("window ${a.key}", a.bounds, b.bounds)
            assertEquals(a.zone, b.zone)
            assertEquals(a.minimized, b.minimized)
            assertEquals(a.fills, b.fills)
            assertEquals(a.yaw, b.yaw, 1e-5)
        }
        val back = again.windows.first { it.key == full.key }
        again.toggleFill(back)
        assertEquals(1392, back.width)
    }

    @Test
    fun `a screen that grows pushes its neighbours aside and leaves the rest alone`() {
        val desk = desk()
        desk.apply(DeskPreset.FOUR)
        desk.frontYaw = 0.3
        val free = desk.open(look = 1.2)
        val corner = desk.screens.minBy { it.yaw - it.pitch }
        val gaps = desk.screens.sortedBy { it.yaw }.map { it.yaw }
        desk.resize(corner.copy(zoom = 1.3))
        val grown = desk.screen(corner.id)!!
        assertEquals(corner.yaw, grown.yaw, 1e-9)
        assertEquals(corner.pitch, grown.pitch, 1e-9)
        assertEquals("the view does not turn", 0.3, desk.frontYaw, 1e-9)
        assertNothingHidden(desk)
        assertTrue(free.yaw > 0)
        desk.resize(grown.copy(zoom = 1.0))
        desk.screens.sortedBy { it.yaw }.forEachIndexed { i, screen -> assertEquals(gaps[i], screen.yaw, 1e-9) }
    }

    @Test
    fun `screens change places with the one beside them, not with the one below`() {
        val desk = desk()
        desk.apply(DeskPreset.FOUR)
        val corner = desk.screens.minBy { it.yaw - it.pitch }
        assertNull(desk.neighbour(corner, -1))
        val beside = desk.neighbour(corner, 1)!!
        assertEquals(corner.pitch, beside.pitch, 1e-9)
        desk.swap(corner, beside)
        assertEquals(corner.yaw, desk.screen(beside.id)!!.yaw, 1e-9)
        assertEquals(beside.yaw, desk.screen(corner.id)!!.yaw, 1e-9)
        desk.apply(DeskPreset.SIDES)
        val narrow = desk.screens.minBy { it.yaw }
        desk.swap(narrow, desk.neighbour(narrow, 1)!!)
        assertNothingHidden(desk)
    }

    @Test
    fun `the pointer can go to a message only when there is something to press`() {
        val desk = desk()
        fun toast() = desk.layout.planes[desk.layout.indexOf(Desk.TOAST)]
        desk.shell = desk.shell.copy(toast = true)
        desk.layOut()
        assertTrue(toast().alpha > 0f && !toast().reachable)
        val high = toast().pitch
        desk.shell = desk.shell.copy(toastActs = true, toastLow = true)
        desk.layOut()
        assertTrue(toast().reachable)
        // Where it would cover what is pointed at it hangs above the dock instead.
        val dock = desk.layout.planes[desk.layout.indexOf(Desk.DOCK)]
        assertTrue(toast().pitch < 0 && toast().pitch < high && toast().pitch > dock.pitch)
        desk.shell = desk.shell.copy(toast = false)
        desk.layOut()
        assertFalse(toast().reachable)
    }

    @Test
    fun `a window that reaches down to the dock is in its way, one of the usual size is not`() {
        assertFalse(desk().dockInTheWay)
        assertFalse(desk().also { it.open() }.dockInTheWay)
        assertFalse(desk().also { it.apply(DeskPreset.THREE) }.dockInTheWay)
        assertTrue(desk(1.25).also { it.open() }.dockInTheWay)
        assertTrue(desk(1.25).also { it.apply(DeskPreset.THREE) }.dockInTheWay)
        val desk = desk()
        val window = desk.open()
        desk.toggleFill(window)
        assertTrue(desk.dockInTheWay)
        window.yaw = 1.0
        desk.layOut()
        assertFalse("far beside the dock", desk.dockInTheWay)
    }

    @Test
    fun `the dock is called at the lower edge, and stays until the pointer is above it`() {
        val desk = desk()
        val window = desk.open()
        fun at(y: Double, around: Double = 0.0) = desk.callsDock(desk.planeOf(window), Heading(around, -(y - view.height / 2.0) / focal))
        desk.shell = desk.shell.copy(dockHidden = true)
        assertFalse(at(view.height - 30.0))
        assertTrue(at(view.height - 10.0))
        desk.shell = desk.shell.copy(dockHidden = false)
        assertTrue(at(view.height - 30.0))
        assertFalse(at(view.height - 20.0 - desk.shell.dockSize.height - 5.0))
        assertFalse("behind the viewer there is no edge", at(view.height + 500.0, around = 2.0))
    }

    @Test
    fun `work in a lower row of screens does not call the dock`() {
        val desk = desk()
        desk.apply(DeskPreset.FOUR)
        assertTrue(desk.dockInTheWay)
        desk.shell = desk.shell.copy(dockHidden = true)
        val lower = desk.planeOf(desk.screens.minBy { it.pitch })
        val low = Heading(0.0, -(view.height / 2.0 + 50) / focal)
        assertFalse(desk.callsDock(lower, low))
        assertTrue("beside it, it does", desk.callsDock(desk.planeOf(desk.screens.maxBy { it.pitch }), low))
    }

    @Test
    fun `pinned windows each take a corner of their own`() {
        val desk = desk()
        val pinned = List(4) { desk.open().also { window -> desk.pin(window, true) } }
        assertEquals(4, pinned.map { (it.yaw > 0) to (it.pitch!! > 0) }.toSet().size)
        assertTrue("the first at the top right", pinned[0].yaw > 0 && pinned[0].pitch!! > 0)
        // The dock is before them, and may be wider than the room between two.
        val dock = desk.layout.indexOf(Desk.DOCK)
        val top = desk.layout.rect(dock).let { desk.layout.heading(dock, it.centerX.toFloat(), it.top.toFloat()).rise }
        for (window in pinned) assertTrue(desk.layout.heading(window.slot, window.bounds.centerX.toFloat(), window.bounds.bottom.toFloat()).rise > top)
    }
}
