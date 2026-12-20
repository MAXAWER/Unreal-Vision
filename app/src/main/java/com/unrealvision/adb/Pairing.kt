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

    /** Pairing ports announced for this phone during the current search. */
    private val seenPorts = LinkedHashSet<Int>()

    /** Counts attempts, so that the result of one that was cancelled is ignored. */
    @Volatile private var attempts = 0
    private const val PAIR_TIMEOUT_MS = 20_000L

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
        seenPorts.clear()
        AccessLog.init(context)
        AccessLog.add("— поиск окна сопряжения")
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
            manualPort <= 0 && seenPorts.size > 1 -> {
                // Something else announces itself as a pairing dialog of this phone: only the
                // port shown in the real dialog can be trusted then.
                AccessLog.add("найдено несколько служб сопряжения: ${seenPorts.joinToString()}")
                set(
                    step,
                    "На телефоне найдено несколько служб сопряжения. Впишите в поле «Порт» число после двоеточия " +
                        "из окна с кодом и нажмите «Сопрячь».",
                )
                return
            }
            target <= 0 -> {
                set(step, "Окно с кодом не найдено. Оно должно оставаться открытым, пока вы вводите код.")
                return
            }
        }
        set(Step.WORKING, "Сопряжение…")
        val attempt = ++attempts
        AccessLog.add("— сопряжение: порт $target${if (manualPort > 0) " (введён вручную)" else ""}")
        worker.execute {
            val error = pair(appContext, target, digits)
            if (attempt != attempts) return@execute
            if (error != null) {
                AccessLog.add("сопряжение не удалось: $error")
                mainHandler.post {
                    // Back to waiting: the dialog may still be open, or will be opened again.
                    set(if (port > 0) Step.CODE_NEEDED else Step.SEARCHING, error)
                    if (discovery == null) startDiscovery(appContext)
                }
                return@execute
            }
            AccessLog.add("сопряжение выполнено")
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

    /** Abandons the flow, also a pairing that hangs. Main thread. */
    fun cancel() {
        stopDiscovery()
        if (step == Step.WORKING) attempts++
        set(Step.IDLE, "")
    }

    /** Forgets a finished result so that the next screen starts clean. */
    fun acknowledge() {
        if (step == Step.DONE || step == Step.FAILED) set(Step.IDLE, "")
    }

    /**
     * Pairs on a thread of its own: a peer that never answers must not hold the flow forever, so
     * after [PAIR_TIMEOUT_MS] the connection is closed and the attempt counts as failed.
     */
    private fun pair(context: Context, target: Int, digits: String): String? {
        val link = AdbLink(context)
        var result: String? = "Нет ответа от окна сопряжения. Откройте его заново и попробуйте ещё раз."
        val thread = Thread({
            result = try {
                if (link.pair(AdbLink.LOCALHOST, target, digits)) null else "Телефон отклонил код."
            } catch (t: Throwable) {
                Log.w(TAG, "pairing failed", t)
                AccessLog.fail("сопряжение", t)
                "Не получилось: проверьте код (он меняется при каждом открытии окна) и попробуйте ещё раз."
            }
        }, "adb-pair")
        thread.isDaemon = true
        thread.start()
        thread.join(PAIR_TIMEOUT_MS)
        if (thread.isAlive) AccessLog.add("сопряжение: нет ответа за ${PAIR_TIMEOUT_MS / 1000} с")
        try {
            link.close()
        } catch (ignored: Throwable) {
        }
        return if (thread.isAlive) "Нет ответа от окна сопряжения. Откройте его заново и попробуйте ещё раз." else result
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
            if (seenPorts.add(found)) AccessLog.add("найдено окно сопряжения: порт $found")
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
