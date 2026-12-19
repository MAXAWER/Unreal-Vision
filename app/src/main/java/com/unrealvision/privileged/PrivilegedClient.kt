package com.unrealvision.privileged

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import com.unrealvision.adb.AdbLink
import com.unrealvision.adb.AdbPorts
import io.github.muntashirakon.adb.AdbPairingRequiredException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * App-side handle to the helper process ([ServerMain] / [PrivilegedService]).
 *
 * The helper is the app's own code running with shell identity. Getting it there needs the
 * phone's ADB daemon exactly once per boot:
 *
 *  1. the user pairs the app with "Wireless debugging" a single time ([com.unrealvision.adb.Pairing]);
 *  2. the app connects to the daemon over loopback and starts the helper;
 *  3. the helper keeps running until the phone reboots; a restarted app finds it again through
 *     its knock port, without ADB.
 *
 * After a reboot step 2 is repeated automatically: the first start also grants the app
 * WRITE_SECURE_SETTINGS, which lets it switch wireless debugging on for the few seconds it
 * takes (Android only allows that while the phone is on a Wi-Fi network).
 */
object PrivilegedClient {
    enum class State {
        /** The app has not been paired with the phone's wireless debugging yet. */
        UNPAIRED,

        /** Paired, but the helper is not running (typically after a reboot). */
        STOPPED,

        /** The helper is being started through ADB. */
        STARTING,
        READY,
    }

    private const val TAG = "UnrealVision"
    private const val STORE = "privileged"
    private const val KEY_PAIRED = "paired"
    private const val KEY_PORT = "port"
    private const val KEY_TOKEN = "token"
    private const val KEY_START_ON_BOOT = "startOnBoot"
    private const val WRITE_SECURE_SETTINGS = "android.permission.WRITE_SECURE_SETTINGS"
    private const val ADB_WIFI_ENABLED = "adb_wifi_enabled"
    private const val AUTO_START_INTERVAL_MS = 30_000L

    @Volatile
    var state: State = State.UNPAIRED
        private set

    @Volatile
    var service: IPrivilegedService? = null
        private set

    /** Why the last attempt to start the helper failed, in words for the user. */
    var lastError: String? = null
        private set

    val isReady: Boolean get() = state == State.READY && service != null

    private val listeners = ArrayList<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val clientToken = Binder()
    private var appContext: Context? = null

    /** Slow calls (creating displays, starting activities, shell commands) run here, in order. */
    private val worker: Handler by lazy {
        val thread = HandlerThread("privileged-calls")
        thread.start()
        Handler(thread.looper)
    }

    /** Finding and starting the helper blocks for seconds; one attempt at a time. */
    private val starter = Executors.newSingleThreadExecutor { task ->
        Thread(task, "privileged-start").apply { isDaemon = true }
    }
    private var starting = false
    private var queuedAdb = false
    private var queuedByUser = false
    private var queuedPatient = false
    private val waiting = ArrayList<(Boolean) -> Unit>()
    private var lastAutoStart = 0L

    @Volatile private var arrival = CountDownLatch(1)
    @Volatile private var restartingHelper = false
    private var helperRestartTried = false

