package com.unrealvision.glasses

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.unrealvision.session.VisionSession

/** Receives the user's answer to the "allow access to the glasses" USB dialog. */
class UsbPermissionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION) VisionSession.onUsbPermissionResult()
    }

    companion object {
        const val ACTION = "com.unrealvision.USB_PERMISSION"
    }
}
