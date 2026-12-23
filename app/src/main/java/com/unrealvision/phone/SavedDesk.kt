package com.unrealvision.phone

import android.content.Context
import com.unrealvision.core.desk.Workspace
import com.unrealvision.core.workspace.SafeFile
import java.io.File

/** The desktop that would come back with the next session, for the page that offers it. */
object SavedDesk {
    /** Where [com.unrealvision.session.WorkspaceKeeper] writes it. */
    fun file(context: Context) = SafeFile(File(File(context.filesDir, "workspace"), "current.txt"))

    fun load(context: Context): Workspace? = file(context).load { Workspace.parse(it) }

    /** The next session begins with an empty desktop. */
    fun forget(context: Context) = file(context).delete()
}
