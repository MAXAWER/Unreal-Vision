package com.unrealvision.adb

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.unrealvision.R
import com.unrealvision.core.start.SetupStep
import com.unrealvision.phone.SetupActivity
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.VisionSession

/**
 * Guides through the set-up while the user is in the phone's settings: a notification that always
 * says what the next step is and leads there.
 *
 * The code of the last step is only valid while its window stays on screen, and leaving the settings
 * closes that window. So it is asked for where the user can type without leaving: in the notification.
 */
class PairingService : Service() {
    private val listener: () -> Unit = { update() }
    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            // The switches of the phone change without telling anyone.
            if (SetupPages.due(this@PairingService) != shown) update()
            handler.postDelayed(this, POLL_MS)
        }
    }

    /** Nobody goes on: the notification is not to stay for ever. */
    private val giveUp = Runnable { cancel() }
    private var shown: SetupStep? = null
    private var shownCode = Pairing.Step.IDLE

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Настройка доступа", NotificationManager.IMPORTANCE_HIGH),
        )
        Pairing.addListener(listener)
        PrivilegedClient.addListener(listener)
        handler.post(poll)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startPending = false
        when (intent?.action) {
            ACTION_CODE -> {
                wanted = true
                val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_CODE)?.toString().orEmpty()
                Pairing.submit(this, code)
            }
            ACTION_CANCEL -> cancel()
        }
        // A service started as a foreground service must enter the foreground, even to stop.
        try {
            val notification = build(SetupPages.due(this))
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "could not enter the foreground: $t")
        }
        update()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        Pairing.removeListener(listener)
        PrivilegedClient.removeListener(listener)
        super.onDestroy()
    }

    private fun cancel() {
        wanted = false
        Pairing.cancel()
    }

    private fun update() {
        if (!wanted) return leave()
        val step = SetupPages.due(this)
        // From now on the window with the code may open at any moment.
        if (step == SetupStep.CODE && Pairing.step == Pairing.Step.IDLE) return Pairing.begin(this)
        if (step != shown) {
            handler.removeCallbacks(giveUp)
            handler.postDelayed(giveUp, PATIENCE_MS)
        }
        val manager = getSystemService(NotificationManager::class.java)
        if (step == SetupStep.DONE || Pairing.step == Pairing.Step.FAILED) {
            // The result outlives the service as an ordinary notification.
            manager.notify(RESULT_ID, build(step))
            leave()
        } else {
            manager.notify(NOTIFICATION_ID, build(step))
        }
        shown = step
        shownCode = Pairing.step
    }

    private fun leave() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun build(step: SetupStep): Notification {
        // Only something new to do may make a sound or pop up.
        val asks = Pairing.step == Pairing.Step.CODE_NEEDED || Pairing.step == Pairing.Step.SEARCHING && Pairing.message.isNotEmpty()
        val news = step != shown || asks && Pairing.step != shownCode
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(getColor(R.color.accent))
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setOnlyAlertOnce(!news)
        var title = step.notice
        var text = step.place
        when {
            step == SetupStep.DONE -> {
                text = SetupStep.next(VisionSession.glassesDisplay != null, VisionSession.prefs.autoStart)
                builder.setAutoCancel(true).setContentIntent(back())
            }
            Pairing.step == Pairing.Step.FAILED -> {
                title = "Не получилось включить доступ"
                text = Pairing.message
                builder.setAutoCancel(true).setContentIntent(back())
            }
            Pairing.step == Pairing.Step.WORKING -> {
                title = "Проверяю код…"
                builder.setOngoing(true).setProgress(0, 0, true)
            }
            step == SetupStep.CODE -> {
                // A touch must not lead away: the window with the code would close.
                if (Pairing.step == Pairing.Step.CODE_NEEDED) title = "Введите шесть цифр из окна"
                text = if (Pairing.message.isEmpty()) "${step.place}. Окно с кодом не закрывайте." else Pairing.message
                builder.setOngoing(true).addAction(codeAction()).addAction(cancelAction())
            }
            else -> builder.setOngoing(true).setContentIntent(open(SetupPages.settings(step))).addAction(cancelAction())
        }
        return builder.setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .build()
    }

    private fun back() = open(
        Intent(this, SetupActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
    )

    private fun open(intent: Intent) =
        PendingIntent.getActivity(this, 10, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun codeAction(): Notification.Action {
        // The reply is written into the intent, so this one has to be mutable.
        val mutable = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        val intent = PendingIntent.getService(
            this, 11, Intent(this, PairingService::class.java).setAction(ACTION_CODE),
            mutable or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val input = RemoteInput.Builder(KEY_CODE).setLabel("Шесть цифр").build()
        return Notification.Action.Builder(null, "Ввести код", intent).addRemoteInput(input).build()
    }

    private fun cancelAction(): Notification.Action {
        val intent = PendingIntent.getService(
            this, 12, Intent(this, PairingService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Action.Builder(null, "Отмена", intent).build()
    }

    companion object {
        private const val TAG = "UnrealVision"
        private const val CHANNEL_ID = "pairing"
        private const val NOTIFICATION_ID = 2
        private const val RESULT_ID = 3
        private const val KEY_CODE = "code"
        private const val ACTION_CODE = "com.unrealvision.PAIRING_CODE"
        private const val ACTION_CANCEL = "com.unrealvision.PAIRING_CANCEL"

        private const val POLL_MS = 1000L
        private const val PATIENCE_MS = 20 * 60_000L

        /** A start was requested and the service has not entered the foreground yet. */
        private var startPending = false

        /** Somebody is on the way through the steps. */
        private var wanted = false

        /** Shows the notification with the step that is due, and keeps it up to date. */
        fun start(context: Context): Boolean = try {
            context.getSystemService(NotificationManager::class.java).cancel(RESULT_ID)
            startPending = true
            wanted = true
            context.startForegroundService(Intent(context, PairingService::class.java))
            true
        } catch (t: Throwable) {
            startPending = false
            Log.w(TAG, "could not start the pairing service: $t")
            false
        }

        /** The set-up is over, well or not. */
        fun finish(context: Context) {
            wanted = false
            context.getSystemService(NotificationManager::class.java).cancel(RESULT_ID)
            // Stopped before it has entered the foreground, it would take the app down with it.
            if (!startPending) context.stopService(Intent(context, PairingService::class.java))
        }
    }
}
