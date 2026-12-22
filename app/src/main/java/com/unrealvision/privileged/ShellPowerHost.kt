package com.unrealvision.privileged

import android.annotation.SuppressLint
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent

/** [PowerKeyHost] on top of the helper's service. */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi")
class ShellPowerHost(
    private val shell: (String) -> String,
    private val panel: (Boolean) -> Boolean,
    private val forget: () -> Unit,
    private val inject: (KeyEvent) -> Boolean,
    private val listener: (event: String, dark: Boolean, text: String) -> Unit,
) : PowerKeyHost {
    private val int = Int::class.javaPrimitiveType
    private val touch by lazy { TouchLock(this) }

    private val power: Any by lazy {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, "power") as IBinder
        Class.forName("android.os.IPowerManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
    }

    // Per display where Android has it: windows on virtual displays keep the device as a whole
    // "interactive" while the phone and the glasses are already dark.
    private val displayInteractive by lazy {
        try { power.javaClass.getMethod("isDisplayInteractive", int) } catch (e: NoSuchMethodException) { null }
    }

    override fun exec(command: String) = shell(command)
    override fun panelPower(on: Boolean) = panel(on)
    override fun forgetPanel() = forget()
    override fun injectKey(event: KeyEvent) = inject(event)

    /** Keeps the touchscreen away from Android. */
    fun lockTouch(on: Boolean) = touch.set(on)

    override fun report(event: String, dark: Boolean, text: String) = listener(event, dark, text)

    override fun defaultDisplayInteractive(): Boolean = try {
        (displayInteractive?.invoke(power, 0) ?: power.javaClass.getMethod("isInteractive").invoke(power)) as Boolean
    } catch (t: Throwable) {
        true
    }

    override fun wakeUp() {
        try {
            power.javaClass.getMethod("wakeUp", Long::class.javaPrimitiveType, int, String::class.java, String::class.java)
                .invoke(power, SystemClock.uptimeMillis(), WAKE_REASON_APPLICATION, "glasses", "com.android.shell")
        } catch (t: Throwable) {
            Log.w("UnrealVisionPriv", "wakeUp: ${t.cause ?: t}")
        }
    }

    override fun externalDisplayPresent(): Boolean = try {
        val global = Class.forName("android.hardware.display.DisplayManagerGlobal").getMethod("getInstance").invoke(null)!!
        val info = global.javaClass.getMethod("getDisplayInfo", int)
        (global.javaClass.getMethod("getDisplayIds").invoke(global) as IntArray).any { id ->
            val i = info.invoke(global, id)
            i != null && i.javaClass.getField("type").getInt(i) == TYPE_EXTERNAL
        }
    } catch (t: Throwable) {
        true
    }

    private companion object {
        const val WAKE_REASON_APPLICATION = 2
        const val TYPE_EXTERNAL = 2
    }
}
