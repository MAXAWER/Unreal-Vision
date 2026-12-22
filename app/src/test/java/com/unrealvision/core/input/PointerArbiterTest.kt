package com.unrealvision.core.input

import com.unrealvision.core.input.PointerArbiter.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PointerArbiterTest {
    private val arbiter = PointerArbiter()

    @Test
    fun `with nothing for a hand the head points`() {
        assertTrue(arbiter.headPoints(0))
    }

    @Test
    fun `a dark touchpad keeps the pointer for a moment after its last use`() {
        arbiter.moved(Source.TOUCHPAD, 1000)
        assertFalse(arbiter.headPoints(2000))
        assertTrue(arbiter.headPoints(4000))
    }

    @Test
    fun `with a mouse there the head only looks around`() {
        arbiter.handDevice = true
        assertFalse(arbiter.headPoints(9000))
    }

    @Test
    fun `a nod gives the head the pointer until a hand moves again`() {
        arbiter.handDevice = true
        assertTrue(arbiter.askHead(9000))
        assertTrue(arbiter.headPoints(9000))
        arbiter.handDevice = true
        assertTrue("the same mouse is no news", arbiter.headPoints(9050))
        arbiter.moved(Source.MOUSE, 9100)
        assertEquals(Source.MOUSE, arbiter.last)
        assertFalse(arbiter.headPoints(99000))
    }

    @Test
    fun `a nod in the middle of work with the mouse is meant for somebody else`() {
        arbiter.handDevice = true
        arbiter.moved(Source.MOUSE, 1000)
        assertFalse(arbiter.askHead(2000))
        assertFalse(arbiter.headPoints(2000))
        assertTrue(arbiter.askHead(4000))
    }

    @Test
    fun `a mouse that is plugged in takes over at once`() {
        arbiter.askHead(0)
        arbiter.handDevice = true
        assertFalse(arbiter.headPoints(0))
    }

    @Test
    fun `a pointer out of sight is fetched after a pause, not in the middle of a movement`() {
        assertTrue(arbiter.fetchPointer(0, inSight = false))
        arbiter.moved(Source.MOUSE, 9100)
        assertFalse(arbiter.fetchPointer(9500, inSight = false))
        assertTrue(arbiter.fetchPointer(99000, inSight = false))
        assertFalse(arbiter.fetchPointer(99000, inSight = true))
    }
}
