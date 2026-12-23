package com.unrealvision.core.input

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceListTest {
    private val mouse = 0x2002
    private val touchpad = 0x100008
    private val keyboard = 0x101
    private val gamepad = 0x401 or 0x1000010

    private fun listed(name: String, sources: Int, letters: Boolean = false, vendor: Int = 1, product: Int = 1) =
        DeviceList.Listed(name, vendor, product, sources, letters)

    @Test
    fun `what the helper took over is not listed a second time`() {
        val taken = node(
            keys = setOf(Ev.BTN_LEFT), rels = setOf(Ev.REL_X, Ev.REL_Y), vendor = 1, product = 1, name = "Logitech M720 Mouse",
        )
        val list = DeviceList.of(listOf(listed("Logitech M720", mouse)), listOf(taken))
        assertEquals(listOf(ConnectedDevice(NodeKind.MOUSE, "Logitech M720", taken = true)), list)
    }

    @Test
    fun `a keyboard with a touchpad is both`() {
        val list = DeviceList.of(listOf(listed("K400 Keyboard", keyboard or mouse or touchpad, letters = true)), emptyList())
        assertEquals(
            listOf(ConnectedDevice(NodeKind.TOUCHPAD, "K400", false), ConnectedDevice(NodeKind.KEYBOARD, "K400", false)),
            list,
        )
    }

    @Test
    fun `the nodes of one receiver are one device`() {
        val list = DeviceList.of(listOf(listed("Receiver Mouse", mouse), listed("Receiver Mouse", mouse)), emptyList())
        assertEquals(1, list.size)
    }

    @Test
    fun `a gamepad needs sticks, and buttons alone are nothing to list`() {
        val list = DeviceList.of(listOf(listed("Xbox", gamepad), listed("Headset", 0x101), listed("Remote", 0x401)), emptyList())
        assertEquals(listOf(ConnectedDevice(NodeKind.GAMEPAD, "Xbox", false)), list)
    }

    @Test
    fun `what is connected is told in one line`() {
        fun one(kind: NodeKind) = ConnectedDevice(kind, "Logitech", taken = false)
        assertEquals("", DeviceList.names(emptyList()))
        assertEquals("Мышь", DeviceList.names(listOf(one(NodeKind.MOUSE), one(NodeKind.MOUSE))))
        assertEquals("Мышь и клавиатура", DeviceList.names(listOf(one(NodeKind.KEYBOARD), one(NodeKind.MOUSE))))
        assertEquals("Мышь, клавиатура и геймпад", DeviceList.names(listOf(one(NodeKind.GAMEPAD), one(NodeKind.KEYBOARD), one(NodeKind.MOUSE))))
    }
}
