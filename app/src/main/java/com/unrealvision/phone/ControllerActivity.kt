package com.unrealvision.phone

import android.annotation.SuppressLint
import android.app.Activity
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
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import com.unrealvision.ControlMode
import com.unrealvision.R
import com.unrealvision.WindowMode
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.AppEntry
import com.unrealvision.ui.AppRepository
import com.unrealvision.ui.Design as D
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
    private lateinit var controls: android.widget.ScrollView
    private lateinit var desktops: HorizontalScrollView
    private lateinit var desktopItems: LinearLayout
    private lateinit var source: TextView
    private lateinit var topBar: LinearLayout
    private var currentDialog: PanelDialog? = null
    private var dialogInput: android.widget.EditText? = null
    private var restoreDialog: (() -> Unit)? = null
    private var statusDetail = ""
    private var shownDesktop = -1
    private lateinit var modeRow: View
    private lateinit var bottomBar: LinearLayout
    private lateinit var keyRow: LinearLayout
    private lateinit var pauseButton: TextView
    private lateinit var centerButton: TextView
    private lateinit var video3dButton: TextView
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
        ui.install(this, root, D.REMOTE)
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) {
                if (VisionSession.screenOff) VisionSession.setScreenOff(false) else VisionSession.goBack()
            }
        }
        startRequested = true
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // Keep the existing session and the screen-off flag across a fold or a rotation.
        val restore = restoreDialog.takeIf { currentDialog?.isShowing == true }
        val typed = dialogInput?.text?.toString()
        currentDialog?.dismiss()
        currentDialog = null
        dialogInput = null
        VisionSession.airMouse.paused = false
        modeChips.clear()
        ui = Ui.forPhone(this)
        darkApplied = null
        pocketApplied = false
        shownDesktop = -1
        buildLayout()
        ui.install(this, root, D.REMOTE)
        if (VisionSession.active) {
            refresh()
            if (restore != null && !VisionSession.pocketLocked && !VisionSession.screenOff) {
                restore()
                if (typed != null) dialogInput?.let { it.setText(typed); it.setSelection(typed.length) }
            }
        }
    }

    override fun onDestroy() {
        currentDialog?.dismiss()
        currentDialog = null
        super.onDestroy()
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
        root = if (ui.landscape) ui.row() else ui.column()
        root.setBackgroundColor(ui.p.PANEL)
        val tools = ui.column()
        ui.pad(tools, D.INSET, D.GAP)
        topBar = ui.row()
        status = ui.label("", D.CAPTION, ui.p.TEXT_DIM)
        status.maxLines = if (ui.short || ui.compact) 1 else 2
        status.ellipsize = android.text.TextUtils.TruncateAt.END
        ui.action(status) { showHelp() }
        topBar.addView(status, ui.lp(0, Ui.WRAP, 1f))
        topBar.addView(ui.icon(R.drawable.uv_help, "Жесты") { showHelp() }, ui.lp(left = D.TINY))
        topBar.addView(ui.icon(R.drawable.uv_settings, "Настройки") {
            startActivity(Intent(this, SettingsActivity::class.java))
        }, ui.lp(left = D.TINY))
        topBar.addView(ui.icon(R.drawable.uv_stop, "Стоп", ui.p.DANGER) { confirmStop() }, ui.lp(left = D.TINY))
        tools.addView(topBar, ui.lp(Ui.MATCH, bottom = D.GAP))

        val chips = ui.flow(if (ui.compact) 2 else 3, equal = true)
        for ((mode, title) in LauncherView.MODE_TITLES) {
            val chip = ui.chip(title, false, D.CAPTION) {
                if (mode == WindowMode.DESKTOPS) startActivity(Intent(this, MultiDisplayActivity::class.java))
                else VisionSession.setMode(mode)
            }
            modeChips[mode] = chip
            ui.pad(chip, D.TINY, D.GAP)
            chips.addView(chip)
        }
        modeRow = chips
        tools.addView(modeRow, ui.lp(Ui.MATCH))
        desktopItems = ui.row()
        desktops = ui.rail(desktopItems)
        tools.addView(desktops, ui.lp(Ui.MATCH, top = D.GAP))

        val inputs = ui.row()
        source = ui.button("", size = D.SMALL) { chooseInput() }
        source.setCompoundDrawables(null, null, ui.glyph(R.drawable.uv_down, ui.p.ACCENT), null)
        source.gravity = Gravity.START or Gravity.CENTER_VERTICAL
        source.compoundDrawablePadding = ui.dp(D.GAP)
        inputs.addView(source, ui.lp(0, Ui.WRAP, 1f))
        centerButton = ui.button("", size = D.CAPTION) { VisionSession.recenterView() }
        centerButton.contentDescription = "Экран и курсор — по центру взгляда"
        centerButton.tooltipText = centerButton.contentDescription
        centerButton.setCompoundDrawables(ui.glyph(R.drawable.uv_focus, ui.p.ACCENT), null, null, null)
        inputs.addView(centerButton, ui.lp(D.HIT, Ui.WRAP, left = D.GAP))
        video3dButton = ui.button("3D", size = D.CAPTION) { VisionSession.toggleVideo3d() }
        video3dButton.contentDescription = "3D-видео: каждому глазу своя половина"
        video3dButton.tooltipText = video3dButton.contentDescription
        inputs.addView(video3dButton, ui.lp(D.HIT, Ui.WRAP, left = D.GAP))
        tools.addView(inputs, ui.lp(Ui.MATCH, top = D.GAP))
        pauseButton = ui.button("Удерживайте, чтобы перехватить телефон — курсор замрёт", size = D.CAPTION) {}
        pauseButton.setOnTouchListener(PauseHold())
        tools.addView(pauseButton, ui.lp(Ui.MATCH, top = D.GAP))

        // The control group scrolls independently on a short display, leaving a usable pad.
        controls = object : android.widget.ScrollView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                if (ui.landscape) return super.onMeasure(widthMeasureSpec, heightMeasureSpec)
                val cap = (View.MeasureSpec.getSize(heightMeasureSpec) * D.PAD_SPACE).toInt()
                super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(cap, View.MeasureSpec.AT_MOST))
            }
        }
        controls.addView(tools)
        root.addView(controls, if (ui.landscape) ui.lp(0, Ui.MATCH, D.PAD_SPLIT) else ui.lp(Ui.MATCH))

        touchpad = TouchpadView(this)
        val pad = ui.column()
        pad.addView(touchpad, ui.lp(Ui.MATCH, 0, 1f))
        keyRow = ui.row()
        val keys = ui.row()
        fun key(label: String, keyCode: Int) {
            val button = ui.button(label, size = D.SMALL) { VisionSession.sendKey(keyCode) }
            ui.pad(button, D.TINY, D.TINY)
            if (keyCode == KeyEvent.KEYCODE_DEL) {
                button.text = ""
                button.contentDescription = "Удалить"
                button.setCompoundDrawables(ui.glyph(R.drawable.uv_erase), null, null, null)
                button.setPadding(ui.dp((D.HIT - D.ICON) / 2), 0, 0, 0)
            }
            keys.addView(button, ui.lp(Ui.WRAP, Ui.WRAP, 1f, right = D.FINE))
        }
        key("⌫", KeyEvent.KEYCODE_DEL)
        key("←", KeyEvent.KEYCODE_DPAD_LEFT)
        key("↑", KeyEvent.KEYCODE_DPAD_UP)
        key("↓", KeyEvent.KEYCODE_DPAD_DOWN)
        key("→", KeyEvent.KEYCODE_DPAD_RIGHT)
        key("Tab", KeyEvent.KEYCODE_TAB)
        key("Enter", KeyEvent.KEYCODE_ENTER)
        keyRow.addView(ui.rail(keys), ui.lp(Ui.MATCH))
        pad.addView(keyRow, ui.lp(Ui.MATCH, left = D.INSET, right = D.GAP, bottom = D.GAP))
        bottomBar = ui.row()
        val actions = ui.row()
        fun addBarButton(icon: Int, title: String, onClick: () -> Unit) {
            actions.addView(ui.icon(icon, title, run = onClick), ui.lp(D.HIT, D.ACTION, 1f, right = D.TINY))
        }
        addBarButton(R.drawable.uv_back, "Назад") { VisionSession.goBack() }
        addBarButton(R.drawable.uv_home, "Домой") { VisionSession.goHome() }
        addBarButton(R.drawable.uv_tasks, "Запущенные") { VisionSession.showAppSwitcher() }
        addBarButton(R.drawable.uv_apps, "Приложения") { showAppPicker() }
        addBarButton(R.drawable.uv_keyboard, "Текст") { showTextDialog() }
        addBarButton(R.drawable.uv_moon, "Экран") { askScreenOff() }
        bottomBar.addView(ui.rail(actions), ui.lp(Ui.MATCH))
        pad.addView(bottomBar, ui.lp(Ui.MATCH, left = D.INSET, right = D.GAP, bottom = D.INSET))
        root.addView(pad, if (ui.landscape) ui.lp(0, Ui.MATCH, 1f) else ui.lp(Ui.MATCH, 0, 1f))
    }

    private fun chooseInput() {
        restoreDialog = ::chooseInput
        val options = ui.column()
        val dialog = PanelDialog(this).title("Способ")
        val prefs = VisionSession.prefs
        fun add(mode: ControlMode, label: String) {
            options.addView(ui.chip(label, mode == prefs.controlMode) {
                dialog.dismiss()
                VisionSession.engine.cancelGestures()
                prefs.controlMode = mode
            }, ui.lp(Ui.MATCH, bottom = D.GAP))
        }
        add(ControlMode.TOUCHPAD, "Тачпад")
        add(ControlMode.AIR_MOUSE, "Аэромышь (телефон как пульт)")
        add(ControlMode.HEAD, "Головой (без рук)")
        options.addView(ui.rule(), ui.lp(Ui.MATCH, D.HAIR_DP, top = D.GAP, bottom = D.SPACE))
        options.addView(ui.switchRow("Не реагировать на касания в кармане", prefs.pocketLock) {
            prefs.pocketLock = it
            dialog.dismiss()
        }, ui.lp(Ui.MATCH))
        show(dialog.content(options).negative("Закрыть", null).buildPanel())
    }

    private fun showHelp() {
        restoreDialog = ::showHelp
        val message = listOf(statusDetail, touchpad.hint).filter { it.isNotBlank() }.joinToString("\n\n")
        show(PanelDialog(this).title("Жесты").message(message).positive("Понятно", null).buildPanel())
    }

    private fun updateDesktops() {
        val live = VisionSession.canNavigateDesktops
        desktops.visibility = if (live) View.VISIBLE else View.GONE
        if (!live) return
        val windows = VisionSession.windows
        if (desktopItems.childCount != windows.desktopCount) {
            desktopItems.removeAllViews()
            shownDesktop = -1
            for (i in 0 until windows.desktopCount) {
                val button = ui.chip("${i + 1}", false) { VisionSession.visitDesktop(i) }
                button.contentDescription = "Экран ${i + 1}"
                desktopItems.addView(button, ui.lp(right = D.TINY))
            }
        }
        val active = windows.activeDesktop
        if (active == shownDesktop) return
        shownDesktop = active
        for (i in 0 until desktopItems.childCount) {
            val button = desktopItems.getChildAt(i) as TextView
            ui.selectTab(button, active == i)
            if (active == i) button.post {
                if (button.parent !== desktopItems || shownDesktop != i) return@post
                val x = (button.left - desktops.width / 2 + button.width / 2).coerceAtLeast(0)
                if (android.animation.ValueAnimator.areAnimatorsEnabled()) desktops.smoothScrollTo(x, 0) else desktops.scrollTo(x, 0)
            }
        }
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
        statusDetail = lines.joinToString("\n")
        if (status.text.toString() != lines.last()) status.text = lines.last()
        status.contentDescription = statusDetail
        status.setTextColor(if (lines.size > 1) ui.p.WARN else ui.p.TEXT_DIM)
        val inputLabel = when (prefs.controlMode) {
            ControlMode.TOUCHPAD -> "Тачпад"
            ControlMode.AIR_MOUSE -> "Аэромышь (телефон как пульт)"
            ControlMode.HEAD -> "Головой (без рук)"
        }
        if (source.text.toString() != inputLabel) source.text = inputLabel
        updateDesktops()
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
        val interactive = !VisionSession.screenOff && !VisionSession.pocketLocked
        controls.visibility = if (interactive) View.VISIBLE else View.GONE
        bottomBar.visibility = controls.visibility
        pauseButton.visibility = if (airMouse && !VisionSession.screenOff) View.VISIBLE else View.GONE
        centerButton.visibility =
            if (VisionSession.canRecenterView && !VisionSession.screenOff) View.VISIBLE else View.GONE
        val video3d = prefs.video3d != com.unrealvision.core.layout.Video3d.OFF
        video3dButton.text = if (video3d) "3D ✓" else "3D"
        video3dButton.setTextColor(if (video3d) ui.p.ACCENT else ui.p.TEXT)
        video3dButton.visibility = if (VisionSession.canUseVideo3d && !VisionSession.screenOff) View.VISIBLE else View.GONE
        keyRow.visibility = if (VisionSession.canSendKeys && interactive) View.VISIBLE else View.GONE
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
        currentDialog?.cancelTouch(cancel)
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
        root.setBackgroundColor(if (dark) Palette.BLACK else ui.p.PANEL)
        (root.parent as? View)?.let { parent ->
            parent.setBackgroundColor(if (dark) Palette.BLACK else ui.p.PANEL)
            val w = if (dark) Ui.MATCH else (parent.width - parent.paddingLeft - parent.paddingRight)
                .coerceIn(0, ui.dp(D.REMOTE))
            if (w != 0 && w != root.layoutParams.width) root.layoutParams = root.layoutParams.apply { width = w }
        }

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
    private fun show(dialog: PanelDialog) {
        if (VisionSession.pocketLocked || isFinishing || isDestroyed) return
        currentDialog = dialog
        dialog.setOnDismissListener {
            if (currentDialog !== dialog) return@setOnDismissListener
            currentDialog = null
            dialogInput = null
            restoreDialog = null
            if (VisionSession.active && !isFinishing && !isDestroyed) VisionSession.refocusGlasses()
        }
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
        restoreDialog = ::confirmStop
        PanelDialog(this)
            .title("Остановить вывод на очки?")
            .message("Окна на очках закроются, экран телефона включится.")
            .positive("Остановить") { _, _ ->
                VisionSession.stop()
                finish()
            }
            .negative("Отмена", null)
            .buildPanel()
            .let { show(it) }
    }

    private fun askScreenOff() {
        restoreDialog = ::askScreenOff
        val prefs = VisionSession.prefs
        if (prefs.screenOffHintSeen) {
            VisionSession.setScreenOff(true)
            return
        }
        PanelDialog(this)
            .title("Выключить экран телефона")
            .message(
                "Экран телефона погаснет, а изображение на очках останется. " +
                    (if (prefs.touchpadWhileScreenOff) "Тачпад продолжит работать вслепую." else "Тачпад отключён в настройках.") + "\n\n" +
                    "Чтобы включить экран обратно, удерживайте на нём три пальца. Запасной способ — дважды нажать кнопку питания.",
            )
            .positive("Выключить") { _, _ ->
                prefs.screenOffHintSeen = true
                VisionSession.setScreenOff(true)
            }
            .negative("Отмена", null)
            .buildPanel()
            .let { show(it) }
    }

    private fun showAppPicker() {
        restoreDialog = ::showAppPicker
        val content = ui.column()
        val search = ui.field("Поиск")
        dialogInput = search
        search.maxLines = 1
        search.isSingleLine = true
        content.addView(search, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        val list = ListView(this)
        val adapter = AppListAdapter()
        list.adapter = adapter
        val state = ui.label("Загрузка списка приложений…", D.SMALL, ui.p.TEXT_DIM)
        state.gravity = Gravity.CENTER
        content.addView(state, ui.lp(Ui.MATCH, top = D.INSET))
        content.addView(list, ui.lp(Ui.MATCH, 0, 1f))
        val desired = (windowManager.currentWindowMetrics.bounds.height() * D.LIST_SPACE).toInt()
        content.minimumHeight = desired.coerceAtMost(ui.dp(D.LOW))

        val dialog = PanelDialog(this)
            .title("Запустить на очках")
            .content(content, hasList = true)
            .negative("Закрыть", null)
            .buildPanel()
        var all: List<AppEntry> = emptyList()
        var complete = false
        fun applyFilter() {
            val query = search.text.toString().trim().lowercase()
            adapter.setItems(if (query.isEmpty()) all else all.filter { query in it.label.lowercase() })
            state.visibility = if (adapter.count == 0) View.VISIBLE else View.GONE
            state.isClickable = complete && AppRepository.failed
            state.isFocusable = state.isClickable
            if (complete) state.text = when {
                AppRepository.failed -> "Не удалось загрузить приложения. Ещё раз"
                all.isEmpty() -> "Пока пусто."
                else -> "Ничего не найдено"
            }
        }
        fun load() {
            complete = false
            state.text = "Загрузка списка приложений…"
            AppRepository.load(this) { loaded ->
                complete = true
                all = AppRepository.withRecentFirst(loaded, VisionSession.prefs.recentApps)
                applyFilter()
            }
        }
        state.minimumHeight = ui.dp(D.HIT)
        state.setOnClickListener { if (AppRepository.failed) load() }
        load()
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}

            override fun afterTextChanged(s: Editable?) = applyFilter()
        })
        list.setOnItemClickListener { _, _, position, _ ->
            if (VisionSession.pocketLocked || position !in 0 until adapter.count) return@setOnItemClickListener
            VisionSession.launchApp(adapter.getItem(position))
            dialog.dismiss()
        }
        show(dialog)
    }

    private fun showTextDialog() {
        restoreDialog = ::showTextDialog
        if (!VisionSession.canSendKeys) {
            PanelDialog(this)
                .title("Ввод текста")
                .message(
                    "Отправка текста и клавиш работает через встроенный доступ (настраивается на главном экране).\n\n" +
                        "Без него просто выберите курсором поле ввода в приложении на очках — системная клавиатура появится здесь, на телефоне.",
                )
                .positive("Понятно", null)
                .buildPanel()
                .let { show(it) }
            return
        }
        val content = ui.column()
        val input = ui.field("Текст для приложения на очках")
        dialogInput = input
        input.minLines = 2
        content.addView(input, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))

        fun send(pressEnter: Boolean) {
            val text = input.text.toString()
            if (text.isEmpty()) return
            val clipboard = getSystemService(ClipboardManager::class.java)
            clipboard.setPrimaryClip(ClipData.newPlainText("Unreal Vision", text))
            VisionSession.pasteClipboard(pressEnter)
        }
        val dialog = PanelDialog(this)
            .title("Ввод текста")
            .content(content)
            .positive("Вставить") { _, _ -> send(false) }
            .neutral("Вставить и Enter") { _, _ -> send(true) }
            .negative("Закрыть", null)
            .buildPanel()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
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
                ui.pad(created, D.TINY, D.GAP)
                created.addView(ImageView(this@ControllerActivity), LinearLayout.LayoutParams(ui.dp(D.APP_ICON), ui.dp(D.APP_ICON)))
                val label = ui.label("", D.BODY)
                label.gravity = Gravity.CENTER_VERTICAL
                created.addView(label, ui.lp(Ui.MATCH, Ui.WRAP, left = D.OFFSET))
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
