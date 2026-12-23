package com.unrealvision.core.desk

import com.unrealvision.core.Size
import com.unrealvision.core.layout.Hold
import com.unrealvision.core.layout.Viewpoint
import com.unrealvision.core.tracking.NeckModel
import com.unrealvision.core.tracking.PlaneShift
import com.unrealvision.core.tracking.Quat
import com.unrealvision.core.tracking.ScreenProjection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.tan
import kotlin.random.Random

/**
 * What is painted where, against what the pointer does: random desktops seen by a head that is
 * turned, tilted and leaning, painted as SpaceController does it.
 */
class SeenAndTouchedTest {
    private val view = Size(1920, 1080)
    private val focal = ScreenProjection.focalLength(1920, 1080, 46f)

    private class Seen(val desk: Desk<DeskWindow>, val matrices: List<FloatArray>)

    private fun desktop(random: Random): Desk<DeskWindow> {
        val desk = Desk<DeskWindow>()
        desk.metrics = DeskMetrics(view, focal, 0.5 + random.nextDouble() * 1.5, handle = 54, label = 114, title = 56, margin = 21)
        desk.shell = ShellState(home = false, panel = random.nextInt(3) == 0, dockSize = Size(900, 130))
        desk.apply(DeskPreset.entries.random(random))
        repeat(2 + random.nextInt(5)) { key ->
            val window = DeskWindow(key + 1)
            desk.open(window, random.nextDouble() * 1.6 - 0.8)
            when (random.nextInt(6)) {
                0 -> desk.pin(window, true)
                1 -> desk.toggleFill(window)
                2 -> desk.setSize(window, 300 + random.nextInt(2000), 200 + random.nextInt(1200), 0.6 + random.nextDouble())
            }
        }
        desk.shellYaw = random.nextDouble() * 0.6 - 0.3
        return desk
    }

    /** [desk] as it is painted for a head that is somewhere, and what the desk is told of that. */
    private fun look(desk: Desk<DeskWindow>, random: Random): Seen {
        val distance = 0.7 + random.nextDouble() * 3.3
        val yaw = random.nextDouble() * 1.4 - 0.7
        val pitch = random.nextDouble() * 0.7 - 0.35
        // To the right is a turn against the y axis; the view takes the space to the head.
        val turned = Quat().setRotationVector(0.0, -yaw, 0.0)
        val nodded = Quat().setProduct(turned, Quat().setRotationVector(pitch, 0.0, 0.0))
        val head = Quat().setProduct(nodded, Quat().setRotationVector(0.0, 0.0, random.nextDouble() * 0.3 - 0.15))
        val space = DoubleArray(9)
        Quat().setConjugate(head).toMatrix(space)
        val moved = DoubleArray(3) { random.nextDouble() * 0.3 - 0.15 }
        val x = -moved[0]
        val y = NeckModel.UP - moved[1]
        val z = -NeckModel.FORWARD - moved[2]
        desk.lookAt(
            yaw, pitch,
            Viewpoint(space[0] * x + space[3] * y + space[6] * z, space[1] * x + space[4] * y + space[7] * z, space[2] * x + space[5] * y + space[8] * z, distance),
        )
        val layout = desk.layout
        val combined = DoubleArray(9)
        val shift = DoubleArray(3)
        val matrices = layout.planes.mapIndexed { index, plane ->
            val rect = layout.rect(index)
            val away = focal / plane.scale
            val centreX = (rect.left + rect.right) / 2.0 - tan(layout.aside(index)) * away
            val centreY = (rect.top + rect.bottom) / 2.0 + tan(plane.pitch) * away
            if (plane.hold == Hold.VIEW) {
                // Painted straight before the eyes, it does not roll with the head: that is left out here.
                ScreenProjection.multiply(space, ScreenProjection.turned(yaw, pitch, DoubleArray(9)), combined)
                shift.fill(0.0)
            } else {
                ScreenProjection.multiply(space, ScreenProjection.turned(layout.turn(index), 0.0, DoubleArray(9)), combined)
                NeckModel.shift(combined, shift)
                for (i in 0 until 3) shift[i] += moved[i]
            }
            FloatArray(9).also {
                ScreenProjection.planeToDisplay(combined, away, focal, centreX, centreY, view.width, view.height, it)
                PlaneShift.apply(it, shift[0], shift[1], shift[2], distance * plane.near, focal, view.width, view.height)
            }
        }
        return Seen(desk, matrices)
    }

