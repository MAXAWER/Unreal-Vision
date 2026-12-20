package com.unrealvision.phone

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unrealvision.a11y.VisionAccessibilityService
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui
import kotlin.math.roundToInt

/**
 * Entry point: shows what is connected and which permissions are in place, offers a button for
 * each missing piece, and starts the session.
 */
class MainActivity : Activity() {
    private enum class Level(val color: Int, val mark: String) {
        OK(Palette.OK, "✓"), OPTIONAL(Palette.WARN, "!"), MISSING(Palette.DANGER, "✕"), INFO(Palette.TEXT_DIM, "·")
    }

    private lateinit var ui: Ui
    private lateinit var column: LinearLayout
    private val sessionListener: () -> Unit = { rebuild() }
    private val privilegedListener: () -> Unit = { rebuild() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui.forPhone(this)
        column = ui.column()
        column.setPadding(ui.dp(18), ui.dp(18), ui.dp(18), ui.dp(28))
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(Palette.PANEL)
        scroll.fitsSystemWindows = true
        scroll.addView(column)
        setContentView(scroll)
    }

    override fun onStart() {
        super.onStart()
        VisionSession.addListener(sessionListener)
        PrivilegedClient.addListener(privilegedListener)
    }

    override fun onResume() {
        super.onResume()
        // Reconnects to the helper process, or restarts it after a reboot (rate limited).
        PrivilegedClient.ensureStarted()
        // Attaching the glasses may have opened this activity, which grants access to them.
        if (VisionSession.usb.hasPermission()) VisionSession.usb.connect()
        rebuild()
    }

    override fun onStop() {
        VisionSession.removeListener(sessionListener)
        PrivilegedClient.removeListener(privilegedListener)
        super.onStop()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        rebuild()
    }

    private fun rebuild() {
        column.removeAllViews()
        column.addView(ui.label("Unreal Vision", 26f, bold = true))
        column.addView(
            ui.label("Экран, окна и управление для очков Nreal / XREAL Air", 14f, Palette.TEXT_DIM),
            ui.lp(Ui.MATCH, Ui.WRAP, top = 6, bottom = 14),
        )

        val running = VisionSession.active
        column.addView(
            ui.button(if (running) "Открыть пульт" else "Запустить", accent = true, size = 17f) { openController() },
            ui.lp(Ui.MATCH, Ui.WRAP, bottom = 8),
        )
        val secondary = ui.row()
        secondary.addView(
            ui.button("Настройки") { startActivity(Intent(this, SettingsActivity::class.java)) },
            ui.lp(0, Ui.WRAP, 1f),
        )
        if (running) {
            secondary.addView(ui.button("Остановить") { VisionSession.stop() }, ui.lp(0, Ui.WRAP, 1f, left = 8))
        }
        column.addView(secondary, ui.lp(Ui.MATCH, Ui.WRAP, bottom = 18))

        addGlassesItem()
        addUsbItem()
        addAccessItem()
        addMultiDisplayItem()
        addAccessibilityItem()
        addOverlayItem()
        addNotificationItem()

        column.addView(
            ui.label(
                "Минимум для работы — подключённые очки и один из способов управления: встроенный доступ (все режимы, " +
                    "выключение панели телефона) или служба специальных возможностей (прямой режим).",
                12f, Palette.TEXT_DIM,
            ),
            ui.lp(Ui.MATCH, Ui.WRAP, top = 10),
        )
    }

    private fun openController() {
        startActivity(Intent(this, ControllerActivity::class.java))
    }

    // ------------------------------------------------------------ checklist

    private fun addGlassesItem() {
        val display = VisionSession.glassesDisplay
        if (display == null) {
            item(
                Level.MISSING, "Очки",
                "Не найдены. Подключите очки к USB-C; порт телефона должен уметь выводить видео (DisplayPort Alt Mode).",
            )
        } else {
            val size = VisionSession.displaySize
            item(
                Level.OK, "Очки",
                "Экран ${size.width}×${size.height}, ${VisionSession.displayRefreshRate.roundToInt()} Гц",
            )
        }
    }

    private fun addUsbItem() {
        val usb = VisionSession.usb
        when {
            usb.isConnected -> {
                val details = listOfNotNull(
                    usb.productName,
                    usb.firmware?.takeIf { it.isNotEmpty() }?.let { "прошивка $it" },
                    usb.displayMode?.let { "${it.width}×${it.height} @ ${it.refreshRate} Гц" },
                )
                item(Level.OK, "Управление очками по USB", details.joinToString(", "))
            }
            !usb.isPresent -> item(
                Level.INFO, "Управление очками по USB",
                "Очки не видны как USB-устройство. Нужно для переключения 120 Гц, 3D-режима и гироскопа очков.",
            )
            usb.hasPermission() -> item(Level.OPTIONAL, "Управление очками по USB", "Доступ есть, подключение…", "Подключить") {
                usb.connect()
            }
            else -> item(
                Level.OPTIONAL, "Управление очками по USB",
                "Разрешите доступ, чтобы приложение переключало 120 Гц и 3D-режим.", "Разрешить",
            ) { usb.requestPermission() }
        }
    }

