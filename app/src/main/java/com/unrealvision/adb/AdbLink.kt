package com.unrealvision.adb

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.util.Log
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.android.AdbMdns
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.PrivateKey
import java.security.cert.Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * One connection from this app to the ADB daemon of the phone it runs on.
 *
 * The daemon is reached over the loopback interface, through the port "Wireless debugging"
 * opens. Create an instance per task and [close] it afterwards.
 */
internal class AdbLink(context: Context) : AbsAdbConnectionManager() {
    private val identity = AdbKeys.get(context)

    init {
        api = Build.VERSION.SDK_INT
        setTimeout(8, TimeUnit.SECONDS)
        // A daemon that does not know our key must fail the attempt instead of waiting for the
        // user to confirm a dialog nobody is looking at.
        isThrowOnUnauthorised = true
    }

    override fun getPrivateKey(): PrivateKey = identity.privateKey

    override fun getCertificate(): Certificate = identity.certificate

    override fun getDeviceName(): String = DEVICE_NAME

    /**
     * Connects to the daemon on [port]. Returns false when nothing usable listens there.
     * @throws AdbPairingRequiredException when the daemon answers but does not trust our key
     */
    @Throws(AdbPairingRequiredException::class)
    fun tryConnect(port: Int, what: String = "отладка по Wi‑Fi"): Boolean {
        if (port <= 0) return false
        return try {
            val ok = connect(LOCALHOST, port)
            AccessLog.add("подключение ($what, порт $port): ${if (ok) "есть" else "нет ответа"}")
            ok
        } catch (e: AdbPairingRequiredException) {
            AccessLog.add("подключение ($what, порт $port): телефон не знает ключ приложения")
            throw e
        } catch (t: Throwable) {
            Log.i(TAG, "adb connect to port $port failed: $t")
            AccessLog.add("подключение ($what, порт $port): ${describe(t)}")
            false
        }
    }

    /**
     * Connects to a classic `adb tcpip` listener on this phone, which needs no Wi‑Fi. A key the
     * daemon does not know yet makes the phone ask "Allow debugging?"; with [allowPrompt] the
     * connection waits for that answer instead of failing at once.
     */
    fun tryConnectLocal(port: Int, allowPrompt: Boolean): Boolean {
        if (port <= 0) return false
        if (!portOpen(port)) {
            AccessLog.add("локальный порт $port: закрыт")
            return false
        }
        isThrowOnUnauthorised = !allowPrompt
        if (allowPrompt) setTimeout(PROMPT_WAIT_S, TimeUnit.SECONDS)
        return try {
            if (allowPrompt) AccessLog.add("локальный порт $port: жду подтверждения «Разрешить отладку» на телефоне")
            val ok = connect(LOCALHOST, port)
            AccessLog.add("локальный порт $port: ${if (ok) "подключено" else "нет ответа"}")
            ok
        } catch (t: Throwable) {
            AccessLog.add("локальный порт $port: ${describe(t)}")
            false
        } finally {
            isThrowOnUnauthorised = true
            setTimeout(8, TimeUnit.SECONDS)
        }
    }

    /**
     * Asks the daemon to listen on [port] as well ("adb tcpip"): it restarts for that, which ends
     * this connection. Afterwards it can be reached through [tryConnectLocal] until the phone
     * reboots, with or without Wi‑Fi.
     */
    fun requestLocalPort(port: Int): String = try {
        val stream = openStream("tcpip:$port")
        val output = readAll(stream, 4000)
        AccessLog.add("переключение adb на локальный порт $port: ${output.trim().ifEmpty { "без ответа" }}")
        output
    } catch (t: Throwable) {
        AccessLog.fail("переключение adb на локальный порт $port", t)
        ""
    }

    /** Runs [command] in a shell on the phone and returns what it printed. */
    @Throws(IOException::class, InterruptedException::class)
    fun shell(command: String, timeoutMs: Long): String {
        // The ADB library sizes the request by characters, not bytes: anything but ASCII overflows it.
        require(isAscii(command)) { "shell command must be ASCII" }
        return readAll(openStream("shell:$command"), timeoutMs)
    }

