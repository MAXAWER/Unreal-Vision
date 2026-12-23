package com.unrealvision.core.desk

import com.unrealvision.core.IRect
import com.unrealvision.core.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkspaceTest {
    private val desk = Workspace(
        screens = listOf(DeskScreen(1, 1600, 900, -0.3, 0.02), DeskScreen(4, 900, 1600, 0.4, 0.0, 0.8)),
        windows = listOf(
            SavedWindow("com.video/com.video.Main", "Видео = 100 %\nвечером", 7, 1204, 1392, 784, yaw = 0.25, pitch = -0.01, zoom = 1.5),
            SavedWindow("com.notes/.Edit", "", 2, -1, 800, 900, screen = 1, zone = Zone.LEFT),
            SavedWindow("com.chat/.Chat", "Чат", 3, 88, 500, 700, screen = 4, loose = IRect(10, 20, 510, 720), minimized = true),
            SavedWindow("com.map/.Map", "Карта", width = 1920, height = 1080, restore = Size(1392, 784)),
            SavedWindow("com.clock/.Clock\$Big", "Часы", 9, width = 640, height = 360, yaw = 0.2, pitch = 0.1, zoom = 0.4, pinned = true),
        ),
        focused = 1,
        front = -0.125,
        boot = 41,
    )

    @Test
    fun `everything that stood there is read back`() {
        assertEquals(desk, Workspace.parse(desk.format()))
        assertEquals(Workspace(), Workspace.parse(Workspace().format()))
    }

    @Test
    fun `windows that were not opened again stay in the file`() {
        val now = Workspace(
            desk.screens, listOf(SavedWindow("com.mail/.Mail", key = 1, width = 800, height = 600), SavedWindow("com.chat/.Chat", key = 2)), focused = 0,
        )
        val kept = requireNotNull(Workspace.parse(now.withUnopened(desk.windows).format()))
        assertEquals(
            "each app once, as it is now where it is open",
            listOf("com.video", "com.notes", "com.map", "com.clock", "com.mail", "com.chat"), kept.windows.map { it.packageName },
        )
        assertEquals("com.mail", kept.windows[kept.focused].packageName)
        assertEquals(desk.windows[1].zone, kept.windows[1].zone)
        assertEquals("a display is only taken over by who is on it", listOf(0, 0, 0, 0, 1, 2), kept.windows.map { it.key })
        assertEquals(-1, now.copy(focused = -1).withUnopened(desk.windows).focused)
    }

    @Test
    fun `text that is no workspace is told apart from an empty one`() {
        assertNull(Workspace.parse(null))
        assertNull(Workspace.parse(""))
        assertNull(Workspace.parse("{\"version\":1}"))
        assertTrue(requireNotNull(Workspace.parse("desk v=1")).isEmpty)
    }

    @Test
    fun `what a newer app added is passed over`() {
        val text = "desk v=7 front=0.5 mood=calm\nwidget kind=clock\nscreen id=2 w=1600 h=900 curve=3\nwindow app=a.b/.C w=800 h=600 glow=1"
        val read = requireNotNull(Workspace.parse(text))
        assertEquals(0.5, read.front, 0.0)
        assertEquals(listOf(2), read.screens.map { it.id })
        assertEquals(listOf("a.b"), read.windows.map { it.packageName })
    }

    @Test
    fun `damaged lines cost only themselves`() {
        val text = """
            desk v=1 front=NaN
            screen id=x w=1600 h=900
            screen id=1 w=1600
            screen id=1 w=999999 h=1 yaw=Infinity
            screen id=1 w=1600 h=900
            window title=nothing
            window app=noslash w=1 h=1
            window app=a.b/.C w=-5 h=700 zoom=900 zone=0.5,0,0.2,1 loose=5,5,1,1 back=0,0 screen=9
            garbage
        """.trimIndent()
        val read = requireNotNull(Workspace.parse(text))
        assertEquals(0.0, read.front, 0.0)
        assertEquals(1, read.screens.size)
        assertEquals(DeskScreen.MAX_WIDTH, read.screens[0].width)
        assertEquals(0.0, read.screens[0].yaw, 0.0)
        val window = read.windows.single()
        assertEquals(0, window.width)
        assertEquals(5.0, window.zoom, 0.0)
        assertNull(window.zone)
        assertNull(window.loose)
        assertNull(window.restore)
        assertEquals("its screen is not there", 0, window.screen)
    }

    @Test
    fun `two windows never claim one display`() {
        val read = requireNotNull(Workspace.parse("desk v=1\nwindow app=a.b/.C key=4\nwindow app=d.e/.F key=4 task=-9\nwindow app=g.h/.I key=-3"))
        assertEquals(listOf(4, 0, 0), read.windows.map { it.key })
        assertEquals(-1, read.windows[1].task)
    }

    @Test
    fun `nothing that is no app's name gets through`() {
        for (name in listOf("a.b/.C%0020-d", "a.b", "/C", "a.b/", "a.b/.C;reboot", "a.b/\$(id)")) {
            assertTrue(name, requireNotNull(Workspace.parse("desk v=1\nwindow app=$name")).windows.isEmpty())
        }
    }

    @Test
    fun `a file with thousands of windows opens only a few`() {
        val text = "desk v=1\n" + "window app=a.b/.C w=800 h=600\n".repeat(5000)
        assertTrue(requireNotNull(Workspace.parse(text)).windows.size <= 24)
    }

    @Test
    fun `a percent sign that is no escape stays one`() {
        assertNotNull(Workspace.parse("desk v=1\nwindow app=a.b/.C title=100%"))
        assertEquals("100%", Workspace.parse("desk v=1\nwindow app=a.b/.C title=100%")!!.windows[0].title)
        assertEquals("%zz", Workspace.parse("desk v=1\nwindow app=a.b/.C title=%zz")!!.windows[0].title)
    }
}
