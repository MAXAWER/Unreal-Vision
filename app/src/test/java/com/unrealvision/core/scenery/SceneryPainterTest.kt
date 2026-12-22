package com.unrealvision.core.scenery

import com.unrealvision.Scenery
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class SceneryPainterTest {
    private val w = 1024
    private val h = 256

    private fun light(c: Int) = ((c shr 16 and 0xFF) + (c shr 8 and 0xFF) + (c and 0xFF)) / 3

    @Test
    fun theRoomIsSeeThrough() {
        assertTrue(SceneryPainter.paint(Scenery.ROOM, 64, 16).all { it == 0 })
    }

    @Test
    fun everySceneClosesIntoACircle() {
        for (kind in Scenery.entries - Scenery.ROOM) {
            val p = SceneryPainter.paint(kind, w, h)
            var seam = 0
            var inside = 0
            for (y in 0 until h) {
                seam += abs(light(p[y * w]) - light(p[y * w + w - 1]))
                inside += abs(light(p[y * w + w / 3]) - light(p[y * w + w / 3 - 1]))
            }
            assertTrue("$kind has a seam: $seam against $inside", seam <= inside * 3 + 3 * h)
        }
    }

    @Test
    fun whereWindowsStandItIsDarkEnoughToRead() {
        for (kind in Scenery.entries - Scenery.ROOM) {
            val p = SceneryPainter.paint(kind, w, h)
            var sum = 0L
            for (y in h * 3 / 10 until h * 8 / 10) for (x in w * 4 / 10 until w * 6 / 10) sum += light(p[y * w + x])
            val average = sum / ((h * 8 / 10 - h * 3 / 10) * (w * 6 / 10 - w * 4 / 10))
            assertTrue("$kind: $average", average in 3..110)
        }
    }
}
