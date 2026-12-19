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
        PrivilegedClient.refresh()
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
        addShizukuItem()
        addAccessibilityItem()
        addOverlayItem()
        addNotificationItem()

        column.addView(
            ui.label(
                "Минимум для работы — подключённые очки и один из способов управления: Shizuku (все режимы, " +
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

    private fun addShizukuItem() {
        when (PrivilegedClient.state) {
            PrivilegedClient.State.READY -> item(
                Level.OK, "Shizuku",
                "Подключён: виртуальные экраны, окна, ввод в любые приложения, выключение панели телефона.",
            )
            PrivilegedClient.State.CONNECTING -> item(Level.OPTIONAL, "Shizuku", "Подключение к сервису…")
            PrivilegedClient.State.NO_PERMISSION -> item(
                Level.OPTIONAL, "Shizuku", "Запущен. Разрешите приложению пользоваться им.", "Разрешить",
            ) { PrivilegedClient.requestPermission() }
            PrivilegedClient.State.NOT_RUNNING -> item(
                Level.OPTIONAL, "Shizuku",
                "Установлен, но не запущен. Откройте Shizuku и запустите его (через беспроводную отладку или с компьютера).",
                "Открыть",
            ) { openShizuku() }
            PrivilegedClient.State.NOT_INSTALLED -> item(
                Level.OPTIONAL, "Shizuku",
                "Не установлен. Нужен для виртуальных экранов, плавающих окон, сплита, мини-окна и настоящего выключения экрана телефона.",
                "Скачать",
            ) { openUrl("https://shizuku.rikka.app/download/") }
        }
    }

    private fun addAccessibilityItem() {
        if (VisionAccessibilityService.instance != null) {
            item(Level.OK, "Служба специальных возможностей", "Включена: жесты без Shizuku, курсор поверх приложений, кнопки громкости.")
        } else {
            item(
                Level.OPTIONAL, "Служба специальных возможностей",
                "Запасной способ управления без Shizuku, курсор поверх приложений и кнопки громкости как кнопки мыши. " +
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
        column.addView(card, ui.lp(Ui.MATCH, Ui.WRAP, bottom = 8))
    }

    private fun openShizuku() {
        val intent = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        if (intent != null) startSafely(intent) else openUrl("https://shizuku.rikka.app/")
    }

    private fun openUrl(url: String) = startSafely(Intent(Intent.ACTION_VIEW, Uri.parse(url)))

    private fun startSafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (t: Throwable) {
            VisionSession.showMessage("Не удалось открыть: ${t.message}")
        }
    }
}
