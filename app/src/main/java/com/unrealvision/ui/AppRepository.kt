package com.unrealvision.ui

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import java.util.concurrent.Executors

/** One launchable app. The icon is filled in by [AppRepository] as soon as it has been rendered. */
class AppEntry(
    val label: String,
    val component: ComponentName,
    /** It asks to be shown upright, as on a phone in the hand. */
    val upright: Boolean = false,
) {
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

    private val UPRIGHT = setOf(
        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
        ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT,
    )

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val waiting = ArrayList<(List<AppEntry>) -> Unit>()
    private var apps: List<AppEntry>? = null

    /** Something was installed or removed since [apps] were read; for [find] they do until the next are there. */
    private var stale = false
    private var loading = false
    var failed = false
        private set

    /** Calls [done] on the main thread with all launchable apps, sorted by name. */
    fun load(context: Context, done: (List<AppEntry>) -> Unit) {
        apps?.takeUnless { stale }?.let {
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
                stale = false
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

    /** The next [load] reads the list anew and sees newly installed apps. */
    fun invalidate() {
        stale = true
        version++
    }

    fun find(packageName: String): AppEntry? = apps?.firstOrNull { it.packageName == packageName }

    /** [all] with the recently used apps first, in the order of [recentPackages]. */
    fun withRecentFirst(all: List<AppEntry>, recentPackages: List<String>): List<AppEntry> {
        if (recentPackages.isEmpty()) return all
        val recent = recentPackages.mapNotNull { name -> all.firstOrNull { it.packageName == name } }
        return recent + all.filter { it !in recent }
    }

    /** Every icon as a disc, whatever shape the phone's own launcher gives them. */
    private fun round(drawable: Drawable): Bitmap {
        val square = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(square)
        val layers = (drawable as? AdaptiveIconDrawable)?.let { listOfNotNull(it.background, it.foreground) }.orEmpty()
        if (layers.isNotEmpty()) {
            // The layers reach a quarter beyond what is shown of them, on every side.
            val spare = (ICON_SIZE * AdaptiveIconDrawable.getExtraInsetFraction()).toInt()
            for (layer in layers) {
                layer.setBounds(-spare, -spare, ICON_SIZE + spare, ICON_SIZE + spare)
                layer.draw(canvas)
            }
        } else {
            canvas.drawColor(Color.WHITE)
            val margin = ICON_SIZE / 6
            drawable.setBounds(margin, margin, ICON_SIZE - margin, ICON_SIZE - margin)
            drawable.draw(canvas)
        }
        val disc = Bitmap.createBitmap(ICON_SIZE, ICON_SIZE, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = BitmapShader(square, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        Canvas(disc).drawCircle(ICON_SIZE / 2f, ICON_SIZE / 2f, ICON_SIZE / 2f - 0.5f, paint)
        square.recycle()
        return disc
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
            val entry = AppEntry(label, ComponentName(activity.packageName, activity.name), activity.screenOrientation in UPRIGHT)
            entry.icon = try {
                round(info.loadIcon(packageManager))
            } catch (t: Throwable) {
                null
            }
            entries += entry
        }
        entries.sortBy { it.label.lowercase() }
        return entries
    }
}
