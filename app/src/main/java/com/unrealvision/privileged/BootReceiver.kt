package com.unrealvision.privileged

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.unrealvision.adb.AccessLog

/**
 * Starts the helper process again after a reboot. That needs one Wi‑Fi network, so the start is
 * left to [AccessJob], which Android runs as soon as the phone is on one — right away if it
 * already is. Once the helper runs it needs no network, so everything keeps working on the go.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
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
                val job = JobInfo.Builder(JOB_ID, ComponentName(context, AccessJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setBackoffCriteria(30_000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .build()
                scheduler.schedule(job)
            } catch (t: Throwable) {
                AccessLog.fail("планирование запуска после включения", t)
            }
        }
    }
}