    private fun readAll(stream: io.github.muntashirakon.adb.AdbStream, timeoutMs: Long): String {
        val finished = CountDownLatch(1)
        val watchdog = Thread {
            try {
                if (!finished.await(timeoutMs, TimeUnit.MILLISECONDS)) stream.close()
            } catch (ignored: Throwable) {
            }
        }
        watchdog.isDaemon = true
        watchdog.start()
        val output = ByteArrayOutputStream()
        try {
            val buffer = ByteArray(4096)
            while (output.size() < MAX_OUTPUT) {
                val read = stream.read(buffer, 0, buffer.size)
                if (read < 0) break
                output.write(buffer, 0, read)
            }
        } catch (e: IOException) {
            // The stream ends with an exception when the remote side closes it.
        } finally {
            finished.countDown()
            try {
                stream.close()
            } catch (ignored: IOException) {
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }

    companion object {
        const val LOCALHOST = "127.0.0.1"
        const val DEVICE_NAME = "UnrealVision"
        private const val TAG = "UnrealVision"
        private const val MAX_OUTPUT = 64 * 1024
        private const val PROMPT_WAIT_S = 45L

        /** Whether anything listens on [port] of this phone; answers within a fraction of a second. */
        fun portOpen(port: Int): Boolean = try {
            java.net.Socket().use { socket ->
                socket.connect(java.net.InetSocketAddress(LOCALHOST, port), 400)
                true
            }
        } catch (t: Throwable) {
            false
        }

        fun describe(t: Throwable): String = "${t.javaClass.simpleName}: ${t.message ?: "—"}"

        /** Whether [text] can be sent as an ADB service name (see [shell]). */
        fun isAscii(text: String): Boolean = text.all { it.code in 1..127 }
    }
}

/** Where the phone's ADB daemon listens right now. */
internal object AdbPorts {
    const val PAIRING = AdbMdns.SERVICE_TYPE_TLS_PAIRING
    const val CONNECT = AdbMdns.SERVICE_TYPE_TLS_CONNECT

    /**
     * Waits until the daemon announces a service of [type] on this phone and returns its port,
     * or -1 after [timeoutMs] (or once [cancelled] turns true).
     */
    fun await(context: Context, type: String, timeoutMs: Long, cancelled: () -> Boolean = { false }): Int {
        val found = AtomicInteger(-1)
        val latch = CountDownLatch(1)
        val discovery = AdbMdns(context.applicationContext, type) { _, port ->
            if (port > 0) {
                found.set(port)
                latch.countDown()
            }
        }
        discovery.start()
        try {
            val deadline = System.nanoTime() + timeoutMs * 1_000_000
            while (!cancelled() && System.nanoTime() < deadline) {
                if (latch.await(200, TimeUnit.MILLISECONDS)) break
            }
        } finally {
            try {
                discovery.stop()
            } catch (t: Throwable) {
                Log.w("UnrealVision", "could not stop ADB discovery: $t")
            }
        }
        val port = found.get()
        AccessLog.add("поиск службы $type (до ${timeoutMs / 1000} с): ${if (port > 0) "порт $port" else "не найдена"}")
        return port
    }

    /** The TLS port as the daemon publishes it in a system property; 0 where apps may not read it. */
    fun tlsPortHint(): Int = intProperty("service.adb.tls.port")

    /** The port of a classic `adb tcpip` listener, when one was switched on from a computer. */
    fun legacyPortHint(): Int = intProperty("service.adb.tcp.port")

    @SuppressLint("PrivateApi")
    private fun intProperty(name: String): Int = try {
        val value = Class.forName("android.os.SystemProperties")
            .getMethod("get", String::class.java).invoke(null, name) as String?
        value?.trim()?.toIntOrNull()?.takeIf { it in 1..65535 } ?: 0
    } catch (t: Throwable) {
        0
    }
}
