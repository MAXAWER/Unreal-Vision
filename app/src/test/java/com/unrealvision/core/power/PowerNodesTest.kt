package com.unrealvision.core.power

import com.unrealvision.core.input.GetEventParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerNodesTest {
    /** One device the way `getevent -i` prints it. */
    private fun node(path: String, name: String, bus: String, keys: String, more: String = "") =
        "add device 1: /dev/input/$path\n  bus:      $bus\n  vendor    0000\n  product   0000\n  version   0000\n" +
            "  name:     \"$name\"\n  location: \"\"\n  id:       \"\"\n  version:  1.0.1\n  events:\n" +
            "    KEY (0001): $keys\n$more  input props:\n    <none>\n"

    private val own = node("event0", "pmic_pwrkey", "0000", "0074 ")
    private val resin = node("event1", "pmic_resin", "0000", "0072 ")
    private val shared = node("event2", "gpio-keys", "0019", "0072  0073  0074 ")
    private val receiver = node("event5", "Wireless Receiver System Control", "0003", "0074  008e  008f ")
    private val headset = node("event7", "Headset", "0005", "0074  00a4 ")
    private val touch = node(
        "event3", "touch", "0018", "0074  008f  014a ",
        "    ABS (0003): 0035  : value 0, min 0, max 1079, fuzz 0, flat 0, resolution 0\n" +
            "                0036  : value 0, min 0, max 2447, fuzz 0, flat 0, resolution 0\n",
    )

    private fun of(vararg nodes: String) = PowerNodes.of(GetEventParser.parse(nodes.joinToString("")))
    private fun paths(nodes: List<com.unrealvision.core.input.InputNode>) = nodes.map { it.path.substringAfterLast('/') }

    @Test fun `the phone's own button is taken when nothing else is on its node`() {
        val found = of(own, resin, touch)
        assertTrue(found.canGrab)
        assertEquals(listOf("event0"), paths(found.grab))
        assertEquals(listOf("event0"), paths(found.read))
    }

    @Test fun `a button that shares its node with the volume keys is only read`() {
        val found = of(shared)
        assertFalse(found.canGrab)
        assertEquals(emptyList<String>(), paths(found.grab))
        assertEquals(listOf("event2"), paths(found.read))
    }

    @Test fun `a keyboard's receiver does not pass for the phone's button`() {
        val found = of(shared, receiver)
        assertFalse(found.canGrab)
        assertEquals(listOf("event5"), paths(found.grab))
        assertEquals(listOf("event2"), paths(found.read))
    }

    @Test fun `with the phone's own button the receiver's is taken as well`() {
        val found = of(own, receiver)
        assertTrue(found.canGrab)
        assertEquals(listOf("event0", "event5"), paths(found.grab))
        assertEquals("nobody else's button is listened to", listOf("event0"), paths(found.read))
    }

    @Test fun `touch panels and headsets are named but left alone`() {
        val found = of(own, touch, headset)
        assertEquals(listOf("event3", "event7"), paths(found.ignored))
    }

    @Test fun `a button that is down is seen to be down`() {
        val found = of(node("event0", "pmic_pwrkey", "0000", "0074*"))
        assertEquals(setOf(116), found.grab.single().held)
    }

    @Test fun `without a readable device there is nothing to take`() {
        val found = of("")
        assertFalse(found.canGrab)
        assertTrue(found.read.isEmpty() && found.ignored.isEmpty())
    }
}
