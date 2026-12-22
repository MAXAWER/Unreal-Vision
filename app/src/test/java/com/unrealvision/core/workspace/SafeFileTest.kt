package com.unrealvision.core.workspace

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SafeFileTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun theNewestReadableTextWins() {
        val path = File(folder.root, "deep/current.json")
        val file = SafeFile(path)
        assertNull(file.load { it })
        file.write("one")
        file.write("two")
        assertEquals("two", file.load { it })
        // Torn by a failing flash or edited by hand: the one before is used.
        path.writeText("tw")
        assertEquals("one", file.load { text -> text.takeIf { it.length == 3 } })
        path.delete()
        assertEquals("one", file.load { it })
        file.delete()
        assertNull(file.load { it })
    }

    @Test
    fun aHalfWrittenNewFileIsNeverRead() {
        val path = File(folder.root, "current.json")
        SafeFile(path).write("good")
        File(path.path + ".next").writeText("ha")
        assertEquals("good", SafeFile(path).load { it })
        SafeFile(path).write("better")
        assertEquals("better", SafeFile(path).load { it })
    }
}
