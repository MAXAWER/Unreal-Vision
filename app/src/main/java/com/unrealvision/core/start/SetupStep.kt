package com.unrealvision.core.start

/**
 * The way to the right the app needs: three switches of the phone, each on a page of its own that
 * makes room for the next as soon as it is done, and a page to say so.
 */
enum class SetupStep(
    val title: String,
    val text: String,

    /** What the notification says while the user is in the phone's settings. */
    val notice: String,
) {
    DEVELOPER(
        "Включите режим разработчика",
        "Найдите «Номер сборки» и нажмите на него семь раз.",
        "Нажмите «Номер сборки» семь раз",
    ),
    WIRELESS(
        "Включите отладку по Wi‑Fi",
        "Переключатель — на странице «Для разработчиков».",
        "Включите «Отладка по Wi‑Fi»",
    ),
    CODE(
        "Введите код",
        "Нажмите «Подключить с помощью кода» и не закрывайте окно. Шесть цифр введите в уведомлении.",
        "Откройте «Подключить с помощью кода»",
    ),
    DONE("Готово", "", "Готово, можно вернуться"),
    ;

    /** "Шаг 2 из 3"; nothing on the last page. */
    val place: String get() = if (this == DONE) "" else "Шаг ${ordinal + 1} из ${DONE.ordinal}"

    companion object {
        /** What there is to do once the last page is reached; [autoStart]: glasses that are plugged in start by themselves. */
        fun next(glasses: Boolean, autoStart: Boolean): String = when {
            glasses -> "Очки подключены, можно начинать."
            autoStart -> "Подключите очки, и всё начнётся само."
            else -> "Подключите очки и нажмите «Начать»."
        }

        /**
         * The page that is due. While a code is being tried the page stays: the app itself switches
         * the debugging on and off then.
         */
        fun due(developer: Boolean, wireless: Boolean, working: Boolean, ready: Boolean): SetupStep = when {
            ready -> DONE
            working -> CODE
            !developer -> DEVELOPER
            !wireless -> WIRELESS
            else -> CODE
        }
    }
}