    /** Where the point ([x], [y]) of plane [index] is painted; null beside or behind the picture. */
    private fun Seen.painted(index: Int, x: Float, y: Float): Pair<Double, Double>? {
        val m = matrices[index].map { it.toDouble() }
        val depth = m[6] * x + m[7] * y + m[8]
        if (depth < 0.2) return null
        val at = (m[0] * x + m[1] * y + m[2]) / depth to (m[3] * x + m[4] * y + m[5]) / depth
        return at.takeIf { it.first in 0.0..1920.0 && it.second in 0.0..1080.0 }
    }

    @Test
    fun `the same direction is the same pixel on every plane`() {
        var compared = 0
        for (seed in 0 until 300) {
            val random = Random(seed)
            val seen = look(desktop(random), random)
            val layout = seen.desk.layout
            for (from in layout.planes.indices) repeat(6) {
                val rect = layout.rect(from)
                val x = rect.left + random.nextFloat() * rect.width
                val y = rect.top + random.nextFloat() * rect.height
                val at = seen.painted(from, x, y) ?: return@repeat
                for (to in layout.planes.indices) {
                    val (u, v) = layout.spotSeen(to, layout.seen(from, x, y)) ?: continue
                    val there = seen.painted(to, u, v) ?: continue
                    assertEquals("seed $seed, ${layout.planes[from].key} to ${layout.planes[to].key}", at.first, there.first, 0.5)
                    assertEquals(at.second, there.second, 0.5)
                    compared++
                }
            }
        }
        assertTrue("$compared", compared > 10_000)
    }

    @Test
    fun `the pointer does not jump in the picture when it comes from one thing onto another over it`() {
        var changes = 0
        for (seed in 0 until 300) {
            val random = Random(seed)
            val desk = desktop(random)
            val pointer = DeskPointer(desk)
            val seen = look(desk, random)
            repeat(20) {
                val plane = desk.layout.planes.indices.filter { desk.layout.planes[it].reachable }.random(random)
                val rect = desk.layout.rect(plane)
                pointer.put(plane, rect.left + random.nextFloat() * rect.width, rect.top + random.nextFloat() * rect.height)
                pointer.settle()
                val dx = random.nextFloat() * 16 - 8
                val dy = random.nextFloat() * 16 - 8
                repeat(60) {
                    val from = pointer.plane
                    val before = seen.painted(from, pointer.x, pointer.y)
                    val meant = seen.painted(from, pointer.x + dx, pointer.y + dy)
                    val touching = desk.planeUnder(desk.layout.seen(from, pointer.x + dx, pointer.y + dy)) >= 0
                    pointer.push(pointer.x + dx, pointer.y + dy)
                    if (before == null || meant == null || !touching || pointer.plane == from) return@repeat
                    val after = seen.painted(pointer.plane, pointer.x, pointer.y) ?: return@repeat
                    changes++
                    assertTrue("seed $seed: $meant $after", abs(after.first - meant.first) < 2 && abs(after.second - meant.second) < 2)
                }
            }
        }
        assertTrue("$changes", changes > 500)
    }

    @Test
    fun `turning the head brings a pinned window under the pointer that rests`() {
        val desk = Desk<DeskWindow>()
        desk.metrics = DeskMetrics(view, focal)
        desk.shell = ShellState(home = false)
        val window = DeskWindow(1).also { desk.open(it) }
        val pinned = DeskWindow(2).also { desk.open(it) }
        desk.pin(pinned, true)
        val pointer = DeskPointer(desk)
        pointer.put(window.slot, window.bounds.centerX.toFloat(), window.bounds.centerY.toFloat())
        desk.lookAt(-pinned.yaw, -pinned.pitch!!)
        assertEquals(Desk.WINDOWS + window.key, pointer.key)
        val aim = pointer.heading
        pointer.settle()
        assertEquals(Desk.WINDOWS + pinned.key, pointer.key)
        assertEquals(aim.around, pointer.heading.around, 1e-3)
        assertEquals(aim.rise, pointer.heading.rise, 1e-3)
    }
}
