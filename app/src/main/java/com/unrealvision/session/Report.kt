package com.unrealvision.session

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import com.unrealvision.adb.AccessLog
import com.unrealvision.privileged.PrivilegedClient

/** Everything that helps to find a fault, as one text the user copies or sends himself. */
object Report {
    /** What Android itself wrote about displays, the glasses' USB and this app; nothing of other apps. */
    private const val SYSTEM_LOG = "logcat -d -v time -b main,system,crash 2>/dev/null | " +
        "grep -iE 'UnrealVision|com.unrealvision|DisplayManagerService|DisplayDevice|LogicalDisplay|ExternalDisplay|ConnectedDisplay|" +
        "hotplug|UsbHostManager|UsbDeviceManager|DisplayPort|dp_display|HWComposer|DisplayModeDirector|AndroidRuntime' | tail -n 260 | cut -c1-230"
    private const val DISPLAYS = "dumpsys display | grep -E 'mBaseDisplayInfo=|mUserPreferred|user-preferred|mActiveModeId' | cut -c1-400 | head -n 30"

    /** The parts must fit into the clipboard together. */
    private const val JOURNAL_CHARS = 45_000
    private const val SYSTEM_CHARS = 50_000

    fun make(context: Context, done: (String) -> Unit) {
        val head = "Unreal Vision ${context.packageManager.getPackageInfo(context.packageName, 0).versionName} · ${Build.MANUFACTURER} ${Build.MODEL} · " +
            "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.DISPLAY}\n${VisionSession.situation()}\n"
        val own = head + "\nСеанс:\n" + SessionLog.text().takeLast(JOURNAL_CHARS) + "\n\nДоступ:\n" + AccessLog.text().takeLast(JOURNAL_CHARS / 2)
        if (!PrivilegedClient.isReady) {
            done("$own\n\nСлужебный процесс не работает: журнала системы нет.")
            return
        }
        PrivilegedClient.async("нет ответа", { it.exec(DISPLAYS) + "\n\nСистема:\n" + it.exec(SYSTEM_LOG) }) { system ->
            done("$own\n\nЭкраны:\n${system.takeLast(SYSTEM_CHARS)}")
        }
    }

    fun copy(context: Context) = make(context) { text ->
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Журнал Unreal Vision", text))
        VisionSession.showMessage("Журнал скопирован")
    }
}
