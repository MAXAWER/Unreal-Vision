package com.unrealvision.preview

import com.unrealvision.ControlMode
import com.unrealvision.Prefs
import com.unrealvision.Stabilization
import com.unrealvision.core.desk.Desk
import com.unrealvision.core.desk.DeskPreset
import com.unrealvision.core.desk.Zone
import com.unrealvision.scene.GlassesScene
import com.unrealvision.session.VisionSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the hand does on the real scene, without a head to turn the view with. Unlike the pictures
 * these are checks, but they need the same Android runtime and are run the same way.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1920dp-h1080dp-land-mdpi")
class Handling : Stage() {
    private val desktop get() = VisionSession.desktop
    private val desk get() = VisionSession.windows.desk
    private val pointer get() = VisionSession.windows.pointer

    private fun desktop(name: String, screens: DeskPreset = DeskPreset.FREE, size: Float = 1f, run: (GlassesScene) -> Unit) =
        glasses("h-$name", listOf("notes", "youtube", "code"), screens = screens) {
            val prefs: Prefs = VisionSession.prefs
            prefs.stabilization = Stabilization.OFF
            prefs.windowSize = size
            idle(300)
            run(it)
        }

    /** Where the pointer is drawn, in the pixels of the glasses. */
    private val drawnAt: Pair<Float, Float>
        get() {
            val m = VisionSession.space.picture.middle[pointer.plane]
            val depth = m[6] * pointer.x + m[7] * pointer.y + m[8]
            return (m[0] * pointer.x + m[1] * pointer.y + m[2]) / depth to (m[3] * pointer.x + m[4] * pointer.y + m[5]) / depth
        }

    private fun move(times: Int, dx: Float, dy: Float) = repeat(times) {
        engine.moveBy(dx, dy)
        idle(16)
    }

    private fun assertInPicture(what: String) {
        idle(600)
        val (x, y) = drawnAt
        assertTrue("$what: $x $y", x in -1f..1921f && y in -1f..1081f)
    }

    /** Takes the window [id] by the bar below or above it. */
    private fun take(id: String, along: Float = 0.3f) {
        val b = window(id).bounds
        engine.placeAt(b.left + b.width * along, if (window(id).titled) b.top + 20f else b.bottom - 25f)
        idle(50)
        engine.primaryDown()
        assertTrue(desktop.holding)
    }

    @Test
    fun `the dock comes back below a window that fills the view`() = desktop("dock") {
        desktop.toggleFill(window("youtube"))
        idle(300)
        assertTrue(desk.shell.dockHidden)
        move(60, 0f, 15f)
        assertFalse("called at the lower edge", desk.shell.dockHidden)
        val steps = generateSequence { move(1, 0f, -5f); pointer.key }.take(60).toList()
        assertTrue("and in reach there", Desk.DOCK in steps)
        for (step in 0 until 60) if (pointer.key == Desk.DOCK) move(1, 0f, -10f)
        move(5, 0f, -10f)
        assertTrue("gone again above it", desk.shell.dockHidden)
    }

    @Test
    fun `the buttons of a large window are not behind the dock`() = desktop("large", size = 1.25f) {
        val window = window("youtube")
        VisionSession.windows.focus(window)
        desktop.pointAtFront()
        idle(300)
        assertTrue(desk.shell.dockHidden)
        val b = window.bounds
        for (step in 0 until 100) if (pointer.y < b.bottom - 20f) move(1, 0f, 10f)
        assertEquals("on the strip it is held and closed by", keyOf("youtube"), pointer.key)
        assertInPicture("the strip")
        move(4, 0f, 10f)
        assertTrue("a little too far is no wish for the dock", desk.shell.dockHidden)
        move(10, 0f, 10f)
        assertFalse("further down there is the dock", desk.shell.dockHidden)
        assertEquals(Desk.DOCK, pointer.key)
        move(20, 0f, -10f)
        assertEquals(keyOf("youtube"), pointer.key)
        assertTrue("above it it goes again", desk.shell.dockHidden)
    }

    @Test
    fun `the dock is called from a window that ends above it while another is in its way`() = desktop("beside") {
        desktop.toggleFill(window("youtube"))
        val code = window("code")
        engine.placeAt(code.bounds.right - 60f, code.bounds.centerY.toFloat())
        idle(500)
        assertTrue(desk.shell.dockHidden)
        for (step in 0 until 100) if (desk.shell.dockHidden) move(1, 0f, 10f)
        assertFalse("pushed against the lower edge", desk.shell.dockHidden)
        idle(300)
        assertFalse("and it stays", desk.shell.dockHidden)
        assertEquals(keyOf("code"), pointer.key)
        engine.placeAt(code.bounds.left + 400f, code.bounds.bottom - 5f)
        move(5, 0f, 10f)
        assertEquals("in reach from there", Desk.DOCK, pointer.key)
        for (step in 0 until 60) if (!desk.shell.dockHidden) move(1, 0f, -10f)
        assertTrue("above it it goes", desk.shell.dockHidden)
        assertEquals(keyOf("code"), pointer.key)
    }

