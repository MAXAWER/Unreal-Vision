package com.unrealvision.phone

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import com.unrealvision.ControlMode
import com.unrealvision.R
import com.unrealvision.core.motion.Feel
import com.unrealvision.core.motion.Spring
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Appear
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.GlassFrame
import com.unrealvision.ui.Motion
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Ui
import com.unrealvision.ui.settings.SettingsPage
import com.unrealvision.ui.spread

/**
 * The phone as a remote: a touchpad as large as the screen allows, three keys that are found by
 * feel, and everything else behind one button. Always black, so that it lights nobody's hands under
 * the glasses, and after a few seconds without a touch darker still.
 *
 * The window is deliberately not focusable. Keyboard focus therefore stays with the app on the
 * glasses, its on-screen keyboard appears here above the touchpad, and the phone's own back
 * gesture goes to that app as well. Only what needs the keys itself, a sheet or the field to type
 * in, takes the focus for as long as it is there.
 */
class ControllerActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var frame: GlassFrame
    private lateinit var content: LinearLayout
    private lateinit var top: LinearLayout
    private lateinit var name: TextView
    private lateinit var naming: Swap
    private lateinit var touchpad: TouchpadView
    private lateinit var keys: LinearLayout
    private lateinit var strip: View
    private lateinit var tip: View
    private lateinit var tipShown: Appear
    private var typing: TypingBar? = null
    private var typingInto: Any? = null
    private var sheet: Sheet? = null
    private val handler = Handler(Looper.getMainLooper())
    private val listener: () -> Unit = { refresh() }

    /** Dark and pretending to be, as last applied to the window. */
    private var darkApplied = false
    private var fakeApplied = false

    /** The pocket lock as this screen last saw it, and whether touches are still being dropped. */
    private var pocketApplied = false
    private var dropTouches = false

    /** The phone's keyboard is up, for the app on the glasses or for the field here. */
    private var keyboardUp = false

    /** Opening the controller starts the session; merely coming back to it does not. */
    private var startRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or UNFOCUSED_FLAGS)
        if (savedInstanceState == null) VisionSession.prefs.run { if (remoteVisits <= VISITS_WITH_HINTS) remoteVisits++ }
        build()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { goBack() }
        }
        startRequested = true
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        // The session and the dark screen go on across a fold or a rotation, and so does what is typed.
        val typed = typing?.text
        sheet?.drop()
        typing = null
        build()
        if (!VisionSession.active) return
        refresh()
        fade()
        stir()
        if (typed != null) {
            startTyping()
            typing?.text = typed
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        startRequested = true
    }

    override fun onStart() {
        super.onStart()
        VisionSession.addListener(listener)
    }

    override fun onResume() {
        super.onResume()
        VisionSession.setPhoneActivity(this)
        val returning = VisionSession.active && !startRequested
        if (!startRequested && !VisionSession.active) {
            // The session was ended (from the notification) while this screen was away.
            finish()
            return
        }
        startRequested = false
        VisionSession.start()
        // Whatever was open on the phone meanwhile took the key focus from the glasses.
        if (returning) VisionSession.refocusGlasses()
        syncWindow()
        refresh()
        stir()
    }

    override fun onPause() {
        handler.removeCallbacksAndMessages(null)
        VisionSession.setPhoneActivity(null)
        super.onPause()
    }

    override fun onStop() {
        VisionSession.removeListener(listener)
        super.onStop()
    }

    // ------------------------------------------------------------ layout

    private fun build() {
        ui = Ui.forRemote(this)
        val side = ui.landscape
        content = if (side) ui.row(Gravity.TOP) else ui.column()

        top = ui.row()
        top.setPadding(ui.dp(D.GUTTER), 0, ui.dp(D.GAP), 0)
        name = ui.singleLine(ui.label("", D.SMALL, NAME))
        name.gravity = Gravity.CENTER_VERTICAL
        naming = Swap(name)
        ui.action(name) { if (!PrivilegedClient.isReady) mendAccess() }
        name.isClickable = false
        top.addView(name, ui.lp(0, 48, 1f))
        val more = ui.icon(R.drawable.uv_more, "Ещё", NAME) { showMore() }
        more.background = ui.pressable(0, ui.p.FILL_PRESSED, D.CAPSULE)
        top.addView(more, ui.lp(48, 48))

        touchpad = TouchpadView(ui)
        val pad = FrameLayout(this)
        pad.addView(touchpad, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        tip = buildTip()
        tipShown = Appear(tip)
        pad.addView(tip, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP, Gravity.BOTTOM).also { it.setMargins(ui.dp(D.GUTTER), 0, ui.dp(D.GUTTER), ui.dp(D.INSET)) })

        keys = if (side) ui.column() else ui.row()
        fun key(icon: Int, title: String, feel: KeyFeel, share: Float, act: () -> Unit) {
            val key = RemoteKey(ui, icon, title, feel, act)
            keys.addView(key, if (side) ui.lp(Ui.MATCH, 0, share) else ui.lp(0, Ui.MATCH, share))
        }
        key(R.drawable.uv_back, "Назад", KeyFeel.BACK, 1f) { VisionSession.goBack() }
        key(R.drawable.uv_home, "Домой", KeyFeel.HOME, 1.2f) { VisionSession.goHome() }
        key(R.drawable.uv_tasks, "Окна", KeyFeel.WINDOWS, 1f) { VisionSession.showAppSwitcher() }

        val above = ui.column()
        above.addView(top, ui.lp(Ui.MATCH))
        above.addView(pad, ui.lp(Ui.MATCH, 0, 1f))
        strip = ui.rail(KeyStrip(ui) { code -> typing?.key(code) ?: VisionSession.sendKey(code) }).also { it.isHorizontalScrollBarEnabled = false }
        strip.visibility = View.GONE
        above.addView(strip, ui.lp(Ui.MATCH))
        content.addView(above, if (side) ui.lp(0, Ui.MATCH, 1f) else ui.lp(Ui.MATCH, 0, 1f))
        content.addView(keys, if (side) ui.lp(KEYS, Ui.MATCH) else ui.lp(Ui.MATCH, KEYS))

        frame = GlassFrame(this, content, bright = false, density = ui.density)
        frame.setBackgroundColor(Palette.BLACK)
        frame.setOnApplyWindowInsetsListener { _, insets ->
            settle(insets)
            insets
        }
        ui.spread(this, frame)
        darkApplied = false
        fakeApplied = false
        pocketApplied = false
    }

    private fun settle(insets: WindowInsets) {
        val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        val keyboard = insets.getInsets(WindowInsets.Type.ime()).bottom
        keyboardUp = keyboard > 0
        content.setPadding(bars.left, bars.top, bars.right, maxOf(keyboard, if (ui.landscape) bars.bottom else 0))
        if (!ui.landscape) {
            // The keys reach down to the edge of the glass, their symbols stay clear of the gesture bar.
            for (i in 0 until keys.childCount) (keys.getChildAt(i) as RemoteKey).foot = bars.bottom
            keys.layoutParams = keys.layoutParams.apply { height = ui.dp(KEYS) + bars.bottom }
        }
        arrange()
    }

    /** What the lock button does here, told once. */
    private fun buildTip(): View {
        val card = ui.row()
        card.background = ui.rounded(TIP, D.PLATE)
        card.setPadding(ui.dp(D.SPACE), ui.dp(D.INSET), ui.dp(D.GAP), ui.dp(D.INSET))
        val sign = ImageView(this)
        sign.setImageDrawable(ui.glyph(R.drawable.uv_lock, ui.p.TEXT_DIM, 20))
        card.addView(sign, ui.lp(right = D.INSET))
        card.addView(ui.label("Кнопка блокировки гасит только телефон. Очки работают дальше.", D.SMALL), ui.lp(0, Ui.WRAP, 1f))
        val done = ui.label("Понятно", D.SMALL, ui.p.ACCENT, bold = true)
        done.gravity = Gravity.CENTER
        ui.pad(done, D.INSET, 0)
        ui.action(done) {
            VisionSession.prefs.lockButtonTold = true
            tipShown.on(false)
        }
        done.minimumHeight = ui.dp(48)
        give(done)
        card.addView(done)
        return card
    }

    // ------------------------------------------------------------ state

    /** The window that what is typed goes to; null while it is Home's own field. */
    private val typedInto: Any? get() = if (VisionSession.desktop.homeShown) null else VisionSession.windows.focused

    private fun refresh() {
        keepPace()
        if (!VisionSession.active) {
            // Ended from elsewhere: a touchpad without a session is of no use.
            if (!startRequested && !isFinishing) finish()
            return
        }
        val prefs = VisionSession.prefs
        val windows = VisionSession.windows
        val access = PrivilegedClient.isReady || PrivilegedClient.state == PrivilegedClient.State.STARTING
        naming.text(
            name,
            when {
                VisionSession.glassesDisplay == null -> ""
                !access -> "Для окон нужен доступ. Настроить"
                VisionSession.desktop.homeShown -> "Дом"
                else -> windows.focused?.title?.ifEmpty { "Окно" } ?: "Рабочий стол"
            },
        )
        name.setTextColor(if (access) NAME else ui.p.WARN)
        name.isClickable = !access

        if (typedInto !== typingInto) {
            typingInto = typedInto
            typing?.startAnew()
        }
        touchpad.applySettings()
        applyPocketLock(VisionSession.pocketLocked)
        touchpad.locked = VisionSession.pocketLocked
        touchpad.hint = when {
            VisionSession.pocketLocked -> "Телефон в кармане"
            VisionSession.glassesDisplay == null -> "Подключите очки"
            VisionSession.headPointerWaiting -> "Нет связи с очками. Пока курсор ведёт палец."
            prefs.remoteVisits > VISITS_WITH_HINTS -> ""
            prefs.controlMode == ControlMode.AIR_MOUSE -> "Наводите телефон, касание нажимает"
            prefs.controlMode == ControlMode.HEAD -> "Курсор ведёт голова, палец прокручивает"
            else -> "Палец ведёт курсор, касание нажимает"
        }
        applyDarkness(VisionSession.screenOff, VisionSession.softBlackout)
        arrange()
        // Said once the user has seen the glasses come up, and only when it can be relied on.
        val explain = VisionSession.panel.buttonWorks && !prefs.lockButtonTold && !VisionSession.screenOff && VisionSession.glassesDisplay != null
        if (!explain) tipShown.on(false) else if (!handler.hasCallbacks(showTip)) handler.postDelayed(showTip, TIP_AFTER_MS)
    }

    private val showTip = Runnable { if (VisionSession.active && !VisionSession.prefs.lockButtonTold && !VisionSession.screenOff) tipShown.on(true) }

    /** Who is there: in the dark nothing but the pad, so that a blind touch cannot hit a button. */
    private fun arrange() {
        val dark = VisionSession.screenOff
        val pocket = VisionSession.pocketLocked
        fun show(view: View, there: Boolean, otherwise: Int = View.GONE) {
            val next = if (there) View.VISIBLE else otherwise
            if (view.visibility != next) view.visibility = next
        }
        show(top, !dark && !pocket, if (dark) View.GONE else View.INVISIBLE)
        show(keys, !dark && !pocket && !keyboardUp, if (dark || keyboardUp) View.GONE else View.INVISIBLE)
        show(strip, !dark && !pocket && VisionSession.canSendKeys && (keyboardUp || typing != null))
        typing?.let { show(it, !dark && !pocket) }
    }

    /**
     * In a pocket nothing on this screen is to react: not the touchpad, and not the buttons
     * around it either, which would switch modes or end the session there. A touch that is
     * under way when the lock comes is taken back from whatever it was on.
     */
    private fun applyPocketLock(locked: Boolean) {
        if (locked == pocketApplied) return
        pocketApplied = locked
        if (!locked) return
        dropTouches = true
        touching = false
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
        // The first touch brings the light back, and counts.
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touching = true
                stir()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                stir()
            }
        }
        return super.dispatchTouchEvent(event)
    }

    /**
     * While the screen is meant to be off everything but the touchpad is removed. If the panel
     * cannot be powered down, the window goes black, to minimum brightness and full screen instead.
     */
    private fun applyDarkness(dark: Boolean, soft: Boolean) {
        val fake = dark && soft
        if (darkApplied == dark && fakeApplied == fake) return
        darkApplied = dark
        fakeApplied = fake
        touchpad.dark = dark
        if (dark) {
            sheet?.drop()
            stopTyping()
        }
        syncWindow()
        val bars = window.insetsController ?: return
        if (fake) {
            // Hiding the system bars only works for a focusable window.
            bars.hide(WindowInsets.Type.systemBars())
            bars.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        } else {
            bars.show(WindowInsets.Type.systemBars())
        }
    }

    /** Whether this window takes the keys, and how bright it is. */
    private fun syncWindow() {
        val attributes = window.attributes
        val brightness = when {
            fakeApplied -> 0f
            resting -> RESTING_BRIGHTNESS
            else -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        if (attributes.screenBrightness != brightness) {
            attributes.screenBrightness = brightness
            window.attributes = attributes
        }
        handler.removeCallbacks(giveFocus)
        if (focusWanted) window.clearFlags(UNFOCUSED_FLAGS)
        // One sheet often opens the next: the keys are not to travel to the glasses and back in between.
        else if (attributes.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE == 0) handler.postDelayed(giveFocus, FOCUS_AFTER_MS)
    }

    private val focusWanted: Boolean get() = fakeApplied || sheet?.isUp == true || typing != null

    /** The keys go to the glasses again. */
    private val giveFocus = Runnable {
        window.addFlags(UNFOCUSED_FLAGS)
        if (VisionSession.active && !isFinishing) VisionSession.refocusGlasses()
    }

    private fun goBack() = when {
        VisionSession.screenOff -> VisionSession.setScreenOff(false)
        typing != null -> stopTyping()
        else -> VisionSession.goBack()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Only reached while the window is focusable; a sheet sees to itself.
        if (event.keyCode == KeyEvent.KEYCODE_BACK && sheet?.isUp != true) {
            if (event.action == KeyEvent.ACTION_UP) goBack()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // ------------------------------------------------------------ resting

    private var resting = false

    /** A finger is on the glass: however long it stays there, the light does too. */
    private var touching = false
    private val rest = Runnable {
        if (touching || sheet?.isUp == true || typing != null || keyboardUp || tip.visibility == View.VISIBLE) stir() else dim(true)
    }

    /** Somebody is there: light, and again a while until it is taken away. */
    private fun stir() {
        handler.removeCallbacks(rest)
        dim(false)
        // Whoever has the screen read out finds things by touching it, at a pace of their own.
        if (getSystemService(AccessibilityManager::class.java).isTouchExplorationEnabled) return
        handler.postDelayed(rest, REST_AFTER_MS)
    }

    private fun dim(on: Boolean) {
        if (on == resting) return
        resting = on
        syncWindow()
        fade()
    }

    private fun fade() = if (Motion.still) presence.jump() else Motion.start(presence)

    private val presence = object : Motion.Moving {
        private val light = Spring(1.0)

        /** The keys go while a sheet lies over them: they would shine through it. */
        private val under = Spring(1.0)
        private val keysTarget get() = if (sheet?.isUp == true) 0.0 else 1.0
        private val target get() = if (resting) RESTING_LIGHT else 1.0

        fun jump() {
            light.snap(target)
            under.snap(keysTarget)
            apply()
        }

        override fun step(dt: Double): Boolean {
            // It goes slowly and is back at once.
            light.step(target, dt, if (resting) 1.2 else Feel.PRESS.response)
            under.step(keysTarget, dt, Feel.FADE.response)
            val rests = light.rests(target, 0.004) && under.rests(keysTarget, 0.004)
            if (rests) {
                light.snap(target)
                under.snap(keysTarget)
            }
            apply()
            return !rests
        }

        private fun apply() {
            val now = light.value.toFloat()
            top.alpha = now
            keys.alpha = now * under.value.toFloat()
            touchpad.presence = now
        }
    }

    // ------------------------------------------------------------ everything else

    private fun open(made: Sheet) {
        sheet = made
        made.onLeave = {
            if (sheet === made) sheet = null
            syncWindow()
            fade()
        }
        syncWindow()
        fade()
    }

    private fun showMore() {
        val prefs = VisionSession.prefs
        val more = Sheet(ui, frame)
        if (VisionSession.canSendKeys) more.row(R.drawable.uv_keyboard, "Клавиатура") { startTyping() }
        more.row(R.drawable.uv_apps, "Приложения") { open(AppsSheet(ui, frame) { VisionSession.launchApp(it) }.sheet) }
        more.row(R.drawable.uv_air, "Чем управлять", controlName(prefs.controlMode)) { showControls() }
        more.row(R.drawable.uv_voice, "Сказать", if (prefs.voice) "" else "Выключено") {
            if (prefs.voice) VisionSession.voice.start() else SettingsActivity.open(this, SettingsPage.VOICE)
        }
        more.row(R.drawable.uv_focus, "По центру") { VisionSession.recenterView() }
        more.row(R.drawable.uv_moon, "Погасить телефон") { darken() }
        more.row(R.drawable.uv_settings, "Настройки") { startActivity(Intent(this, SettingsActivity::class.java)) }
        more.column.addView(ui.rule(), LinearLayout.LayoutParams(Ui.MATCH, 1).also { it.setMargins(ui.dp(D.GUTTER), ui.dp(D.DENSE), ui.dp(D.GUTTER), ui.dp(D.DENSE)) })
        more.row(R.drawable.uv_stop, "Закончить", danger = true) { end() }
        more.end()
        more.show()
        open(more)
    }

    private fun controlName(mode: ControlMode) = when (mode) {
        ControlMode.TOUCHPAD -> "Тачпад"
        ControlMode.AIR_MOUSE -> "Указка"
        ControlMode.HEAD -> "Голова"
    }

    private fun showControls() {
        val prefs = VisionSession.prefs
        val choice = Sheet(ui, frame, "Чем управлять")
        fun option(mode: ControlMode, icon: Int, hint: String) {
            choice.row(icon, controlName(mode), hint, chosen = prefs.controlMode == mode) {
                VisionSession.engine.cancelGestures()
                prefs.controlMode = mode
            }
        }
        option(ControlMode.TOUCHPAD, R.drawable.uv_phone, "Палец водит курсор")
        option(ControlMode.AIR_MOUSE, R.drawable.uv_air, "Телефон как пульт")
        option(ControlMode.HEAD, R.drawable.uv_glasses, "Курсор там, куда смотрите")
        choice.column.addView(ui.label("Жесты", D.SMALL, ui.p.TEXT_DIM, bold = true), ui.lp(Ui.MATCH, left = D.GUTTER, top = D.GUTTER, bottom = D.GAP))
        for ((gesture, does) in GESTURES) {
            val row = ui.row(Gravity.TOP)
            row.addView(ui.label(gesture, D.SMALL), ui.lp(0, Ui.WRAP, 1.4f, right = D.INSET))
            row.addView(ui.label(does, D.SMALL, ui.p.TEXT_DIM), ui.lp(0, Ui.WRAP, 1f))
            choice.column.addView(row, ui.lp(Ui.MATCH, left = D.GUTTER, right = D.GUTTER, bottom = D.INSET))
        }
        choice.end()
        choice.show()
        open(choice)
    }

    private fun mendAccess() = startActivity(
        Intent(this, if (PrivilegedClient.isPaired) AccessSetupActivity::class.java else SetupActivity::class.java),
    )

    private fun end() {
        fun stop() {
            VisionSession.stop()
            finish()
        }
        // What comes back next time need not be asked about.
        if (VisionSession.prefs.restoreDesk || VisionSession.windows.windows.isEmpty()) return stop()
        open(Sheet.ask(ui, frame, "Закончить?", "Окна на очках закроются.", "Закончить", danger = true) { stop() })
    }

    private fun darken() {
        val prefs = VisionSession.prefs
        if (prefs.screenOffHintSeen) return VisionSession.setScreenOff(true)
        val way = if (VisionSession.panel.buttonWorks) "Экран вернёт кнопка блокировки или три пальца, если подержать их на стекле."
        else "Экран вернут три пальца, если подержать их на стекле. Кнопка блокировки погасит и очки."
        open(
            Sheet.ask(ui, frame, "Погасить телефон", "Очки работают дальше${if (prefs.touchpadWhileScreenOff) ", и тачпад тоже" else ""}. $way", "Погасить") {
                prefs.screenOffHintSeen = true
                VisionSession.setScreenOff(true)
            },
        )
    }

    // ------------------------------------------------------------ typing

    private fun startTyping() {
        if (typing != null) return
        val bar = TypingBar(ui, { VisionSession.edit(it.erase, it.add) }, VisionSession::sendKey, ::stopTyping)
        typing = bar
        val above = strip.parent as LinearLayout
        above.addView(bar, above.indexOfChild(strip), ui.lp(Ui.MATCH))
        syncWindow()
        arrange()
        // The window has to have the focus before it can ask for the keyboard.
        bar.post { bar.begin() }
    }

    private fun stopTyping() {
        val bar = typing ?: return
        bar.end()
        typing = null
        (bar.parent as LinearLayout).removeView(bar)
        syncWindow()
        arrange()
    }

    private companion object {
        const val UNFOCUSED_FLAGS =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
        const val KEYS = 88
        const val NAME = 0x99FFFFFF.toInt()
        const val TIP = 0xFF26282E.toInt()

        /** Sessions in which the pad says what it is for. */
        const val VISITS_WITH_HINTS = 3
        const val REST_AFTER_MS = 8_000L
        const val RESTING_LIGHT = 0.25
        const val RESTING_BRIGHTNESS = 0.02f
        const val FOCUS_AFTER_MS = 200L
        const val TIP_AFTER_MS = 4_000L

        /** The gestures that work whatever moves the pointer. */
        val GESTURES = listOf(
            "Задержать палец и вести" to "Перетащить",
            "Вести двумя пальцами" to "Прокрутить",
            "Развести два пальца" to "Увеличить",
            "От края внутрь" to "Назад",
            "Снизу вверх" to "Домой",
            "Снизу вверх и задержать" to "Все окна",
            "Тремя пальцами вбок" to "Другое окно",
            "Подержать три пальца" to "Погасить телефон",
        )
    }
}
