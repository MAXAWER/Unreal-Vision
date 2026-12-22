package com.unrealvision.core.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SaveSchedulerTest {
    @Test
    fun waitsForQuietButNotForEver() {
        val s = SaveScheduler(quietMs = 800, maxMs = 5_000)
        assertNull(s.dueIn(0))
        s.changed(1_000)
        assertEquals(800L, s.dueIn(1_000))
        s.changed(1_500)
        assertEquals(300L, s.dueIn(2_000))
        var t = 2_000L
        while (t < 5_900) { s.changed(t); t += 100 }
        assertEquals(100L, s.dueIn(5_900))
        assertEquals(0L, s.dueIn(9_000))
        s.written()
        assertNull(s.dueIn(9_000))
    }
}
