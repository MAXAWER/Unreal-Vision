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
import android.os.IBinder
import android.util.Log
import com.unrealvision.R
import com.unrealvision.phone.MainActivity

/**
 * Carries the pairing flow while the user is in the system Settings.
 *
 * The pairing code is only valid while its dialog stays on screen, and leaving Settings closes
 * that dialog. So the code is asked for where the user can type without leaving: in a
 * notification with a reply field.
 */
class PairingService : Service() {
    private val listener: () -> Unit = { update() }
    private var lastStep = Pairing.Step.IDLE

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Сопряжение с телефоном", NotificationManager.IMPORTANCE_HIGH),
        )
        Pairing.addListener(listener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CODE -> {
                val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_CODE)?.toString().orEmpty()
                Pairing.submit(this, code)
            }
            ACTION_CANCEL -> Pairing.cancel()
            else -> Pairing.begin(this)
        }
        // A service started as a foreground service must enter the foreground, even to stop.
        try {
            val notification = build()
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
        Pairing.removeListener(listener)
        super.onDestroy()
    }

    private fun update() {
        val manager = getSystemService(NotificationManager::class.java)
        when (Pairing.step) {
            Pairing.Step.IDLE -> finish()
            Pairing.Step.DONE, Pairing.Step.FAILED -> {
                // The result outlives the service as an ordinary notification.
                manager.notify(RESULT_ID, build())
                finish()
            }
            else -> manager.notify(NOTIFICATION_ID, build())
        }
        lastStep = Pairing.step
    }

    private fun finish() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun build(): Notification {
        val step = Pairing.step
        val immutable = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val open = PendingIntent.getActivity(
            this, 10, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), immutable,
        )
        val builder = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(getColor(R.color.accent))
            .setContentIntent(open)
            .setCategory(Notification.CATEGORY_PROGRESS)
            // Only the moment the code is wanted may make a sound or pop up.
            .setOnlyAlertOnce(!(step == Pairing.Step.CODE_NEEDED && lastStep != Pairing.Step.CODE_NEEDED))

        val title: String
        var text = Pairing.message
        when (step) {
            Pairing.Step.SEARCHING, Pairing.Step.IDLE -> {
                title = "Жду окно с кодом сопряжения"
                val hint = "Для разработчиков → Отладка по Wi‑Fi → «Подключить устройство с помощью кода». " +
                    "Код уже на экране — нажмите «Ввести код»."
                text = if (text.isEmpty()) hint else "$text\n$hint"
                // The code can be typed before the dialog was found; it waits for it.
                builder.setOngoing(true).addAction(codeAction()).addAction(cancelAction())
            }
            Pairing.Step.CODE_NEEDED -> {
                title = "Введите код сопряжения"
                if (text.isEmpty()) text = "Нажмите «Ввести код» и наберите шесть цифр из окна в настройках."
                builder.setOngoing(true).addAction(codeAction()).addAction(cancelAction())
            }
            Pairing.Step.WORKING -> {
                title = "Unreal Vision"
                builder.setOngoing(true).setProgress(0, 0, true)
            }
            Pairing.Step.DONE -> {
                title = "Готово: встроенный доступ работает"
                text = "Настройки можно закрыть. Нажмите, чтобы вернуться в Unreal Vision."
                builder.setAutoCancel(true)
            }
            Pairing.Step.FAILED -> {
                title = "Не удалось запустить встроенный доступ"
                builder.setAutoCancel(true)
            }
        }
        return builder.setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .build()
    }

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

        /** Starts watching for the pairing dialog and shows the notification. */
        fun start(context: Context): Boolean = try {
            context.getSystemService(NotificationManager::class.java).cancel(RESULT_ID)
            context.startForegroundService(Intent(context, PairingService::class.java))
            true
        } catch (t: Throwable) {
            Log.w(TAG, "could not start the pairing service: $t")
            false
        }
    }
}
