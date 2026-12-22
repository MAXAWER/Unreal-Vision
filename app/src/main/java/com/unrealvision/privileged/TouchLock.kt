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
                    take(held)
                    held.isNotEmpty() && hold(held)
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

    private fun take(held: MutableList<FileDescriptor>) {
        // A finger that is down when the device is taken would stay down for Android.
        var screens = screens()
        val until = SystemClock.uptimeMillis() + 2000
        while (wanted && screens.any { Ev.BTN_TOUCH in it.held } && SystemClock.uptimeMillis() < until) {
            SystemClock.sleep(60)
            screens = screens()
        }
        for (s in screens) if (wanted && Ev.BTN_TOUCH !in s.held) try {
            val fd = Evdev.open(s.path)
            held += fd // Closed by the caller, whatever happens next.
            Evdev.grab(fd)
        } catch (t: Throwable) {
            host.report("touch", true, "${s.path} \"${s.name}\" not locked: $t")
        }
    }

    /** True when it ended because it was asked to. */
    private fun hold(files: List<FileDescriptor>): Boolean {
        host.report("touch", true, "locked ${files.size} touchscreen(s)")
        val buffer = Evdev.buffer()
        var finger = false
        var touches = 0
        var since = 0L
        while (true) {
            if (!wanted) {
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
