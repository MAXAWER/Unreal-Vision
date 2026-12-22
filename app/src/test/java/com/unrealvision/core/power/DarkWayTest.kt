package com.unrealvision.core.power

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DarkWayTest {
    private fun pace(vararg gapsMs: Double): FramePace {
        val stamps = LongArray(121)
        for (i in 1..120) stamps[i] = stamps[i - 1] + (gapsMs[i % gapsMs.size] * 1e6).toLong()
        return FramePace.of(stamps)!!
    }

    @Test fun `one long frame does not change the pace`() {
        val stamps = LongArray(60) { it * 8_333_333L + if (it > 30) 90_000_000L else 0L }
        val pace = FramePace.of(stamps)!!
        assertEquals(8.33, pace.medianMs, 0.01)
        assertEquals(98.3, pace.worstMs, 0.1)
        assertEquals(60, pace.frames)
    }

    @Test fun `a handful of frames says nothing`() {
        assertNull(FramePace.of(LongArray(240), count = 0))
        assertNull(FramePace.of(LongArray(240), count = 19))
    }

    @Test fun `half the frames on fast glasses is too slow`() {
        assertTrue(DarkWays.tooSlow(synthetic = true, off = pace(16.0), lit = pace(8.33), frameMs = 1000 / 120.0))
        assertTrue(DarkWays.tooSlow(synthetic = true, off = pace(16.0), lit = null, frameMs = 1000 / 90.0))
    }

    @Test fun `at 60 frames nothing is lost`() {
        assertFalse(DarkWays.tooSlow(synthetic = true, off = pace(16.0), lit = pace(16.7), frameMs = 1000 / 60.0))
    }

    @Test fun `without Android's own word a slow scene is only a slow scene`() {
        assertFalse(DarkWays.tooSlow(synthetic = false, off = pace(16.0), lit = pace(8.33), frameMs = 1000 / 120.0))
    }

    @Test fun `what was as slow with the panel lit is not the panel's fault`() {
        assertFalse(DarkWays.tooSlow(synthetic = true, off = pace(16.0), lit = pace(16.6), frameMs = 1000 / 120.0))
    }

    @Test fun `black has to be clearly better to be kept`() {
        assertTrue(DarkWays.better(black = pace(8.33), off = pace(16.0)))
        assertFalse(DarkWays.better(black = pace(15.5), off = pace(16.0)))
    }

    @Test fun `what was found out is remembered for each rate`() {
        val ways = DarkWays("").with("build 1", 120, DarkWay.BLACK).with("build 1", 60, DarkWay.OFF)
        assertEquals(DarkWay.BLACK, ways.get("build 1", 120))
        assertEquals(DarkWay.OFF, DarkWays(ways.text).get("build 1", 60))
        assertNull(ways.get("build 1", 90))
        assertEquals(DarkWay.OFF, ways.with("build 1", 120, DarkWay.OFF).get("build 1", 120))
    }

    @Test fun `another build of the system is asked anew`() {
        val ways = DarkWays("").with("build 1", 120, DarkWay.BLACK)
        assertNull(ways.get("build 2", 120))
        assertNull("and the old answers are dropped", ways.with("build 2", 60, DarkWay.OFF).get("build 1", 120))
        assertNull(DarkWays("").get("", 60))
    }
}
