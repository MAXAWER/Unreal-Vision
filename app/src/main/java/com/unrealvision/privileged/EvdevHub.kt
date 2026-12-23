package com.unrealvision.privileged

import android.os.FileObserver
import android.os.Handler
import android.os.HandlerThread
import android.os.MessageQueue.OnFileDescriptorEventListener
import android.os.Process
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import com.unrealvision.core.input.EvdevParser
import com.unrealvision.core.input.GetEventParser
import com.unrealvision.core.input.InputNode
import com.unrealvision.core.input.MovementMerger
import com.unrealvision.core.input.NodeKind
import java.io.File
import java.io.FileDescriptor
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * Reads mice and gamepads straight from the kernel, in the helper process. A node is grabbed:
 * Android then hears nothing of it, so there is no second pointer, no wake-up of the phone and no
 * key that also does something else. The kernel lets go by itself when the file is closed, by us
 * or by our death.
 *
 * Everything happens on a thread of its own; the public functions may be called from any other.
 */
class EvdevHub(private val exec: (String) -> String, private val out: Out) {
    /** Called on the hub's thread. The arrays are copies. */
    interface Out {
        fun attached(node: Int, getevent: String, grabbed: Boolean)

        fun detached(node: Int)

        fun frame(node: Int, timeNanos: Long, idsAndValues: IntArray)

        fun dropped(node: Int)

        fun journal(line: String)
    }

    private inner class Open(val id: Int, val node: InputNode, val fd: FileDescriptor) : EvdevParser.Sink {
        val parser = EvdevParser(Process.is64Bit())
        var grabbed = false

        /** What [setGrabbed] asked for last; it may have to wait. */
        var toBeGrabbed = true

        // Movement that waits to be sent; see onFrame.
        private val movement = MovementMerger()
        private var sentAt = 0L
        private val flush = Runnable { flush() }

        override fun onFrame(timeNanos: Long, ids: IntArray, values: IntArray, count: Int) {
            if (movement.add(timeNanos, ids, values, count)) {
                val now = SystemClock.uptimeMillis()
                if (now - sentAt >= COALESCE_MS) flush() else if (!handler.hasCallbacks(flush)) {
                    handler.postAtTime(flush, sentAt + COALESCE_MS)
                }
                return
            }
            flush()
            val copy = IntArray(count * 2)
            for (i in 0 until count) {
                copy[2 * i] = ids[i]
                copy[2 * i + 1] = values[i]
            }
            tell { frame(id, timeNanos, copy) }
        }

        fun flush() {
            handler.removeCallbacks(flush)
            if (!movement.pending) return
            sentAt = SystemClock.uptimeMillis()
            val pairs = movement.take()
            tell { frame(id, movement.timeNanos, pairs) }
        }

        override fun onDropped() {
            movement.clear()
            tell { dropped(id) }
        }

        fun forget() = handler.removeCallbacks(flush)
    }

    // HandlerThread sets its priority in run(); a refusal there would end the whole process.
    private val thread = HandlerThread("evdev").apply { start() }
    private val handler = Handler(thread.looper)
    private val open = HashMap<String, Open>()
    private val buffer = ByteArray(24 * 64)

