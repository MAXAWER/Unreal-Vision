package com.unrealvision.phone

import android.Manifest
import android.app.Activity
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Ui

/**
 * Asks for one permission of Android's, whoever wants to know: itself it is not to be seen. The
 * question always comes on the phone, which is lit for it when it was asked from the glasses.
 */
class PermissionActivity : Activity() {
    private var askedAt = 0L
    private var explained = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val permission = intent.getStringExtra(PERMISSION)
        if (permission == null || waiting == null) {
            finish()
            return
        }
        // The question that is already on the screen outlives a rotation.
        if (savedInstanceState != null) return
        explained = shouldShowRequestPermissionRationale(permission)
        askedAt = SystemClock.uptimeMillis()
        requestPermissions(arrayOf(permission), REQUEST)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        val permission = permissions.firstOrNull()
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        // Turned down twice, Android answers by itself and shows nothing: only its settings help then.
        if (!granted && permission != null && !explained && !shouldShowRequestPermissionRationale(permission) &&
            SystemClock.uptimeMillis() - askedAt < BY_ITSELF_MS
        ) {
            VisionSession.showMessage("Разрешите ${nameOf(permission)} в настройках приложения: «Разрешения».")
            darkAgain = false
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        answer(granted)
        finish()
    }

    override fun onDestroy() {
        // Put away without an answer.
        if (isFinishing) answer(false)
        super.onDestroy()
    }

    companion object {
        private const val PERMISSION = "permission"
        private const val REQUEST = 1

        /** Nobody reads and answers a question faster than this. */
        private const val BY_ITSELF_MS = 700L

        private var waiting: ((Boolean) -> Unit)? = null

        /** The phone was lit only for the question. */
        private var darkAgain = false

        /** Asks for [permission] and tells [done], at once where it was given before. Main thread. */
        fun ask(context: Context, permission: String, done: (Boolean) -> Unit) {
            if (context.permitted(permission)) {
                done(true)
                return
            }
            answer(false)
            val fromGlasses = context.onGlasses
            darkAgain = fromGlasses && VisionSession.screenOff
            if (fromGlasses) {
                VisionSession.setScreenOff(false)
                VisionSession.showMessage("Разрешите ${nameOf(permission)} на телефоне")
            }
            waiting = { granted ->
                done(granted)
                if (fromGlasses) {
                    if (darkAgain) VisionSession.setScreenOff(true)
                    VisionSession.refocusGlasses()
                }
            }
            val intent = Intent(context, PermissionActivity::class.java).putExtra(PERMISSION, permission)
            if (!context.startOnPhone(intent)) answer(false)
        }

        private fun answer(granted: Boolean) {
            val told = waiting ?: return
            waiting = null
            told(granted)
        }

        private fun nameOf(permission: String) = if (permission == Manifest.permission.CAMERA) "камеру" else "микрофон"
    }
}

/** The app may use what [permission] is for. */
fun Context.permitted(permission: String): Boolean = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

/** This context draws on the glasses. */
private val Context.onGlasses: Boolean
    get() = try {
        VisionSession.isGlassesDisplay(display)
    } catch (e: UnsupportedOperationException) {
        // The application's own context is on no display at all.
        false
    }

/** Starts [intent] on the phone's own display, wherever it was asked for. */
internal fun Context.startOnPhone(intent: Intent): Boolean = try {
    if (this !is Activity || onGlasses) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    startActivity(intent, ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle())
    true
} catch (e: RuntimeException) {
    VisionSession.showMessage("Телефон не открыл эту страницу.")
    false
}

/** Shows [intent] on the phone; asked for from the glasses, the phone is lit and [say] tells where to look. */
fun Ui.onPhone(intent: Intent, say: String) {
    if (!phone) VisionSession.setScreenOff(false)
    if (context.startOnPhone(intent) && !phone) VisionSession.showMessage(say)
}