    private fun addAccessItem() {
        val title = ACCESS_TITLE
        val open = { startActivity(Intent(this, AccessSetupActivity::class.java)) }
        when (PrivilegedClient.state) {
            PrivilegedClient.State.READY -> if (PrivilegedClient.isUsbDebuggingOn) {
                item(
                    Level.OK, title,
                    "Работает: виртуальные экраны, окна, стабилизация, ввод в любые приложения, выключение панели телефона.",
                    "Подробнее", open,
                )
            } else {
                item(
                    Level.OPTIONAL, title,
                    "Работает, но «Отладка по USB» выключена: доступ пропадёт, как только телефон потеряет Wi‑Fi.",
                    "Исправить", open,
                )
            }
            PrivilegedClient.State.STARTING -> item(Level.OPTIONAL, title, "Запуск служебного процесса…", "Журнал", open)
            PrivilegedClient.State.STOPPED -> item(
                Level.OPTIONAL, title,
                (PrivilegedClient.lastError ?: "Настроен, но служебный процесс не запущен (так бывает после перезагрузки).") +
                    "\nЗапуск и журнал — на экране доступа.",
                "Открыть", open,
            )
            PrivilegedClient.State.UNPAIRED -> item(
                Level.OPTIONAL, title,
                PrivilegedClient.lastError
                    ?: ("Нужен для виртуальных экранов, окон, сплита, мини-окна, стабилизации и настоящего выключения " +
                        "экрана телефона. Настраивается один раз, прямо здесь — без компьютера и других приложений."),
                "Настроить", open,
            )
        }
    }

    private fun addMultiDisplayItem() {
        val prefs = VisionSession.prefs
        val on = prefs.windowMode == com.unrealvision.WindowMode.DESKTOPS
        item(
            if (on) Level.OK else Level.OPTIONAL, "Мультидисплей",
            if (on) "Включён: ${prefs.desktopCount} экр., ${prefs.desktopArrangement.label.lowercase()}. Окна, панель задач, курсор между экранами."
            else "Несколько виртуальных экранов вокруг вас, как мониторы у компьютера. Выберите их число, расположение и форму.",
            "Экраны",
        ) { startActivity(Intent(this, MultiDisplayActivity::class.java)) }
    }

    private fun addAccessibilityItem() {
        if (VisionAccessibilityService.instance != null) {
            item(
                Level.OK, "Служба специальных возможностей",
                "Включена: курсор поверх приложений, кнопки громкости, Bluetooth-мышь, жесты без встроенного доступа.",
            )
        } else {
            item(
                Level.OPTIONAL, "Служба специальных возможностей",
                "Курсор поверх приложений, кнопки громкости как кнопки мыши, Bluetooth-мышь для очков и запасной способ " +
                    "управления без встроенного доступа. " +
                    "Если Android пишет «Настройка с ограниченным доступом»: откройте «О приложении» → ⋮ → " +
                    "«Разрешить настройки с ограниченным доступом» и включите службу ещё раз.",
                "Включить",
            ) { startSafely(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
    }

    private fun addOverlayItem() {
        if (Settings.canDrawOverlays(this)) {
            item(Level.OK, "Поверх других приложений", "Разрешено: курсор виден над приложениями в прямом режиме.")
        } else {
            item(
                Level.OPTIONAL, "Поверх других приложений",
                "Нужно, чтобы рисовать курсор над приложениями, если служба специальных возможностей выключена.",
                "Разрешить",
            ) {
                startSafely(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        }
    }

    private fun addNotificationItem() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        item(
            Level.OPTIONAL, "Уведомления",
            "Через уведомление можно вернуться к пульту, включить экран и остановить вывод.", "Разрешить",
        ) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) }
    }

    private fun item(level: Level, title: String, text: String, actionText: String? = null, action: (() -> Unit)? = null) {
        val card = ui.row()
        card.background = ui.rounded(Palette.CARD, 14f)
        card.setPadding(ui.dp(14), ui.dp(12), ui.dp(12), ui.dp(12))
        val mark = ui.label(level.mark, 18f, level.color, bold = true)
        card.addView(mark, ui.lp(26, Ui.WRAP))
        val texts = ui.column()
        texts.addView(ui.label(title, 15f, bold = true))
        texts.addView(ui.label(text, 13f, Palette.TEXT_DIM), ui.lp(Ui.MATCH, Ui.WRAP, top = 4))
        card.addView(texts, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        if (actionText != null && action != null) {
            card.addView(ui.button(actionText, size = 13f, onClick = action), ui.lp(left = 10))
        }
        if (title == ACCESS_TITLE) {
            // The access screen (with its log) can always be reached, whatever the card offers.
            card.isClickable = true
            card.setOnClickListener { startActivity(Intent(this, AccessSetupActivity::class.java)) }
        }
        column.addView(card, ui.lp(Ui.MATCH, Ui.WRAP, bottom = 8))
    }

    private fun openUrl(url: String) = startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    private fun startSafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (t: Throwable) {
            VisionSession.showMessage("Не удалось открыть: ${t.message}")
        }
    }

    private companion object {
        const val ACCESS_TITLE = "Встроенный доступ"
    }
}
