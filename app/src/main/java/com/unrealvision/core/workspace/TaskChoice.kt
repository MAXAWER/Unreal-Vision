package com.unrealvision.core.workspace

/** A task of the phone as the helper reports it, one line of text each. */
data class TaskLine(
    val id: Int,
    /** -1: only among the recent ones, not running anywhere. */
    val display: Int,
    val packageName: String,
    val visible: Boolean = false,
    /** Has activities; a recent task that was only read back from flash has none. */
    val running: Boolean = true,
) {
    fun encode(): String = "$id\t$display\t$packageName\t${if (visible) 1 else 0}\t${if (running) 1 else 0}"

    companion object {
        fun decode(line: String): TaskLine? {
            val p = line.split('\t')
            if (p.size < 5 || p[2].isEmpty()) return null
            return TaskLine(p[0].toIntOrNull() ?: return null, p[1].toIntOrNull() ?: return null, p[2], p[3] == "1", p[4] == "1")
        }
    }
}

/** How a window gets its app. */
sealed interface TaskChoice {
    /** It is already there. */
    data class Keep(val task: Int) : TaskChoice

    /** A running or recent task goes there, with what it was doing. */
    data class Bring(val task: Int) : TaskChoice

    /** It is in front on the phone: not taken away without being asked. */
    data class InUse(val task: Int) : TaskChoice

    /** From its launcher icon. */
    data object Start : TaskChoice

    companion object {
        /**
         * Chooses for a window of [packageName] on [display] whose task is, or was, [savedTask].
         * [ours] are the windows' displays; what is in another window is left alone, unless it is
         * that very task. With [polite] an app that is in front on the phone stays there.
         */
        fun of(packageName: String, savedTask: Int, display: Int, tasks: List<TaskLine>, ours: Set<Int>, polite: Boolean): TaskChoice {
            tasks.firstOrNull { it.id == savedTask && it.packageName == packageName && it.running && it.display != display && it.display in ours }
                ?.let { return Bring(it.id) }
            val mine = tasks.filter { it.packageName == packageName && (it.display == display || it.display !in ours) }
            mine.firstOrNull { it.display == display && it.running }?.let { return Keep(it.id) }
            val best = mine.sortedWith(compareBy({ !it.running }, { it.id != savedTask })).firstOrNull() ?: return Start
            if (polite && best.running && best.visible && best.display == PHONE) return InUse(best.id)
            return Bring(best.id)
        }

        private const val PHONE = 0
    }
}
