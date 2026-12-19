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
    fun tryConnect(port: Int): Boolean {
        if (port <= 0) return false
        return try {
            connect(LOCALHOST, port)
        } catch (e: AdbPairingRequiredException) {
            throw e
        } catch (t: Throwable) {
            Log.i(TAG, "adb connect to port $port failed: $t")
            false
        }
    }

    /** Runs [command] in a shell on the phone and returns what it printed. */
    @Throws(IOException::class, InterruptedException::class)
    fun shell(command: String, timeoutMs: Long): String {
        val stream = openStream("shell:$command")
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
        return found.get()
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
