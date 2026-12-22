package com.unrealvision.core.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RestartGuardTest {
    @Test
    fun fallingOverAgainAndAgainRestoresLessEachTime() {
        var text: String? = null
        val levels = (0 until 5).map { i ->
            val guard = RestartGuard(text)
            guard.begin(1_000_000L + i * 20_000).also { text = guard.encode() }
        }
        assertEquals(
            listOf(RestoreLevel.FULL, RestoreLevel.FULL, RestoreLevel.ASLEEP, RestoreLevel.EMPTY, RestoreLevel.EMPTY), levels,
        )
    }

    @Test
    fun aDesktopThatStoodForAWhileStartsAfresh() {
        val guard = RestartGuard()
        repeat(3) { guard.begin(1_000L * it) }
        guard.settled()
        assertEquals(RestoreLevel.FULL, RestartGuard(guard.encode()).begin(5_000))
        repeat(3) { guard.begin(5_000) }
        assertEquals(RestoreLevel.FULL, RestartGuard(guard.encode()).begin(5_000 + RestartGuard.WINDOW_MS + 1))
        assertEquals("a clock set back is no crash", RestoreLevel.FULL, RestartGuard("3|900000").begin(1_000))
    }

    @Test
    fun anAppThatClosesAtOnceTwiceStaysAsleep() {
        val guard = RestartGuard()
        guard.started("a.b", 0)
        assertFalse(guard.vanished("a.b", 3_000))
        val next = RestartGuard(guard.encode())
        next.started("a.b", 0)
        assertTrue(next.vanished("a.b", 3_000))
        assertTrue(RestartGuard(next.encode()).isHeld("a.b"))
        next.forgive("a.b")
        assertFalse(next.isHeld("a.b"))
    }

    @Test
    fun closingItLaterOrLastingIsNoFailure() {
        val guard = RestartGuard("0|0|a.b=1")
        guard.started("a.b", 0)
        guard.alive("a.b", 5_000)
        guard.alive("a.b", 13_000)
        guard.started("a.b", 20_000)
        assertFalse(guard.vanished("a.b", 21_000))
        assertFalse("not started by the restore", guard.vanished("c.d", 1))
    }
}
