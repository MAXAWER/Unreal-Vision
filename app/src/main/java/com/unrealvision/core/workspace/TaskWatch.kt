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

    /** The strays that were spoken of already, for as long as they stay where they are. */
    private val sentHome = HashSet<Int>()
    private var seatsBefore = 0

    /** When to look again even if nothing is said to have changed by then; null: no need. */
    var again: Long? = null
        private set

    /** [standsAlone]: a package is an app of its own, with an icon, and not merely a part of others. */
    fun look(seats: List<Seat>, tasks: List<TaskLine>, now: Long, standsAlone: (String) -> Boolean): List<Event> {
        val events = ArrayList<Event>()
        again = null
        // With a window less there may be room now for one that had to stay.
        if (seats.size < seatsBefore) sentHome.clear()
        seatsBefore = seats.size
        val astray = HashSet<Int>()
        emptySince.keys.retainAll(seats.map { it.key }.toSet())
        for (seat in seats) {
            val here = tasks.filter { it.running && it.display == seat.display }
            val own = here.firstOrNull { it.packageName == seat.packageName }
            val (strays, staying) = here.partition { task ->
                task.packageName != seat.packageName &&
                    // What an app leaves behind in its place, having gone itself, stays there.
                    (seats.any { it.packageName == task.packageName } || own != null && standsAlone(task.packageName))
            }
            for (stray in strays) {
                astray += stray.id
                if (sentHome.add(stray.id)) events += Event.Stray(stray.id, stray.packageName)
            }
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
        sentHome.retainAll(astray)
        return events
    }

    private companion object {
        const val PHONE = 0
    }
}
