package com.unrealvision.core.input

/**
 * Collects the reports of a device that are about movement alone, for as long as the reader wants
 * to wait. A gaming mouse or a gamepad reports up to a thousand times a second; the picture
 * changes 120 times. Steps of a mouse are added up, of a stick only the last place counts.
 */
class MovementMerger {
    private val ids = IntArray(CAPACITY)
    private val values = IntArray(CAPACITY)
    private var count = 0

    /** The kernel's time of the last report taken in. */
    var timeNanos = 0L
        private set

    val pending: Boolean get() = count > 0

    /**
     * Takes one report in. False when there is more in it than movement (a button, the wheel):
     * it has to go on as it is, after what is [pending].
     */
    fun add(timeNanos: Long, ids: IntArray, values: IntArray, count: Int): Boolean {
        for (i in 0 until count) if (!isMovement(ids[i]) && ids[i] ushr 16 != MSC) return false
        this.timeNanos = timeNanos
        for (i in 0 until count) if (isMovement(ids[i])) put(ids[i], values[i])
        return true
    }

    private fun put(id: Int, value: Int) {
        var at = 0
        while (at < count && ids[at] != id) at++
        if (at == count) {
            ids[at] = id
            values[at] = 0
            count++
        }
        values[at] = if (id ushr 16 == Ev.REL) values[at] + value else value
    }

    /** What was collected, as pairs of id and value; empties the merger. */
    fun take(): IntArray {
        val out = IntArray(count * 2)
        for (i in 0 until count) {
            out[2 * i] = ids[i]
            out[2 * i + 1] = values[i]
        }
        count = 0
        return out
    }

    fun clear() {
        count = 0
    }

    private companion object {
        /** Two directions of a mouse and every axis there is. */
        const val CAPACITY = 2 + 64

        /** Serial numbers and time stamps some drivers add to every report; nobody reads them. */
        const val MSC = 0x04

        /** The directional pad is a set of buttons that calls itself an axis. */
        fun isMovement(id: Int): Boolean {
            val code = id and 0xffff
            return when (id ushr 16) {
                Ev.REL -> code == Ev.REL_X || code == Ev.REL_Y
                Ev.ABS -> code < Ev.ABS_HAT0X
                else -> false
            }
        }
    }
}
