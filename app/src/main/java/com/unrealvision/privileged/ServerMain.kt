package com.unrealvision.privileged

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Process
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Entry point of the helper process.
 *
 * The app starts it once through the phone's own ADB daemon (`app_process` with the APK on the
 * class path), which gives it shell identity. From then on it lives independently of both ADB
 * and the app:
 *
 *  - it hands its [PrivilegedService] binder to the app through the app's [ServerProvider];
 *  - it listens on a loopback port so that a restarted app can ask for the binder again;
 *  - it holds an abstract socket as a single-instance lock; a newer instance asks the older one
 *    to step down through that socket (this is how the helper follows app updates).
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi")
object ServerMain {
    const val PROCESS_NAME = "unrealvision_server"
    const val LOG_FILE = "/data/local/tmp/unrealvision_server.log"

    const val AUTHORITY_SUFFIX = ".server"
    const val METHOD_ATTACH = "attachServer"
    const val EXTRA_BINDER = "binder"
    const val EXTRA_PORT = "port"
    const val EXTRA_VERSION = "version"
    const val EXTRA_APK = "apk"
    const val EXTRA_PID = "pid"

    const val KNOCK_PREFIX = "UVKNOCK1"
    const val KNOCK_OK = '1'.code
    private const val PROBE = "--probe"

    private const val TAG = "UnrealVisionPriv"
    private const val TAKEOVER = 'Q'.code
    private const val REVIVE_DELAY_MS = 1_500L
    private const val REVIVE_RETRY_MS = 6_000L
    private const val REVIVE_WINDOW_MS = 10L * 60 * 1000
    private const val MAX_REVIVALS = 3
    private const val ORPHAN_CHECK_MS = 10L * 60 * 1000

    private const val CRASH_FILE = "/data/local/tmp/unrealvision-crash.txt"

    /** Prints why an earlier helper crashed, once; nothing when none did. */
    const val CRASH_COMMAND = "f=$CRASH_FILE; if [ -s \$f ]; then cat \$f; rm -f \$f; fi"

    /**
     * The shell command line that starts the helper for the app installed at [apkPath].
     *
     * The helper must outlive the shell that starts it, whatever the ADB daemon does to that
     * shell when the connection ends: it ignores the hang-up signal (an ignored signal stays
     * ignored across exec), gets a session of its own, and is started from a subshell that exits
     * at once, so that it is nobody's child. A marker line first shows that the shell got there.
     */
    fun startCommand(apkPath: String, appUid: Int, token: String, packageName: String): String =
        "echo \"launch \$(date) uid \$(id -u)\" >$LOG_FILE; " +
            "(trap '' HUP; CLASSPATH='$apkPath' exec setsid app_process /system/bin --nice-name=$PROCESS_NAME " +
            "${ServerMain::class.java.name} $appUid $token $packageName >>$LOG_FILE 2>&1 </dev/null) &"

    /**
     * Shell lines that show how a start went: the helper's own log, whether it runs, and what the
     * system log says about it. ASCII only, like every command sent over ADB here.
     */
    val diagnosticCommand: String
        get() = "echo '--- helper log:'; cat $LOG_FILE 2>&1 | tail -n 20; " +
            "echo '--- process:'; (ps -A -o PID,NAME 2>/dev/null || ps) | grep $PROCESS_NAME || echo 'not running'; " +
            "echo '--- logcat:'; logcat -d -t 400 2>/dev/null | grep -iE 'unrealvision|AndroidRuntime|app_process|FATAL' | tail -n 30"

    /**
     * The script a computer runs: [start], and then what has come of it. The cable is only to be
     * pulled once the helper stands on its own feet.
     */
    fun computerScript(start: String): String = "#!/system/bin/sh\n" +
        "echo 'Unreal Vision: включаю доступ'\n$start\nsleep 4\n" +
        "if (ps -A -o PID,NAME 2>/dev/null || ps) | grep -q $PROCESS_NAME; then echo 'Готово. Можно отключить кабель.'\n" +
        "else echo 'Не получилось. Вот что сказал телефон:'; cat $LOG_FILE; fi\n"

    /** Command line of a trial run: the same code, which only says it can run, and exits. */
    fun probeCommand(apkPath: String): String =
        "CLASSPATH='$apkPath' app_process /system/bin ${ServerMain::class.java.name} $PROBE 2>&1 | tail -n 15"

    @JvmStatic
    fun main(args: Array<String>) {
        if (args.firstOrNull() == PROBE) {
            println("probe-ok sdk=${Build.VERSION.SDK_INT} uid=${Process.myUid()} pid=${Process.myPid()}")
            return
        }
        keepCrashes()
        try {
            run(args)
        } catch (t: Throwable) {
            log("fatal: $t")
            t.printStackTrace()
            exitProcess(1)
        }
    }

