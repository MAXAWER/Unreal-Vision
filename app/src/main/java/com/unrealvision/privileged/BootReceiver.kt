package com.unrealvision.privileged

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import com.unrealvision.Prefs
import com.unrealvision.adb.AccessLog

/**
 * After a reboot, gives the power button back should it still be set aside, and starts the helper
 * process again. That needs one Wi‑Fi network, so the start is
 * left to [AccessJob], which Android runs as soon as the phone is on one — right away if it
 * already is. Once the helper runs it needs no network, so everything keeps working on the go.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        PowerButtonSetting.restore(context, Prefs(context))
        PrivilegedClient.init(context)
        if (!PrivilegedClient.isPaired || !PrivilegedClient.canStartAlone || !PrivilegedClient.startOnBoot) return
        if (PrivilegedClient.stoppedByUser) return
        AccessLog.add("телефон включён: запуск служебного процесса, как только будет Wi‑Fi")
        AccessJob.schedule(context)
    }
}

/** One attempt to start the helper while the phone is on Wi‑Fi; repeated by Android on failure. */
class AccessJob : JobService() {
    private val handler = Handler(Looper.getMainLooper())

    override fun onStartJob(params: JobParameters): Boolean {
        PrivilegedClient.init(this)
        if (PrivilegedClient.isReady || PrivilegedClient.stoppedByUser) return false
        var finished = false
        val finish = { ok: Boolean ->
            if (!finished) {
                finished = true
                // Android retries a failed job with back-off, still only while on Wi‑Fi.
                jobFinished(params, !ok && !PrivilegedClient.stoppedByUser)
            }
        }
        handler.postDelayed({ finish(PrivilegedClient.isReady) }, TIMEOUT_MS)
        PrivilegedClient.ensureStarted(patient = true, force = true) { ok -> handler.post { finish(ok) } }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = !PrivilegedClient.isReady

    companion object {
        private const val JOB_ID = 4711
        private const val TIMEOUT_MS = 90_000L

        fun schedule(context: Context) {
            try {
                val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
                // Any Wi-Fi will do: another phone's hotspot counts as metered, and none of them
                // needs to lead to the internet.
                val wifi = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
                val job = JobInfo.Builder(JOB_ID, ComponentName(context, AccessJob::class.java))
                    .setRequiredNetwork(wifi)
                    .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .build()
                scheduler.schedule(job)
            } catch (t: Throwable) {
                AccessLog.fail("планирование запуска после включения", t)
            }
        }
    }
}
