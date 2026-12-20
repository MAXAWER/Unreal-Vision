package com.unrealvision.adb

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What every attempt to get the built-in access went through, step by step, in words: the
 * switches found in Settings, the ports tried, what the phone answered. Shown on the access
 * screen, where it can be copied and sent along with a question.
 *
 * Never holds key material or the pairing code. Kept in memory and in a small file, so that an
 * attempt made at boot can still be read later.
 */
object AccessLog {
    private const val TAG = "UnrealVision"
    private const val MAX_LINES = 400
    private const val FILE_NAME = "access-log.txt"

    private val lines = ArrayDeque<String>()
    private val time = SimpleDateFormat("dd.MM HH:mm:ss.SSS", Locale.US)
    private var file: File? = null
    private var loaded = false

    /** Gives the log a place on disk; call once with any context. */
    @Synchronized
    fun init(context: Context) {
        if (file != null) return
        file = File(context.applicationContext.filesDir, FILE_NAME)
        load()
    }

    @Synchronized
    fun add(text: String) {
        Log.i(TAG, "access: $text")
        val line = "${time.format(Date())}  $text"
        lines.addLast(line)
        while (lines.size > MAX_LINES) lines.removeFirst()
        try {
            file?.let { target ->
                if (target.length() > MAX_FILE_BYTES) target.writeText(lines.joinToString("\n", postfix = "\n"))
                else target.appendText(line + "\n")
            }
        } catch (t: Throwable) {
            Log.w(TAG, "access log not written: $t")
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
            file?.takeIf { it.isFile }?.readLines()?.takeLast(MAX_LINES)?.forEach { lines.addLast(it) }
        } catch (t: Throwable) {
            Log.w(TAG, "access log not read: $t")
        }
    }

    private const val MAX_FILE_BYTES = 96 * 1024L
}
