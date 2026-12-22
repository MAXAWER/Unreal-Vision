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
import com.unrealvision.R
import com.unrealvision.a11y.VisionAccessibilityService
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui
import kotlin.math.roundToInt

/**
 * Entry point: shows what is connected and which permissions are in place, offers a button for
 * each missing piece, and starts the session.
 */
class MainActivity : Activity() {
    private enum class Level { OK, OPTIONAL, MISSING, INFO }

    private lateinit var ui: Ui
    private lateinit var column: LinearLayout
    private val sessionListener: () -> Unit = { rebuild() }
    private val privilegedListener: () -> Unit = { rebuild() }

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_UnrealVision)
        super.onCreate(savedInstanceState)
        ui = Ui.forPhone(this)
        column = ui.column()
        column.setPadding(ui.dp(D.GUTTER), ui.dp(D.SPACE), ui.dp(D.GUTTER), ui.dp(D.END))
        val scroll = ScrollView(this)
        scroll.id = android.R.id.list
        scroll.addView(column)
        ui.install(this, scroll)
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
        val running = VisionSession.active
        val mast = ui.row()
        mast.addView(ui.label("Unreal Vision", D.TITLE, bold = true), ui.lp(0, Ui.WRAP, 1f))
        mast.addView(ui.icon(R.drawable.uv_settings, "Настройки") {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        column.addView(mast, ui.lp(Ui.MATCH))
        val subtitle = ui.label("Экран, окна и управление для очков Nreal / XREAL Air", D.SMALL, ui.p.TEXT_DIM)
        subtitle.breakStrategy = android.graphics.text.LineBreaker.BREAK_STRATEGY_BALANCED
        column.addView(subtitle,
            ui.lp(Ui.MATCH, bottom = D.SPACE, top = D.TINY))
        addGlassesItem()
        val launch = ui.button(if (running) "Открыть пульт" else "Запустить", true, D.LEAD) { openController() }
        launch.setCompoundDrawables(null, null, ui.glyph(R.drawable.uv_play, ui.p.INK), null)
        launch.gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
        ui.pad(launch, D.GUTTER, D.INSET)
        val controls = if (ui.compact) ui.column() else ui.row()
        controls.addView(launch, if (ui.compact) ui.lp(Ui.MATCH) else ui.lp(0, Ui.WRAP, 1f))
        if (running) controls.addView(ui.button("Остановить") { VisionSession.stop() }.apply {
            setTextColor(ui.p.DANGER)
        }, if (ui.compact) ui.lp(Ui.MATCH, top = D.GAP) else ui.lp(left = D.GAP))
        column.addView(controls, ui.lp(Ui.MATCH, top = D.GAP, bottom = D.SPACE))
        addMultiDisplayItem()
        addVrItem()
        addPcItem()
        addAccessItem()
        addUsbItem()
        addAccessibilityItem()
        addOverlayItem()
        addNotificationItem()

        column.addView(
            ui.label(
                "Минимум для работы — подключённые очки и один из способов управления: встроенный доступ (все режимы, " +
                    "выключение панели телефона) или служба специальных возможностей (прямой режим).",
                D.CAPTION, ui.p.TEXT_DIM,
            ),
            ui.lp(Ui.MATCH, Ui.WRAP, top = D.COMPACT),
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

    private fun addVrItem() {
        val playing = com.unrealvision.vr.VrPlayback.active
        item(
            if (playing) Level.OK else Level.OPTIONAL, "VR-плеер",
            if (playing) "Играет: ${com.unrealvision.vr.VrPlayback.title}"
            else "3D-фильмы (SBS, верх-низ), видео 360° и VR180 с поворотом головы — из файлов на телефоне или по ссылке.",
            if (playing) "Пульт" else "Открыть",
        ) { startActivity(Intent(this, VrPlayerActivity::class.java)) }
    }

    private fun addPcItem() {
        val link = com.unrealvision.session.PcLink
        val on = link.connected
        item(
            if (on) Level.OK else Level.OPTIONAL, "Компьютер",
            if (on) "Подключён: ${link.host?.name ?: ""}${if (link.steamVr) " (SteamVR)" else ""}."
            else "Очки как монитор для Windows-ПК — дополнительный или основной, по Wi‑Fi или кабелю, со звуком и мышью. И первый шаг к SteamVR.",
            if (on) "Управление" else "Подключить",
        ) { startActivity(Intent(this, PcActivity::class.java)) }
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
        val color = when (level) {
            Level.OK -> ui.p.OK
            Level.MISSING -> ui.p.DANGER
            Level.OPTIONAL -> ui.p.WARN
            Level.INFO -> ui.p.TEXT_DIM
        }
        val symbol = when (level) {
            Level.OK -> R.drawable.uv_check
            Level.MISSING -> R.drawable.uv_warning
            Level.OPTIONAL, Level.INFO -> R.drawable.uv_info
        }
        if (title == "Очки") {
            val plate = ui.column()
            plate.background = ui.rounded(Palette.PANEL, D.PLATE, Palette.STROKE)
            val portrait = android.widget.ImageView(this)
            portrait.setImageResource(R.drawable.uv_air)
            portrait.scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            portrait.importantForAccessibility = android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO
            plate.addView(portrait, ui.lp(Ui.MATCH, if (ui.short) D.HERO_LOW else D.HERO))
            val connected = level == Level.OK
            val headline = ui.label(title, D.LEAD, Palette.TEXT, bold = true)
            headline.setCompoundDrawables(ui.glyph(symbol, if (connected) Palette.night.OK else Palette.night.WARN), null, null, null)
            headline.compoundDrawablePadding = ui.dp(D.GAP)
            plate.addView(headline, ui.lp(Ui.MATCH, left = D.GUTTER, right = D.GUTTER))
            val detail = ui.label(text, D.SMALL, Palette.TEXT_DIM)
            if (connected) detail.typeface = D.digits
            plate.addView(detail, ui.lp(Ui.MATCH, top = D.TINY, left = D.GUTTER, right = D.GUTTER, bottom = D.GUTTER))
            column.addView(plate, ui.lp(Ui.MATCH))
            return
        }

        val block = ui.column()
        val header = ui.label(title, D.LEAD, bold = true)
        header.setCompoundDrawables(ui.glyph(if (title == "Мультидисплей") R.drawable.uv_displays else symbol, color), null, null, null)
        header.compoundDrawablePadding = ui.dp(D.INSET)
        block.addView(header, ui.lp(Ui.MATCH))
        block.addView(ui.label(text, D.SMALL, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, top = D.GAP, left = D.END))
        if (actionText != null && action != null) {
            val button = ui.button(actionText, size = D.SMALL, onClick = action)
            button.setTextColor(ui.p.ACCENT)
            if (title == "Мультидисплей" || title == ACCESS_TITLE) {
                val shared = if (title == ACCESS_TITLE) AccessSetupActivity::class.java else MultiDisplayActivity::class.java
                val target = if (title == ACCESS_TITLE) header else button
                target.transitionName = if (title == ACCESS_TITLE) "accessTitle" else "panelTitle"
                button.setOnClickListener {
                    ui.feedback(it)
                    val options = android.app.ActivityOptions.makeSceneTransitionAnimation(this, target, target.transitionName)
                    startActivity(Intent(this, shared), options.toBundle())
                }
                block.setOnClickListener { button.performClick() }
            }
            block.addView(button, ui.lp(top = D.GAP, left = D.END))
        }
        column.addView(block, ui.lp(Ui.MATCH, top = D.SPACE, bottom = D.SPACE))
        column.addView(ui.rule(), ui.lp(Ui.MATCH, D.HAIR_DP))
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
