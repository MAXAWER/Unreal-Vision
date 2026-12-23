package com.unrealvision.core.start

/**
 * What the user would have to look for in the phone's settings, and the app can give itself once it
 * has access. Each of them once: what was given and is gone again, the user has taken away.
 */
enum class Grant(val title: String, private val command: String) {
    NOTIFICATIONS("Уведомления", "pm grant %s android.permission.POST_NOTIFICATIONS"),
    OVERLAY("Курсор поверх приложений", "appops set %s SYSTEM_ALERT_WINDOW allow"),
    ;

    /** The shell command that gives it to [packageName]; its complaints end up in the answer. */
    fun commandFor(packageName: String): String = command.format(packageName) + " 2>&1"

    companion object {
        /** What is missing and was not given before. [given] is what [remember] has written. */
        fun due(there: Set<Grant>, given: String): List<Grant> {
            val before = given.split('|')
            return entries.filter { it !in there && it.name !in before }
        }

        /** [given] with [more] added to it. */
        fun remember(given: String, more: Collection<Grant>): String =
            (given.split('|').filter { it.isNotEmpty() } + more.map { it.name }).distinct().joinToString("|")
    }
}
