package com.unrealvision.session

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.unrealvision.Prefs
import com.unrealvision.camera.DeskCamera

/**
 * Lets the phone that stands on the desk watch the wearer's head with its front camera, so that the
 * windows answer to leaning and moving, not only to turning. Decides when it may look, and says in
 * the user's words how that goes.
 */
class HeadFollower(context: Context, private val prefs: Prefs, private val space: SpaceController, private val host: Host) {
    interface Host {
        val sessionRunning: Boolean

        /** The desktop hangs in space before the user right now, and the head's turning is known. */
        val desktopInSpace: Boolean

        /** The phone is in a pocket or its owner walks: no desk, nothing to be seen. */
        val onTheMove: Boolean

        /** [text] says something else now. */
        fun onFollowingChanged()
    }

    private val app = context.applicationContext
    private val power = app.getSystemService(PowerManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var camera: DeskCamera? = null
    private var state = DeskCamera.State.STARTING
    private var restingSince = 0L

    private val permitted: Boolean
        get() = app.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private val hot: Boolean
        get() = (power?.currentThermalStatus ?: 0) >= PowerManager.THERMAL_STATUS_SEVERE

    /** How it goes; null when it is off or there is nothing to say. */
    val text: String?
        get() = when {
            !prefs.followHead || !host.sessionRunning -> null
            !permitted -> "Нужен доступ к камере"
            camera == null -> if (host.onTheMove) "Отдыхает, пока вы в движении" else if (hot) "Телефон нагрелся, камера отдыхает" else null
            else -> when (state) {
                DeskCamera.State.STARTING -> "Включаю камеру"
                DeskCamera.State.SEARCHING -> "Ищу лицо: поставьте телефон перед собой"
                DeskCamera.State.FOLLOWING -> "Слежу за головой"
                DeskCamera.State.LYING -> "Поставьте телефон вертикально, экраном к себе"
                DeskCamera.State.BLOCKED -> "Камера занята другим приложением"
                DeskCamera.State.MISSING -> "У телефона нет передней камеры"
            }
        }

    private var said: String? = null
    private val look = Runnable { sync() }

    /** To be told whenever anything of what [Host] knows, or a setting, has changed. */
    fun sync() {
        handler.removeCallbacks(look)
        val asked = prefs.followHead && host.sessionRunning && permitted
        val now = asked && host.desktopInSpace && !host.onTheMove && !hot
        when {
            now -> {
                restingSince = 0L
                if (camera == null) start()
            }
            !asked -> stop()
            camera != null -> {
                // A menu, an app on top or a few steps are no reason to begin anew.
                val time = android.os.SystemClock.uptimeMillis()
                if (restingSince == 0L) restingSince = time
                if (time - restingSince > REST_MS) stop()
            }
        }
        // Walking and warmth come and go without a word.
        if (asked) handler.postDelayed(look, LOOK_MS)
        tell()
    }

    private fun tell() {
        val next = text
        if (next == said) return
        said = next
        host.onFollowingChanged()
    }

    private fun start() {
        state = DeskCamera.State.STARTING
        space.followPosition = true
        VisionService.watch(app, true)
        var made: DeskCamera? = null
        made = DeskCamera(app, space.position, { next ->
            handler.post {
                // An earlier camera's last words do not count.
                if (camera === made) {
                    state = next
                    tell()
                }
            }
        }, SessionLog::add)
        camera = made
        made.start()
    }

    private fun stop() {
        restingSince = 0L
        val running = camera ?: return
        camera = null
        running.stop()
        space.followPosition = false
        VisionService.watch(app, false)
    }

    private companion object {
        const val LOOK_MS = 2000L
        const val REST_MS = 6000L
    }
}
