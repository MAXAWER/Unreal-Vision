package com.unrealvision.phone

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.unrealvision.Prefs
import com.unrealvision.adb.AccessLog
import com.unrealvision.core.start.Grant
import com.unrealvision.privileged.PrivilegedClient

/**
 * Gives the app what the user would otherwise have to find in the phone's settings, once there is
 * access. Never in silence, and never a second time: see [Grant].
 */
object AutoSetup {
    fun has(context: Context, grant: Grant): Boolean = when (grant) {
        Grant.NOTIFICATIONS -> Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        Grant.OVERLAY -> Settings.canDrawOverlays(context)
    }

    /** What is missing and was not switched off by the user. */
    fun due(context: Context, prefs: Prefs): List<Grant> = Grant.due(Grant.entries.filter { has(context, it) }.toSet(), prefs.grantsGiven)

    /**
     * Gives [wanted]. What the phone let through is remembered, and so is what the user left out of
     * [asked]; what the phone refused stays due.
     */
    fun give(context: Context, prefs: Prefs, wanted: Collection<Grant>, asked: Collection<Grant> = wanted, done: () -> Unit = {}) {
        val app = context.applicationContext
        prefs.grantsGiven = Grant.remember(prefs.grantsGiven, asked - wanted.toSet())
        PrivilegedClient.ensureStarted(force = true) { ready ->
            if (!ready) return@ensureStarted done()
            val commands = wanted.filter { !has(app, it) }.joinToString("; ") { it.commandFor(app.packageName) }
            PrivilegedClient.async("", { if (commands.isEmpty()) "" else it.exec(commands) }) { answer ->
                prefs.grantsGiven = Grant.remember(prefs.grantsGiven, wanted.filter { has(app, it) })
                val state = wanted.joinToString { "${it.title}: ${if (has(app, it)) "да" else "нет"}" }
                AccessLog.add("разрешения приложению: $state${answer.trim().let { if (it.isEmpty()) "" else " ($it)" }}")
                done()
            }
        }
    }
}
