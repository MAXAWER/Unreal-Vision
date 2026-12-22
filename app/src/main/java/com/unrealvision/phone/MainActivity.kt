package com.unrealvision.phone

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.unrealvision.R
import com.unrealvision.a11y.VisionAccessibilityService
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui
import com.unrealvision.ui.title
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
        column.setPadding(ui.dp(D.SPACE), ui.dp(D.INSET), ui.dp(D.SPACE), ui.dp(D.END))
        val scroll = ScrollView(this)
        scroll.id = android.R.id.list
        scroll.isVerticalScrollBarEnabled = false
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
        if (intent?.action == android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            intent.action = null
            VisionSession.onGlassesPlugged()
        }

        rebuild()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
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
        list = null
        val running = VisionSession.active
        val mast = ui.row()
        mast.addView(ui.label("Unreal Vision", D.TITLE, bold = true), ui.lp(0, Ui.WRAP, 1f))
        mast.addView(ui.icon(R.drawable.uv_settings, "Настройки") {
            startActivity(Intent(this, SettingsActivity::class.java))
        })
        column.addView(mast, ui.lp(Ui.MATCH, left = D.TINY, bottom = D.SPACE))
        addGlassesItem()

        val launch = ui.button(if (running) "Открыть пульт" else "Начать", true, D.LEAD) { openController() }
        column.addView(launch, ui.lp(Ui.MATCH, top = D.SPACE))
        if (running) {
            column.addView(ui.button("Остановить") { VisionSession.stop() }.apply { setTextColor(ui.p.DANGER) }, ui.lp(Ui.MATCH, top = D.GAP))
        }

        section("Ещё")
        addVrItem()
        addScreensItem()

        section("Готовность")
        addAccessItem()
        addUsbItem()
        addAccessibilityItem()
        addOverlayItem()
        addNotificationItem()
        column.addView(
            ui.label(
                "Чтобы начать, хватит очков и встроенного доступа. Остальное добавляет удобства.",
                D.CAPTION, ui.p.TEXT_DIM,
            ),
            ui.lp(Ui.MATCH, Ui.WRAP, top = D.COMPACT, left = D.SPACE, right = D.SPACE),
        )
    }

    /** The card the next rows go on. */
    private var list: LinearLayout? = null

    private fun section(title: String) {
        list = null
        column.addView(ui.label(title, D.HEAD, bold = true), ui.lp(Ui.MATCH, left = D.TINY, top = D.SECTION, bottom = D.INSET))
    }

    private fun openController() {
        startActivity(Intent(this, ControllerActivity::class.java))
    }

    // ------------------------------------------------------------ checklist

    private fun addGlassesItem() {
        val display = VisionSession.glassesDisplay
        if (display == null) {
            item(
                Level.MISSING, GLASSES,
                "Вставьте кабель очков в USB-C телефона. Подойдёт порт, который умеет выводить видео.",
            )
        } else {
            val size = VisionSession.displaySize
            item(
                Level.OK, GLASSES,
                "${size.width}×${size.height}, ${VisionSession.displayRefreshRate.roundToInt()} Гц",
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
                item(Level.OK, "Связь с очками", details.joinToString(", "))
            }
            !usb.isPresent -> item(
                Level.INFO, "Связь с очками",
                "Появится, когда очки подключены: 120 Гц, объём и повороты головы.",
            )
            usb.hasPermission() -> item(Level.OPTIONAL, "Связь с очками", "Доступ есть, подключение…", "Подключить") {
                usb.connect()
            }
            else -> item(
                Level.OPTIONAL, "Связь с очками",
                "Для 120 Гц, объёма и поворотов головы.", "Разрешить",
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
                    "Работает.",
                    "Подробнее", open,
                )
            } else {
                item(
                    Level.OPTIONAL, title,
                    "Работает, но без «Отладки по USB» пропадёт вместе с Wi‑Fi.",
                    "Исправить", open,
                )
            }
            PrivilegedClient.State.STARTING -> item(Level.OPTIONAL, title, "Запуск служебного процесса…", "Журнал", open)
            PrivilegedClient.State.STOPPED -> item(
                Level.OPTIONAL, title,
                PrivilegedClient.lastError ?: "Настроен, но не запущен. Так бывает после перезагрузки.",
                "Открыть", open,
            )
            PrivilegedClient.State.UNPAIRED -> item(
                Level.OPTIONAL, title,
                PrivilegedClient.lastError
                    ?: "Открывает приложения в окнах. Настраивается один раз, без компьютера.",
                "Настроить", open,
            )
        }
    }

    private fun addScreensItem() {
        val preset = VisionSession.windows.desk.preset
        item(
            Level.INFO, "Экраны",
            if (VisionSession.active) "Сейчас: ${preset?.title?.lowercase() ?: "своя расстановка"}"
            else "До шести экранов вокруг вас, и окна между ними.",
            "Выбрать",
        ) { startActivity(Intent(this, ScreensActivity::class.java)) }
    }

    private fun addVrItem() {
        val playing = com.unrealvision.vr.VrPlayback.active
        item(
            if (playing) Level.OK else Level.INFO, "VR-плеер",
            if (playing) "Играет: ${com.unrealvision.vr.VrPlayback.title}"
            else "3D-фильмы, видео 360° и VR180 — оглядывайтесь.",
            if (playing) "Пульт" else "Открыть",
        ) { startActivity(Intent(this, VrPlayerActivity::class.java)) }
    }

    private fun addAccessibilityItem() {
        if (VisionAccessibilityService.instance != null) {
            item(
                Level.OK, "Специальные возможности",
                "Кнопки громкости и мышь управляют курсором.",
            )
        } else {
            item(
                Level.OPTIONAL, "Специальные возможности",
                "Для мыши и кнопок громкости. Если Android не даёт включить: «О приложении» → ⋮ → разрешить настройки с ограниченным доступом.",
                "Включить",
            ) { startSafely(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
    }

    private fun addOverlayItem() {
        if (Settings.canDrawOverlays(this)) {
            item(Level.OK, "Поверх приложений", "Курсор виден и в прямом выводе.")
        } else {
            item(
                Level.OPTIONAL, "Поверх приложений",
                "Чтобы курсор был виден в прямом выводе.",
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
            "Быстрый возврат к пульту и включение экрана.", "Разрешить",
        ) { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1) }
    }

    /**
     * A row: what it is, how it stands, and what a tap on it does. Things that are in place are
     * only ticked off; whatever wants doing says so on the right.
     */
    private fun item(level: Level, title: String, text: String, actionText: String? = null, action: (() -> Unit)? = null) {
        if (title == GLASSES) {
            addHero(level == Level.OK, text)
            return
        }
        val card = list ?: ui.column().also {
            it.background = ui.rounded(ui.p.CARD, D.PLATE)
            column.addView(it, ui.lp(Ui.MATCH))
            list = it
        }
        if (card.childCount > 0) card.addView(ui.rule(), LinearLayout.LayoutParams(Ui.MATCH, 1).also { it.leftMargin = ui.dp(62) })
        val row = ui.row()
        ui.pad(row, D.SPACE, D.INSET)
        val (icon, tint) = BADGES[title] ?: (R.drawable.uv_info to 0xFF6C7486.toInt())
        row.addView(ui.badge(icon, tint), ui.lp(32, 32))
        val words = ui.column()
        words.addView(ui.label(title, D.BODY, bold = true))
        // What is in order needs no explanation.
        val settled = level == Level.OK && title != ACCESS_TITLE
        words.addView(ui.label(text, D.CAPTION, ui.p.TEXT_DIM).also { if (settled) it.maxLines = 2 }, ui.lp(Ui.MATCH, top = D.FINE))
        row.addView(words, ui.lp(0, Ui.WRAP, 1f, left = D.OFFSET, right = D.GAP))
        if (level == Level.OK || action == null) {
            val mark = ImageView(this)
            val (symbol, color) = when (level) {
                Level.OK -> R.drawable.uv_check to ui.p.OK
                Level.MISSING -> R.drawable.uv_warning to ui.p.DANGER
                else -> R.drawable.uv_minus to ui.p.TEXT_FAINT
            }
            mark.setImageDrawable(ui.glyph(symbol, color, 18))
            row.addView(mark)
        } else if (level == Level.INFO) {
            val arrow = ImageView(this)
            arrow.setImageDrawable(ui.glyph(R.drawable.uv_forward, ui.p.TEXT_FAINT, 14))
            row.addView(arrow)
        } else {
            row.addView(ui.label(actionText ?: "", D.SMALL, ui.p.ACCENT, bold = true))
        }
        if (action != null) {
            row.contentDescription = "$title. $text"
            row.background = ui.pressable(0, ui.p.CARD_PRESSED, D.PLATE)
            ui.action(row, action)
        }
        card.addView(row, ui.lp(Ui.MATCH))
    }

    private fun addHero(connected: Boolean, text: String) {
        val plate = FrameLayout(this)
        plate.clipToOutline = true
        plate.background = ui.rounded(0xFF0E0B18.toInt(), D.WINDOW)
        val hero = ui.dp(if (ui.short) D.HERO_LOW else D.HERO)
        plate.addView(HeroView(this, ui), FrameLayout.LayoutParams(Ui.MATCH, hero + ui.dp(104)))
        val words = ui.column()
        ui.pad(words, D.GUTTER, D.SPACE)
        val headline = ui.label(if (connected) "Очки подключены" else "Подключите очки", D.LEAD, Palette.WHITE, bold = true)
        headline.setCompoundDrawables(ui.glyph(if (connected) R.drawable.uv_check else R.drawable.uv_glasses, if (connected) Palette.night.OK else Palette.WHITE, 20), null, null, null)
        headline.compoundDrawablePadding = ui.dp(D.GAP)
        words.addView(headline)
        words.addView(ui.label(text, D.SMALL, 0xCCFFFFFF.toInt()), ui.lp(Ui.MATCH, top = D.TINY))
        plate.addView(words, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, android.view.Gravity.BOTTOM))
        column.addView(plate, ui.lp(Ui.MATCH))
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
        const val GLASSES = "Очки"

        /** The symbol and colour each row is known by. */
        val BADGES = mapOf(
            "VR-плеер" to (R.drawable.uv_headset to 0xFFE0457B.toInt()),
            "Экраны" to (R.drawable.uv_displays to 0xFF4B7BFF.toInt()),
            ACCESS_TITLE to (R.drawable.uv_shield to 0xFF2BB673.toInt()),
            "Связь с очками" to (R.drawable.uv_plug to 0xFFFF8A34.toInt()),
            "Специальные возможности" to (R.drawable.uv_air to 0xFF7A6BF2.toInt()),
            "Поверх приложений" to (R.drawable.uv_stack to 0xFF14A8C4.toInt()),
            "Уведомления" to (R.drawable.uv_info to 0xFFE5534B.toInt()),
        )
    }
}
