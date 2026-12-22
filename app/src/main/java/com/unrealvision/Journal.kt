package com.unrealvision

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A diary in words that the user can copy and send along with a question. Kept in memory and in a
 * small file, so that what happened in an earlier process can still be read later; only the
 * newest [maxLines] lines stay. [tag] marks its lines in the system log.
 */
open class Journal(private val fileName: String, private val maxLines: Int, private val tag: String) {
    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("dd.MM HH:mm:ss.SSS", Locale.US)
    private var file: File? = null
    private var loaded = false

    /** Gives the journal a place on disk; call once with any context. */
    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        file = File(context.applicationContext.filesDir, fileName)
        load()
    }

    @Synchronized
    fun add(text: String) {
        Log.i(TAG, "$tag: $text")
        val line = "${time.format(Date())}  $text"
        lines.addLast(line)
        while (lines.size > maxLines) lines.removeFirst()
        try {
            file?.let { target ->
                if (target.length() > MAX_FILE_BYTES) target.writeText(lines.joinToString("\n", postfix = "\n"))
                else target.appendText(line + "\n")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "$tag log not written: $t")
        }
    }

    /** One line for a failure, with the exception's class and message. */
    fun fail(step: String, t: Throwable) = add("$step: ошибка ${t.javaClass.simpleName}: ${t.message ?: "—"}")

    @Synchronized
    fun text(): String = lines.joinToString("\n")

    /** The newest [count] lines, oldest first. */
    @Synchronized
    fun tail(count: Int): List<String> = lines.toList().takeLast(count)

    @Synchronized
    fun clear() {
        lines.clear()
        try {
            file?.delete()
        } catch (ignored: Throwable) {
        }
    }

    private fun load() {
        if (loaded) return
        loaded = true
        try {
            file?.takeIf { it.isFile }?.readLines()?.takeLast(maxLines)?.forEach { lines.addLast(it) }
        } catch (t: Throwable) {
            Log.w(TAG, "$tag log not read: $t")
        }
    }

    private companion object {
        const val TAG = "UnrealVision"
        const val MAX_FILE_BYTES = 96 * 1024L
    }
}
