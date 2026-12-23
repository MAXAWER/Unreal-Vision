package com.unrealvision.core.workspace

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TaskChoiceTest {
    private fun choose(vararg tasks: TaskLine, polite: Boolean = true) =
        TaskChoice.of("a.b", savedTask = 10, display = 7, tasks = tasks.toList(), ours = setOf(7, 8), polite = polite)

    @Test
    fun whatIsThereStays() = assertEquals(TaskChoice.Keep(33), choose(TaskLine(10, 0, "a.b"), TaskLine(33, 7, "a.b")))

    @Test
    fun aTaskThatFellToThePhoneComesBack() {
        assertEquals(TaskChoice.Bring(10), choose(TaskLine(9, 0, "a.b"), TaskLine(10, 0, "a.b")))
        assertEquals("a running one before a remembered one", TaskChoice.Bring(9), choose(TaskLine(9, 0, "a.b"), TaskLine(10, -1, "a.b", running = false)))
        assertEquals(TaskChoice.Bring(10), choose(TaskLine(10, -1, "a.b", running = false)))
    }

    @Test
    fun whatIsInUseOnThePhoneIsNotTakenUnasked() {
        val seen = TaskLine(10, 0, "a.b", visible = true)
        assertEquals(TaskChoice.InUse(10), choose(seen))
        assertEquals(TaskChoice.Bring(10), choose(seen, polite = false))
    }

    @Test
    fun otherWindowsAndOtherAppsAreLeftAlone() {
        assertEquals(TaskChoice.Start, choose(TaskLine(12, 8, "a.b"), TaskLine(10, 0, "other")))
        assertEquals(TaskChoice.Start, choose())
    }

    @Test
    fun itsOwnTaskIsFetchedFromAnotherWindow() {
        assertEquals(TaskChoice.Bring(10), choose(TaskLine(33, 7, "a.b"), TaskLine(10, 8, "a.b")))
        assertEquals("the same number after a restart may be anybody's", TaskChoice.Start, choose(TaskLine(10, 8, "other")))
    }

    @Test
    fun linesSurviveTheTrip() {
        val line = TaskLine(812, 7, "a.b", visible = true, running = true)
        assertEquals(line, TaskLine.decode(line.encode()))
        assertNull(TaskLine.decode("812\t7"))
        assertNull(TaskLine.decode("x\t7\ta.b\t1\t1"))
    }
}
