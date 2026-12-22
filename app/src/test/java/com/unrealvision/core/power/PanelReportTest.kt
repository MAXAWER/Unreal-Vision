package com.unrealvision.core.power

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PanelReportTest {
    private fun text(phone: String, glasses: String, awake: Boolean = true) = """
        awake=$awake
        Display 4630946545580055169
            connectionType=Internal
            name="Built-in Screen"
            powerMode=$phone
        Display 4619827677550801152
            connectionType=External
            name="nreal air"
            powerMode=$glasses
        Virtual Display 11529215046312967168
            name="UnrealVision#1"
            powerMode=OFF
    """.trimIndent()

    @Test fun `phone dark and glasses lit is what is wanted`() {
        val report = PanelReport.parse(text("OFF", "ON"))
        assertTrue(report.awake)
        assertEquals(
            listOf(PanelState("Built-in Screen", false, true), PanelState("nreal air", true, false)),
            report.panels,
        )
        assertFalse(report.glassesDark)
    }

    @Test fun `glasses that went dark along are noticed`() {
        assertTrue(PanelReport.parse(text("OFF", "OFF")).glassesDark)
        assertTrue(PanelReport.parse(text("0", "0")).glassesDark)
    }

    @Test fun `a virtual display says nothing about a panel`() {
        assertEquals(2, PanelReport.parse(text("ON", "ON")).panels.size)
        assertFalse(PanelReport.parse(text("ON", "ON")).glassesDark)
    }

    @Test fun `a sleeping phone is told from a dark one`() {
        assertFalse(PanelReport.parse(text("OFF", "OFF", awake = false)).awake)
    }

    @Test fun `without an answer nothing is claimed`() {
        for (text in listOf("", "awake=true", "Display 1\n    name=\"?\"\n")) {
            val report = PanelReport.parse(text)
            assertTrue(report.awake)
            assertFalse(report.glassesDark)
        }
    }

    @Test fun `the shell pattern finds the lines that are read`() {
        val pattern = Regex(PanelReport.LINES)
        assertTrue(text("ON", "OFF").lines().drop(1).all { pattern.containsMatchIn(it) })
        assertFalse(pattern.containsMatchIn("    colorModes="))
    }
}
