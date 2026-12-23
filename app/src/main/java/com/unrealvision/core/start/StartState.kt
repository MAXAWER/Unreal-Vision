package com.unrealvision.core.start

/** How the app stands with the one right it needs. */
enum class Access {
    /** Never set up on this phone. */
    NEW,

    /** It worked once, but the phone does not know the app any more. */
    FORGOTTEN,

    /** On its way, or just being looked for. */
    STARTING,

    /** The phone was restarted, and only a Wi-Fi network brings the right back. */
    NO_WIFI,

    /** The user switched it off. */
    OFF,
    FAILED,
    READY,
}

/** What the phone knows about the right, from which [access] follows. */
data class AccessFacts(
    val ready: Boolean = false,
    val starting: Boolean = false,
    /** The phone has accepted the app's key and has not taken that back. */
    val paired: Boolean = false,
    /** The app holds what only a first start gives it. */
    val workedOnce: Boolean = false,
    val stoppedByUser: Boolean = false,
    val wifi: Boolean = true,
    /** Until the next restart the phone can be asked without a network. */
    val reachable: Boolean = false,
    /** The last attempt ended with a reason. */
    val failed: Boolean = false,
    /** It has been neither here nor there for longer than looking for it takes. */
    val overdue: Boolean = false,
) {
    val access: Access
        get() = when {
            ready -> Access.READY
            starting -> Access.STARTING
            !paired -> if (workedOnce) Access.FORGOTTEN else Access.NEW
            stoppedByUser -> Access.OFF
            // Without a network a helper that runs already is found as well: it is looked for first.
            failed || overdue -> if (wifi || reachable) Access.FAILED else Access.NO_WIFI
            else -> Access.STARTING
        }
}

/** Something the user can do on the main page, and what the button for it says. */
enum class StartMove(val title: String) {
    SET_UP("Настроить"),

    /** Without the right there are no windows, but there is a picture. */
    LOOK("Посмотреть без окон"),
    WIFI("Открыть Wi‑Fi"),
    COMPUTER("Через компьютер"),
    SWITCH_ON("Включить"),
    RETRY("Ещё раз"),
    REASON("Что случилось"),
    BEGIN("Начать"),
    RESUME("Продолжить"),
    AFRESH("Начать заново"),
    REMOTE("Открыть пульт"),
    END("Закончить"),
}

/** Everything the main page's one picture depends on. */
data class Situation(
    val access: Access,
    val glasses: Boolean = false,

    /** They hang on the cable, but the phone gives them no picture: it asks before it does, and not every one of its ports can. */
    val dark: Boolean = false,
    val running: Boolean = false,

    /** The user has ended the session a moment ago. */
    val ended: Boolean = false,

    /** Names of the windows: the open ones, the front one first; else those that would come back. */
    val windows: List<String> = emptyList(),

    /** It starts by itself when the glasses are plugged in. */
    val autoStart: Boolean = true,

    /** Why the right did not come up, in plain words. */
    val reason: String? = null,
)

/**
 * What the main page says and offers: the state in words and the one button that makes sense now.
 * Never a button that could do nothing.
 */
data class StartState(
    val title: String,
    val line: String,
    val button: StartMove? = null,
    val second: StartMove? = null,

    /** Something is under way: where the button would be, there is a sign of that. */
    val busy: Boolean = false,

    /** The glasses are there: the picture is lit. */
    val lit: Boolean = false,
) {
    companion object {
        private const val DARK = "Очки без картинки"
        private const val OTHER_PORT = "Телефон их видит, но не выводит изображение. Разрешите это, если он спрашивает, или попробуйте другой разъём."

        /** How long the page speaks of the session that was just ended. */
        const val ENDED_MS = 10_000L

        fun of(now: Situation): StartState = words(now).copy(lit = now.glasses)

        private fun words(now: Situation): StartState = when {
            now.running && now.dark -> StartState(DARK, OTHER_PORT, StartMove.REMOTE, StartMove.END)
            now.running && !now.glasses ->
                StartState("Очки отключены", "Вставьте кабель, и всё продолжится.", StartMove.REMOTE, StartMove.END)
            now.running -> StartState("Очки работают", running(now.windows), StartMove.REMOTE, StartMove.END)
            now.access == Access.READY -> ready(now)
            else -> without(now)
        }

        private fun running(windows: List<String>): String =
            if (windows.isEmpty()) "Выберите приложение в очках." else "${windows.first()} · ${Words.windows(windows.size)}"

        private fun ready(now: Situation): StartState = when {
            now.ended && now.windows.isNotEmpty() -> StartState(
                "Рабочий стол сохранён",
                Words.count(now.windows.size, "окно вернётся", "окна вернутся", "окон вернутся") + " в следующий раз.",
                StartMove.RESUME.takeIf { now.glasses },
            )
            now.dark -> StartState(DARK, OTHER_PORT)
            !now.glasses ->
                StartState("Подключите очки", if (now.autoStart) "Всё начнётся само." else "Кабель очков — в разъём телефона.")
            now.windows.isNotEmpty() ->
                StartState("С возвращением", Words.list(now.windows), StartMove.RESUME, StartMove.AFRESH)
            else -> StartState("Очки подключены", "Можно начинать.", StartMove.BEGIN)
        }

        private fun without(now: Situation): StartState = when (now.access) {
            Access.FORGOTTEN -> StartState("Введите код ещё раз", "Телефон забыл приложение. Это минута.", StartMove.SET_UP)
            Access.STARTING -> StartState("Запускаю…", "Несколько секунд.", busy = true)
            Access.NO_WIFI -> StartState(
                "Нужен Wi‑Fi на минуту",
                "После перезагрузки телефона доступ включается через любую сеть, даже без интернета.",
                StartMove.WIFI, StartMove.COMPUTER,
            )
            Access.OFF -> StartState("Доступ выключен", "Без него приложения не открываются в окнах.", StartMove.SWITCH_ON)
            Access.FAILED -> StartState(
                "Не получилось запустить", now.reason ?: "Доступ не включился.", StartMove.RETRY, StartMove.REASON,
            )
            Access.NEW, Access.READY -> StartState(
                "Рабочий стол в очках", "Осталось настроить доступ. Две минуты, один раз.",
                StartMove.SET_UP, StartMove.LOOK.takeIf { now.glasses },
            )
        }
    }
}
