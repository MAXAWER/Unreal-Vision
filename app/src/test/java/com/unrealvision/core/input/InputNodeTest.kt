package com.unrealvision.core.input

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InputNodeTest {
    private val nodes = GetEventParser.parse(GETEVENT)
    private val letters = ((16..25) + (30..38) + (44..50) + Ev.KEY_SPACE + Ev.KEY_ENTER).toSet()

    @Test
    fun `each node is recognised for what it is`() {
        assertEquals(listOf(NodeKind.MOUSE, NodeKind.TOUCHSCREEN, NodeKind.GAMEPAD, NodeKind.KEYS), nodes.map { it.kind })
    }

    @Test
    fun `keys of several lines belong together`() {
        assertEquals(16, nodes[0].keys.size)
        assertEquals(setOf(0, 1, 6, 8, 11, 12), nodes[0].rels)
    }

    @Test
    fun `name, numbers and axes are read`() {
        assertEquals("Logitech USB Receiver Mouse", nodes[0].name)
        assertEquals(0xc52b, nodes[0].product)
        assertEquals(0x045e, nodes[2].vendor)
        assertEquals("11:22:33:44:55:66", nodes[2].uniqueId)
        assertEquals(AbsInfo(32768, 0, 65535, 4095), nodes[2].axes[0])
    }

    @Test
    fun `a star marks what is held down`() {
        assertEquals(setOf(Ev.BTN_SOUTH), nodes[2].held)
        assertTrue(nodes[0].held.isEmpty())
    }

    @Test
    fun `only what is plugged in or paired is external`() {
        assertTrue(nodes[2].external)
        assertFalse(nodes[3].external)
    }

    @Test
    fun `the lines a node was read from describe it completely`() {
        assertEquals(nodes, nodes.map { GetEventParser.parse(it.source).single() })
    }

    @Test
    fun `a keyboard has the alphabet`() {
        assertEquals(NodeKind.KEYBOARD, node(keys = letters).kind)
        assertEquals(NodeKind.KEYS, node(keys = setOf(16, 17, 113, 114, 115)).kind)
    }

    @Test
    fun `a keyboard with a pointer in the same node is no mouse`() {
        val both = node(keys = letters + Ev.BTN_LEFT, rels = setOf(Ev.REL_X, Ev.REL_Y))
        assertEquals(NodeKind.KEYBOARD_WITH_POINTER, both.kind)
    }

    @Test
    fun `a touchpad is told from a touchscreen by the finger it reports`() {
        val touch = mapOf(Ev.ABS_MT_POSITION_X to AbsInfo(0, 0, 9, 0), Ev.ABS_MT_POSITION_Y to AbsInfo(0, 0, 9, 0))
        val pad = node(keys = setOf(Ev.BTN_LEFT, Ev.BTN_TOOL_FINGER, Ev.BTN_TOUCH), axes = touch)
        assertEquals(NodeKind.TOUCHPAD, pad.kind)
    }

    @Test
    fun `text that is not getevent's gives nothing`() {
        assertTrue(GetEventParser.parse("sh: getevent: not found").isEmpty())
    }
}

/** What `getevent -i` prints. */
const val GETEVENT = """add device 1: /dev/input/event9
  bus:      0003
  vendor    046d
  product   c52b
  version   0111
  name:     "Logitech USB Receiver Mouse"
  location: "usb-xhci-hcd.0.auto-1/input1:1"
  id:       ""
  version:  1.0.1
  events:
    KEY (0001): 0110  0111  0112  0113  0114  0115  0116  0117 
                0118  0119  011a  011b  011c  011d  011e  011f 
    REL (0002): 0000  0001  0006  0008  000b  000c 
    MSC (0004): 0004 
  input props:
    <none>
add device 2: /dev/input/event3
  bus:      0018
  vendor    0000
  product   0000
  version   0000
  name:     "goodix_ts"
  location: ""
  id:       ""
  version:  1.0.1
  events:
    KEY (0001): 008f  0145  014a 
    ABS (0003): 002f  : value 0, min 0, max 9, fuzz 0, flat 0, resolution 0
                0035  : value 0, min 0, max 17279, fuzz 0, flat 0, resolution 0
                0036  : value 0, min 0, max 39167, fuzz 0, flat 0, resolution 0
  input props:
    INPUT_PROP_DIRECT
add device 3: /dev/input/event11
  bus:      0005
  vendor    045e
  product   0b13
  version   0509
  name:     "Xbox Wireless Controller"
  location: "aa:bb:cc:dd:ee:ff"
  id:       "11:22:33:44:55:66"
  version:  1.0.1
  events:
    KEY (0001): 00a7  0130* 0131  0132  0133  0134  0135  0136 
                0137  0138  0139  013a  013b  013c  013d  013e 
    ABS (0003): 0000  : value 32768, min 0, max 65535, fuzz 255, flat 4095, resolution 0
                0001  : value 32768, min 0, max 65535, fuzz 255, flat 4095, resolution 0
                0002  : value 0, min 0, max 65535, fuzz 255, flat 4095, resolution 0
                0005  : value 0, min 0, max 65535, fuzz 255, flat 4095, resolution 0
                0009  : value 0, min 0, max 1023, fuzz 3, flat 63, resolution 0
                000a  : value 0, min 0, max 1023, fuzz 3, flat 63, resolution 0
                0010  : value 0, min -1, max 1, fuzz 0, flat 0, resolution 0
                0011  : value 0, min -1, max 1, fuzz 0, flat 0, resolution 0
  input props:
    <none>
add device 4: /dev/input/event0
  bus:      0000
  vendor    0000
  product   0000
  version   0000
  name:     "gpio-keys"
  location: "gpio-keys/input0"
  id:       ""
  version:  1.0.1
  events:
    KEY (0001): 0073  0074 
  input props:
    <none>
"""
