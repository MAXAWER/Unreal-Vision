package com.unrealvision.session

import android.app.ActivityManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.unrealvision.Prefs
import com.unrealvision.core.desk.SavedWindow
import com.unrealvision.core.desk.Workspace
import com.unrealvision.core.workspace.RestartGuard
import com.unrealvision.core.workspace.RestoreLevel
import com.unrealvision.core.workspace.RestoreQueue
import com.unrealvision.core.workspace.SafeFile
import com.unrealvision.core.workspace.SaveScheduler
import com.unrealvision.core.workspace.TaskLine
import com.unrealvision.core.workspace.TaskWatch
import com.unrealvision.core.workspace.WindowPhase
import com.unrealvision.privileged.ITaskWatcher
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.scene.VdWindow
import com.unrealvision.scene.WindowController
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Remembers the desktop and puts it back: after the glasses, the app, its helper or the phone were
 * away. Main thread, but for the files. The rules are in core/workspace; here they meet Android.
 */
class WorkspaceKeeper(
    context: Context,
    private val prefs: Prefs,
    private val windows: WindowController,
    private val session: Session,
) {
    /** What only the session knows. */
    interface Session {
        /** The glasses show the scene: apps can be started into it. */
        val showing: Boolean

        /** How far [window] is from the middle of the view, and whether it is in it. */
        fun distanceTo(window: VdWindow): Double
        fun inView(window: VdWindow): Boolean
        fun pictureOf(window: VdWindow): Bitmap?

        /** The desktop stands again, its apps still asleep. */
        fun onPutBack()

        /** The package is an app of its own, one that a window can be opened for. */
        fun standsAlone(packageName: String): Boolean

        /** An app came up, as [task], in the window of another: it belongs into its own. */
        fun onStray(packageName: String, task: Int)
        fun say(text: String)
    }

    private val app = context.applicationContext
    private val folder = File(app.filesDir, "workspace")
    private val current = SafeFile(File(folder, "current.txt"))
    private val guardFile = SafeFile(File(folder, "guard.txt"))
    private val pictures = File(folder, "pictures")
    private val files = Executors.newSingleThreadExecutor { Thread(it, "workspace").apply { isDaemon = true } }
    private val handler = Handler(Looper.getMainLooper())
    private val scheduler = SaveScheduler()
    private val guard = RestartGuard(guardFile.load { it })

    /** Read but not on the glasses yet; nothing is written over it meanwhile. */
    private var waiting: Workspace? = null
    private var written = ""
    private var queue: RestoreQueue? = null
    private var running = false
    private var adopting = false

    /** The last desktop went down again and again: no app is started before it is asked for. */
    private var quiet = false

    /** Windows of the last desktop that were not even shown. They stay in the file for the next time. */
    private var unopened: List<SavedWindow> = emptyList()
    private val tasks = TaskWatch()
    private val openedAt = HashMap<Int, Long>()
    private var picturesTaken = 0

    private val save = Runnable { if (scheduler.dueIn(SystemClock.uptimeMillis()) == 0L) flush() else plan() }
    private val step = object : Runnable {
        override fun run() {
            advance()
            if (queue?.isDone == false && session.showing) handler.postDelayed(this, STEP_MS)
        }
    }
    private val watch = object : Runnable {
        override fun run() {
            // One picture each time, round and round, so that a sudden end finds them all fairly new.
            if (session.showing && windows.windows.isNotEmpty()) keepPicture(windows.windows[picturesTaken++ % windows.windows.size])
            look()
            handler.postDelayed(this, WATCH_MS)
        }
    }
    private val lookSoon = Runnable { look() }

    /** Called by the helper, on a binder thread. */
    private val watcher = object : ITaskWatcher.Stub() {
        override fun onTasksChanged() {
            handler.removeCallbacks(lookSoon)
            handler.post(lookSoon)
        }
    }
    private val stood = Runnable {
        guard.settled()
        keepGuard()
    }

    // ------------------------------------------------------------ beginning and end

    /** The session starts: reads the desktop. [putBack] follows once the scene is there. */
    fun begin() {
        running = true
        quiet = false
        unopened = emptyList()
        if (waiting == null) {
            // What this process wrote last may not have reached the flash yet.
            val kept = if (prefs.restoreDesk) Workspace.parse(written) ?: current.load { Workspace.parse(it) } else null
            waiting = kept ?: Workspace()
            written = kept?.format().orEmpty()
        }
        handler.removeCallbacks(watch)
        handler.postDelayed(watch, WATCH_MS)
    }

    /** The user ends the session, on purpose. The windows' displays stay with the helper for a while. */
    fun end() {
        flush()
        running = false
        waiting = null
        queue = null
        for (task in arrayOf(save, step, watch, lookSoon, stood)) handler.removeCallbacks(task)
        PrivilegedClient.async(Unit, { it.watchTasks(null) })
        scheduler.written()
        guard.settled()
        keepGuard()
    }

    /** Puts the desktop that was read on the glasses. */
    fun putBack() {
        val saved = waiting ?: return
        if (!running || !session.showing) return
        waiting = null
        if (saved.isEmpty) {
            forgetPictures()
            // Nothing kept yet: the screens the user had before, or one to begin with.
            windows.change { apply(prefs.firstScreens) }
            session.onPutBack()
            return
        }
        val level = if (saved.windows.isEmpty()) RestoreLevel.FULL else guard.begin(System.currentTimeMillis())
        keepGuard()
        handler.removeCallbacks(stood)
        handler.postDelayed(stood, STOOD_MS)
        Log.i(TAG, "putting back ${saved.windows.size} windows on ${saved.screens.size} screens, level $level, boot ${saved.boot} -> ${bootCount()}")
        val there = ArrayList<SavedWindow>()
        var focused = -1
        quiet = level != RestoreLevel.FULL
        if (level == RestoreLevel.EMPTY) {
            unopened = saved.windows
            session.say("Прошлые окна не открыты: приложение несколько раз закрывалось вместе с ними.")
        } else {
            saved.windows.forEachIndexed { index, window ->
                val present = present(window) ?: return@forEachIndexed
                if (index == saved.focused) focused = there.size
                there += present
            }
        }
        windows.putBack(saved.copy(windows = there, focused = focused))
        forgetPictures()
        session.onPutBack()
        onHelper()
    }

    /** The app may have been updated to another activity, or removed. */
    private fun present(window: SavedWindow): SavedWindow? {
        val component = ComponentName.unflattenFromString(window.app) ?: return null
        return try {
            app.packageManager.getActivityInfo(component, 0)
            window
        } catch (e: PackageManager.NameNotFoundException) {
            val other = app.packageManager.getLaunchIntentForPackage(component.packageName)?.component
            Log.i(TAG, "${window.app} is gone, instead: $other")
            other?.let { window.copy(app = it.flattenToString(), task = -1) }
        }
    }

    // ------------------------------------------------------------ bringing the apps back

    /** The helper came or went. */
    fun onHelper() {
        if (!running) return
        if (!PrivilegedClient.isReady) {
            handler.removeCallbacks(step)
            queue = null
            return
        }
        PrivilegedClient.async(Unit, {
            it.keepSession(true, KEEP_SECONDS, prefs.closeAppsWithWindow)
            it.watchTasks(watcher)
        })
        // Until the desktop is on the glasses nobody can tell whose displays there are.
        if (adopting || waiting != null) return
        adopting = true
        PrivilegedClient.async<Pair<List<String>, List<TaskLine>>?>(null, { service ->
            service.listVirtualDisplays() to service.listTasks().mapNotNull { TaskLine.decode(it) }
        }) { found ->
            adopting = false
            // Asked before the session was ended and begun anew: the windows are yet to be put back.
            if (found == null || !running || waiting != null) return@async
            val (displays, tasks) = found
            Log.i(TAG, "helper keeps ${displays.size} displays")
            for (orphan in windows.adopt(displays, tasks)) PrivilegedClient.async(Unit, { it.closeVirtualDisplay(orphan, prefs.closeAppsWithWindow) })
            // Windows that slept since before, or fell asleep when the helper went, are woken in turn.
            if (queue == null || queue?.isDone == true) {
                val asleep = windows.windows.filter { it.phase == WindowPhase.ASLEEP && !it.minimized && (it.fell || !quiet) }
                queue = RestoreQueue(
                    RestoreQueue.order(asleep.associate { it.key to session.distanceTo(it) }, windows.focused?.key ?: -1),
                    asleep.filter { it === windows.focused || session.inView(it) }.map { it.key }.toSet(),
                )
            }
            handler.removeCallbacks(step)
            handler.post(step)
        }
    }

    private fun advance() {
        val line = queue ?: return
        if (!running || !session.showing || !PrivilegedClient.isReady || adopting) return
        val now = SystemClock.uptimeMillis()
        val key = line.next(now, strained()) ?: return
        val window = windows.windows.firstOrNull { it.key == key }
        val component = window?.component
        if (window == null || component == null || window.phase == WindowPhase.LIVE) return line.settled(key, now)
        if (guard.isHeld(component)) {
            line.settled(key, now)
            windows.settle(window, WindowPhase.FAILED)
            return
        }
        guard.started(component, System.currentTimeMillis())
        Log.i(TAG, "starting ${window.packageName} in window $key")
        openedAt[key] = now
        windows.open(window, polite = !window.fell)
        window.fell = false
    }

    /** The user turned to a window that has no app running. */
    fun wake(window: VdWindow) {
        if (window.phase == WindowPhase.LIVE || window.phase == WindowPhase.STARTING || window.remote) return
        if (!PrivilegedClient.isReady) {
            session.say("Окна откроются, как только запустится доступ.")
            PrivilegedClient.ensureStarted(userInitiated = true)
            return
        }
        window.component?.let { guard.forgive(it) }
        openedAt[window.key] = SystemClock.uptimeMillis()
        windows.open(window, polite = false)
    }

    fun onSettled(window: VdWindow) {
        if (window.phase == WindowPhase.STARTING) openedAt[window.key] = SystemClock.uptimeMillis()
        if (window.phase != WindowPhase.STARTING && window.phase != WindowPhase.ASLEEP) queue?.settled(window.key, SystemClock.uptimeMillis())
    }

    fun onClosed(window: VdWindow) {
        queue?.remove(window.key, SystemClock.uptimeMillis())
        unopened = unopened.filter { it.packageName != window.packageName }
        files.execute { picture(window.key).delete() }
    }

    private var looking = false

    /** Which apps are still where they should be; notices those that closed, went to the phone or came up elsewhere. */
    private fun look() {
        handler.removeCallbacks(lookSoon)
        if (looking || !running || !session.showing || !PrivilegedClient.isReady || windows.windows.isEmpty()) return
        looking = true
        PrivilegedClient.async<List<TaskLine>?>(null, { it.listTasks().mapNotNull { line -> TaskLine.decode(line) } }) { found ->
            looking = false
            // Something always runs. A list without it means that Android would not say, not that all are gone.
            if (found == null || found.none { it.running } || !running) return@async
            compare(found)
        }
    }

    private fun compare(found: List<TaskLine>) {
        val seats = windows.windows.filter { !it.remote && it.displayId >= 0 && (it.phase == WindowPhase.LIVE || it.phase == WindowPhase.STARTING) }
            .mapNotNull { w -> w.packageName?.let { TaskWatch.Seat(w.key, w.displayId, it, starting = w.phase == WindowPhase.STARTING) } }
        val now = SystemClock.uptimeMillis()
        for (event in tasks.look(seats, found, now, session::standsAlone)) {
            when (event) {
                is TaskWatch.Event.Runs -> windows.windows.firstOrNull { it.key == event.key }?.let { onRuns(it, event.task) }
                is TaskWatch.Event.Left -> windows.windows.firstOrNull { it.key == event.key }?.let { onLeft(it, event.onPhone) }
                is TaskWatch.Event.Stray -> {
                    Log.i(TAG, "${event.packageName} came up in another window")
                    session.onStray(event.packageName, event.task)
                }
            }
        }
        tasks.again?.let { handler.postDelayed(lookSoon, (it - now).coerceAtLeast(50L)) }
    }

    private fun onRuns(window: VdWindow, task: Int) {
        if (task != window.taskId) {
            window.taskId = task
            changed()
        }
        window.component?.let { guard.alive(it, System.currentTimeMillis()) }
        // It runs but shows nothing: then that is how it looks.
        val since = SystemClock.uptimeMillis() - (openedAt[window.key] ?: 0L)
        if (window.phase == WindowPhase.STARTING && since > PATIENCE_MS) windows.settle(window, WindowPhase.LIVE)
    }

    private fun onLeft(window: VdWindow, onPhone: Boolean) {
        val held = window.component?.let { guard.vanished(it, System.currentTimeMillis()) } == true
        Log.i(TAG, "${window.packageName} left window ${window.key}, on the phone: $onPhone, held: $held")
        if (held) keepGuard()
        // An app that was left with its own back button takes its window along, as on a computer.
        val lived = SystemClock.uptimeMillis() - (openedAt[window.key] ?: 0L) > LIVED_MS
        when {
            onPhone -> windows.settle(window, WindowPhase.ELSEWHERE)
            window.phase == WindowPhase.LIVE && lived -> windows.close(window)
            else -> windows.settle(window, WindowPhase.FAILED)
        }
    }

    private fun strained(): Boolean {
        val memory = ActivityManager.MemoryInfo()
        app.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        return memory.lowMemory ||
            app.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
    }

    // ------------------------------------------------------------ writing

    /** Something about the desktop changed. Cheap: called at every step of a drag. */
    fun changed() {
        if (!running || waiting != null) return
        scheduler.changed(SystemClock.uptimeMillis())
        plan()
    }

    private fun plan() {
        handler.removeCallbacks(save)
        scheduler.dueIn(SystemClock.uptimeMillis())?.let { handler.postDelayed(save, it) }
    }

    /** Writes at once what is still to be written. */
    fun flush() {
        handler.removeCallbacks(save)
        if (!scheduler.pending) return
        scheduler.written()
        if (waiting != null) return
        val text = windows.snapshot(bootCount()).withUnopened(unopened).format()
        if (text == written) return
        written = text
        files.execute {
            try {
                current.write(text)
            } catch (t: Throwable) {
                Log.w(TAG, "workspace not written: $t")
            }
        }
    }

    private fun keepGuard() {
        val text = guard.encode()
        // Waited for: it has to be on the flash before the first app is started.
        try {
            files.submit { guardFile.write(text) }.get(500, TimeUnit.MILLISECONDS)
        } catch (t: Throwable) {
            Log.w(TAG, "guard not written: $t")
        }
    }

    private fun bootCount(): Int = Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, -1)

    // ------------------------------------------------------------ last pictures

    private fun picture(key: Int) = File(pictures, "$key.webp")

    /** Keeps how [window] looks now, for the time when its app does not run. */
    fun keepPicture(window: VdWindow) {
        if (window.phase != WindowPhase.LIVE || window.remote || window.minimized) return
        val bitmap = session.pictureOf(window) ?: return
        files.execute {
            try {
                pictures.mkdirs()
                val next = File(pictures, "${window.key}.next")
                next.outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 70, it) }
                next.renameTo(picture(window.key))
            } catch (t: Throwable) {
                Log.w(TAG, "picture not written: $t")
            } finally {
                bitmap.recycle()
            }
        }
    }

    /** A new window may get the number of one that is gone, but must not show its picture. */
    private fun forgetPictures() {
        val kept = windows.windows.map { picture(it.key) }.toSet()
        files.execute { pictures.listFiles()?.forEach { if (it !in kept) it.delete() } }
    }

    fun loadPicture(window: VdWindow, done: (Bitmap) -> Unit) {
        files.execute {
            val bitmap = picture(window.key).takeIf { it.isFile }?.let { BitmapFactory.decodeFile(it.path) } ?: return@execute
            handler.post { done(bitmap) }
        }
    }

    private companion object {
        const val TAG = "UnrealVision"
        const val STEP_MS = 150L
        const val WATCH_MS = 5_000L
        const val STOOD_MS = 60_000L
        const val PATIENCE_MS = 8_000L

        /** An app that ran for so long and is gone was closed, it did not crash at its start. */
        const val LIVED_MS = 4_000L
        const val KEEP_SECONDS = 30 * 60
    }
}
