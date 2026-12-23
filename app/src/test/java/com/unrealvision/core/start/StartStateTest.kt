package com.unrealvision.core.start

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StartStateTest {
    private val desk = listOf("YouTube", "Заметки", "Код", "Почта")

    private fun check(now: Situation, title: String, line: String, button: StartMove?, second: StartMove?) {
        val state = StartState.of(now)
        assertEquals(title, state.title)
        assertEquals(line, state.line)
        assertEquals(button, state.button)
        assertEquals(second, state.second)
        assertEquals(now.glasses, state.lit)
    }

    @Test
    fun neverSetUp() {
        val line = "Осталось настроить доступ. Две минуты, один раз."
        check(Situation(Access.NEW), "Рабочий стол в очках", line, StartMove.SET_UP, null)
        check(Situation(Access.NEW, glasses = true), "Рабочий стол в очках", line, StartMove.SET_UP, StartMove.LOOK)
    }

    @Test
    fun forgotten() = check(
        Situation(Access.FORGOTTEN, glasses = true), "Введите код ещё раз", "Телефон забыл приложение. Это минута.", StartMove.SET_UP, null,
    )

    @Test
    fun startingHasNoButtonButASign() {
        check(Situation(Access.STARTING, glasses = true, windows = desk), "Запускаю…", "Несколько секунд.", null, null)
        assertTrue(StartState.of(Situation(Access.STARTING)).busy)
        assertFalse(StartState.of(Situation(Access.READY)).busy)
    }

    @Test
    fun afterARestartWithoutWifi() = check(
        Situation(Access.NO_WIFI), "Нужен Wi‑Fi на минуту",
        "После перезагрузки телефона доступ включается через любую сеть, даже без интернета.", StartMove.WIFI, StartMove.COMPUTER,
    )

    @Test
    fun switchedOffByTheUser() = check(
        Situation(Access.OFF), "Доступ выключен", "Без него приложения не открываются в окнах.", StartMove.SWITCH_ON, null,
    )

    @Test
    fun failedSaysWhy() {
        check(Situation(Access.FAILED, reason = "Телефон не ответил."), "Не получилось запустить", "Телефон не ответил.", StartMove.RETRY, StartMove.REASON)
        check(Situation(Access.FAILED), "Не получилось запустить", "Доступ не включился.", StartMove.RETRY, StartMove.REASON)
    }

    @Test
    fun readyWithoutGlassesHasNoDeadButton() {
        check(Situation(Access.READY, windows = desk), "Подключите очки", "Всё начнётся само.", null, null)
        check(Situation(Access.READY, autoStart = false), "Подключите очки", "Кабель очков — в разъём телефона.", null, null)
    }

    @Test
    fun aPortWithoutAPictureIsNamed() {
        val line = "Телефон их видит, но не выводит изображение. Разрешите это, если он спрашивает, или попробуйте другой разъём."
        check(Situation(Access.READY, dark = true, windows = desk), "Очки без картинки", line, null, null)
        check(Situation(Access.READY, dark = true, running = true), "Очки без картинки", line, StartMove.REMOTE, StartMove.END)
        check(Situation(Access.NEW, dark = true), "Рабочий стол в очках", "Осталось настроить доступ. Две минуты, один раз.", StartMove.SET_UP, null)
    }

    @Test
    fun readyWithGlasses() = check(Situation(Access.READY, glasses = true), "Очки подключены", "Можно начинать.", StartMove.BEGIN, null)

    @Test
    fun readyWithASavedDesktop() = check(
        Situation(Access.READY, glasses = true, windows = desk), "С возвращением", "YouTube, Заметки и ещё 2", StartMove.RESUME, StartMove.AFRESH,
    )

    @Test
    fun running() {
        check(Situation(Access.READY, glasses = true, running = true, windows = desk.take(3)), "Очки работают", "YouTube · 3 окна", StartMove.REMOTE, StartMove.END)
        check(Situation(Access.READY, glasses = true, running = true), "Очки работают", "Выберите приложение в очках.", StartMove.REMOTE, StartMove.END)
    }

    /** A picture without windows needs no right, and must be left from here, too. */
    @Test
    fun runningComesBeforeEverythingElse() {
        for (access in Access.entries) {
            assertEquals("Очки работают", StartState.of(Situation(access, glasses = true, running = true)).title)
            assertEquals("Очки отключены", StartState.of(Situation(access, running = true, windows = desk)).title)
        }
    }

    @Test
    fun justEnded() {
        val ended = Situation(Access.READY, glasses = true, ended = true, windows = desk)
        check(ended, "Рабочий стол сохранён", "4 окна вернутся в следующий раз.", StartMove.RESUME, null)
        check(ended.copy(glasses = false, windows = desk.take(1)), "Рабочий стол сохранён", "1 окно вернётся в следующий раз.", null, null)
        // An empty desktop is nothing to speak of.
        assertEquals("Очки подключены", StartState.of(ended.copy(windows = emptyList())).title)
        assertNull(StartState.of(ended.copy(access = Access.STARTING)).button)
    }

    // ------------------------------------------------------------ the right

    @Test
    fun accessFollowsFromTheFacts() {
        assertEquals(Access.NEW, AccessFacts().access)
        assertEquals(Access.FORGOTTEN, AccessFacts(workedOnce = true).access)
        assertEquals(Access.STARTING, AccessFacts(starting = true, paired = true, wifi = false).access)
        assertEquals(Access.READY, AccessFacts(ready = true, stoppedByUser = true).access)
        assertEquals(Access.OFF, AccessFacts(paired = true, stoppedByUser = true, wifi = false).access)
        assertEquals(Access.NO_WIFI, AccessFacts(paired = true, wifi = false, failed = true).access)
        assertEquals(Access.FAILED, AccessFacts(paired = true, wifi = false, reachable = true, failed = true).access)
    }

    /** Looking for the helper that runs already takes a moment, in which nothing has failed yet. */
    @Test
    fun aMomentOfNothingIsNoFailure() {
        assertEquals(Access.STARTING, AccessFacts(paired = true).access)
        // Nor is the network missing before it is known that it is needed.
        assertEquals(Access.STARTING, AccessFacts(paired = true, wifi = false).access)
        assertEquals(Access.NO_WIFI, AccessFacts(paired = true, wifi = false, overdue = true).access)
        assertEquals(Access.FAILED, AccessFacts(paired = true, overdue = true).access)
    }

    @Test
    fun onlyTheWorstFault() {
        assertNull(Fault.worst(emptySet()))
        assertEquals(Fault.GLASSES, Fault.worst(setOf(Fault.NOTIFICATIONS, Fault.GLASSES, Fault.CONTROLS)))
    }
}