    init {
        handler.post {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
            } catch (t: Throwable) {
                Log.w(TAG, "priority: $t")
            }
        }
    }

    // getevent takes tens of milliseconds, sometimes seconds. Waited for on the thread that reads, the
    // mouse would stand still meanwhile, and what the kernel cannot keep would be lost.
    private val asking = Executors.newSingleThreadExecutor { task -> Thread(task, "evdev-ask").apply { isDaemon = true } }

    /** Runs [question] elsewhere, then [use] with its answer back on the hub's thread, if it still runs. */
    private fun <T> ask(question: () -> T, use: (T) -> Unit) {
        try {
            asking.execute {
                try {
                    val answer = question()
                    handler.post { if (running) use(answer) }
                } catch (t: Throwable) {
                    // Uncaught, it would end the helper with every window it holds.
                    Log.w(TAG, "a question about the input devices failed: $t")
                }
            }
        } catch (ignored: RejectedExecutionException) {
            // Stopped meanwhile.
        }
    }

    /** The app may be gone; an exception inside a looper callback would take the helper with it. */
    private inline fun tell(block: Out.() -> Unit) = try {
        out.block()
    } catch (t: Throwable) {
        Log.w(TAG, "the app does not listen any more: $t")
        stop()
    }

    /** A wireless mouse falls asleep and wakes up all day long; what is said of it once will do. */
    private val said = HashSet<String>()

    private fun journal(line: String) {
        if (said.size < MAX_LINES && said.add(line)) tell { journal(line) }
    }

    private var nextId = 1
    private var running = false
    private var wanted: Set<NodeKind> = emptySet()
    private val rescan = Runnable { scan(byAndroid = false) }
    private val rescanForAndroid = Runnable { scan(byAndroid = true) }
    private var retries = 0
    private var heldRetries = 0
    private var busyRetries = 0

    // Watching the folder is allowed to the shell (r_dir_perms includes watch). Held in a field:
    // a FileObserver that is garbage collected stops watching.
    private var observer: FileObserver? = null

    /** The folder has reported something, so watching it is allowed here. */
    @Volatile private var watchWorks = false

    /** Grabs nodes of [kinds] from now on and lets go of all others. */
    fun start(kinds: Set<NodeKind>) {
        handler.post {
            wanted = kinds
            if (!running) {
                running = true
                observer = object : FileObserver(File(DIR), CREATE or DELETE or ATTRIB) {
                    override fun onEvent(event: Int, path: String?) {
                        if (path == null || !path.startsWith("event")) return
                        watchWorks = true
                        scanSoon(SETTLE_MS)
                    }
                }.also { it.startWatching() }
            }
            scan(byAndroid = false)
        }
    }

    /** Lets go of everything, for good: a hub is not started again. */
    fun stop() {
        handler.post {
            running = false
            observer?.stopWatching()
            observer = null
            handler.removeCallbacks(rescan)
            handler.removeCallbacks(rescanForAndroid)
            asking.shutdown()
            for (path in ArrayList(open.keys)) close(path)
            thread.quitSafely()
        }
    }

    /** After [stop], from another thread: waits until the devices are free for whoever is next. */
    fun awaitEnd() = thread.join(END_WAIT_MS)

    /**
     * The app heard of a device that came or went. Nothing says so when the folder cannot be
     * watched, so this is the second way to learn of it.
     */
    fun rescan() {
        // Later than the folder itself would have brought it about, and once for a burst of news.
        handler.removeCallbacks(rescanForAndroid)
        handler.postDelayed(rescanForAndroid, 2 * SETTLE_MS)
    }

    /** One device brings several nodes, and its permissions settle a moment later. */
    private fun scanSoon(delayMs: Long) {
        handler.removeCallbacks(rescan)
        handler.postDelayed(rescan, delayMs)
    }

    private fun scan(byAndroid: Boolean) {
        if (!running) return
        ask({ GetEventParser.parse(exec("getevent -i 2>/dev/null")) }) { nodes ->
            val before = open.keys.toSet()
            take(nodes)
            if (byAndroid && !watchWorks && open.keys != before) {
                journal("устройства ввода: папку /dev/input наблюдать нельзя, помог список Android")
            }
        }
    }

    /** Brings what is open in line with the [nodes] there are now. */
    private fun take(nodes: List<InputNode>) {
        // An empty answer is a failure of the question, not a phone without any input device.
        if (nodes.isEmpty()) {
            if (retries++ < 3) scanSoon(500) else ask({ exec("id; getenforce; ls -l $DIR 2>&1 | head -n 4") }) { state ->
                journal("устройства ввода: getevent молчит; ${state.trim().replace("\n", " | ")}")
            }
            return
        }
        retries = 0
        val present = nodes.associateBy { it.path }
        for ((path, device) in HashMap(open)) {
            // The number may have been given to another device meanwhile.
            val now = present[path]
            val same = now != null && now.name == device.node.name && now.vendor == device.node.vendor &&
                now.product == device.node.product && now.uniqueId == device.node.uniqueId
            if (!same || device.node.kind !in wanted) close(path)
        }
        var held = false
        var busy = false
        for (node in nodes) {
            if (node.path in open || node.kind !in wanted || !node.external) continue
            // A button that is down now would stay down for Android for ever.
            if (node.held.isNotEmpty()) held = true else if (open(node) == OsConstants.EBUSY) busy = true
        }
        // One that never lets go is broken: it is asked about now and then, not all the time.
        if (held) scanSoon(if (heldRetries++ < 20) 300 else 5000) else heldRetries = 0
        // Whoever held it may be on the way out: the helper before this one, a tool that was closed.
        if (!busy) busyRetries = 0 else if (!held && busyRetries++ < 3) scanSoon(1000)
    }

    /** Hands a node to Android and only listens (a game has the pad), or takes it back. */
    fun setGrabbed(id: Int, grab: Boolean) {
        handler.post {
            val device = open.values.firstOrNull { it.id == id } ?: return@post
            device.toBeGrabbed = grab
            if (grab) takeBack(device, 0) else if (device.grabbed) reopen(device, grab = false)
        }
    }

    private fun takeBack(device: Open, attempt: Int) {
        if (open[device.node.path] !== device || device.grabbed || !device.toBeGrabbed) return
        if (attempt >= 30) {
            reopen(device, grab = true)
            return
        }
        // Taken back with View and Menu still held, the pad would hold them down in the game for
        // good: Android never hears of the release.
        ask({ GetEventParser.parse(exec("getevent -i ${device.node.path} 2>/dev/null")).firstOrNull() }) { now ->
            when {
                open[device.node.path] !== device || device.grabbed || !device.toBeGrabbed -> {}
                now == null || now.held.isEmpty() -> reopen(device, grab = true)
                else -> handler.postDelayed({ takeBack(device, attempt + 1) }, 100)
            }
        }
    }

    /** Java cannot ask the kernel to let go (see Evdev.grab), so the file is opened anew. */
    private fun reopen(device: Open, grab: Boolean) {
        // What came through the old file until now is only known there: a release, for example.
        if (!read(device)) return
        close(device.node.path, quiet = true)
        open(device.node, device.id, grab)
    }

    /** Returns 0, or the number of the error that kept the node from being opened. */
    private fun open(node: InputNode, id: Int = nextId++, grab: Boolean = true): Int {
        var fd: FileDescriptor? = null
        try {
            fd = Evdev.open(node.path)
            if (grab) Evdev.grab(fd)
        } catch (t: Throwable) {
            fd?.let { closeQuietly(it) }
            val errno = (t as? ErrnoException)?.errno ?: -1
            // Unplugged in this very moment is no news. Otherwise somebody else has it (EBUSY), or
            // it is not allowed: Android's own way stays in charge.
            if (errno != OsConstants.ENOENT && errno != OsConstants.ENODEV) {
                journal("${describe(node)} осталось у Android: ${if (errno >= 0) OsConstants.errnoName(errno) else t}")
            }
            tell { detached(id) }
            return errno
        }
        val device = Open(id, node, fd)
        device.grabbed = grab
        device.toBeGrabbed = grab
        open[node.path] = device
        tell { attached(id, node.source, grab) }
        thread.looper.queue.addOnFileDescriptorEventListener(
            fd, OnFileDescriptorEventListener.EVENT_INPUT or OnFileDescriptorEventListener.EVENT_ERROR,
        ) { _, events -> if (read(device)) events else 0 }
        Log.i(TAG, "${if (grab) "grabbed" else "listening to"} ${describe(node)} at ${node.path}")
        journal("${describe(node)} ${if (grab) "управляет очками напрямую" else "отдано приложению"}")
        return 0
    }

    /** False when the device is gone. */
    private fun read(device: Open): Boolean {
        while (true) {
            val length = try {
                Os.read(device.fd, buffer, 0, buffer.size)
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EAGAIN || e.errno == OsConstants.EINTR) return true
                // ENODEV: unplugged. The path may belong to its successor by then.
                handler.post { if (open[device.node.path] === device) close(device.node.path) }
                return false
            }
            if (length <= 0) return true
            device.parser.feed(buffer, length, device)
            if (length < buffer.size) return true
        }
    }

    private fun close(path: String, quiet: Boolean = false) {
        val device = open.remove(path) ?: return
        device.forget()
        thread.looper.queue.removeOnFileDescriptorEventListener(device.fd)
        closeQuietly(device.fd)
        if (!quiet) tell { detached(device.id) }
        Log.i(TAG, "let go of ${device.node.name}")
    }

    private fun closeQuietly(fd: FileDescriptor) {
        try {
            Os.close(fd)
        } catch (ignored: ErrnoException) {
        }
    }

    private fun describe(n: InputNode) = "${n.kind} «${n.name}» %04x:%04x:%04x".format(n.bus, n.vendor, n.product)

    private companion object {
        const val TAG = "UnrealVisionPriv"
        const val DIR = "/dev/input"
        const val SETTLE_MS = 150L
        const val COALESCE_MS = 4L
        const val MAX_LINES = 40
        const val END_WAIT_MS = 1000L
    }
}
