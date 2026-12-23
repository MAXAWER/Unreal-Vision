package com.unrealvision.core.workspace

import com.unrealvision.core.workspace.TaskWatch.Event
import com.unrealvision.core.workspace.TaskWatch.Seat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskWatchTest {
    private val watch = TaskWatch(settleMs = 700, startMs = 9_000)
    private val apps = setOf("mail", "browser", "maps")
    private val mail = Seat(1, 21, "mail")
    private val browser = Seat(2, 22, "browser")

    private fun look(now: Long, seats: List<Seat>, vararg tasks: TaskLine) = watch.look(seats, tasks.toList(), now) { it in apps }

    @Test
    fun `an app in its own window runs there`() {
        assertEquals(listOf(Event.Runs(1, 10)), look(0, listOf(mail), TaskLine(10, 21, "mail")))
        assertNull(watch.again)
    }

    @Test
    fun `an app that was left is noticed only once its window has been empty for a moment`() {
        look(0, listOf(mail), TaskLine(10, 21, "mail"))
        assertEquals(emptyList<Event>(), look(1000, listOf(mail)))
        assertEquals(1700L, watch.again)
        assertEquals(emptyList<Event>(), look(1500, listOf(mail)))
        assertEquals(listOf(Event.Left(1, onPhone = false)), look(1700, listOf(mail)))
    }

    @Test
    fun `between two of its own screens an app has not left`() {
        assertEquals(emptyList<Event>(), look(0, listOf(mail)))
        assertEquals(listOf(Event.Runs(1, 11)), look(300, listOf(mail), TaskLine(11, 21, "mail")))
        assertEquals(emptyList<Event>(), look(900, listOf(mail)))
        assertEquals(1600L, watch.again)
    }

    @Test
    fun `an app that is only just starting is given its time`() {
        val starting = mail.copy(starting = true)
        assertEquals(emptyList<Event>(), look(0, listOf(starting)))
        assertEquals(emptyList<Event>(), look(5000, listOf(starting)))
        assertEquals(listOf(Event.Left(1, onPhone = false)), look(9000, listOf(starting)))
    }

    @Test
    fun `an app opened on the phone is not gone but elsewhere`() {
        val onPhone = TaskLine(10, 0, "mail", visible = true)
        look(0, listOf(mail), onPhone)
        assertEquals(listOf(Event.Left(1, onPhone = true)), look(700, listOf(mail), onPhone))
    }

    @Test
    fun `a link opened from the mail goes to the browser's window`() {
        val tasks = arrayOf(TaskLine(20, 21, "browser", visible = true), TaskLine(10, 21, "mail"), TaskLine(19, 22, "browser"))
        assertEquals(
            listOf(Event.Stray(20, "browser"), Event.Runs(1, 10), Event.Runs(2, 19)),
            look(0, listOf(mail, browser), *tasks),
        )
        // On its way: said once, not at every change.
        assertEquals(listOf(Event.Runs(1, 10), Event.Runs(2, 19)), look(200, listOf(mail, browser), *tasks))
        // It could not be moved: asking again every few seconds would only take the focus every few seconds.
        assertEquals(listOf(Event.Runs(1, 10), Event.Runs(2, 19)), look(5000, listOf(mail, browser), *tasks))
        // It went, and later came up there once more.
        look(6000, listOf(mail, browser), TaskLine(20, 22, "browser"), TaskLine(10, 21, "mail"))
        assertEquals(3, look(9000, listOf(mail, browser), *tasks).size)
    }

    @Test
    fun `an app there was no room for is spoken of again once a window was closed`() {
        val tasks = arrayOf(TaskLine(30, 21, "maps"), TaskLine(10, 21, "mail"))
        assertEquals(Event.Stray(30, "maps"), look(0, listOf(mail, browser), *tasks, TaskLine(19, 22, "browser")).first())
        assertEquals(2, look(5000, listOf(mail, browser), *tasks, TaskLine(19, 22, "browser")).size)
        assertEquals(Event.Stray(30, "maps"), look(6000, listOf(mail), *tasks).first())
    }

    @Test
    fun `an app without a window gets one, a mere part of another stays inside`() {
        assertEquals(
            listOf(Event.Stray(30, "maps"), Event.Runs(1, 10)),
            look(0, listOf(mail), TaskLine(30, 21, "maps"), TaskLine(10, 21, "mail")),
        )
        assertEquals(
            listOf(Event.Runs(1, 10)),
            look(0, listOf(mail), TaskLine(31, 21, "file.picker"), TaskLine(10, 21, "mail")),
        )
    }

    @Test
    fun `what an app leaves in its place keeps the window`() {
        assertEquals(listOf(Event.Runs(1, 40)), look(0, listOf(mail), TaskLine(40, 21, "maps")))
    }
}
