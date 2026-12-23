package com.unrealvision.core.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GamepadInputTest {
    private val seen = Recorder()

    /** An Xbox pad over Bluetooth: the right stick is Z and RZ, the triggers are GAS and BRAKE. */
    private val pad = GamepadInput(GetEventParser.parse(GETEVENT)[2], seen)

    private fun GamepadInput.report(vararg events: Pair<Int, Int>) =
        onFrame(events.map { it.first }.toIntArray(), events.map { it.second }.toIntArray(), events.size)

    private fun GamepadInput.press(button: Int) = report(key(button) to 1)

    private fun GamepadInput.let(button: Int) = report(key(button) to 0)

    private fun GamepadInput.hold(seconds: Float) = repeat((seconds * 10).toInt()) { tick(0.1f, 1000f) }

    @Test
    fun `the left stick moves for as long as it is held`() {
        pad.report(abs(Ev.ABS_X) to 65535)
        assertTrue(pad.busy)
        pad.tick(0.01f, 1000f)
        assertEquals(listOf("move 7.5 0.0"), seen.take())
        pad.report(abs(Ev.ABS_X) to 33000)
        assertFalse(pad.busy)
    }

    @Test
    fun `held at the rim the pointer picks up speed, and the left trigger slows it down`() {
        pad.report(abs(Ev.ABS_X) to 65535)
        repeat(10) { pad.tick(0.1f, 1000f) }
        assertEquals("move 135.0 0.0", seen.take().last())
        pad.report(abs(Ev.ABS_BRAKE) to 1023)
        pad.tick(0.1f, 1000f)
        assertEquals(listOf("move 37.8 0.0"), seen.take())
    }

    @Test
    fun `the right stick scrolls`() {
        pad.report(abs(Ev.ABS_RZ) to 65535)
        pad.tick(0.1f, 1000f)
        assertEquals(listOf("scroll 0.00 -1.40"), seen.take())
        pad.report(abs(Ev.ABS_RZ) to 32768)
        assertFalse(pad.busy)
    }

    @Test
    fun `A and the right trigger are one button`() {
        pad.press(Ev.BTN_SOUTH)
        pad.report(abs(Ev.ABS_GAS) to 1023)
        pad.let(Ev.BTN_SOUTH)
        assertEquals(listOf("press PRIMARY"), seen.take())
        pad.report(abs(Ev.ABS_GAS) to 0)
        assertEquals(listOf("release PRIMARY"), seen.take())
    }

    @Test
    fun `the menu button acts when it is let go`() {
        pad.press(Ev.BTN_START)
        assertEquals(emptyList<String>(), seen.take())
        pad.let(Ev.BTN_START)
        assertEquals(listOf("HOME 0"), seen.take())
    }

    @Test
    fun `the directional pad sends arrows`() {
        pad.report(abs(Ev.ABS_HAT0X) to -1)
        pad.report(abs(Ev.ABS_HAT0X) to 0)
        assertEquals(listOf("KEY 21"), seen.take())
    }

    @Test
    fun `view and menu held together hand the pad to the game and back`() {
        pad.press(Ev.BTN_SELECT)
        pad.press(Ev.BTN_START)
        assertTrue(pad.busy)
        pad.hold(0.8f)
        assertEquals(listOf("PAD_TO_APP 1"), seen.take())
        assertTrue(pad.givenAway)

        pad.let(Ev.BTN_START)
        pad.let(Ev.BTN_SELECT)
        pad.press(Ev.BTN_SOUTH)
        pad.let(Ev.BTN_SOUTH)
        assertEquals("the game's buttons are the game's", emptyList<String>(), seen.take())

        pad.press(Ev.BTN_SELECT)
        pad.press(Ev.BTN_START)
        pad.hold(0.8f)
        assertEquals(listOf("PAD_TO_APP 0"), seen.take())
        pad.press(Ev.BTN_TL)
        pad.hold(1f)
        pad.let(Ev.BTN_START)
        pad.let(Ev.BTN_SELECT)
        assertEquals("holding on does not hand it over again", listOf("WINDOW_STEP -1"), seen.take())
    }

    @Test
    fun `a pad that goes away lets go of everything`() {
        pad.press(Ev.BTN_SOUTH)
        pad.press(Ev.BTN_THUMBR)
        pad.report(abs(Ev.ABS_X) to 65535)
        seen.take()
        pad.release()
        assertEquals(listOf("release PRIMARY", "LISTEN_STOP 0"), seen.take())
        assertFalse(pad.busy)
    }

    @Test
    fun `a stick whose way back was lost does not run on when something else is reported`() {
        pad.report(abs(Ev.ABS_X) to 65535)
        pad.release()
        pad.report(abs(Ev.ABS_GAS) to 1023)
        assertFalse(pad.busy)
        assertEquals("and a trigger nobody has heard of is not pulled", listOf("press PRIMARY"), seen.take())
        pad.report(abs(Ev.ABS_X) to 65535)
        assertTrue(pad.busy)
    }

    @Test
    fun `after losing reports the directional pad works as before`() {
        pad.release()
        pad.report(abs(Ev.ABS_HAT0Y) to -1)
        assertEquals(listOf("KEY 19"), seen.take())
    }

    @Test
    fun `a pad whose triggers rest half way has them in the wrong place`() {
        val half = AbsInfo(128, 0, 255, 15)
        val axes = listOf(Ev.ABS_X, Ev.ABS_Y, Ev.ABS_Z, Ev.ABS_RZ, Ev.ABS_RX, Ev.ABS_RY)
        val sony = GamepadInput(node(keys = setOf(Ev.BTN_SOUTH), axes = axes.associateWith { half }, vendor = 0x54c), seen)
        sony.report(
            abs(Ev.ABS_X) to 128, abs(Ev.ABS_Y) to 128, abs(Ev.ABS_Z) to 128, abs(Ev.ABS_RZ) to 127,
            abs(Ev.ABS_RX) to 0, abs(Ev.ABS_RY) to 0,
        )
        assertEquals(emptyList<String>(), seen.take())
        assertFalse(sony.busy)
    }
}
