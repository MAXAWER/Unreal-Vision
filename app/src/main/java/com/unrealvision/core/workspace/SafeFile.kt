package com.unrealvision.core.workspace

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/**
 * A small text file that is never half written: the new text goes to a file beside it, reaches the
 * flash, and takes the old one's name in one step. The text before that is kept as a second chance.
 */
class SafeFile(private val file: File) {
    private val next = File(file.path + ".next")
    private val previous = File(file.path + ".prev")

    @Throws(IOException::class)
    fun write(text: String) {
        file.parentFile?.mkdirs()
        FileOutputStream(next).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        if (file.isFile) Files.copy(file.toPath(), previous.toPath(), REPLACE_EXISTING)
        Files.move(next.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    }

    /** The newest text that [read] accepts, or null. */
    fun <T : Any> load(read: (String) -> T?): T? {
        for (candidate in listOf(file, previous)) {
            if (!candidate.isFile || candidate.length() > MAX_BYTES) continue
            val text = try {
                candidate.readText()
            } catch (e: IOException) {
                continue
            }
            read(text)?.let { return it }
        }
        return null
    }

    fun delete() {
        for (each in listOf(next, file, previous)) each.delete()
    }

    private companion object {
        const val MAX_BYTES = 1L shl 20
    }
}
