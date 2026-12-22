package com.unrealvision.session

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.provider.Settings
import com.unrealvision.Journal
import com.unrealvision.core.power.PanelReport
import com.unrealvision.privileged.PrivilegedClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What happened to the phone's screen, its button and its power during a session, and what this
 * phone is like: all that can be learnt nowhere but on the phone itself. Copied by the user
 * together with the access journal.
 */
object SessionLog : Journal("session-log.txt", maxLines = 600, tag = "session") {
    private const val FACTS_DELAY_MS = 8_000L
    private const val LONGEST_WAIT_MS = 10L * 60 * 1000
    private const val LONGEST_ANSWER = 1_200
    private const val EXITS = 5

    /** How awake the power groups are: the windows have one of their own, which must not doze off. */
    private const val POWER_GROUPS = "dumpsys power | grep -iE 'wakefulness|groupId' | head -n 20"
    private const val PACESETTER = "dumpsys SurfaceFlinger | grep -iE 'pacesetter|refreshRate' | head -n 20"

    /** Asked once at the start of every session. */
    private val questions = listOf(
        "служебный процесс" to "id; getenforce; echo pid \$PPID; cat /proc/\$PPID/cgroup",
        "устройства ввода" to "ls -l /dev/input",
        "кнопка питания в Android" to "dumpsys window policy | grep -iE 'OnPowerBehavior'",
        "экраны" to "dumpsys display | grep -E 'mBaseDisplayInfo=' | cut -c1-260",
        "панели" to "dumpsys SurfaceFlinger --displays | grep -E '${PanelReport.LINES}'",
        "такт, телефон светится" to PACESETTER,
        "питание" to POWER_GROUPS,
    )

    /** Asking takes seconds, and nothing else waits for the answers. */
    private val background: Handler by lazy {
        val thread = HandlerThread("session-log")
        thread.start()
        Handler(thread.looper)
    }
    private var thermal: PowerManager.OnThermalStatusChangedListener? = null
    private var paceInTheDark = false

    /** A session starts: notes what the phone is like, a little later, when it is less busy. */
    fun begin(context: Context) {
        val app = context.applicationContext
        add("— сеанс: ${Build.MANUFACTURER} ${Build.MODEL}, ${Build.DISPLAY}, SDK ${Build.VERSION.SDK_INT}")
        paceInTheDark = false
        watchHeat(app)
        background.postDelayed({ note(app) }, FACTS_DELAY_MS)
        // Once more after the phone would have switched its screen off by itself.
        val timeout = Settings.System.getInt(app.contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 60_000).toLong()
        val later = FACTS_DELAY_MS * 2 + timeout.coerceIn(0, LONGEST_WAIT_MS)
        background.postDelayed({ ask("питание через ${later / 1000} с", POWER_GROUPS) }, later)
    }

    fun end(context: Context) {
        background.removeCallbacksAndMessages(null)
        thermal?.let { context.getSystemService(PowerManager::class.java)?.removeThermalStatusListener(it) }
        thermal = null
        add("— сеанс закончен")
    }

    /** The phone's panel is dark for the first time in this session: who sets the pace now? */
    fun notePaceInTheDark() {
        if (paceInTheDark) return
        paceInTheDark = true
        background.post { ask("такт, телефон погашен", PACESETTER) }
    }

    private fun note(context: Context) {
        try {
            noteExits(context)
            val outputs = context.getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            add("звук: " + outputs.joinToString(", ") { "${sound(it.type)} ${it.productName}" })
        } catch (t: Throwable) {
            fail("сведения о телефоне", t)
        }
        if (!PrivilegedClient.isReady) {
            add("служебного процесса нет: остальное не узнать")
            return
        }
        for ((what, command) in questions) ask(what, command)
    }

    private fun ask(what: String, command: String) {
        if (!PrivilegedClient.isReady) return
        val answer = PrivilegedClient.call("нет ответа") { it.exec(command) }
        add("$what: ${brief(answer).ifEmpty { "пусто" }}")
    }

    /** Why earlier processes of this app ended: that is how a phone's own cleaner shows itself. */
    private fun noteExits(context: Context) {
        val time = SimpleDateFormat("dd.MM HH:mm:ss", Locale.US)
        val known = text()
        val manager = context.getSystemService(ActivityManager::class.java)
        for (exit in manager.getHistoricalProcessExitReasons(null, 0, EXITS).asReversed()) {
            val line = "процесс ${exit.processName} закончился ${time.format(Date(exit.timestamp))}: ${reason(exit.reason)}, " +
                "важность ${exit.importance}, ${exit.description ?: "без пояснений"}"
            if (line !in known) add(line)
        }
    }

    private fun reason(code: Int) = when (code) {
        ApplicationExitInfo.REASON_ANR -> "не отвечал"
        ApplicationExitInfo.REASON_CRASH -> "ошибка"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "ошибка в системной части"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "слишком много ресурсов"
        ApplicationExitInfo.REASON_EXIT_SELF -> "сам"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "не хватило памяти"
        ApplicationExitInfo.REASON_SIGNALED -> "убит сигналом"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "остановлен из настроек или обновлён"
        else -> "причина $code"
    }

    private fun sound(type: Int) = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "динамик"
        AudioDeviceInfo.TYPE_HDMI -> "видеовыход"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth"
        else -> "тип $type"
    }

    private fun watchHeat(context: Context) {
        if (thermal != null) return
        val manager = context.getSystemService(PowerManager::class.java) ?: return
        val listener = PowerManager.OnThermalStatusChangedListener { status ->
            val headroom = manager.getThermalHeadroom(10)
            add("нагрев: ступень $status из 6" + if (headroom.isNaN()) "" else String.format(Locale.US, ", через 10 с %.2f от предела", headroom))
        }
        try {
            manager.addThermalStatusListener({ background.post(it) }, listener)
            thermal = listener
        } catch (t: Throwable) {
            fail("наблюдение за нагревом", t)
        }
    }

    /** One line of an answer of many. */
    private fun brief(answer: String): String {
        val lines = answer.lineSequence().map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }
        return lines.joinToString(" | ").take(LONGEST_ANSWER)
    }
}
