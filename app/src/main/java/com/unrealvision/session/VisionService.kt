package com.unrealvision.session

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.unrealvision.R
import com.unrealvision.phone.ControllerActivity
import com.unrealvision.privileged.PrivilegedClient

/**
 * Keeps the process alive while the glasses are in use, and gives the user a notification to
 * return to the controller or to stop everything.
 */
class VisionService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startPending = false
        // Always enter the foreground first: a service started as a foreground service must do so
        // even when it is about to stop again.
        if (!enterForeground(watching)) enterForeground(camera = false)
        when (intent?.action) {
            ACTION_STOP -> VisionSession.stop()
            ACTION_SCREEN_ON -> VisionSession.setScreenOff(false)
            // Android started the service again after the process was killed (null), or the helper did.
            null, ACTION_RESUME -> VisionSession.resumeIfWanted()
        }
        if (!VisionSession.active) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return if (VisionSession.active) START_STICKY else START_NOT_STICKY
    }

    /** Android gives the camera only to a service that says it uses it, and says no when the user has. */
    private fun enterForeground(camera: Boolean): Boolean = try {
        if (Build.VERSION.SDK_INT >= 34) {
            val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or if (camera) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0
            startForeground(NOTIFICATION_ID, buildNotification(), types)
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }
        true
    } catch (t: Throwable) {
        Log.w(TAG, "could not enter the foreground (camera: $camera): $t")
        false
    }

    private fun buildNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.channel_session), NotificationManager.IMPORTANCE_LOW),
        )
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, ControllerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), immutable,
        )
        val stop = PendingIntent.getService(this, 1, Intent(this, VisionService::class.java).setAction(ACTION_STOP), immutable)
        val screenOn = PendingIntent.getService(
            this, 2, Intent(this, VisionService::class.java).setAction(ACTION_SCREEN_ON), immutable,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(getColor(R.color.accent))
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.action_screen_on), screenOn).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.action_stop), stop).build())
            .build()
    }

    companion object {
        private const val TAG = "UnrealVision"
        private const val CHANNEL_ID = "session"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "com.unrealvision.STOP"
        private const val ACTION_RESUME = "com.unrealvision.RESUME"
        private const val ACTION_SCREEN_ON = "com.unrealvision.SCREEN_ON"
        private const val ACTION_WATCH = "com.unrealvision.WATCH"

        /** The phone's camera looks at the wearer. */
        private var watching = false

        /** The camera is about to be used, or no longer is; for a running session only. */
        fun watch(context: Context, on: Boolean) {
            if (watching == on) return
            watching = on
            if (!VisionSession.active) return
            startPending = true
            try {
                context.startForegroundService(Intent(context, VisionService::class.java).setAction(ACTION_WATCH))
            } catch (t: Throwable) {
                startPending = false
                Log.w(TAG, "the session service was not told about the camera: $t")
            }
        }

        /** A start was requested and the service has not entered the foreground yet. */
        private var startPending = false

        fun start(context: Context) {
            startPending = true
            try {
                context.startForegroundService(Intent(context, VisionService::class.java))
            } catch (t: Throwable) {
                startPending = false
                Log.w(TAG, "could not start the session service: $t")
                // Not allowed from the background; the shell is.
                val name = "${context.packageName}/${VisionService::class.java.name}"
                PrivilegedClient.async("", { it.exec("am start-foreground-service -n $name -a $ACTION_RESUME") }) {
                    Log.i(TAG, "session service through the helper: ${it.trim()}")
                }
            }
        }

        fun stop(context: Context) {
            // Stopping a service that still owes Android its startForeground call crashes the
            // app; such a service finds the session inactive when it starts and stops by itself.
            if (startPending) return
            context.stopService(Intent(context, VisionService::class.java))
        }
    }
}
