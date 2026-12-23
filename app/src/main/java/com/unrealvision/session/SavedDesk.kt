package com.unrealvision.session

import android.content.Context
import android.util.Log
import com.unrealvision.core.desk.Workspace
import com.unrealvision.core.workspace.SafeFile
import java.io.File
import java.util.concurrent.Executors

/**
 * The desktop that is kept from one session to the next. The one place that writes and reads it:
 * [WorkspaceKeeper] while a session runs, the phone's pages between two of them.
 */
object SavedDesk {
    private val files = Executors.newSingleThreadExecutor { Thread(it, "desk").apply { isDaemon = true } }

    /** What is on its way to the flash: until it is there, the file tells of something older. */
    private var underWay: String? = null
    private var turn = 0

    private fun file(context: Context) = SafeFile(File(File(context.filesDir, "workspace"), "current.txt"))

    /** What would come back with the next session; null when nothing is kept. */
    @Synchronized
    fun load(context: Context): Workspace? {
        val text = underWay ?: return file(context).load { Workspace.parse(it) }
        return Workspace.parse(text)
    }

    fun keep(context: Context, desk: Workspace) = send(context, desk.format())

    /** The next session begins with an empty desktop. */
    fun forget(context: Context) = send(context, "")

    @Synchronized
    private fun send(context: Context, text: String) {
        underWay = text
        val mine = ++turn
        val file = file(context)
        files.execute {
            try {
                if (text.isEmpty()) file.delete() else file.write(text)
                synchronized(this) { if (turn == mine) underWay = null }
            } catch (t: Throwable) {
                // It is still known here, for as long as the app runs.
                Log.w("UnrealVision", "the desktop was not written: $t")
            }
        }
    }
}
