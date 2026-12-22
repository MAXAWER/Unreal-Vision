package com.unrealvision.privileged

import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import com.unrealvision.core.input.Ev
import com.unrealvision.core.input.GetEventParser
import com.unrealvision.core.input.NodeKind
import java.io.FileDescriptor
import kotlin.concurrent.thread

/** Takes the phone's own touchscreen away from Android while the panel is dark. */
class TouchLock(private val host: PowerKeyHost) {
    @Volatile private var wanted = false
    private var running = false

    @Synchronized
    fun set(on: Boolean) {
        wanted = on
        if (!on || running) return
        running = true
        thread(name = "touch-lock", isDaemon = true) {
            while (true) {
                val held = ArrayList<FileDescriptor>()
                val clean = try {
                    take(held) && (held.isEmpty() || hold(held))
                } catch (t: Throwable) {
                    host.report("touch", true, "lock ended: $t")
                    false
                } finally {
                    for (fd in held) try { Os.close(fd) } catch (ignored: Throwable) {}
                }
                // Asked for again while the last lock was being let go: another round, or the
                // request would be lost. After a failure there is no second try.
                synchronized(this) {
                    if (!clean || !wanted) { running = false; return@thread }
                }
            }
        }
    }

    private fun screens() = GetEventParser.parse(host.exec("getevent -i 2>/dev/null"))
        .filter { it.kind == NodeKind.TOUCHSCREEN && !it.external }

    /** False when nothing could be taken; true with nothing in [held] when it is not wanted any more. */
    private fun take(held: MutableList<FileDescriptor>): Boolean {
        // A finger that is down when the device is taken would stay down for Android. The hand
        // that holds the phone may rest on it for long, so it is asked about ever less often.
        var screens = screens()
        var pause = 60L
        while (wanted && screens.any { Ev.BTN_TOUCH in it.held }) {
            SystemClock.sleep(pause)
            if (pause < 1000) {
                pause *= 2
                if (pause >= 1000) host.report("touch", true, "waiting for a finger to be lifted")
            }
            screens = screens()
        }
        if (!wanted) return true
        for (s in screens) try {
            val fd = Evdev.open(s.path)
            try {
                Evdev.grab(fd)
            } catch (t: Throwable) {
                Os.close(fd)
                throw t
            }
            held += fd // Closed by the caller, whatever happens next.
        } catch (t: Throwable) {
            host.report("touch", true, "${s.path} \"${s.name}\" not locked: $t")
        }
        return held.isNotEmpty()
    }

    /** True when it ended because it was asked to. */
    private fun hold(files: List<FileDescriptor>): Boolean {
        host.report("touch", true, "locked ${files.size} touchscreen(s)")
        val buffer = Evdev.buffer()
        var finger = false
        var touches = 0
        var since = 0L
        while (true) {
            if (wanted) {
                since = 0L
            } else {
                // A finger still down at the end is waited for, for a second at most.
                if (since == 0L) since = SystemClock.uptimeMillis()
                if (!finger || SystemClock.uptimeMillis() - since > 1000) break
            }
            val polled = Array(files.size) { Evdev.pollIn(files[it]) }
            Os.poll(polled, 200)
            for ((i, p) in polled.withIndex()) {
                val got = p.revents.toInt()
                if (got and OsConstants.POLLIN != 0) Evdev.drain(files[i], buffer) { type, code, value ->
                    if (type == Evdev.EV_KEY && code == Ev.BTN_TOUCH) { finger = value != 0; if (finger) touches++ }
                } else if (got != 0) return false
            }
        }
        host.report("touch", false, "unlocked, $touches touches ignored")
        return true
    }
}
