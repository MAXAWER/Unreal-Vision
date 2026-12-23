package com.unrealvision.core.workspace

/**
 * Compares the phone's tasks with the windows they should be in, whenever that list has changed.
 * An app that was left is noticed a moment later, not between two of its own screens; one that was
 * opened out of another's window is told from what belongs to that window.
 */
class TaskWatch(private val settleMs: Long = 700L, private val startMs: Long = 9_000L) {
    /** A window with a display of its own; [starting]: its app was only just asked for. */
    data class Seat(val key: Int, val display: Int, val packageName: String, val starting: Boolean = false)

    sealed interface Event {
        /** [task] runs in the window [key]. */
        data class Runs(val key: Int, val task: Int) : Event

        /** Nothing runs in the window [key] any more; [onPhone]: its app is in front on the phone. */
        data class Left(val key: Int, val onPhone: Boolean) : Event

        /** [task] came up in somebody else's window, but is an app that has or deserves its own. */
        data class Stray(val task: Int, val packageName: String) : Event
    }

    private val emptySince = HashMap<Int, Long>()
    private val sentHome = HashMap<Int, Long>()

    /** When to look again even if nothing is said to have changed by then; null: no need. */
    var again: Long? = null
        private set

    /** [standsAlone]: a package is an app of its own, with an icon, and not merely a part of others. */
    fun look(seats: List<Seat>, tasks: List<TaskLine>, now: Long, standsAlone: (String) -> Boolean): List<Event> {
        val events = ArrayList<Event>()
        again = null
        sentHome.values.removeAll { now - it > SENT_MS }
        emptySince.keys.retainAll(seats.map { it.key }.toSet())
        for (seat in seats) {
            val here = tasks.filter { it.running && it.display == seat.display }
            val own = here.firstOrNull { it.packageName == seat.packageName }
            val (strays, staying) = here.partition { task ->
                task.packageName != seat.packageName &&
                    // What an app leaves behind in its place, having gone itself, stays there.
                    (seats.any { it.packageName == task.packageName } || own != null && standsAlone(task.packageName))
            }
            for (stray in strays) if (sentHome.put(stray.id, now) == null) events += Event.Stray(stray.id, stray.packageName)
            if (staying.isNotEmpty()) {
                emptySince -= seat.key
                events += Event.Runs(seat.key, (own ?: staying.first()).id)
                continue
            }
            val since = emptySince.getOrPut(seat.key) { now }
            val due = since + if (seat.starting) startMs else settleMs
            if (now < due) {
                again = minOf(again ?: due, due)
                continue
            }
            emptySince -= seat.key
            events += Event.Left(seat.key, tasks.any { it.packageName == seat.packageName && it.running && it.visible && it.display == PHONE })
        }
        return events
    }

    private companion object {
        const val PHONE = 0

        /** So long a task that was sent to its own window is given to get there. */
        const val SENT_MS = 3_000L
    }
}
