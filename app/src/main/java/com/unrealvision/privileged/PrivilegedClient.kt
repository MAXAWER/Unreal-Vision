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
import com.unrealvision.adb.AccessLog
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
    private const val KEY_LOCAL_PORT = "localPort"
    private const val KEY_STOPPED_BY_USER = "stoppedByUser"
    private const val KEY_MANUAL_PORT = "manualPort"
    private const val KEY_EXPIRY_OFF = "expiryOff"
    private const val KEY_LOCAL_TRUSTED = "localTrusted"
    private const val KEY_USB_DEBUGGING = "usbDebugging"
    private const val WRITE_SECURE_SETTINGS = "android.permission.WRITE_SECURE_SETTINGS"
    private const val ADB_WIFI_ENABLED = "adb_wifi_enabled"
    private const val ADB_ALLOWED_CONNECTION_TIME = "adb_allowed_connection_time"
    private const val AUTO_START_INTERVAL_MS = 30_000L

    /** The port the daemon is asked to listen on with "adb tcpip"; the one a computer would use too. */
    const val LOCAL_PORT = 5555

    /** Name of the script a computer can start the helper with. */
    const val SCRIPT_NAME = "start.sh"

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
    private var queuedForce = false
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
        AccessLog.init(context)
        state = if (isPaired) State.STOPPED else State.UNPAIRED
        writeStartScript()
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

    /**
     * After a start over Wi‑Fi the daemon is also asked to listen on [LOCAL_PORT], so that until the
     * next reboot the helper can be started again without any network.
     */
    var localPortWanted: Boolean
        get() = appContext != null && store.getBoolean(KEY_LOCAL_PORT, true)
        set(value) = store.edit().putBoolean(KEY_LOCAL_PORT, value).apply()

    /**
     * USB debugging is switched on together with the helper, which otherwise would not survive the
     * loss of the Wi-Fi network. Off for whoever has a program that refuses to run with it.
     */
    var usbDebuggingWanted: Boolean
        get() = appContext != null && store.getBoolean(KEY_USB_DEBUGGING, true)
        set(value) = store.edit().putBoolean(KEY_USB_DEBUGGING, value).apply()

    /** The daemon was last found listening on the local port (checked off the main thread). */
    @Volatile
    var localPortSeen = false
        private set

    /** The port of wireless debugging typed in by the user, for when it cannot be found by itself. */
    var manualPort: Int
        get() = if (appContext == null) 0 else store.getInt(KEY_MANUAL_PORT, 0)
        set(value) = store.edit().putInt(KEY_MANUAL_PORT, value.coerceIn(0, 65535)).apply()

    /** The user stopped the helper: nothing starts it again until they do. */
    val stoppedByUser: Boolean get() = appContext != null && store.getBoolean(KEY_STOPPED_BY_USER, false)

    /** The app switched off Android's seven-day expiry of debugging authorisations. */
    val expiryDisabled: Boolean get() = appContext != null && store.getBoolean(KEY_EXPIRY_OFF, false)

    /** Where the script for a computer lies, as the shell sees it; null before it was written. */
    val startScriptPath: String?
        get() = appContext?.getExternalFilesDir(null)?.let { java.io.File(it, SCRIPT_NAME).absolutePath }

    /** The command to type on a computer with the phone attached by USB. */
    val computerCommand: String get() = "adb shell sh ${startScriptPath ?: "/sdcard/Android/data/com.unrealvision/files/$SCRIPT_NAME"}"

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
        // A call that failed can tell of the helper's end before Android does.
        service?.let { onHelperDied(it.asBinder()) }
        start(throughAdb = false, userInitiated = false, patient = false, done = null)
        writeStartScript()
    }

    /**
     * Makes sure the helper runs, starting it through ADB when it does not. Automatic attempts
     * are rate limited; one the user asked for ([userInitiated]) always runs. [patient] waits
     * for Wi-Fi to come up first (used right after boot).
     */
    fun ensureStarted(
        userInitiated: Boolean = false,
        patient: Boolean = false,
        force: Boolean = false,
        done: ((Boolean) -> Unit)? = null,
    ) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { ensureStarted(userInitiated, patient, force, done) }
            return
        }
        start(throughAdb = true, userInitiated = userInitiated, patient = patient, done = done, force = force)
    }

    /** Called once the phone has accepted the app's key. */
    fun onPaired() {
        store.edit().putBoolean(KEY_PAIRED, true).apply()
        mainHandler.post {
            lastError = null
            if (!isReady) setState(State.STOPPED) else notifyListeners()
        }
    }

    /** Stops the helper process; it stays stopped until the user starts it again. */
    fun stopHelper() {
        val remote = service ?: return
        store.edit().putBoolean(KEY_STOPPED_BY_USER, true).apply()
        AccessLog.add("служебный процесс остановлен пользователем")
        worker.post {
            try {
                remote.destroy()
            } catch (ignored: Throwable) {
                // The process exits inside the call, so the reply never arrives.
            }
        }
    }

    /** [force]: not rate limited, but unlike [userInitiated] it leaves a helper the user stopped alone. */
    private fun start(
        throughAdb: Boolean,
        userInitiated: Boolean,
        patient: Boolean,
        done: ((Boolean) -> Unit)?,
        force: Boolean = false,
    ) {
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
                queuedForce = queuedForce || force
            }
            return
        }

        if (userInitiated && stoppedByUser) store.edit().putBoolean(KEY_STOPPED_BY_USER, false).apply()
        // A helper the user stopped is only started again by the user. Without pairing only the
        // local port (opened from a computer) can be tried, which is cheap.
        var useAdb = throughAdb && !(stoppedByUser && !userInitiated)
        val now = SystemClock.elapsedRealtime()
        if (useAdb && !userInitiated && !force) {
            if (lastAutoStart != 0L && now - lastAutoStart < AUTO_START_INTERVAL_MS) useAdb = false else lastAutoStart = now
        }
        starting = true
        if (useAdb && (isPaired || userInitiated)) setState(State.STARTING)

        starter.execute {
            var error: String? = null
            var ok = reconnect()
            if (!ok && useAdb) {
                AccessLog.add(
                    "— запуск служебного процесса (${if (userInitiated) "по кнопке" else "автоматически"}" +
                        "${if (patient) ", после включения телефона" else ""})",
                )
                error = try {
                    launchThroughAdb(context, patient, userInitiated)
                } catch (t: Throwable) {
                    Log.e(TAG, "helper start failed", t)
                    AccessLog.fail("запуск", t)
                    "Не удалось запустить: ${t.message ?: t.javaClass.simpleName}"
                }
                ok = error == null
                AccessLog.add(if (ok) "итог: служебный процесс работает" else "итог: не запущен — $error")
            }
            localPortSeen = AdbLink.portOpen(LOCAL_PORT)
            mainHandler.post { onStartFinished(ok, useAdb, error) }
        }
    }

    private fun onStartFinished(ok: Boolean, usedAdb: Boolean, error: String?) {
        starting = false
        val again = queuedAdb && !usedAdb && !isReady
        val byUser = queuedByUser
        val patient = queuedPatient
        val force = queuedForce
        queuedAdb = false
        queuedByUser = false
        queuedPatient = false
        queuedForce = false
        if (again) {
            start(throughAdb = true, userInitiated = byUser, patient = patient, done = null, force = force)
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

    /**
     * Starts the helper through the phone's ADB daemon. Returns null on success, otherwise the
     * reason in words for the user. Tries, in this order: the local port (no network needed),
     * then wireless debugging (needs a Wi‑Fi network, though not the internet).
     */
    private fun launchThroughAdb(context: Context, patient: Boolean, userInitiated: Boolean): String? {
        AccessLog.add(
            "состояние: отладка по USB ${onOff(isUsbDebuggingOn)}, по Wi‑Fi ${onOff(isWirelessDebuggingOn)}, " +
                "Wi‑Fi ${if (isOnWifi(context)) "подключён" else "нет"}, сопряжено ${yesNo(isPaired)}, " +
                "право менять настройки ${yesNo(canStartAlone)}, Android ${android.os.Build.VERSION.SDK_INT}",
        )
        if (globalSetting(Settings.Global.ADB_ENABLED) == 0 && !isWirelessDebuggingOn && !canStartAlone) {
            return "Отладка выключена. Включите «Отладка по USB» в настройках для разработчиков."
        }

        // 1. The local port: open after an earlier start (until reboot) or after "adb tcpip" from a computer.
        var link: AdbLink? = connectLocal(context, allowPrompt = userInitiated && !isPaired)
        var switchedWirelessOn = false
        var started = false
        try {
            if (link == null) {
                if (!isPaired) {
                    return "Приложение ещё не сопряжено с отладкой по Wi‑Fi. Выполните сопряжение (нужна любая сеть " +
                        "Wi‑Fi) или запустите служебный процесс с компьютера — команда ниже."
                }
                // 2. Wireless debugging.
                val wireless = AdbLink(context)
                link = wireless
                var connected: Boolean
                try {
                    connected = wireless.tryConnect(AdbPorts.tlsPortHint()) || wireless.tryConnect(manualPort, "порт, введённый вручную")
                    if (!connected) {
                        if (!isWirelessDebuggingOn) {
                            if (!canStartAlone) {
                                return "Включите «Отладка по Wi‑Fi» в настройках для разработчиков и нажмите «Запустить»."
                            }
                            if (!awaitWifi(context, if (patient) 25_000 else 0)) {
                                return "Нет сети Wi‑Fi, а локальный порт adb закрыт (так после перезагрузки). Нужна одна " +
                                    "любая сеть Wi‑Fi — интернет не обязателен, подойдёт точка доступа другого телефона — " +
                                    "или компьютер (команда ниже). Дальше до перезагрузки сеть не понадобится."
                            }
                            AccessLog.add("включаю отладку по Wi‑Fi")
                            Settings.Global.putInt(context.contentResolver, ADB_WIFI_ENABLED, 1)
                            switchedWirelessOn = true
                        }
                        val port = AdbPorts.await(context, AdbPorts.CONNECT, 12_000)
                        if (port <= 0) {
                            return "Телефон не открыл отладку по Wi‑Fi. В новой сети Android сначала спрашивает " +
                                "разрешение: откройте «Отладка по Wi‑Fi» и разрешите её для этой сети. Если служба так и " +
                                "не находится, впишите порт из того экрана (после двоеточия) в поле ниже."
                        }
                        connected = wireless.tryConnect(port)
                    }
                } catch (e: AdbPairingRequiredException) {
                    store.edit().putBoolean(KEY_PAIRED, false).apply()
                    return "Телефон больше не доверяет ключу приложения. Выполните сопряжение ещё раз."
                }
                if (!connected) return "Не удалось подключиться к отладке по Wi‑Fi. Подробности — в журнале ниже."
            }

            if (!startHelperOver(link, context)) return helperFailure
            started = true
            disableKeyExpiry(context)

            // 3. Open the local port, so that the next start needs no network until reboot. The
            // phone may ask to allow debugging for it once, so not while nobody is looking.
            if (localPortWanted && !AdbLink.portOpen(LOCAL_PORT) && (userInitiated || localPortTrusted)) {
                link = openLocalPort(context, link, allowPrompt = userInitiated)
                if (service?.asBinder()?.isBinderAlive != true) {
                    return helperFailure ?: "Служебный процесс остановился при переключении adb. Нажмите «Запустить» ещё раз."
                }
            }
            return null
        } finally {
            try {
                link?.close()
            } catch (ignored: Throwable) {
            }
            // Leave wireless debugging the way it was found. With USB debugging off this would
            // stop the ADB daemon and take the fresh helper down with it, so then it stays on.
            if (switchedWirelessOn && (!started || isUsbDebuggingOn)) {
                try {
                    Settings.Global.putInt(context.contentResolver, ADB_WIFI_ENABLED, 0)
                    AccessLog.add("отладка по Wi‑Fi снова выключена, как была")
                } catch (t: Throwable) {
                    Log.w(TAG, "could not switch wireless debugging back off: $t")
                }
            }
        }
    }

    /** Why [startHelperOver] last failed. */
    @Volatile private var helperFailure: String? = null

    /** The daemon accepted the app's key on the local port before, so no question will come up. */
    private val localPortTrusted: Boolean get() = appContext != null && store.getBoolean(KEY_LOCAL_TRUSTED, false)

    /** Connects to the local port, or returns null when it is closed or refuses. */
    private fun connectLocal(context: Context, allowPrompt: Boolean): AdbLink? {
        val link = AdbLink(context)
        if (link.tryConnectLocal(LOCAL_PORT, allowPrompt)) {
            store.edit().putBoolean(KEY_LOCAL_TRUSTED, true).apply()
            return link
        }
        try {
            link.close()
        } catch (ignored: Throwable) {
        }
        return null
    }

    /**
     * Runs the start command over [link] and waits for the helper to report in. A command that
     * prints nothing can end before the connection notices it was opened; that is no failure as
     * long as the helper arrives.
     */
    private fun startHelperOver(link: AdbLink, context: Context): Boolean {
        val latch = CountDownLatch(1)
        arrival = latch
        val apk = context.applicationInfo.sourceDir
        val probe = try {
            link.shell("echo shell-ok; id -u; ls -l '$apk' 2>&1 | head -n 1; getenforce 2>&1", 5_000).trim()
        } catch (t: Throwable) {
            AccessLog.fail("проверка оболочки", t)
            ""
        }
        AccessLog.add("оболочка: ${probe.replace("\n", " | ").ifEmpty { "нет ответа" }}")
        // Can the app's code run with shell identity at all? It answers and exits at once.
        val trial = try {
            link.shell(ServerMain.probeCommand(apk), 15_000).trim()
        } catch (t: Throwable) {
            AccessLog.fail("пробный запуск", t)
            ""
        }
        AccessLog.add("пробный запуск кода приложения: ${trial.take(1500).ifEmpty { "нет ответа" }}")
        // The start, then a few seconds with the session kept open while the helper comes up.
        val output = try {
            link.shell(startCommand(context, grantSettings = !canStartAlone) + " sleep 3; " + ServerMain.diagnosticCommand, 15_000).trim()
        } catch (t: Throwable) {
            AccessLog.fail("команда запуска", t)
            ""
        }
        AccessLog.add("команда запуска отправлена. Ответ:\n${output.take(2500).ifEmpty { "пусто" }}")
        if (latch.await(10, TimeUnit.SECONDS)) return true
        val diagnostics = try {
            link.shell(ServerMain.diagnosticCommand, 8_000).trim()
        } catch (t: Throwable) {
            AccessLog.fail("сбор подробностей", t)
            ""
        }
        AccessLog.add("служебный процесс не ответил. Подробности:\n${diagnostics.take(3000).ifEmpty { "нет" }}")
        Log.e(TAG, "helper did not report in. shell: $output; diagnostics: $diagnostics")
        helperFailure = "Служебный процесс не запустился. Подробности — в журнале ниже; скопируйте его и пришлите."
        return false
    }

    /**
     * Asks the daemon to also listen on [LOCAL_PORT]. It restarts for that, which may take the
     * helper along; then it is started once more, over the new port. Returns the link in use
     * afterwards, or null when the daemon could not be reached again.
     */
    private fun openLocalPort(context: Context, link: AdbLink, allowPrompt: Boolean): AdbLink? {
        link.requestLocalPort(LOCAL_PORT)
        try {
            link.close()
        } catch (ignored: Throwable) {
        }
        var local: AdbLink? = null
        for (attempt in 0 until 20) {
            Thread.sleep(500)
            if (!AdbLink.portOpen(LOCAL_PORT)) continue
            local = connectLocal(context, allowPrompt)
            break
        }
        if (local == null) {
            AccessLog.add("локальный порт не подключился")
            Thread.sleep(1500)
            if (service?.asBinder()?.isBinderAlive == true) return null
            // The helper went down with the daemon: back over wireless debugging, once.
            AccessLog.add("служебный процесс остановился вместе с adb — снова через отладку по Wi‑Fi")
            val port = AdbPorts.await(context, AdbPorts.CONNECT, 12_000)
            val wireless = AdbLink(context)
            val connected = try {
                wireless.tryConnect(port)
            } catch (t: Throwable) {
                false
            }
            if (connected && startHelperOver(wireless, context)) return wireless
            try {
                wireless.close()
            } catch (ignored: Throwable) {
            }
            return null
        }
        // Give a helper that went down with the daemon time to be noticed.
        Thread.sleep(1500)
        if (service?.asBinder()?.isBinderAlive == true && service?.asBinder()?.pingBinder() == true) {
            AccessLog.add("служебный процесс пережил перезапуск adb")
            return local
        }
        AccessLog.add("служебный процесс остановился вместе с adb — запускаю снова через локальный порт")
        return if (startHelperOver(local, context)) local else null
    }

    /**
     * Android forgets a debugging authorisation that went unused for seven days; then pairing
     * would be needed again. With the right to change settings the app switches that off, once,
     * as the developer option "Disable adb authorization timeout" does.
     */
    private fun disableKeyExpiry(context: Context) {
        if (expiryDisabled || !canStartAlone) return
        try {
            Settings.Global.putLong(context.contentResolver, ADB_ALLOWED_CONNECTION_TIME, 0L)
            store.edit().putBoolean(KEY_EXPIRY_OFF, true).apply()
            AccessLog.add("отключён автоматический отзыв разрешений отладки через 7 дней")
        } catch (t: Throwable) {
            AccessLog.fail("отключение отзыва разрешений", t)
        }
    }

    private fun startCommand(context: Context, grantSettings: Boolean): String {
        val info = context.applicationInfo
        val grant = if (grantSettings) {
            "pm grant ${context.packageName} $WRITE_SECURE_SETTINGS >/dev/null 2>&1 && echo grant-ok || echo grant-failed; "
        } else {
            ""
        }
        return grant + ServerMain.startCommand(info.sourceDir, info.uid, token(), context.packageName)
    }

    /**
     * Writes the script a computer can start the helper with ("adb shell sh …"). The shell can
     * read the app's folder under Android/data; the APK path in it changes with every update, so
     * it is written anew each time the app starts.
     */
    private fun writeStartScript() {
        val context = appContext ?: return
        starter.execute {
            try {
                val dir = context.getExternalFilesDir(null) ?: return@execute
                val script = "#!/system/bin/sh\n" +
                    "echo 'Unreal Vision: запускаю служебный процесс'\n" +
                    startCommand(context, grantSettings = true) + "\n" +
                    "sleep 1\necho 'Готово. Можно отключить кабель.'\n"
                val file = java.io.File(dir, SCRIPT_NAME)
                if (!file.isFile || file.readText() != script) file.writeText(script)
            } catch (t: Throwable) {
                Log.w(TAG, "start script not written: $t")
            }
        }
    }

    private fun onOff(on: Boolean) = if (on) "вкл" else "выкл"

    private fun yesNo(yes: Boolean) = if (yes) "да" else "нет"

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
        // current build, which takes over and reports in by itself. One that speaks the same
        // language and holds the windows of the session is left alone until they are gone.
        val busy = version == PrivilegedService.VERSION && try {
            remote.listVirtualDisplays().isNotEmpty()
        } catch (t: Throwable) {
            false
        }
        if ((version != PrivilegedService.VERSION || apk != context.applicationInfo.sourceDir) && !busy && !helperRestartTried) {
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
            AccessLog.add("служебный процесс на связи (uid ${remote.uid}, версия $version)")
        } catch (t: Throwable) {
            Log.e(TAG, "helper handshake failed", t)
            AccessLog.fail("связь со служебным процессом", t)
            return
        }
        keepDaemonAlive(context)
        helperRestartTried = false
        restartingHelper = false
        if (port > 0) store.edit().putInt(KEY_PORT, port).apply()
        service = remote
        lastError = null
        setState(State.READY)
        arrival.countDown()
    }

    /**
     * Android switches wireless debugging off whenever the phone leaves its Wi-Fi network. If USB
     * debugging is off as well, that ends the ADB daemon together with everything it ever started,
     * this helper included. With it on, the daemon stays; it is not even restarted by the switch.
     */
    private fun keepDaemonAlive(context: Context) {
        if (!usbDebuggingWanted || isUsbDebuggingOn || !canStartAlone) return
        try {
            Settings.Global.putInt(context.contentResolver, Settings.Global.ADB_ENABLED, 1)
            AccessLog.add(
                if (isUsbDebuggingOn) "включена отладка по USB: без неё служебный процесс остановился бы вместе с Wi‑Fi"
                else "отладка по USB не включилась: служебный процесс остановится, когда пропадёт Wi‑Fi",
            )
        } catch (t: Throwable) {
            AccessLog.fail("включение отладки по USB", t)
        }
    }

    private fun onHelperDied(binder: IBinder) {
        if (service?.asBinder() !== binder) return
        Log.w(TAG, "helper died")
        AccessLog.add("служебный процесс остановился")
        service = null
        setState(idleState())
        // A replacement (after an update) reports in by itself; anything else gets one automatic
        // restart attempt, no sooner after the last one than [start] allows.
        val allowed = if (lastAutoStart == 0L) 0L else lastAutoStart + AUTO_START_INTERVAL_MS - SystemClock.elapsedRealtime()
        mainHandler.postDelayed({ if (!isReady) ensureStarted() }, maxOf(1500L, allowed))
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