    @Test
    fun `a slow push against the lower edge calls the dock as well`() = desktop("slow", size = 1.25f) {
        val b = window("youtube").bounds
        engine.placeAt(b.centerX.toFloat(), b.bottom - 1f)
        idle(300)
        assertTrue(desk.shell.dockHidden)
        move(80, 0f, 1f)
        assertFalse(desk.shell.dockHidden)
    }

    @Test
    fun `a window put down where the dock is stays under the hand`() = desktop("low") {
        take("youtube", 0.5f)
        move(2, 0f, 60f)
        idle(400)
        engine.primaryUp()
        idle(500)
        assertTrue(desk.dockInTheWay && desk.shell.dockHidden)
        assertEquals(keyOf("youtube"), pointer.key)
        assertTrue("on the strip it is held by", pointer.y > desk.contentRect(window("youtube")).bottom)
    }

    @Test
    fun `what is carried does not leave the picture and takes the view along`() = desktop("carry") {
        take("youtube", 0.5f)
        move(20, 100f, 0f)
        assertInPicture("far to the right")
        assertTrue(desk.frontYaw > Math.toRadians(10.0))
        move(10, 0f, -200f)
        assertInPicture("far up")
        move(4, -100f, 0f)
        assertTrue("it comes back at once", drawnAt.first < 1700f)
        engine.primaryUp()
        assertFalse(desktop.holding)
    }

    @Test
    fun `along something wider than the view the view goes with the pointer`() = desktop("wide", DeskPreset.WIDE, 1.5f) {
        desktop.pointAtFront()
        move(80, 30f, 0f)
        assertEquals(desk.screenRect(desk.screens.single()).right - 1f, pointer.x, 0f)
        assertInPicture("its right end")
        move(160, -30f, 0f)
        assertInPicture("its left end")
    }

    @Test
    fun `up and down something higher than the view it goes along, too, and is level again after`() = desktop("high", DeskPreset.FOUR, 1.5f) {
        desktop.pointAtFront()
        move(80, 0f, -30f)
        assertInPicture("the top of the upper row")
        assertTrue(VisionSession.space.lookPitch > Math.toRadians(5.0))
        move(160, 0f, 30f)
        assertInPicture("the bottom of the lower row")
        desktop.showHome(true)
        idle(1000)
        assertEquals(0.0, VisionSession.space.lookPitch, 1e-3)
    }

    @Test
    fun `a window that is closed in the hand's grip is gone`() = desktop("close", DeskPreset.THREE) {
        take("youtube")
        move(10, 5f, 5f)
        VisionSession.windows.close(window("youtube"))
        assertFalse(desktop.holding)
        assertTrue("on something that is there", pointer.over && space.planes[pointer.plane].reachable)
        move(5, 5f, 5f)
        engine.primaryUp()
        take("notes")
        engine.moveBy(60f, 60f)
        VisionSession.windows.close(window("notes"))
        idle(50)
        engine.primaryUp()
        assertEquals(listOf("Код"), desk.windows.map { it.title })
    }

    @Test
    fun `a window that fills the view is taken by its bar without a jump`() = desktop("filled", size = 1.5f) {
        val window = window("youtube")
        val width = window.width
        desktop.toggleFill(window)
        idle(300)
        take("youtube", 0.05f)
        idle(600)
        val (x, y) = drawnAt
        move(3, 10f, -10f)
        assertEquals("as large as before it filled the view", width, window.width)
        idle(600)
        assertEquals(x + 30f, drawnAt.first, 45f)
        assertEquals(y - 30f, drawnAt.second, 45f)
        engine.primaryUp()
    }

    @Test
    fun `a tap on a window's bar turns to that window`() = desktop("tap", DeskPreset.THREE) {
        val window = desk.row.first { it !== desk.focused }
        engine.placeAt(window.bounds.left + window.bounds.width * 0.5f, window.bounds.top + 20f)
        engine.click()
        idle(500)
        assertEquals(window, desk.focused)
    }

    @Test
    fun `a window is carried from the upper row of screens to the lower one and back`() = desktop("rows", DeskPreset.FOUR, 1.5f) {
        val window = window("youtube")
        val upper = desk.screens.first { it.pitch > 0 }
        val lower = desk.screens.first { it.pitch < 0 && it.yaw == upper.yaw }
        VisionSession.windows.change { putOnScreen(window, upper.id, Zone.FULL) }
        for ((step, to) in listOf(30f to lower, -30f to upper)) {
            take("youtube")
            for (i in 0 until 100) if (desk.targetAt(pointer.heading)?.screen?.id != to.id) move(1, 0f, step)
            move(5, 0f, step)
            assertInPicture("in the hand")
            engine.primaryUp()
            idle(500)
            assertEquals(to.id, window.screen)
        }
    }

