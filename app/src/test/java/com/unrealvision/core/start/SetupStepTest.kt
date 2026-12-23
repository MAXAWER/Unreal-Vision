package com.unrealvision.core.start

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SetupStepTest {
    private fun due(developer: Boolean = false, wireless: Boolean = false, working: Boolean = false, ready: Boolean = false) =
        SetupStep.due(developer, wireless, working, ready)

    @Test
    fun eachPageMakesRoomForTheNext() {
        assertEquals(SetupStep.DEVELOPER, due())
        assertEquals(SetupStep.WIRELESS, due(developer = true))
        assertEquals(SetupStep.CODE, due(developer = true, wireless = true))
        assertEquals(SetupStep.DONE, due(developer = true, wireless = true, ready = true))
    }

    /** Some phones keep the switch when the developer's settings are hidden again. */
    @Test
    fun theFirstSwitchComesFirst() = assertEquals(SetupStep.DEVELOPER, due(wireless = true))

    @Test
    fun aCodeBeingTriedKeepsItsPage() = assertEquals(SetupStep.CODE, due(developer = true, working = true))

    @Test
    fun aComputerCanBringTheRightWithoutAnySwitch() = assertEquals(SetupStep.DONE, due(ready = true))

    @Test
    fun threeStepsAreCounted() {
        assertEquals(listOf("Шаг 1 из 3", "Шаг 2 из 3", "Шаг 3 из 3", ""), SetupStep.entries.map { it.place })
    }

    @Test
    fun theLastPageAsksForNothingThatIsThereAlready() {
        assertEquals("Подключите очки, и всё начнётся само.", SetupStep.next(glasses = false, autoStart = true))
        assertEquals("Подключите очки и нажмите «Начать».", SetupStep.next(glasses = false, autoStart = false))
        assertEquals("Очки подключены, можно начинать.", SetupStep.next(glasses = true, autoStart = true))
    }

    // ------------------------------------------------------------ what the app gives itself

    @Test
    fun eachIsGivenOnce() {
        assertEquals(Grant.entries, Grant.due(emptySet(), ""))
        assertEquals(listOf(Grant.OVERLAY), Grant.due(setOf(Grant.NOTIFICATIONS), ""))
        // Given before and gone: the user has switched it off.
        val given = Grant.remember("", listOf(Grant.OVERLAY))
        assertEquals(listOf(Grant.NOTIFICATIONS), Grant.due(emptySet(), given))
        assertEquals(emptyList<Grant>(), Grant.due(emptySet(), Grant.remember(given, Grant.entries)))
    }

    @Test
    fun commandsArePlain() {
        for (grant in Grant.entries) {
            val command = grant.commandFor("com.unrealvision")
            assertTrue(command, command.all { it.code in 32..126 } && "com.unrealvision" in command)
        }
    }
}