    /** Leaves the reason of a crash where the next helper's app finds it, see [CRASH_COMMAND]. */
    private fun keepCrashes() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                File(CRASH_FILE).writeText("${thread.name}: ${com.unrealvision.CrashNote.describe(error)}\n")
            } catch (ignored: Throwable) {
            }
            before?.uncaughtException(thread, error) ?: exitProcess(1)
        }
    }

    private fun run(args: Array<String>) {
        require(args.size >= 3) { "usage: ServerMain <app uid> <token> <package>" }
        val appUid = args[0].toInt()
        val token = args[1]
        val packageName = args[2]
        val apkPath = System.getenv("CLASSPATH").orEmpty()
        log("starting: pid=${Process.myPid()} uid=${Process.myUid()} sdk=${Build.VERSION.SDK_INT} for $packageName/$appUid")

        @Suppress("DEPRECATION")
        if (Looper.getMainLooper() == null) Looper.prepareMainLooper()
        leaveParentCgroup()

        val lock = acquireInstanceLock("${PROCESS_NAME}_$appUid")
        val service = PrivilegedService(appUid, packageName)
        val knock = ServerSocket(0, 4, InetAddress.getLoopbackAddress())
        val delivery = Delivery(packageName, appUid, service, knock.localPort, apkPath)

        val handler = Handler(Looper.getMainLooper())
        // The app was killed in the middle of a session: knock on its door, but not for ever.
        val revivals = ArrayDeque<Long>()
        service.onSessionLost = {
            handler.postDelayed(object : Runnable {
                override fun run() {
                    val now = android.os.SystemClock.elapsedRealtime()
                    while (revivals.isNotEmpty() && now - revivals.first() > REVIVE_WINDOW_MS) revivals.removeFirst()
                    if (service.hasClient || revivals.size >= MAX_REVIVALS) return
                    revivals.addLast(now)
                    val there = delivery.send()
                    log("the app is gone, starting it again: $there")
                    // While it is being updated Android does not let it start.
                    if (!there) handler.postDelayed(this, REVIVE_RETRY_MS)
                }
            }, REVIVE_DELAY_MS)
        }

        thread(name = "takeover", isDaemon = true) { serveTakeover(lock, service) }
        thread(name = "knock", isDaemon = true) { serveKnocks(knock, token, delivery) }

        if (delivery.send()) log("binder delivered, knock port ${knock.localPort}")
        else log("the app could not be reached; waiting for it to knock on port ${knock.localPort}")

        handler.postDelayed(object : Runnable {
            override fun run() {
                // The app was removed (not merely updated): nothing will ever knock again.
                if (!service.hasClient && !File(apkPath).exists() &&
                    !service.exec("pm path $packageName").contains("package:")
                ) {
                    log("$packageName is gone, exiting")
                    service.shutdown()
                }
                handler.postDelayed(this, ORPHAN_CHECK_MS)
            }
        }, ORPHAN_CHECK_MS)

        Looper.loop()
    }

    private fun log(message: String) {
        println(message)
        Log.i(TAG, message)
    }

    /**
     * Processes started from an ADB shell sit in the ADB daemon's control group and are killed
     * together with it (for instance when debugging is switched off). Moving to the root group
     * is allowed on part of the devices; where it is not, this changes nothing.
     */
    private fun leaveParentCgroup() {
        val pid = Process.myPid().toString()
        for (root in arrayOf("/acct", "/dev/cg2_bpf", "/sys/fs/cgroup")) {
            val file = File(root, "cgroup.procs")
            try {
                if (!file.exists()) continue
                file.writeText(pid)
                log("left the parent cgroup through $root")
            } catch (t: Throwable) {
                log("cgroup $root: ${t.message}")
            }
        }
    }

    // ---------------------------------------------------------------- single instance

    private fun acquireInstanceLock(name: String): LocalServerSocket {
        var previousPid = -1
        for (attempt in 0 until 50) {
            try {
                return LocalServerSocket(name)
            } catch (e: IOException) {
                when (attempt) {
                    0 -> previousPid = askPreviousInstanceToQuit(name)
                    25 -> if (previousPid > 0) {
                        log("previous instance $previousPid does not answer, killing it")
                        Process.killProcess(previousPid)
                    }
                }
                Thread.sleep(100)
            }
        }
        throw IllegalStateException("another instance keeps running")
    }

    /** Returns the pid of the instance holding the lock, or -1. */
    private fun askPreviousInstanceToQuit(name: String): Int {
        var pid = -1
        try {
            LocalSocket().use { socket ->
                socket.connect(LocalSocketAddress(name))
                pid = socket.peerCredentials.pid
                log("asking the previous instance (pid $pid) to step down")
                socket.outputStream.write(TAKEOVER)
                socket.outputStream.flush()
                socket.soTimeout = 3000
                // Returns once the other process has cleaned up and exited.
                socket.inputStream.read()
            }
        } catch (t: Throwable) {
            log("previous instance: ${t.message}")
        }
        return pid
    }

    private fun serveTakeover(lock: LocalServerSocket, service: PrivilegedService) {
        while (true) {
            val socket = try {
                lock.accept()
            } catch (e: IOException) {
                log("takeover socket closed: ${e.message}")
                return
            }
            try {
                val uid = socket.peerCredentials.uid
                if (uid == Process.myUid() || uid == 0) {
                    socket.soTimeout = 2000
                    if (socket.inputStream.read() == TAKEOVER) {
                        log("replaced by a newer instance")
                        service.shutdown()
                    }
                }
            } catch (t: Throwable) {
                log("takeover request failed: ${t.message}")
            } finally {
                try {
                    socket.close()
                } catch (ignored: IOException) {
                }
            }
        }
    }

    // ---------------------------------------------------------------- knock port

    private fun serveKnocks(server: ServerSocket, token: String, delivery: Delivery) {
        val expected = "$KNOCK_PREFIX $token"
        while (true) {
            val socket = try {
                server.accept()
            } catch (e: IOException) {
                log("knock socket closed: ${e.message}")
                return
            }
            try {
                socket.soTimeout = 2000
                val delivered = readLine(socket.getInputStream(), 128) == expected && delivery.send()
                socket.getOutputStream().write(if (delivered) KNOCK_OK else '0'.code)
                socket.getOutputStream().flush()
            } catch (t: Throwable) {
                log("knock failed: ${t.message}")
            } finally {
                try {
                    socket.close()
                } catch (ignored: IOException) {
                }
            }
        }
    }

    private fun readLine(input: InputStream, limit: Int): String {
        val line = StringBuilder()
        while (line.length < limit) {
            val read = input.read()
            if (read < 0 || read == '\n'.code) break
            line.append(read.toChar())
        }
        return line.toString()
    }

    // ---------------------------------------------------------------- binder delivery

    /** Calls the app's [ServerProvider] with the service binder, the way `content call` would. */
    private class Delivery(
        private val packageName: String,
        private val appUid: Int,
        private val service: PrivilegedService,
        private val knockPort: Int,
        private val apkPath: String,
    ) {
        private val authority = packageName + AUTHORITY_SUFFIX
        private val userId = appUid / 100_000

        @Synchronized
        fun send(): Boolean = try {
            val activityManager = Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)!!
            val token: IBinder = Binder()
            val holder = acquireProvider(activityManager, token)
            if (holder == null) {
                log("provider $authority not found")
                false
            } else {
                try {
                    val provider = holder.javaClass.getField("provider").get(holder)
                        ?: throw IllegalStateException("provider holder is empty")
                    call(provider)
                    true
                } finally {
                    releaseProvider(activityManager, token)
                }
            }
        } catch (t: Throwable) {
            log("binder delivery failed: ${rootCause(t)}")
            false
        }

        private fun acquireProvider(activityManager: Any, token: IBinder): Any? {
            val method = activityManager.javaClass.methods.first { it.name == "getContentProviderExternal" }
            return if (method.parameterTypes.size == 4) {
                method.invoke(activityManager, authority, userId, token, PROCESS_NAME)
            } else {
                method.invoke(activityManager, authority, userId, token)
            }
        }

        private fun releaseProvider(activityManager: Any, token: IBinder) {
            try {
                activityManager.javaClass
                    .getMethod("removeContentProviderExternalAsUser", String::class.java, IBinder::class.java, INT)
                    .invoke(activityManager, authority, token, userId)
            } catch (t: Throwable) {
                log("could not release the provider: ${rootCause(t)}")
            }
        }

        private fun call(provider: Any) {
            val extras = Bundle()
            extras.putBinder(EXTRA_BINDER, service)
            extras.putInt(EXTRA_PORT, knockPort)
            extras.putInt(EXTRA_VERSION, PrivilegedService.VERSION)
            extras.putString(EXTRA_APK, apkPath)
            extras.putInt(EXTRA_PID, Process.myPid())

            val shell = ShellContext.PACKAGE_NAME
            val candidates = provider.javaClass.methods.filter { it.name == "call" }
            for (method in candidates) {
                val types = method.parameterTypes
                val args: Array<Any?> = when {
                    // Android 12+: (AttributionSource, authority, method, arg, extras)
                    Build.VERSION.SDK_INT >= 31 && types.size == 5 && types[0] == AttributionSource::class.java ->
                        arrayOf(
                            AttributionSource.Builder(Process.myUid()).setPackageName(shell).build(),
                            authority, METHOD_ATTACH, null, extras,
                        )
                    // Android 11: (callingPackage, attributionTag, authority, method, arg, extras)
                    types.size == 6 && types[0] == String::class.java ->
                        arrayOf(shell, null, authority, METHOD_ATTACH, null, extras)
                    // Android 10: (callingPackage, authority, method, arg, extras)
                    types.size == 5 && types[0] == String::class.java ->
                        arrayOf(shell, authority, METHOD_ATTACH, null, extras)
                    else -> continue
                }
                method.invoke(provider, *args)
                return
            }
            throw NoSuchMethodException("IContentProvider.call with a known signature")
        }

        private fun rootCause(t: Throwable): Throwable {
            var cause = t
            while (true) cause = cause.cause ?: return cause
        }
    }

    private val INT = Int::class.javaPrimitiveType
}
