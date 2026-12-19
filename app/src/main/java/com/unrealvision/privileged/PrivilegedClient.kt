package com.unrealvision.privileged

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Binder
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.util.Log
import com.unrealvision.BuildConfig
import rikka.shizuku.Shizuku

/**
 * App-side handle to [PrivilegedService]: tracks whether Shizuku is installed, running and has
 * granted us access, binds the service, and offers the calls in a crash-safe form.
 */
object PrivilegedClient {
    enum class State {
        /** The Shizuku app is not installed. */
        NOT_INSTALLED,

        /** Installed, but its service has not been started (needs adb or wireless debugging). */
        NOT_RUNNING,

        /** Running, but the user has not allowed this app to use it yet. */
        NO_PERMISSION,
        CONNECTING,
        READY,
    }

    private const val TAG = "UnrealVision"
    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val PERMISSION_REQUEST_CODE = 4217

    var state: State = State.NOT_INSTALLED
        private set
    var service: IPrivilegedService? = null
        private set

    val isReady: Boolean get() = state == State.READY && service != null

    private val listeners = ArrayList<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val clientToken = Binder()
    private var appContext: Context? = null
    private var binding = false

    /** Slow calls (creating displays, starting activities, shell commands) run here, in order. */
    private val worker: Handler by lazy {
        val thread = HandlerThread("privileged-calls")
        thread.start()
        Handler(thread.looper)
    }

    private val userServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(BuildConfig.APPLICATION_ID, PrivilegedService::class.java.name))
            // A daemon outlives accidental disconnects; the service exits by itself when our
            // process dies, after putting the phone panel back on.
            .daemon(true)
            .processNameSuffix("privileged")
            .debuggable(BuildConfig.DEBUG)
            .version(PrivilegedService.VERSION)
    }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            binding = false
            if (binder == null || !binder.pingBinder()) {
                refresh()
                return
            }
            val remote = IPrivilegedService.Stub.asInterface(binder)
            try {
                remote.attachClient(clientToken)
                Log.i(TAG, "privileged service connected, uid=${remote.uid}")
            } catch (t: Throwable) {
                Log.e(TAG, "privileged service handshake failed", t)
                refresh()
                return
            }
            service = remote
            setState(State.READY)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            binding = false
            service = null
            refresh()
        }
    }

    fun init(context: Context) {
        if (appContext != null) return
        appContext = context.applicationContext
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener {
            service = null
            binding = false
            refresh()
        }
        Shizuku.addRequestPermissionResultListener { _, _ -> refresh() }
        refresh()
    }

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    /** Re-evaluates the connection state and binds the service when everything is in place. */
    fun refresh() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { refresh() }
            return
        }
        val context = appContext ?: return
        val next = when {
            !Shizuku.pingBinder() -> if (isShizukuInstalled(context)) State.NOT_RUNNING else State.NOT_INSTALLED
            Shizuku.isPreV11() -> State.NOT_RUNNING
            !hasPermission() -> State.NO_PERMISSION
            service?.asBinder()?.pingBinder() == true -> State.READY
            else -> State.CONNECTING
        }
        if (next == State.CONNECTING) bind() else if (next != State.READY) service = null
        setState(next)
    }

    /** Shows Shizuku's permission dialog. Returns false when it cannot be shown. */
    fun requestPermission(): Boolean {
        if (!Shizuku.pingBinder() || Shizuku.isPreV11()) return false
        if (hasPermission()) {
            refresh()
            return true
        }
        return try {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku permission request failed", t)
            false
        }
    }

    fun isShizukuInstalled(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }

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

    private fun hasPermission(): Boolean = try {
        Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (t: Throwable) {
        false
    }

    private fun bind() {
        if (binding) return
        binding = true
        try {
            Shizuku.bindUserService(userServiceArgs, connection)
        } catch (t: Throwable) {
            binding = false
            Log.e(TAG, "bindUserService failed", t)
        }
    }

    private fun setState(next: State) {
        if (state == next) return
        state = next
        Log.i(TAG, "privileged state: $next")
        for (listener in ArrayList(listeners)) listener()
    }
}
