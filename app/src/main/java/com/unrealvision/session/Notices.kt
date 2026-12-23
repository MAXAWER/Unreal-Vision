package com.unrealvision.session

import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.unrealvision.core.notice.Notice
import com.unrealvision.core.notice.NoticeFilter
import com.unrealvision.privileged.PrivilegedClient

/**
 * Hears of the phone's notifications, once the user has asked for them on the glasses. While a
 * session runs each is handed to [Notices.show]; nothing is kept, and without a session nothing is
 * even looked at.
 */
class NoticeService : NotificationListenerService() {
    private val filter by lazy { NoticeFilter(packageName) }
    private val ranking = Ranking()

    override fun onListenerConnected() {
        Notices.service = this
    }

    override fun onListenerDisconnected() {
        if (Notices.service === this) Notices.service = null
    }

    override fun onNotificationPosted(posted: StatusBarNotification, rankings: RankingMap) {
        val show = Notices.show ?: return
        val notice = read(posted, rankings)
        if (filter.wants(notice, SystemClock.uptimeMillis())) show(notice, posted.notification)
    }

    override fun onNotificationRemoved(removed: StatusBarNotification) = filter.gone(removed.key)

    private fun read(posted: StatusBarNotification, rankings: RankingMap): Notice {
        val notification = posted.notification
        val extras = notification.extras
        fun words(key: String) = extras.getCharSequence(key)?.toString()?.trim().orEmpty()
        val ranked = rankings.getRanking(posted.key, ranking)
        val flags = notification.flags
        return Notice(
            key = posted.key,
            packageName = posted.packageName,
            title = words(Notification.EXTRA_TITLE),
            text = words(Notification.EXTRA_TEXT).replace('\n', ' '),
            importance = if (ranked) ranking.importance else NotificationManager.IMPORTANCE_DEFAULT,
            allowed = !ranked || ranking.matchesInterruptionFilter(),
            ongoing = flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0 ||
                extras.containsKey(Notification.EXTRA_MEDIA_SESSION) || extras.getInt(Notification.EXTRA_PROGRESS_MAX) > 0,
            summary = flags and Notification.FLAG_GROUP_SUMMARY != 0,
            call = notification.category == Notification.CATEGORY_CALL && notification.fullScreenIntent != null,
            secret = notification.visibility == Notification.VISIBILITY_SECRET,
        )
    }
}

/** The way between Android's listener and the session, and the permission it needs. */
object Notices {
    private const val TAG = "UnrealVision"

    /** Set while a session wants to see them. */
    var show: ((Notice, Notification) -> Unit)? = null
    internal var service: NoticeService? = null

    private fun component(context: Context) = ComponentName(context, NoticeService::class.java)

    fun allowed(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(component(context))

    /** Has the helper allow it, or take the right back again; [done] hears whether that is how it stands now. */
    fun allow(context: Context, on: Boolean, done: (Boolean) -> Unit) {
        val name = component(context).flattenToString()
        PrivilegedClient.async("", { it.exec("cmd notification ${if (on) "allow_listener" else "disallow_listener"} $name") }) { answer ->
            if (answer.isNotBlank()) Log.i(TAG, "notification access: ${answer.trim()}")
            done(allowed(context) == on)
        }
    }

    /** Does what a click on it in the phone's shade would do, on [display] when that is one (-1: wherever). */
    fun open(context: Context, key: String, notification: Notification, display: Int) {
        val intent: PendingIntent = notification.contentIntent ?: return
        val options = ActivityOptions.makeBasic()
        if (display >= 0) options.launchDisplayId = display
        if (Build.VERSION.SDK_INT >= 34) {
            options.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }
        try {
            intent.send(context, 0, null, null, null, null, options.toBundle())
            if (notification.flags and Notification.FLAG_AUTO_CANCEL != 0) service?.cancelNotification(key)
        } catch (t: Throwable) {
            Log.w(TAG, "the notification would not open: $t")
        }
    }
}
