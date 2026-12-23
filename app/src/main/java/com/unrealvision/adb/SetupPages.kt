package com.unrealvision.adb

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import com.unrealvision.core.start.SetupStep
import com.unrealvision.privileged.PrivilegedClient

/** Which step of the set-up is due, read from the phone's own switches, and where in its settings that is. */
object SetupPages {
    fun due(context: Context): SetupStep = SetupStep.due(
        developer = developerOptionsOn(context),
        wireless = PrivilegedClient.isWirelessDebuggingOn,
        working = Pairing.step == Pairing.Step.WORKING || PrivilegedClient.state == PrivilegedClient.State.STARTING,
        ready = PrivilegedClient.isReady,
    )

    private fun developerOptionsOn(context: Context): Boolean =
        Settings.Global.getInt(context.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) == 1

    /** The phone's settings with the row of [step] scrolled to and lit up, where they can do that. */
    fun settings(step: SetupStep): Intent = when (step) {
        SetupStep.DEVELOPER -> at(Settings.ACTION_DEVICE_INFO_SETTINGS, "build_number")
        else -> at(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS, "toggle_adb_wireless")
    }

    private fun at(action: String, row: String) = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).apply {
        putExtra(ROW, row)
        putExtra(":settings:show_fragment_args", Bundle().also { it.putString(ROW, row) })
    }

    private const val ROW = ":settings:fragment_args_key"
}
