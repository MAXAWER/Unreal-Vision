package com.unrealvision.core.desk

import com.unrealvision.core.Size
import com.unrealvision.core.tracking.ScreenProjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** What holds whatever was done to the desktop, in whatever order: the same few hundred steps at every run. */
class AnyDesktopTest {
    private val focal = ScreenProjection.focalLength(1920, 1080, 46f)

    private fun desktop(random: Random) = Desk<DeskWindow>().also {
        it.metrics = DeskMetrics(Size(1920, 1080), focal, 0.5 + random.nextDouble() * 1.5, handle = 54, label = 114, title = 56, margin = 21)
        it.shell = ShellState(home = false, dockSize = Size(900, 130))
        it.layOut()
    }

    private fun Desk<DeskWindow>.doAnything(random: Random, key: Int): String {
        val any = windows.randomOrNull(random)
        val shown = windows.filter { !it.minimized }.randomOrNull(random)
        val screen = screens.randomOrNull(random)
        fun angle(limit: Double) = random.nextDouble(-limit, limit)
        when (random.nextInt(19)) {
            0, 1, 2 -> if (windows.size < 12) open(DeskWindow(key).also { it.upright = random.nextInt(5) == 0 }, angle(1.0)).also { return "open" }
            3 -> shown?.let { remove(it) }.also { return "close" }
            4 -> DeskPreset.entries.random(random).let { frontYaw = 0.0; apply(it); return "$it" }
            5 -> addScreen(angle(1.0)).also { return "another screen" }
            6 -> screen?.let { removeScreen(it.id) }.also { return "a screen less" }
            7 -> screen?.let { change(it.resized(Size(random.nextInt(400, 3400), random.nextInt(400, 1400)))) }.also { return "screen size" }
            8 -> shown?.let { toggleFill(it) }.also { return "fill" }
            9 -> shown?.let { pin(it, !it.pinned) }.also { return "pin" }
            10 -> any?.let { setMinimized(it, !it.minimized) }.also { return "dock" }
            11 -> tidy().also { return "tidy" }
            12 -> metrics.copy(seen = random.nextDouble(0.5, 2.0)).let { metrics = it; layOut(); return "seen ${it.seen}" }
            13 -> Direction.entries.random(random).let { way -> shown?.let { send(it, way) }; return "send $way" }
            14 -> shown?.let { toNextScreen(it) }.also { return "next screen" }
            15 -> shown?.let { toSpace(it) }.also { return "off the screen" }
            16 -> { frontYaw = angle(1.5); layOut(); return "turned" }
            17 -> { shellYaw = angle(1.0); lookAt(angle(1.0), angle(0.4)); return "looked" }
            18 -> { shell = shell.copy(overview = random.nextInt(4) == 0, panel = random.nextInt(4) == 0); layOut(); return "shell" }
        }
        return "nothing"
    }

    @Test
    fun `the pointer is always on what is uppermost there, or in the air`() {
        for (seed in 0 until 60) {
            val random = Random(seed)
            val desk = desktop(random)
            val pointer = DeskPointer(desk)
            pointer.put(0f, 0f)
            val done = ArrayDeque<String>()
            repeat(80) { step ->
                val before = desk.layout
                done += desk.doAnything(random, step + 1)
                if (done.size > 6) done.removeFirst()
                pointer.follow(before)
                check(desk, pointer, "seed $seed: $done")
                repeat(4) {
                    val way = random.nextDouble() * 2 * Math.PI
                    val far = random.nextInt(5, 45)
                    repeat(random.nextInt(1, 30)) {
                        pointer.push(pointer.x + (cos(way) * far).toFloat(), pointer.y + (sin(way) * far).toFloat())
                        check(desk, pointer, "seed $seed: $done, pushed")
                    }
                }
            }
        }
    }

    private fun check(desk: Desk<DeskWindow>, pointer: DeskPointer, told: String) {
        assertTrue(told, pointer.x.isFinite() && pointer.y.isFinite())
        assertTrue(told, pointer.plane in 0 until desk.layout.count)
        if (!pointer.over) return
        val rect = desk.layout.rect(pointer.plane)
        assertTrue("$told ${pointer.x} ${pointer.y} $rect", rect.contains(pointer.x, pointer.y))
        assertTrue(told, desk.layout.planes[pointer.plane].reachable)
        val inside = pointer.x > rect.left + 1 && pointer.x < rect.right - 2 && pointer.y > rect.top + 1 && pointer.y < rect.bottom - 2
        val under = desk.planeUnder(desk.layout.seen(pointer.plane, pointer.x, pointer.y))
        if (!inside || under == pointer.plane) return
        // Within a hair of another thing's edge either is right.
        val (x, y) = requireNotNull(if (under < 0) null else desk.layout.spotSeen(under, desk.layout.seen(pointer.plane, pointer.x, pointer.y))) { told }
        val other = desk.layout.rect(under)
        assertTrue("$told on ${pointer.key}, before it ${desk.layout.planes[under].key}", x < other.left + 1 || x > other.right - 1 || y < other.top + 1 || y > other.bottom - 1)
    }

    @Test
    fun `every window has its place and somebody is in use`() {
        for (seed in 100 until 160) {
            val random = Random(seed)
            val desk = desktop(random)
            repeat(120) { step ->
                val told = "seed $seed: ${desk.doAnything(random, step + 1)}"
                for (window in desk.windows) if (!window.minimized) {
                    assertTrue(told, window.slot >= 0 && !window.bounds.isEmpty)
                    assertFalse("$told: pinned and on a screen", window.pinned && window.screen != 0)
                    assertTrue(told, kotlin.math.abs(window.yaw) <= Desk.MAX_YAW + 1e-9 && kotlin.math.abs(window.pitch ?: 0.0) <= Desk.MAX_PITCH + 1e-9)
                }
                assertTrue(told, desk.layout.planes.all { it.yaw.isFinite() && it.pitch.isFinite() && it.scale > 0 && it.scale.isFinite() })
                assertFalse(told, desk.focused?.minimized == true)
                assertEquals(told, desk.windows.all { it.minimized }, desk.focused == null)
            }
        }
    }
}
