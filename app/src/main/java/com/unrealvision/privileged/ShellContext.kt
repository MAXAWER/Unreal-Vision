package com.unrealvision.privileged

import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Process

/**
 * A context that identifies itself as the shell package.
 *
 * System services check that the package name a caller passes belongs to the calling uid. The
 * privileged process runs as uid 2000 (shell), so framework managers created from this context
 * must report "com.android.shell" rather than our own package.
 */
internal class ShellContext(base: Context) : ContextWrapper(base) {

    override fun getPackageName(): String = PACKAGE_NAME

    override fun getOpPackageName(): String = PACKAGE_NAME

    override fun getAttributionSource(): AttributionSource {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return AttributionSource.Builder(Process.SHELL_UID).setPackageName(PACKAGE_NAME).build()
        }
        return super.getAttributionSource()
    }

    override fun getApplicationContext(): Context = this

    companion object {
        const val PACKAGE_NAME = "com.android.shell"

        /** The system context of the current process, for when Shizuku did not hand one over. */
        fun systemContext(): Context? = try {
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val thread = activityThreadClass.getMethod("currentActivityThread").invoke(null)
                ?: activityThreadClass.getMethod("systemMain").invoke(null)
            activityThreadClass.getMethod("getSystemContext").invoke(thread) as Context?
        } catch (t: Throwable) {
            null
        }
    }
}