    @Test
    fun `carrying what is pinned to the view does not turn the desktop behind it`() = desktop("pinned") {
        desktop.togglePin(window("code"))
        take("code", 0.5f)
        val front = desk.frontYaw
        move(20, 60f, -60f)
        assertInPicture("in the corner")
        assertEquals(front, desk.frontYaw, 0.0)
        assertEquals(0.0, VisionSession.space.lookPitch, 0.0)
        engine.primaryUp()
    }

    @Test
    fun `scrolling over a window's bar neither takes the window nor clicks`() = desktop("scroll", DeskPreset.THREE) {
        val window = window("youtube")
        desktop.setZone(window, Zone.LEFT)
        idle(300)
        engine.placeAt(window.bounds.left + 200f, window.bounds.top + 20f)
        repeat(4) {
            engine.wheel(0f, 40f)
            assertFalse(desktop.holding)
            idle(200)
        }
        assertEquals(Zone.LEFT, window.zone)
    }

    @Test
    fun `let go beyond the edge the pointer is not on the window any more`() = desktop("beyond") {
        val b = window("code").bounds
        engine.placeAt(b.right - 200f, b.top + 300f)
        engine.primaryDown()
        move(20, 8f, -20f)
        assertEquals("pressed it stays with the window", keyOf("code"), pointer.key)
        engine.primaryUp()
        assertFalse(pointer.over)
        // The next click there is on nothing, wherever that is on the canvas.
        val used = desk.focused
        engine.click()
        idle(100)
        assertEquals(used, desk.focused)
        val at = drawnAt
        move(1, -5f, 0f)
        assertEquals("it goes on from there", at.first - 5f, drawnAt.first, 3f)
        engine.placeAt(b.right - 200f, b.top + 300f)
        engine.primaryDown()
        move(20, 0f, 100f)
        engine.primaryUp()
        assertInPicture("not left behind far below")
    }

    /** With the glasses' sensors, the desktop standing still in the room. */
    private fun room(name: String, run: () -> Unit) = glasses("h-$name", listOf("notes", "youtube", "code")) {
        VisionSession.prefs.stabilization = Stabilization.FIXED
        VisionSession.prefs.windowDistanceCm = 70
        VisionSession.prefs.headWhenAway = false
        head = 0f to 0f
        idle(500)
        assertTrue(VisionSession.space.stabilizing)
        try {
            run()
        } finally {
            head = null
        }
    }

    @Test
    fun `with the head turned the pointer goes onto a window where that is seen`() = room("parallax") {
        val pinned = window("code")
        desktop.togglePin(pinned)
        turnHead(-18f, 0f, 1000)
        idle(1500)
        val x = pinned.bounds.left + 4f
        val y = pinned.bounds.bottom - 200f
        val edge = VisionSession.space.picture.middle[pinned.slot].let { m -> (m[0] * x + m[1] * y + m[2]) / (m[6] * x + m[7] * y + m[8]) }
        val beside = space.seen(pinned.slot, x - 60f, y)
        val plane = desk.planeUnder(beside)
        val behind = space.spotSeen(plane, beside)!!
        engine.placeAt(behind.first, behind.second)
        assertTrue(pointer.plane == plane && plane != pinned.slot && pointer.key >= Desk.WINDOWS)
        val before = drawnAt.first
        assertTrue("$before $edge", before < edge)
        for (step in 0 until 100) if (pointer.plane == plane) move(1, 3f, 0f)
        assertEquals(keyOf("code"), pointer.key)
        assertEquals(edge, drawnAt.first, 8f)
    }

    @Test
    fun `what is pressed keeps the pointer when the head looks past its edge`() = room("press") {
        val notes = window("notes")
        val b = notes.bounds
        engine.placeAt(b.centerX.toFloat(), b.top + 200f)
        engine.primaryDown()
        val at = pointer.y
        desktop.gaze(window("code").slot, window("code").bounds.centerX.toFloat(), window("code").bounds.centerY.toFloat())
        assertEquals(keyOf("notes"), pointer.key)
        assertTrue("$at ${pointer.y}", pointer.x > b.right)
        engine.primaryUp()
    }

    @Test
    fun `the head that points gets to the ends of a window larger than the view and calls the dock below it`() = glasses("h-gaze", listOf("notes")) {
        val prefs = VisionSession.prefs
        prefs.stabilization = Stabilization.FOLLOW
        prefs.windowDistanceCm = 70
        prefs.windowSize = 2f
        prefs.controlMode = ControlMode.HEAD
        head = 0f to 0f
        idle(500)
        try {
            assertTrue(VisionSession.space.gazeValid && desk.shell.dockHidden)
            turnHead(0f, -10f, 3000)
            assertFalse("past its lower edge", desk.shell.dockHidden)
            turnHead(0f, 10f, 3000)
            assertTrue(desk.shell.dockHidden)
            turnHead(15f, 0f, 3000)
            assertEquals("on the corner it is pulled larger by", window("notes").bounds.right - 1f, pointer.x, 2f)
        } finally {
            head = null
            prefs.windowSize = 1f
            prefs.controlMode = ControlMode.TOUCHPAD
        }
    }
}