    private val store: SharedPreferences
        get() = appContext!!.getSharedPreferences(STORE, Context.MODE_PRIVATE)

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        state = if (isPaired) State.STOPPED else State.UNPAIRED
        start(throughAdb = false, userInitiated = false, patient = false, done = null)
    }

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    // ---------------------------------------------------------------- facts for the UI

    /** The phone accepted this app's key at least once. */
    val isPaired: Boolean get() = appContext != null && store.getBoolean(KEY_PAIRED, false)

    /** The app may switch wireless debugging on by itself, so restarts need no user action. */
    val canStartAlone: Boolean
        get() = appContext?.checkSelfPermission(WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** While USB debugging is on, the helper survives wireless debugging switching off. */
    val isUsbDebuggingOn: Boolean
        get() = globalSetting(Settings.Global.ADB_ENABLED) == 1

    val isWirelessDebuggingOn: Boolean
        get() = globalSetting(ADB_WIFI_ENABLED) == 1

    var startOnBoot: Boolean
        get() = appContext != null && store.getBoolean(KEY_START_ON_BOOT, true)
        set(value) = store.edit().putBoolean(KEY_START_ON_BOOT, value).apply()

    // ---------------------------------------------------------------- starting

    /** Cheap re-check, called whenever a screen is shown: re-attaches to a running helper. */
    fun refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { refresh() }
            return
        }
        appContext ?: return
        if (service?.asBinder()?.pingBinder() == true) {
            setState(State.READY)
            return
        }
        service = null
        if (state == State.READY) setState(idleState())
        start(throughAdb = false, userInitiated = false, patient = false, done = null)
    }

    /**
     * Makes sure the helper runs, starting it through ADB when it does not. Automatic attempts
     * are rate limited; one the user asked for ([userInitiated]) always runs. [patient] waits
     * for Wi-Fi to come up first (used right after boot).
     */
    fun ensureStarted(userInitiated: Boolean = false, patient: Boolean = false, done: ((Boolean) -> Unit)? = null) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { ensureStarted(userInitiated, patient, done) }
            return
        }
        start(throughAdb = true, userInitiated = userInitiated, patient = patient, done = done)
    }

    /** Called once the phone has accepted the app's key. */
    fun onPaired() {
        store.edit().putBoolean(KEY_PAIRED, true).apply()
        mainHandler.post {
            lastError = null
            if (!isReady) setState(State.STOPPED) else notifyListeners()
        }
    }

    /** Stops the helper process; it can be started again at any time. */
    fun stopHelper() {
        val remote = service ?: return
        worker.post {
            try {
                remote.destroy()
            } catch (ignored: Throwable) {
                // The process exits inside the call, so the reply never arrives.
            }
        }
    }

    private fun start(throughAdb: Boolean, userInitiated: Boolean, patient: Boolean, done: ((Boolean) -> Unit)?) {
        val context = appContext
        if (context == null) {
            done?.invoke(false)
            return
        }
        if (isReady) {
            done?.invoke(true)
            return
        }
        if (done != null) waiting += done
        if (starting) {
            // The attempt in flight may be a mere knock; remember that more was asked for.
            if (throughAdb) {
                queuedAdb = true
                queuedByUser = queuedByUser || userInitiated
                queuedPatient = queuedPatient || patient
            }
            return
        }

        var useAdb = throughAdb && isPaired
        val now = SystemClock.elapsedRealtime()
        if (useAdb && !userInitiated) {
            if (lastAutoStart != 0L && now - lastAutoStart < AUTO_START_INTERVAL_MS) useAdb = false else lastAutoStart = now
        }
        starting = true
        if (useAdb) setState(State.STARTING)

        starter.execute {
            var error: String? = null
            var ok = reconnect()
            if (!ok && useAdb) {
                error = try {
                    launchThroughAdb(context, patient)
                } catch (t: Throwable) {
                    Log.e(TAG, "helper start failed", t)
                    "Не удалось запустить: ${t.message ?: t.javaClass.simpleName}"
                }
                ok = error == null
            }
            mainHandler.post { onStartFinished(ok, useAdb, error) }
        }
    }

    private fun onStartFinished(ok: Boolean, usedAdb: Boolean, error: String?) {
        starting = false
        val again = queuedAdb && !usedAdb && !isReady
        val byUser = queuedByUser
        val patient = queuedPatient
        queuedAdb = false
        queuedByUser = false
        queuedPatient = false
        if (again) {
            start(throughAdb = true, userInitiated = byUser, patient = patient, done = null)
            if (starting) return
        }

        val stateBefore = state
        val errorBefore = lastError
        if (ok) lastError = null else if (usedAdb) lastError = error
        if (!isReady) setState(idleState())
        if (state == stateBefore && lastError != errorBefore) notifyListeners()
        val callbacks = ArrayList(waiting)
        waiting.clear()
        for (callback in callbacks) callback(isReady)
    }

    private fun idleState() = if (isPaired) State.STOPPED else State.UNPAIRED

    // ---------------------------------------------------------------- knock (helper already runs)

    /** Asks a running helper to hand its binder over again. Blocks for up to a few seconds. */
    private fun reconnect(): Boolean {
        if (isReady) return true
        val port = store.getInt(KEY_PORT, 0)
        if (port <= 0) return false
        val latch = CountDownLatch(1)
        arrival = latch
        val answered = try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port), 700)
                socket.soTimeout = 4000
                socket.getOutputStream().write("${ServerMain.KNOCK_PREFIX} ${token()}\n".toByteArray())
                socket.getOutputStream().flush()
                socket.getInputStream().read() == ServerMain.KNOCK_OK
            }
        } catch (t: Throwable) {
            false
        }
        if (!answered) return false
        if (latch.await(2, TimeUnit.SECONDS)) return true
        // A helper from an older build was told to restart itself from the current APK.
        if (!restartingHelper) return false
        val arrived = latch.await(8, TimeUnit.SECONDS)
        restartingHelper = false
        return arrived
    }

    // ---------------------------------------------------------------- start through ADB

    /** Returns null on success, otherwise the reason in words for the user. */
    private fun launchThroughAdb(context: Context, patient: Boolean): String? {
        val latch = CountDownLatch(1)
        arrival = latch
        val link = AdbLink(context)
        var switchedWirelessOn = false
        var started = false
        try {
            var connected: Boolean
            try {
                connected = link.tryConnect(AdbPorts.tlsPortHint()) || link.tryConnect(AdbPorts.legacyPortHint())
                if (!connected) {
                    if (!isWirelessDebuggingOn) {
                        if (!canStartAlone) {
                            return "Включите «Отладка по Wi‑Fi» в настройках для разработчиков и нажмите «Запустить»."
                        }
                        if (!awaitWifi(context, if (patient) 25_000 else 0)) {
                            return "Нет сети Wi‑Fi. Android разрешает отладку по Wi‑Fi только при подключении к любой " +
                                "сети Wi‑Fi — подключитесь и нажмите «Запустить»."
                        }
                        Settings.Global.putInt(context.contentResolver, ADB_WIFI_ENABLED, 1)
                        switchedWirelessOn = true
                    }
                    val port = AdbPorts.await(context, AdbPorts.CONNECT, 12_000)
                    if (port <= 0) {
                        return "Телефон не включил отладку по Wi‑Fi. Нужна сеть Wi‑Fi; в новой сети Android сначала " +
                            "спрашивает разрешение — откройте «Отладка по Wi‑Fi» и разрешите её для этой сети."
                    }
                    connected = link.tryConnect(port)
                }
            } catch (e: AdbPairingRequiredException) {
                store.edit().putBoolean(KEY_PAIRED, false).apply()
                return "Телефон больше не доверяет ключу приложения. Выполните сопряжение ещё раз."
            }
            if (!connected) return "Не удалось подключиться к отладке по Wi‑Fi. Попробуйте ещё раз."

            val output = link.shell(startCommand(context, grantSettings = !canStartAlone), 15_000).trim()
            if (!latch.await(10, TimeUnit.SECONDS)) {
                val log = try {
                    link.shell("tail -n 5 ${ServerMain.LOG_FILE}", 5_000).trim()
                } catch (t: Throwable) {
                    ""
                }
                Log.e(TAG, "helper did not report in. shell: $output; log: $log")
                return "Сервер не запустился.\n" + listOf(output, log).filter { it.isNotEmpty() }.joinToString("\n").take(400)
            }
            started = true
            return null
        } finally {
            try {
                link.close()
            } catch (ignored: Throwable) {
            }
            // Leave wireless debugging the way it was found. With USB debugging off this would
            // stop the ADB daemon and take the fresh helper down with it, so then it stays on.
            if (switchedWirelessOn && (!started || isUsbDebuggingOn)) {
                try {
                    Settings.Global.putInt(context.contentResolver, ADB_WIFI_ENABLED, 0)
                } catch (t: Throwable) {
                    Log.w(TAG, "could not switch wireless debugging back off: $t")
                }
            }
        }
    }

    private fun startCommand(context: Context, grantSettings: Boolean): String {
        val info = context.applicationInfo
        val grant = if (grantSettings) "pm grant ${context.packageName} $WRITE_SECURE_SETTINGS 2>/dev/null; " else ""
        return grant + ServerMain.startCommand(info.sourceDir, info.uid, token(), context.packageName)
    }

    /** The secret a knock must carry; other apps cannot read it. */
    private fun token(): String {
        store.getString(KEY_TOKEN, null)?.let { return it }
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        val token = bytes.joinToString("") { "%02x".format(it) }
        store.edit().putString(KEY_TOKEN, token).apply()
        return token
    }

    private fun awaitWifi(context: Context, timeoutMs: Long): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        while (true) {
            if (isOnWifi(context)) return true
            if (SystemClock.elapsedRealtime() >= deadline) return false
            Thread.sleep(500)
        }
    }

    private fun isOnWifi(context: Context): Boolean = try {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        manager.allNetworks.any { network ->
            manager.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
    } catch (t: Throwable) {
        // Cannot tell: let the attempt run and fail by itself.
        true
    }

    private fun globalSetting(name: String): Int = try {
        Settings.Global.getInt(appContext!!.contentResolver, name, 0)
    } catch (t: Throwable) {
        0
    }

    // ---------------------------------------------------------------- binder arrival

    /** Called by [ServerProvider] on a binder thread when the helper reports in. */
    internal fun onServerArrived(extras: Bundle) {
        val binder = extras.getBinder(ServerMain.EXTRA_BINDER) ?: return
        val port = extras.getInt(ServerMain.EXTRA_PORT)
        val version = extras.getInt(ServerMain.EXTRA_VERSION)
        val apk = extras.getString(ServerMain.EXTRA_APK).orEmpty()
        mainHandler.post { attach(binder, port, version, apk) }
    }

    private fun attach(binder: IBinder, port: Int, version: Int, apk: String) {
        val context = appContext ?: return
        if (!binder.pingBinder()) return
        val remote = IPrivilegedService.Stub.asInterface(binder)

        // A helper that survived an app update still runs the old code: have it start the
        // current build, which takes over and reports in by itself.
        if ((version != PrivilegedService.VERSION || apk != context.applicationInfo.sourceDir) && !helperRestartTried) {
            helperRestartTried = true
            restartingHelper = true
            Log.i(TAG, "helper runs another build (v$version, $apk), restarting it")
            val command = startCommand(context, grantSettings = false)
            worker.post {
                try {
                    remote.exec(command)
                } catch (t: Throwable) {
                    Log.w(TAG, "could not restart the helper: $t")
                }
            }
            return
        }

        try {
            remote.attachClient(clientToken)
            binder.linkToDeath({ mainHandler.post { onHelperDied(binder) } }, 0)
            Log.i(TAG, "helper connected, uid=${remote.uid}, knock port $port")
        } catch (t: Throwable) {
            Log.e(TAG, "helper handshake failed", t)
            return
        }
        helperRestartTried = false
        restartingHelper = false
        if (port > 0) store.edit().putInt(KEY_PORT, port).apply()
        service = remote
        lastError = null
        setState(State.READY)
        arrival.countDown()
    }

    private fun onHelperDied(binder: IBinder) {
        if (service?.asBinder() !== binder) return
        Log.w(TAG, "helper died")
        service = null
        setState(idleState())
        // A replacement (after an update) reports in by itself; anything else gets one automatic
        // restart attempt.
        mainHandler.postDelayed({ if (!isReady) ensureStarted() }, 1500)
    }

    // ---------------------------------------------------------------- calls

    /** Runs [block] against the service; returns [fallback] when it is unavailable or fails. */
    inline fun <T> call(fallback: T, block: (IPrivilegedService) -> T): T {
        val remote = service ?: return fallback
        return try {
            block(remote)
        } catch (t: Throwable) {
            onCallFailed(t)
            fallback
        }
    }

    /** Runs [block] off the main thread, then [done] with its result back on the main thread. */
    fun <T> async(fallback: T, block: (IPrivilegedService) -> T, done: ((T) -> Unit)? = null) {
        worker.post {
            val result = call(fallback, block)
            if (done != null) mainHandler.post { done(result) }
        }
    }

    @PublishedApi
    internal fun onCallFailed(t: Throwable) {
        Log.w(TAG, "privileged call failed: $t")
        mainHandler.post { refresh() }
    }

    private fun setState(next: State) {
        if (state == next) return
        state = next
        Log.i(TAG, "privileged state: $next")
        notifyListeners()
    }

    private fun notifyListeners() {
        for (listener in ArrayList(listeners)) listener()
    }
}
