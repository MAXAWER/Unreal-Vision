package com.unrealvision.privileged

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.unrealvision.Prefs
import com.unrealvision.adb.AccessLog

/**
 * Android's own setting for what a short press of the power button does. Set aside, the button
 * no longer puts the phone, and the glasses with it, to sleep; holding it and waking the phone
 * stay as they are. Read by Android since version 15.
 *
 * Unlike everything else here this outlives the app and even a reboot. So a marker is written
 * first, and whoever comes by puts the setting back: the session at its end, the app whenever its
 * process starts ([ButtonJob] sees to it that it does), the boot receiver, and the helper for what
 * it wrote itself.
 */
object PowerButtonSetting {
    private const val JOB_ID = 4712
    private const val JOB_INTERVAL_MS = 15L * 60 * 1000
    private const val NOTHING = 0

    /** It has an effect here, and could be put back by the app alone. */
    fun usable(context: Context): Boolean = Build.VERSION.SDK_INT >= 35 &&
        context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED

    /** Has a short press do nothing. For as long as there is no helper to look after the button. */
    fun setAside(context: Context, prefs: Prefs) {
        if (prefs.powerButtonSetAside || !usable(context)) return
        expect(context, prefs)
        try {
            Settings.Global.putInt(context.contentResolver, PowerKey.SETTING, NOTHING)
            AccessLog.add("кнопка питания: короткое нажатие отключено на время сеанса")
        } catch (t: Throwable) {
            AccessLog.fail("кнопка питания", t)
            forget(context, prefs)
        }
    }

    /** The helper may be about to write the setting. */
    fun expect(context: Context, prefs: Prefs) {
        prefs.powerButtonSetAside = true
        try {
            val job = JobInfo.Builder(JOB_ID, ComponentName(context, ButtonJob::class.java))
                .setPeriodic(JOB_INTERVAL_MS)
                .setPersisted(true)
                .build()
            context.getSystemService(JobScheduler::class.java)?.schedule(job)
        } catch (t: Throwable) {
            AccessLog.fail("кнопка питания: запасной возврат", t)
        }
    }

    /** The helper has put the setting back, or never touched it. */
    fun forget(context: Context, prefs: Prefs) {
        if (!prefs.powerButtonSetAside) return
        prefs.powerButtonSetAside = false
        context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
    }

    /** Gives a short press back to Android if it was set aside. */
    fun restore(context: Context, prefs: Prefs) {
        if (!prefs.powerButtonSetAside) return
        try {
            // Without a value of its own the system's default counts, as it does out of the box.
            Settings.Global.putString(context.contentResolver, PowerKey.SETTING, null)
            forget(context, prefs)
            AccessLog.add("кнопка питания: снова как обычно")
        } catch (t: Throwable) {
            // The marker stays: the next start of the process tries again.
            AccessLog.fail("кнопка питания: возврат", t)
        }
    }
}

/**
 * Scheduled for as long as the power button is set aside. It has nothing to do itself: a process
 * that has to be started for it puts the setting back first thing, and one that still runs is
 * using it.
 */
class ButtonJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean = false

    override fun onStopJob(params: JobParameters): Boolean = false
}
