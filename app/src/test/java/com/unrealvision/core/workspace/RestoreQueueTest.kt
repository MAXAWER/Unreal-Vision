package com.unrealvision.core.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RestoreQueueTest {
    private fun queue() = RestoreQueue(listOf(3, 1, 2, 4), near = setOf(3, 1), gapMs = 300, farGapMs = 2_000, timeoutMs = 6_000)

    @Test
    fun theWindowInUseComesFirst_thenFromTheMiddleOutwards() {
        val distances = mapOf(1 to 0.2, 2 to -1.4, 3 to 0.9, 4 to 0.0)
        assertEquals(listOf(3, 4, 1, 2), RestoreQueue.order(distances, focused = 3))
        assertEquals(listOf(4, 1, 3, 2), RestoreQueue.order(distances, focused = -1))
    }

    @Test
    fun oneAtATime() {
        val q = queue()
        assertEquals(3, q.next(0))
        assertNull(q.next(3_000))
        q.settled(3, 3_000)
        assertNull(q.next(3_100))
        assertEquals(1, q.next(3_300))
        q.settled(1, 4_000)
        assertNull("out of view: with a longer pause", q.next(5_000))
        assertEquals(2, q.next(6_000))
    }

    @Test
    fun aSlowAppDoesNotHoldUpTheRest() {
        val q = queue()
        assertEquals(3, q.next(0))
        assertNull(q.next(6_000))
        assertEquals(1, q.next(6_300))
        q.settled(3, 6_400)
        assertNull("the late one is not the one being waited for", q.next(6_500))
    }

    @Test
    fun lookingAtAWindowBringsItForward() {
        val q = queue()
        assertEquals(3, q.next(0))
        q.wake(4)
        q.settled(3, 1_000)
        assertEquals(4, q.next(1_000))
        q.settled(4, 1_100)
        assertEquals(1, q.next(1_400))
    }

    @Test
    fun aStrainedPhoneStartsOnlyWhatIsSeenOrAsked() {
        val q = queue()
        q.next(0); q.settled(3, 10)
        q.next(1_000); q.settled(1, 1_010)
        assertNull(q.next(60_000, strained = true))
        q.wake(4)
        assertEquals(4, q.next(60_000, strained = true))
    }

    @Test
    fun closedWindowsAreForgotten() {
        val q = queue()
        q.next(0)
        for (key in 1..4) q.remove(key, 5)
        assertTrue(q.isDone)
        assertNull(q.next(99_999))
        assertFalse(queue().isDone)
    }
}
