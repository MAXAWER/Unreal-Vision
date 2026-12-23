package com.unrealvision

import com.unrealvision.core.desk.DeskPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefsTest {
    private val values = HashMap<String, Any?>()

    private fun prefs(vararg stored: Pair<String, Any>): Prefs {
        values.clear()
        values.putAll(stored)
        return prefsOn(memoryStore(values))
    }

    // ---- the usual settings again

    @Test
    fun resetBringsBackWhatWasChosen() {
        val prefs = prefs()
        prefs.windowSize = 1.6f
        prefs.stabilization = Stabilization.FIXED
        prefs.spaceWindowDpi = 270
        prefs.voice = true
        prefs.cursorSpeed = 1.8f
        prefs.scenery = Scenery.NIGHT
        prefs.pcFps = 120
        prefs.reset()
        assertEquals(1f, prefs.windowSize)
        assertEquals(Stabilization.FOLLOW, prefs.stabilization)
        assertEquals(200, prefs.spaceWindowDpi)
        assertFalse(prefs.voice)
        assertEquals(1f, prefs.cursorSpeed)
        assertEquals(1f, prefs.pointerSpeed)
        assertEquals(Scenery.ROOM, prefs.scenery)
        assertEquals(60, prefs.pcFps)
    }

    @Test
    fun resetLeavesTheDockTheWindowsAndTheAppsOwnNotes() {
        val prefs = prefs()
        prefs.dockApps = listOf("a", "b")
        prefs.recentApps = listOf("c")
        prefs.directApps = setOf("bank")
        prefs.firstScreens = DeskPreset.THREE
        prefs.screensOffered = true
        prefs.screenOffHintSeen = true
        prefs.pcLastHost = "desk"
        prefs.darkWays = "ways"
        prefs.densityOverridden = true
        prefs.powerButtonSetAside = true
        prefs.sessionWanted = true
        prefs.gyroBias = floatArrayOf(1f, 2f, 3f)
        val before = HashMap(values)
        prefs.reset()
        assertEquals(before, values)
    }

    @Test
    fun resetTellsOnce() {
        val prefs = prefs("window_size" to 2f, "voice" to true, "defaults_version" to 8)
        var told = 0
        prefs.addListener { told++ }
        prefs.reset()
        assertEquals(1, told)
    }

    // ---- what older versions wrote

    @Test
    fun whatCanNoLongerBeChosenIsForgotten() {
        prefs(
            "defaults_version" to 7, "pointer_style" to "MOUSE", "head_pointer_gain" to 3f, "dwell_click" to false,
            "desktop_count" to 2, "window_mode" to "DESKTOPS", "stab_auto_recenter" to false, "video_3d_swap" to true,
        ).also { assertEquals(DeskPreset.TWO, it.firstScreens) }
        for (key in listOf("pointer_style", "head_pointer_gain", "dwell_click", "desktop_count", "stab_auto_recenter", "video_3d_swap")) {
            assertFalse(key, key in values)
        }
    }

    @Test
    fun theCursorHasOneSpeedOfFive() {
        val prefs = prefs("defaults_version" to 7, "touchpad_sensitivity" to 3.2f)
        assertEquals(1.8f, prefs.touchpadSensitivity)
        assertEquals(1.8f, prefs.pointerSpeed)
        assertTrue(prefs("defaults_version" to 7).cursorSpeed in Prefs.CURSOR_SPEEDS)
    }

    @Test
    fun oddValuesOfOldAreBroughtWithinReach() {
        val prefs = prefs("defaults_version" to 7, "stab_smoothing" to 0, "glasses_fov" to 30, "screen_diagonal" to 20, "screen_distance_cm" to 1500)
        assertEquals(1, prefs.stabSmoothing)
        assertEquals(40, prefs.glassesFov)
        assertEquals(Prefs.DEFAULT_DIAGONAL, prefs.screenDiagonal)
        assertEquals(Prefs.DEFAULT_DISTANCE_CM, prefs.screenDistanceCm)
        assertEquals(Prefs.MIN_WINDOW_SIZE, prefs.windowSize)
    }

    @Test
    fun aNewInstallationIsLeftAlone() {
        prefs()
        assertEquals(setOf("defaults_version"), values.keys)
    }
}
