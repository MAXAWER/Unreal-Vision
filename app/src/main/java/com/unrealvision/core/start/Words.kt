package com.unrealvision.core.start

/** Numbers and lists as one says them. */
object Words {
    /** [n] with the form of a noun that goes with it: 1 окно, 2 окна, 5 окон. */
    fun count(n: Int, one: String, few: String, many: String): String {
        val form = when {
            n % 100 in 11..14 -> many
            n % 10 == 1 -> one
            n % 10 in 2..4 -> few
            else -> many
        }
        return "$n $form"
    }

    fun windows(n: Int): String = count(n, "окно", "окна", "окон")

    /** The first [shown] of [names], and how many more there are: "YouTube, Заметки и ещё 2". */
    fun list(names: List<String>, shown: Int = 2): String {
        val more = names.size - shown
        return when {
            // One more name says more than the word for it.
            more > 1 -> names.take(shown).joinToString(", ") + " и ещё $more"
            names.size > 1 -> names.dropLast(1).joinToString(", ") + " и " + names.last()
            else -> names.firstOrNull().orEmpty()
        }
    }
}
