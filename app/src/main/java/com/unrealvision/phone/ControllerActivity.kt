package com.unrealvision.phone

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.unrealvision.ControlMode
import com.unrealvision.WindowMode
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppEntry
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.LauncherView
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui

/**
 * The phone as a remote control: a touchpad (or air mouse) for the cursor on the glasses, plus
 * buttons for back, home, apps, text entry and switching the phone's screen off.
 *
 * The window is deliberately not focusable. Keyboard focus therefore stays with the app on the
 * glasses, its on-screen keyboard appears here above the touchpad, and the phone's own back
 * gesture goes to that app as well.
 */
class ControllerActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var root: LinearLayout
    private lateinit var topBar: LinearLayout
    private lateinit var modeRow: HorizontalScrollView
    private lateinit var bottomBar: LinearLayout
    private lateinit var keyRow: LinearLayout
    private lateinit var pauseButton: TextView
    private lateinit var centerButton: TextView
    private lateinit var status: TextView
    private lateinit var touchpad: TouchpadView
    private val modeChips = LinkedHashMap<WindowMode, TextView>()
    private val sessionListener: () -> Unit = { refresh() }
    private var darkApplied: Boolean? = null
    private var softApplied = false

    /** The pocket lock as this screen last saw it, and whether touches are still being dropped. */
    private var pocketApplied = false
    private var dropTouches = false

    /** Opening the controller starts the session; merely coming back to it does not. */
    private var startRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or UNFOCUSED_FLAGS)
        ui = Ui.forPhone(this)
        buildLayout()
        setContentView(root)
        startRequested = true
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        startRequested = true
    }

    override fun onStart() {
        super.onStart()
        VisionSession.addListener(sessionListener)
    }

    override fun onResume() {
        super.onResume()
        VisionSession.setPhoneActivity(this)
        val returning = VisionSession.active && !startRequested
        if (!startRequested && !VisionSession.active) {
            // The session was stopped (from the notification) while this screen was away.
            finish()
            return
        }
        startRequested = false
        VisionSession.start()
        // Whatever was open on the phone meanwhile took the key focus from the glasses.
        if (returning) VisionSession.refocusGlasses()
        refresh()
    }

    override fun onPause() {
        VisionSession.setPhoneActivity(null)
        super.onPause()
    }

    override fun onStop() {
        VisionSession.removeListener(sessionListener)
        super.onStop()
    }

    // ------------------------------------------------------------ layout

    private fun buildLayout() {
        root = ui.column()
        root.setBackgroundColor(Palette.PANEL)
        root.fitsSystemWindows = true

        topBar = ui.row()
        topBar.setPadding(ui.dp(14), ui.dp(8), ui.dp(8), ui.dp(4))
        status = ui.label("", 13f, Palette.TEXT_DIM)
        status.maxLines = 2
        topBar.addView(status, LinearLayout.LayoutParams(0, Ui.WRAP, 1f))
        topBar.addView(
            ui.button("Настройки", size = 13f) { startActivity(Intent(this, SettingsActivity::class.java)) },
            ui.lp(left = 8),
        )
        topBar.addView(ui.button("Стоп", size = 13f) { confirmStop() }, ui.lp(left = 8))
        root.addView(topBar, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        val chips = ui.row()
        chips.setPadding(ui.dp(14), ui.dp(4), ui.dp(14), ui.dp(4))
        for ((mode, title) in LauncherView.MODE_TITLES) {
            val chip = ui.chip(title, false, 13f) {
                // The multi-display mode is chosen in its own menu: how many screens, where, which shape.
                if (mode == WindowMode.DESKTOPS) startActivity(Intent(this, MultiDisplayActivity::class.java))
                else VisionSession.setMode(mode)
            }
            modeChips[mode] = chip
            chips.addView(chip, ui.lp(right = 8))
        }
        modeRow = HorizontalScrollView(this)
        modeRow.isHorizontalScrollBarEnabled = false
        modeRow.addView(chips)
        root.addView(modeRow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        touchpad = TouchpadView(this)
        root.addView(touchpad, LinearLayout.LayoutParams(Ui.MATCH, 0, 1f))

        pauseButton = ui.button("Удерживайте, чтобы перехватить телефон — курсор замрёт", size = 13f) {}
        pauseButton.setOnTouchListener(PauseHold())
        root.addView(pauseButton, ui.lp(Ui.MATCH, Ui.WRAP, left = 10, right = 10, bottom = 6))

        centerButton = ui.button("◎  Экран и курсор — по центру взгляда", size = 13f) { VisionSession.recenterView() }
        root.addView(centerButton, ui.lp(Ui.MATCH, Ui.WRAP, left = 10, right = 10, bottom = 6))

        // Keys live here, not in a dialog: this window never takes the focus they are sent to.
        keyRow = ui.row()
        keyRow.setPadding(ui.dp(6), 0, ui.dp(6), ui.dp(6))
        fun key(label: String, keyCode: Int) {
            val button = ui.button(label, size = 14f) { VisionSession.sendKey(keyCode) }
            button.setPadding(ui.dp(2), ui.dp(7), ui.dp(2), ui.dp(7))
            keyRow.addView(button, ui.lp(0, Ui.WRAP, 1f, left = 4, right = 4))
        }
        key("⌫", KeyEvent.KEYCODE_DEL)
        key("←", KeyEvent.KEYCODE_DPAD_LEFT)
        key("↑", KeyEvent.KEYCODE_DPAD_UP)
        key("↓", KeyEvent.KEYCODE_DPAD_DOWN)
        key("→", KeyEvent.KEYCODE_DPAD_RIGHT)
        key("Tab", KeyEvent.KEYCODE_TAB)
        key("Enter", KeyEvent.KEYCODE_ENTER)
        root.addView(keyRow, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        bottomBar = ui.row()
        bottomBar.setPadding(ui.dp(6), 0, ui.dp(6), ui.dp(8))
        addBarButton("◀\nНазад") { VisionSession.goBack() }
        addBarButton("⌂\nДомой") { VisionSession.goHome() }
        addBarButton("⧉\nЗапущенные") { VisionSession.showAppSwitcher() }
        addBarButton("▦\nПриложения") { showAppPicker() }
        addBarButton("⌨\nТекст") { showTextDialog() }
        addBarButton("☾\nЭкран") { askScreenOff() }
        root.addView(bottomBar, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
    }

    private fun addBarButton(text: String, onClick: () -> Unit) {
        val button = ui.button(text, size = 12f, onClick = onClick)
        button.setPadding(ui.dp(2), ui.dp(9), ui.dp(2), ui.dp(9))
        bottomBar.addView(button, ui.lp(0, Ui.WRAP, 1f, left = 4, right = 4))
    }

    /** Freezes the air mouse while held, so the phone can be re-aimed. */
    private inner class PauseHold : View.OnTouchListener {
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    view.isPressed = true
                    VisionSession.airMouse.paused = true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    VisionSession.airMouse.paused = false
                }
            }
            return true
        }
    }

    // ------------------------------------------------------------ state

    private fun refresh() {
        if (!VisionSession.active && !startRequested) {
            // Stopped from elsewhere: a touchpad without a session is of no use.
            if (!isFinishing) finish()
            return
        }
        val prefs = VisionSession.prefs
        val lines = ArrayList<String>()
        lines += VisionSession.statusLine()
        if (VisionSession.glassesDisplay != null && !VisionSession.canControlApps) {
            lines += "Нет способа управлять приложениями: настройте встроенный доступ или включите службу специальных возможностей."
        } else if (prefs.windowMode != VisionSession.effectiveMode) {
            lines += "Выбранный режим ждёт встроенный доступ — пока работает прямой вывод."
        }
        status.text = lines.joinToString("\n")
        for ((mode, chip) in modeChips) ui.setChipSelected(chip, mode == prefs.windowMode)

        val airMouse = prefs.controlMode == ControlMode.AIR_MOUSE
        touchpad.applySettings()
        applyPocketLock(VisionSession.pocketLocked)
        touchpad.locked = VisionSession.pocketLocked
        touchpad.hint = when {
            VisionSession.pocketLocked -> HINT_POCKET
            airMouse -> HINT_AIR_MOUSE
            VisionSession.headPointerWaiting -> HINT_HEAD_WAITING
            prefs.controlMode == ControlMode.HEAD -> HINT_HEAD
            else -> HINT_TOUCHPAD
        }
        applyDarkness(VisionSession.screenOff, VisionSession.softBlackout)
        pauseButton.visibility = if (airMouse && !VisionSession.screenOff) View.VISIBLE else View.GONE
        centerButton.visibility =
            if (VisionSession.canRecenterView && !VisionSession.screenOff) View.VISIBLE else View.GONE
        keyRow.visibility = if (VisionSession.canSendKeys && !VisionSession.screenOff) View.VISIBLE else View.GONE
    }

    /**
     * In a pocket nothing on this screen is to react: not the touchpad, and not the buttons
     * around it either, which would switch modes or stop the session there. A touch that is
     * under way when the lock comes is taken back from whatever it was on.
     */
    private fun applyPocketLock(locked: Boolean) {
        if (locked == pocketApplied) return
        pocketApplied = locked
        if (!locked) return
        dropTouches = true
        val now = SystemClock.uptimeMillis()
        val cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0f, 0f, 0)
        cancel.source = InputDevice.SOURCE_TOUCHSCREEN
        super.dispatchTouchEvent(cancel)
        cancel.recycle()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (VisionSession.pocketLocked) {
            dropTouches = true
            return true
        }
        if (dropTouches) {
            // A touch that began in the pocket is not picked up halfway.
            if (event.actionMasked != MotionEvent.ACTION_DOWN) return true
            dropTouches = false
        }
        return super.dispatchTouchEvent(event)
    }

    /**
     * While the screen is meant to be off everything but the touchpad is removed, so a blind
     * touch cannot hit a button. If the panel cannot be powered down, the window goes black, to
     * minimum brightness and full screen instead.
     */
    private fun applyDarkness(dark: Boolean, soft: Boolean) {
        if (darkApplied == dark && softApplied == soft) return
        darkApplied = dark
        softApplied = soft
        val bars = if (dark) View.GONE else View.VISIBLE
        topBar.visibility = bars
        modeRow.visibility = bars
        bottomBar.visibility = bars
        touchpad.dark = dark
        root.setBackgroundColor(if (dark) Palette.BLACK else Palette.PANEL)

        val fake = dark && soft
        val attributes = window.attributes
        attributes.screenBrightness = if (fake) 0f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        window.attributes = attributes
        val controller = window.insetsController
        if (fake) {
            // Hiding the system bars only works for a focusable window.
            window.clearFlags(UNFOCUSED_FLAGS)
            controller?.hide(WindowInsets.Type.systemBars())
            controller?.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            val wasFocusable = window.attributes.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0
            window.addFlags(UNFOCUSED_FLAGS)
            controller?.show(WindowInsets.Type.systemBars())
            if (wasFocusable) VisionSession.refocusGlasses()
        }
    }

    /** Shows a dialog. It takes the key focus while it is open; closing it hands the focus back. */
    private fun show(dialog: AlertDialog) {
        dialog.setOnDismissListener { VisionSession.refocusGlasses() }
        dialog.show()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Only reached while the window is focusable, i.e. during a faked screen-off.
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) {
                if (VisionSession.screenOff) VisionSession.setScreenOff(false) else VisionSession.goBack()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // ------------------------------------------------------------ actions

    private fun confirmStop() {
        AlertDialog.Builder(this)
            .setTitle("Остановить вывод на очки?")
            .setMessage("Окна на очках закроются, экран телефона включится.")
            .setPositiveButton("Остановить") { _, _ ->
                VisionSession.stop()
                finish()
            }
            .setNegativeButton("Отмена", null)
            .create()
            .let { show(it) }
    }

    private fun askScreenOff() {
        val prefs = VisionSession.prefs
        if (prefs.screenOffHintSeen) {
            VisionSession.setScreenOff(true)
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Выключить экран телефона")
            .setMessage(
                "Экран телефона погаснет, а изображение на очках останется. Тачпад продолжит работать вслепую.\n\n" +
                    "Чтобы включить экран обратно, удерживайте на нём три пальца. Запасной способ — дважды нажать кнопку питания.",
            )
            .setPositiveButton("Выключить") { _, _ ->
                prefs.screenOffHintSeen = true
                VisionSession.setScreenOff(true)
            }
            .setNegativeButton("Отмена", null)
            .create()
            .let { show(it) }
    }

    private fun showAppPicker() {
        val content = ui.column()
        content.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), 0)
        val search = EditText(this)
        search.hint = "Поиск"
        search.maxLines = 1
        search.isSingleLine = true
        content.addView(search, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        val list = ListView(this)
        val adapter = AppListAdapter()
        list.adapter = adapter
        content.addView(list, LinearLayout.LayoutParams(Ui.MATCH, ui.dp(420)))

        val dialog = AlertDialog.Builder(this)
            .setTitle("Запустить на очках")
            .setView(content)
            .setNegativeButton("Закрыть", null)
            .create()
        var all: List<AppEntry> = emptyList()
        fun applyFilter() {
            val query = search.text.toString().trim().lowercase()
            adapter.setItems(if (query.isEmpty()) all else all.filter { query in it.label.lowercase() })
        }
        AppRepository.load(this) { loaded ->
            all = AppRepository.withRecentFirst(loaded, VisionSession.prefs.recentApps)
            applyFilter()
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) = applyFilter()
        })
        list.setOnItemClickListener { _, _, position, _ ->
            VisionSession.launchApp(adapter.getItem(position))
            dialog.dismiss()
        }
        show(dialog)
    }

    private fun showTextDialog() {
        if (!VisionSession.canSendKeys) {
            AlertDialog.Builder(this)
                .setTitle("Ввод текста")
                .setMessage(
                    "Отправка текста и клавиш работает через встроенный доступ (настраивается на главном экране).\n\n" +
                        "Без него просто выберите курсором поле ввода в приложении на очках — системная клавиатура появится здесь, на телефоне.",
                )
                .setPositiveButton("Понятно", null)
                .create()
                .let { show(it) }
            return
        }
        val content = ui.column()
        content.setPadding(ui.dp(16), ui.dp(8), ui.dp(16), 0)
        val input = EditText(this)
        input.hint = "Текст для приложения на очках"
        input.minLines = 2
        content.addView(input, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        fun send(pressEnter: Boolean) {
            val text = input.text.toString()
            if (text.isEmpty()) return
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText("Unreal Vision", text))
            VisionSession.pasteClipboard(pressEnter)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Ввод текста")
            .setView(content)
            .setPositiveButton("Вставить") { _, _ -> send(false) }
            .setNeutralButton("Вставить и Enter") { _, _ -> send(true) }
            .setNegativeButton("Закрыть", null)
            .create()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        show(dialog)
        input.requestFocus()
    }

    private inner class AppListAdapter : BaseAdapter() {
        private var items: List<AppEntry> = emptyList()

        fun setItems(next: List<AppEntry>) {
            items = next
            notifyDataSetChanged()
        }

        override fun getCount(): Int = items.size

        override fun getItem(position: Int): AppEntry = items[position]

        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = convertView as? LinearLayout ?: ui.row().also { created ->
                created.setPadding(ui.dp(4), ui.dp(8), ui.dp(4), ui.dp(8))
                created.addView(ImageView(this@ControllerActivity), LinearLayout.LayoutParams(ui.dp(40), ui.dp(40)))
                val label = ui.singleLine(ui.label("", 16f))
                label.gravity = Gravity.CENTER_VERTICAL
                created.addView(label, ui.lp(Ui.MATCH, Ui.WRAP, left = 14))
            }
            val entry = items[position]
            (row.getChildAt(0) as ImageView).setImageBitmap(entry.icon)
            (row.getChildAt(1) as TextView).text = entry.label
            return row
        }
    }

    private companion object {
        const val UNFOCUSED_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM

        /** The gestures that work in every control mode. */
        const val GESTURES_HINT =
            "От левого или правого края внутрь — назад\n" +
                "Снизу вверх — домой · снизу вверх и задержать — запущенные\n" +
                "Три пальца влево/вправо — другое приложение\n" +
                "Тап двумя — назад · тап тремя — домой · три удерживать — экран"

        const val HINT_TOUCHPAD =
            "Один палец — курсор, тап — нажатие\n" +
                "Задержите палец — зажать и тянуть\n" +
                "Два пальца — прокрутка и масштаб\n" +
                GESTURES_HINT

        const val HINT_AIR_MOUSE =
            "Наведите телефон на экран, как пульт\n" +
                "Тап — нажатие · задержите палец — тянуть\n" +
                "Ведите пальцем — прокрутка\n" +
                GESTURES_HINT

        const val HINT_HEAD =
            "Курсор ведёт голова — телефон можно убрать в карман\n" +
                "Кивок — разбудить курсор, ещё кивок — нажать\n" +
                "Покачать головой — назад · курсор отдыхает сам\n" +
                "Левый край картинки — панель: назад, домой, прокрутка\n" +
                "Громкость+ — нажатие (если включено в настройках)"

        const val HINT_HEAD_WAITING =
            "Нет данных гироскопа очков: разрешите доступ к очкам по USB\n" +
                "(главный экран приложения → «Управление очками по USB»)\n" +
                "Пока курсор двигает палец, как на обычном тачпаде"

        const val HINT_POCKET =
            "Датчик приближения закрыт — касания отключены,\n" +
                "чтобы телефон в кармане ничего не нажал"
    }
}
