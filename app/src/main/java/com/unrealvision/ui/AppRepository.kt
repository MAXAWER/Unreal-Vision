package com.unrealvision.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/** One launchable app. The icon is filled in by [AppRepository] as soon as it has been rendered. */
class AppEntry(val label: String, val component: ComponentName) {
    val packageName: String get() = component.packageName

    @Volatile
    var icon: Bitmap? = null

    fun launchIntent(): Intent = Intent(Intent.ACTION_MAIN)
        .addCategory(Intent.CATEGORY_LAUNCHER)
        .setComponent(component)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
}

/** Loads the list of installed apps once, off the main thread, and keeps it for the process. */
object AppRepository {
    private const val ICON_SIZE = 144

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val waiting = ArrayList<(List<AppEntry>) -> Unit>()
    private var apps: List<AppEntry>? = null
    private var loading = false
    var failed = false
        private set

    /** Calls [done] on the main thread with all launchable apps, sorted by name. */
    fun load(context: Context, done: (List<AppEntry>) -> Unit) {
        apps?.let {
            done(it)
            return
        }
        waiting += done
        if (loading) return
        loading = true
        val appContext = context.applicationContext
        val requestVersion = version
        executor.execute {
            val entries = try { query(appContext) } catch (_: RuntimeException) { null }
            mainHandler.post {
                if (version != requestVersion) {
                    loading = false
                    load(appContext) {}
                    return@post
                }
                failed = entries == null
                apps = entries
                val result = entries.orEmpty()
                loading = false
                val callbacks = ArrayList(waiting)
                waiting.clear()
                for (callback in callbacks) callback(result)
            }
        }
    }

    /** Goes up whenever the list has to be loaded again. */
    var version = 0
        private set

    /** Forgets the list so the next [load] sees newly installed apps. */
    fun invalidate() {
        apps = null
        version++
    }

    fun find(packageName: String): AppEntry? = apps?.firstOrNull { it.packageName == packageName }

    /** [all] with the recently used apps first, in the order of [recentPackages]. */
    fun withRecentFirst(all: List<AppEntry>, recentPackages: List<String>): List<AppEntry> {
        if (recentPackages.isEmpty()) return all
        val recent = recentPackages.mapNotNull { name -> all.firstOrNull { it.packageName == name } }
        return recent + all.filter { it !in recent }
    }

    private fun query(context: Context): List<AppEntry> {
        val packageManager = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val entries = ArrayList<AppEntry>()
        for (info in packageManager.queryIntentActivities(intent, 0)) {
            val activity = info.activityInfo ?: continue
            if (activity.packageName == context.packageName) continue
            val label = try {
                info.loadLabel(packageManager).toString()
            } catch (t: Throwable) {
                activity.packageName
            }
            val entry = AppEntry(label, ComponentName(activity.packageName, activity.name))
            entry.icon = try {
                val drawable = info.loadIcon(packageManager)
                val bitmap = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
                drawable.setBounds(0, 0, ICON_SIZE, ICON_SIZE)
                drawable.draw(Canvas(bitmap))
                bitmap
            } catch (t: Throwable) {
                null
            }
            entries += entry
        }
        entries.sortBy { it.label.lowercase() }
        return entries
    }
}
