package com.unrealvision.core.power

import com.unrealvision.core.power.LockButton.Action
import com.unrealvision.core.power.LockButton.Action.*
import com.unrealvision.core.power.LockButton.State
import com.unrealvision.core.power.LockButton.State.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class LockButtonTest {
    private val nothing = emptyList<Action>()

    private fun armed(dark: Boolean = false, passive: Boolean = false) = LockButton(passive).also { it.arm(dark) }

    /** Presses and releases, 100 ms down. */
    private fun LockButton.press(at: Long) = down(at) + tick(at + 100) + up()

    @Test fun `a short press darkens the phone when it is let go`() {
        val button = armed()
        assertEquals(nothing, button.down(1000))
        assertEquals(listOf(PANEL_OFF), button.up())
        assertEquals(DARK, button.state)
        assertTrue(button.dark)
    }

    @Test fun `the next press lights it at once, without waiting for the release`() {
        val button = armed(dark = true)
        assertEquals(listOf(PANEL_ON), button.down(3000))
        assertFalse(button.dark)
        assertEquals(nothing, button.up())
        assertEquals(LIT, button.state)
    }

    @Test fun `presses go back and forth for as long as one likes`() {
        val button = armed()
        for (round in 0 until 10) {
            assertEquals(listOf(PANEL_OFF), button.press(1000L + round * 4000))
            assertEquals(listOf(PANEL_ON), button.press(3000L + round * 4000))
        }
        assertEquals(LIT, button.state)
    }

    @Test fun `holding opens Android's menu and does not darken anything`() {
        val button = armed()
        button.down(5000)
        assertEquals(5500L, button.deadline)
        assertEquals(nothing, button.tick(5499))
        assertEquals(listOf(MENU_DOWN), button.tick(5500))
        assertEquals("said only once", nothing, button.tick(5600))
        assertEquals(-1L, button.deadline)
        assertEquals(listOf(MENU_UP), button.up())
        assertEquals(LIT, button.state)
    }

    @Test fun `held in the dark, the phone lights up first and shows the menu then`() {
        val button = armed(dark = true)
        assertEquals(listOf(PANEL_ON), button.down(9000))
        assertEquals(listOf(MENU_DOWN), button.tick(9500))
        assertEquals(listOf(MENU_UP), button.up())
        assertEquals(LIT, button.state)
    }

    @Test fun `five quick presses give the button back and are handed on with their times`() {
        val button = armed()
        var last = nothing
        for (i in 0 until 5) {
            last = button.down(1000L + i * 200)
            if (i < 4) button.up()
        }
        assertEquals(listOf(RELEASE, PANEL_ON, SOS), last)
        assertEquals(IDLE, button.state)
        assertEquals(listOf(1000L, 1200L, 1400L, 1600L, 1800L), button.taps)
        assertEquals("its release is Android's business", nothing, button.up())
    }

    @Test fun `five presses in a row that are not quick are just presses`() {
        val button = armed()
        for (i in 0 until 5) button.press(1000L + i * LockButton.TAP_GAP_MS)
        assertEquals(DARK, button.state)
        assertEquals(1, button.taps.size)
    }

    @Test fun `a menu in between starts the count of quick presses anew`() {
        val button = armed()
        for (i in 0 until 3) button.press(1000L + i * 200)
        button.down(1600)
        button.tick(2100)
        button.up()
        assertEquals(nothing, button.down(2200))
        assertEquals(1, button.taps.size)
    }

    @Test fun `asleep the button is Android's, awake it is ours again and the panel is lit`() {
        for (dark in listOf(false, true)) {
            val button = armed(dark)
            assertEquals(listOf(RELEASE), button.interactive(false))
            assertEquals(ASLEEP, button.state)
            assertEquals(nothing, button.interactive(false))
            assertEquals(nothing, button.down(7000))
            assertEquals(nothing, button.up())
            assertEquals(listOf(GRAB), button.interactive(true))
            assertEquals(LIT, button.state)
        }
    }

    @Test fun `falling asleep in the middle of a press leaves nothing behind`() {
        val button = armed()
        button.down(1000)
        button.interactive(false)
        assertEquals(-1L, button.deadline)
        assertEquals(nothing, button.tick(9000))
        button.interactive(true)
        assertEquals("a release nobody waits for does no harm, a missing one might", listOf(STRAY_UP), button.up())
        assertEquals(LIT, button.state)
    }

    @Test fun `falling asleep under the menu lets go of it`() {
        val button = armed()
        button.down(1000)
        button.tick(1500)
        assertEquals(listOf(MENU_UP, RELEASE), button.interactive(false))
    }

    @Test fun `disarmed it gives everything back, whatever was going on`() {
        assertEquals(listOf(RELEASE), armed().disarm())
        assertEquals("no phone stays dark", listOf(RELEASE, PANEL_ON), armed(dark = true).disarm())
        assertEquals(listOf(RELEASE), armed().also { it.down(1) }.disarm())
        val menu = armed().also { it.down(1000); it.tick(1500) }
        assertEquals("no menu waits for a release", listOf(MENU_UP, RELEASE), menu.disarm())
        assertEquals(nothing, armed().also { it.interactive(false) }.disarm())
        assertEquals(nothing, LockButton().disarm())
    }

    @Test fun `it can be armed again, but not twice`() {
        val button = armed()
        assertEquals(nothing, button.arm(true))
        assertEquals(LIT, button.state)
        button.disarm()
        assertEquals(listOf(GRAB), button.arm(true))
        assertEquals(DARK, button.state)
    }

    @Test fun `a panel switched on the screen changes what the next press does`() {
        val button = armed()
        button.panelChanged(off = true)
        assertEquals(listOf(PANEL_ON), button.down(1000))
        button.up()
        button.panelChanged(off = true)
        button.panelChanged(off = false)
        button.down(5000)
        assertEquals(listOf(PANEL_OFF), button.up())
    }

    @Test fun `a panel switched during a press does not disturb it`() {
        val button = armed()
        button.down(1000)
        button.panelChanged(off = true)
        assertEquals(LIT_DOWN, button.state)
        assertEquals(listOf(PANEL_OFF), button.up())
    }

    @Test fun `reading along, nothing is handed on that Android has seen already`() {
        val button = armed(passive = true)
        button.down(1000)
        assertEquals(nothing, button.tick(1500))
        assertEquals(State.MENU, button.state)
        assertEquals(nothing, button.up())
        assertEquals(nothing, button.up())
        assertEquals(listOf(PANEL_OFF), button.press(3000))
        assertEquals(listOf(RELEASE, PANEL_ON), button.disarm())
    }

    /** Carries out what it is told to and remembers what the phone would look like. */
    private class Phone(val button: LockButton) {
        var lit = true
        var ours = false
        var menu = false
        var awake = true

        fun follow(actions: List<Action>) {
            for (action in actions) when (action) {
                GRAB -> ours = true
                RELEASE -> ours = false
                PANEL_OFF -> lit = false
                PANEL_ON -> lit = true
                MENU_DOWN -> menu = true
                MENU_UP -> menu = false
                STRAY_UP, SOS -> {}
            }
        }

        fun sleep(on: Boolean) {
            awake = !on
            // Asleep or awake again, the panel is Android's.
            lit = true
            follow(button.interactive(awake))
        }
    }

    @Test fun `whatever happens, the end finds a lit phone, a free button and no open menu`() {
        for (seed in 0 until 500) {
            val random = Random(seed)
            val phone = Phone(LockButton())
            val button = phone.button
            phone.follow(button.arm(false))
            var now = 1000L
            repeat(random.nextInt(60)) {
                now += random.nextLong(700)
                phone.follow(button.tick(now))
                when (random.nextInt(8)) {
                    0, 1, 2 -> phone.follow(button.down(now))
                    3, 4, 5 -> phone.follow(button.up())
                    6 -> phone.sleep(phone.awake)
                    // On a sleeping phone the helper says so right after arming.
                    7 -> if (phone.awake) phone.follow(button.arm(false))
                }
                if (button.dark) assertFalse("dark means dark, seed $seed", phone.lit)
                assertEquals("seed $seed", button.state != IDLE && button.state != ASLEEP, phone.ours)
            }
            phone.follow(button.disarm())
            assertTrue("seed $seed", phone.lit)
            assertFalse("seed $seed", phone.ours)
            assertFalse("seed $seed", phone.menu)
        }
    }
}
