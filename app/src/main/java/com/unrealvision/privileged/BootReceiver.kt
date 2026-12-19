package com.unrealvision.privileged

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper

/**
 * Starts the helper process again after a reboot, while the phone is most likely still at home
 * on Wi-Fi. Once it runs it needs no network, so everything keeps working on the go.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        PrivilegedClient.init(context)
        if (!PrivilegedClient.isPaired || !PrivilegedClient.canStartAlone || !PrivilegedClient.startOnBoot) return

        val pending = goAsync()
        val handler = Handler(Looper.getMainLooper())
        var finished = false
        val finish = Runnable {
            if (!finished) {
                finished = true
                pending.finish()
            }
        }
        // Stay well inside the time a receiver is allowed to take.
        handler.postDelayed(finish, 50_000)
        PrivilegedClient.ensureStarted(userInitiated = true, patient = true) { handler.post(finish) }
    }
}
