package com.unrealvision.privileged

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle

/**
 * The door through which the helper process hands its binder to the app.
 *
 * It has to be reachable from another uid, so it is exported, but guarded twice: the manifest
 * demands a permission only the system and the shell hold, and [call] accepts nothing from
 * callers other than shell or root. A binder smuggled in by an ordinary app is never accepted.
 */
class ServerProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val caller = Binder.getCallingUid()
        if (caller != SHELL_UID && caller != ROOT_UID) throw SecurityException("uid $caller is not the helper")
        if (method == ServerMain.METHOD_ATTACH && extras != null) PrivilegedClient.onServerArrived(extras)
        return Bundle()
    }

    override fun query(uri: Uri, projection: Array<String>?, selection: String?, args: Array<String>?, order: String?): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, args: Array<String>?): Int = 0

    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<String>?): Int = 0

    private companion object {
        const val ROOT_UID = 0
        const val SHELL_UID = 2000
    }
}
