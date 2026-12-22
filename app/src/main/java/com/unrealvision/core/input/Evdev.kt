package com.unrealvision.core.input

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Numbers of Linux's input-event-codes.h that are needed here. Pure Kotlin: no Android in it. */
object Ev {
    const val SYN = 0x00
    const val KEY = 0x01
    const val REL = 0x02
    const val ABS = 0x03
    const val SW = 0x05

    const val SYN_REPORT = 0
    const val SYN_DROPPED = 3

    const val REL_X = 0x00
    const val REL_Y = 0x01
    const val REL_HWHEEL = 0x06
    const val REL_WHEEL = 0x08
    const val REL_WHEEL_HI_RES = 0x0b
    const val REL_HWHEEL_HI_RES = 0x0c

    const val ABS_X = 0x00
    const val ABS_Y = 0x01
    const val ABS_Z = 0x02
    const val ABS_RX = 0x03
    const val ABS_RY = 0x04
    const val ABS_RZ = 0x05
    const val ABS_GAS = 0x09
    const val ABS_BRAKE = 0x0a
    const val ABS_HAT0X = 0x10
    const val ABS_HAT0Y = 0x11
    const val ABS_MT_POSITION_X = 0x35
    const val ABS_MT_POSITION_Y = 0x36

    const val KEY_ENTER = 28
    const val KEY_SPACE = 57
    const val KEY_VOLUMEDOWN = 114
    const val KEY_VOLUMEUP = 115
    const val KEY_POWER = 116

    const val BTN_MISC = 0x100
    const val BTN_LEFT = 0x110
    const val BTN_RIGHT = 0x111
    const val BTN_MIDDLE = 0x112
    const val BTN_SIDE = 0x113
    const val BTN_EXTRA = 0x114
    const val BTN_FORWARD = 0x115
    const val BTN_BACK = 0x116
    const val BTN_TASK = 0x117
    const val BTN_TRIGGER = 0x120
    const val BTN_SOUTH = 0x130
    const val BTN_EAST = 0x131
    const val BTN_NORTH = 0x133
    const val BTN_WEST = 0x134
    const val BTN_TL = 0x136
    const val BTN_TR = 0x137
    const val BTN_TL2 = 0x138
    const val BTN_TR2 = 0x139
    const val BTN_SELECT = 0x13a
    const val BTN_START = 0x13b
    const val BTN_MODE = 0x13c
    const val BTN_THUMBL = 0x13d
    const val BTN_THUMBR = 0x13e
    const val BTN_TOOL_FINGER = 0x145
    const val BTN_TOUCH = 0x14a
    const val BTN_DPAD_UP = 0x220
    const val BTN_DPAD_DOWN = 0x221
    const val BTN_DPAD_LEFT = 0x222
    const val BTN_DPAD_RIGHT = 0x223

    const val PROP_POINTER = 0x00
    const val PROP_DIRECT = 0x01
    const val PROP_ACCELEROMETER = 0x06

    const val BUS_USB = 0x03
    const val BUS_BLUETOOTH = 0x05
    const val BUS_VIRTUAL = 0x06

    fun id(type: Int, code: Int): Int = (type shl 16) or code

    // ioctl numbers for a 4 byte argument; see EvdevHub for why nothing longer is asked for.
    /** _IOW('E', 0x90, int) */
    const val EVIOCGRAB = 0x40044590
}

/**
 * Cuts what read() on /dev/input/eventN returns into frames: everything the device reported at
 * one moment, closed by SYN_REPORT. The kernel only ever hands out whole events.
 *
 * struct input_event is { long sec; long usec; u16 type; u16 code; s32 value }: 24 bytes in a
 * 64 bit process, 16 in a 32 bit one.
 */
class EvdevParser(private val is64Bit: Boolean = true) {
    interface Sink {
        /**
         * One frame of [count] events: ids as [Ev.id], and their values. The arrays are reused.
         * [timeNanos] is the kernel's clock (wall time unless asked otherwise): for differences only.
         */
        fun onFrame(timeNanos: Long, ids: IntArray, values: IntArray, count: Int)

        /** Events were lost (the reader was too slow): whatever was held down may not be any more. */
        fun onDropped()
    }

    val eventSize = if (is64Bit) 24 else 16

    private var ids = IntArray(16)
    private var values = IntArray(16)
    private var count = 0
    private var dropping = false

    fun feed(bytes: ByteArray, length: Int, sink: Sink) {
        val data = ByteBuffer.wrap(bytes, 0, length).order(ByteOrder.LITTLE_ENDIAN)
        var at = 0
        while (at + eventSize <= length) {
            val seconds: Long
            val micros: Long
            val body: Int
            if (is64Bit) {
                seconds = data.getLong(at)
                micros = data.getLong(at + 8)
                body = at + 16
            } else {
                seconds = data.getInt(at).toLong() and 0xffffffffL
                micros = data.getInt(at + 4).toLong()
                body = at + 8
            }
            val type = data.getShort(body).toInt() and 0xffff
            val code = data.getShort(body + 2).toInt() and 0xffff
            val value = data.getInt(body + 4)
            at += eventSize

            when {
                type == Ev.SYN && code == Ev.SYN_DROPPED -> {
                    // Everything up to and including the next SYN_REPORT is incomplete.
                    dropping = true
                    count = 0
                    sink.onDropped()
                }
                type == Ev.SYN && code == Ev.SYN_REPORT -> {
                    if (!dropping && count > 0) {
                        sink.onFrame(seconds * 1_000_000_000L + micros * 1000L, ids, values, count)
                    }
                    dropping = false
                    count = 0
                }
                type == Ev.SYN || dropping -> {}
                else -> {
                    if (count == ids.size) {
                        ids = ids.copyOf(count * 2)
                        values = values.copyOf(count * 2)
                    }
                    ids[count] = Ev.id(type, code)
                    values[count] = value
                    count++
                }
            }
        }
    }
}
