package com.unrealvision

import android.content.Context
import com.unrealvision.session.SessionLog
import java.io.File

/**
 * Writes down why the app went down, before it does: nobody but the user can see it happen, and all
 * they can send along is the journal.
 */
object CrashNote {
    private const val FRAMES = 14
    private const val CAUSES = 3

    private var mark: File? = null

    /** The app went down since the user was last told about it. */
    val crashed: Boolean get() = mark?.exists() == true

    /** The user knows, and has the journal before him. */
    fun told() {
        mark?.delete()
    }

    fun install(context: Context) {
        SessionLog.init(context)
        mark = File(context.filesDir, "crashed")
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                mark?.createNewFile()
                SessionLog.add("СБОЙ, поток ${thread.name}, версия ${BuildConfig.VERSION_NAME}\n${describe(error)}")
            } catch (ignored: Throwable) {
                // The crash itself matters more than the note about it.
            }
            before?.uncaughtException(thread, error)
        }
    }

    /** The error and what caused it, each with the uppermost lines of its trace: those tell where it was. */
    fun describe(error: Throwable): String {
        val text = StringBuilder()
        var next: Throwable? = error
        var count = 0
        while (next != null && count++ < CAUSES) {
            if (count > 1) text.append("  из-за ")
            text.append(next.toString().take(400)).append('\n')
            for (frame in next.stackTrace.take(FRAMES)) text.append("    ").append(frame.toString()).append('\n')
            next = next.cause?.takeIf { it !== next }
        }
        return text.toString().trimEnd()
    }
}
