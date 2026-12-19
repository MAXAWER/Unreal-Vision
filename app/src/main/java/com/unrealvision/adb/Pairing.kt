package com.unrealvision.adb

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.unrealvision.privileged.PrivilegedClient
import io.github.muntashirakon.adb.android.AdbMdns
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The one-time introduction of this app to the phone's ADB daemon.
 *
 * Android 11+ pairs wireless debugging clients with a six-digit code shown in Settings
 * (Developer options → Wireless debugging → Pair device with pairing code). While that dialog is
 * open the daemon announces a pairing port over mDNS; this object watches for it, takes the code
 * from the user (through [PairingService]'s notification or the app's own dialog), completes the
 * pairing and starts the helper process right away.
 */
object Pairing {
    enum class Step {
        IDLE,

        /** Waiting for the pairing dialog to be opened in Settings. */
        SEARCHING,

        /** The dialog is open; the code is wanted. */
        CODE_NEEDED,

        /** Pairing, then starting the helper. */
        WORKING,
        DONE,
        FAILED,
    }

    private const val TAG = "UnrealVision"

    var step: Step = Step.IDLE
        private set

    /** Progress or error text for the current step; may be empty. */
    var message: String = ""
        private set

    /** The pairing port found on this phone, or 0. */
    var port: Int = 0
        private set

    val isRunning: Boolean get() = step == Step.SEARCHING || step == Step.CODE_NEEDED || step == Step.WORKING

    private val listeners = ArrayList<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { task ->
        Thread(task, "adb-pairing").apply { isDaemon = true }
    }
    private var discovery: AdbMdns? = null

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    /** Starts looking for the pairing dialog. Main thread. */
    fun begin(context: Context) {
        if (isRunning) return
        port = 0
        set(Step.SEARCHING, "")
        startDiscovery(context.applicationContext)
    }

    private fun startDiscovery(context: Context) {
        stopDiscovery()
        try {
            discovery = AdbMdns(context, AdbPorts.PAIRING) { _, found ->
                mainHandler.post { onPort(found) }
            }.also { it.start() }
        } catch (t: Throwable) {
            Log.e(TAG, "pairing discovery failed", t)
            set(Step.FAILED, "Не удалось начать поиск: ${t.message}")
        }
    }

    /** Pairs with [code]; [manualPort] overrides the discovered port (shown next to the code). */
    fun submit(context: Context, code: String, manualPort: Int = 0) {
        val appContext = context.applicationContext
        val digits = code.filter { it.isDigit() }
        val target = if (manualPort > 0) manualPort else port
        when {
            step == Step.WORKING -> return
            digits.length != 6 -> {
                set(step, "В коде сопряжения шесть цифр.")
                return
            }
            target <= 0 -> {
                set(step, "Окно с кодом не найдено. Оно должно оставаться открытым, пока вы вводите код.")
                return
            }
        }
        set(Step.WORKING, "Сопряжение…")
        worker.execute {
            val error = pair(appContext, target, digits)
            if (error != null) {
                mainHandler.post {
                    // Back to waiting: the dialog may still be open, or will be opened again.
                    set(if (port > 0) Step.CODE_NEEDED else Step.SEARCHING, error)
                    if (discovery == null) startDiscovery(appContext)
                }
                return@execute
            }
            PrivilegedClient.onPaired()
            mainHandler.post { set(Step.WORKING, "Сопряжено. Запускаю сервер…") }
            // The daemon needs a moment to register the new key before it accepts it.
            Thread.sleep(800)
            var ok = startHelper()
            if (!ok && !PrivilegedClient.isPaired) {
                Thread.sleep(2000)
                PrivilegedClient.onPaired()
                ok = startHelper()
            }
            val failure = PrivilegedClient.lastError
            mainHandler.post {
                stopDiscovery()
                if (ok) set(Step.DONE, "") else set(Step.FAILED, failure ?: "Сервер не запустился.")
            }
        }
    }

    /** Abandons the flow. Main thread. */
    fun cancel() {
        stopDiscovery()
        if (step != Step.WORKING) set(Step.IDLE, "")
    }

    /** Forgets a finished result so that the next screen starts clean. */
    fun acknowledge() {
        if (step == Step.DONE || step == Step.FAILED) set(Step.IDLE, "")
    }

    private fun pair(context: Context, target: Int, digits: String): String? = try {
        AdbLink(context).use { link ->
            if (link.pair(AdbLink.LOCALHOST, target, digits)) null else "Телефон отклонил код."
        }
    } catch (t: Throwable) {
        Log.w(TAG, "pairing failed", t)
        "Не получилось: проверьте код (он меняется при каждом открытии окна) и попробуйте ещё раз."
    }

    private fun startHelper(): Boolean {
        val done = CountDownLatch(1)
        var result = false
        PrivilegedClient.ensureStarted(userInitiated = true) { ok ->
            result = ok
            done.countDown()
        }
        done.await(60, TimeUnit.SECONDS)
        return result
    }

    private fun onPort(found: Int) {
        if (step != Step.SEARCHING && step != Step.CODE_NEEDED) return
        if (found > 0) {
            port = found
            set(Step.CODE_NEEDED, "")
        } else {
            port = 0
            set(Step.SEARCHING, "")
        }
    }

    private fun stopDiscovery() {
        try {
            discovery?.stop()
        } catch (t: Throwable) {
            Log.w(TAG, "could not stop pairing discovery: $t")
        }
        discovery = null
    }

    private fun set(next: Step, text: String) {
        step = next
        message = text
        for (listener in ArrayList(listeners)) listener()
    }
}
