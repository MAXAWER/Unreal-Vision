package com.unrealvision.phone

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import com.unrealvision.R
import com.unrealvision.adb.Pairing
import com.unrealvision.adb.PairingService
import com.unrealvision.adb.SetupPages
import com.unrealvision.core.motion.Spring
import com.unrealvision.core.start.Grant
import com.unrealvision.core.start.SetupStep
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Ambient
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.GlassFrame
import com.unrealvision.ui.Motion
import com.unrealvision.ui.PageDots
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Toggle
import com.unrealvision.ui.Touch
import com.unrealvision.ui.Ui
import com.unrealvision.ui.spread
import kotlin.math.abs

/**
 * The way to the one right the app needs, in three steps and a page to say that it is done. Each page
 * asks for one thing and makes room for the next by itself as soon as it is there. Most of the time
 * the user is in the phone's settings meanwhile, where the notification of [PairingService] says the
 * same as the page here.
 */
class SetupActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var frame: GlassFrame
    private lateinit var slides: Slides
    private lateinit var dots: PageDots
    private lateinit var place: TextView
    private lateinit var placeSwap: Swap
    private lateinit var wifi: WifiWatch
    private val handler = Handler(Looper.getMainLooper())
    private val listener: () -> Unit = { refresh() }
    private var step: SetupStep? = null

    /** The page that opens the settings once the question about notifications is answered. */
    private var waiting: SetupStep? = null
    private var asked = false

    private val poll = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VisionSession.init(this)
        asked = savedInstanceState?.getBoolean(ASKED) ?: false
        ui = Ui.forPhone(this)
        wifi = WifiWatch(this) { refresh() }
        slides = Slides(this)
        for (each in SetupStep.entries) slides.addView(slide(each), ViewGroup.LayoutParams(Ui.MATCH, Ui.MATCH))
        val day = ui.p === Palette.day
        frame = GlassFrame(this, slides, day, ui.density)
        val ground = Ambient(day, VisionSession.prefs.scenery)
        frame.background = ground
        frame.float(head(), FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        frame.setOnApplyWindowInsetsListener { _, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
            val top = ui.dp(D.GAP)
            slides.settle(bars.left, bars.top + top + ui.dp(HEAD), bars.right, bars.bottom)
            frame.getChildAt(1).setPadding(bars.left + ui.dp(D.SPACE), bars.top + top, bars.right + ui.dp(D.SPACE), 0)
            // What the keyboard has covered comes up again.
            if (codeField.hasFocus()) codeField.post { codeField.requestRectangleOnScreen(Rect(0, 0, codeField.width, codeField.height)) }
            insets
        }
        ui.spread(this, frame)
        // Sharing the screen with the settings, as the page asks for, makes it anew.
        savedInstanceState?.getString(TYPED)?.let {
            typeHere()
            codeField.setText(it)
            codeField.setSelection(it.length)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(ASKED, asked)
        if (typing) outState.putString(TYPED, codeField.text.toString())
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        wifi.start()
        PrivilegedClient.addListener(listener)
        Pairing.addListener(listener)
    }

    override fun onResume() {
        super.onResume()
        PrivilegedClient.refresh()
        poll.run()
    }

    override fun onPause() {
        handler.removeCallbacks(poll)
        super.onPause()
    }

    override fun onStop() {
        wifi.stop()
        PrivilegedClient.removeListener(listener)
        Pairing.removeListener(listener)
        super.onStop()
    }

    override fun onDestroy() {
        // Left for good, not for the phone's settings: the notification has nobody to guide any more.
        if (isFinishing) {
            PairingService.finish(this)
            if (step != SetupStep.DONE) Pairing.cancel()
        }
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Refused, the pages still do; the code is then typed on the page.
        waiting?.let { openSettings(it) }
        waiting = null
    }

    // ------------------------------------------------------------ the pages

    private fun head(): View {
        val head = FrameLayout(this)
        head.clipChildren = false
        val close = ui.icon(R.drawable.uv_close, "Закрыть") { finishAfterTransition() }
        close.background = ui.floating(D.CAPSULE)
        head.addView(close, FrameLayout.LayoutParams(ui.dp(ROUND), ui.dp(ROUND), Gravity.START))
        val middle = ui.column()
        middle.gravity = Gravity.CENTER_HORIZONTAL
        dots = PageDots(this, ui)
        // One for each step; the page that says it is done is none.
        dots.pages = SetupStep.DONE.ordinal
        middle.addView(dots)
        place = ui.label("", D.CAPTION, ui.p.TEXT_DIM)
        placeSwap = Swap(place)
        middle.addView(place, ui.lp(top = D.FINE))
        head.addView(middle, FrameLayout.LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.CENTER))
        return head
    }

    private lateinit var wirelessText: TextView
    private lateinit var wirelessButton: TextView
    private lateinit var codeTitle: TextView
    private lateinit var codeText: TextView
    private lateinit var codeButton: TextView
    private lateinit var codeState: TextView
    private lateinit var codeField: EditText
    private lateinit var codeCard: View
    private lateinit var instead: TextView

    /** The code is typed on the page instead of in the notification. */
    private var typing = false

    private fun slide(which: SetupStep): View {
        val scroll = ScrollView(this)
        scroll.isFillViewport = true
        scroll.isVerticalScrollBarEnabled = false
        scroll.isVerticalFadingEdgeEnabled = true
        scroll.setFadingEdgeLength(ui.dp(D.SECTION))
        val picture = SetupPicture(ui, which)
        val plate = FrameLayout(this)
        plate.background = ui.card(D.END.toFloat())
        plate.addView(picture, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val body = Settling(ui)
        // Beside the picture the buttons stand at the lower edge; below it they follow the words.
        fun spread() {
            if (ui.landscape) body.addView(View(this), ui.lp(0, 0, 1f))
        }
        val title = ui.label(which.title, D.SECTION.toFloat(), bold = true)
        body.addView(title, ui.lp(Ui.MATCH, bottom = D.COMPACT))
        val text = ui.label(which.text, D.LEAD, ui.p.TEXT_DIM)
        body.addView(text, ui.lp(Ui.MATCH))
        when (which) {
            SetupStep.DEVELOPER -> {
                spread()
                body.addView(main("Открыть настройки") { begin(which) }, wide(top = apart))
                body.addView(why(), wide(top = D.TINY))
            }
            SetupStep.WIRELESS -> {
                wirelessText = text
                spread()
                wirelessButton = main("") { if (wifi.connected) begin(which) else openWifi() }
                body.addView(wirelessButton, wide(top = apart))
                body.addView(why(), wide(top = D.TINY))
            }
            SetupStep.CODE -> {
                codeTitle = title
                codeText = text
                buildCode(body, ::spread)
            }
            SetupStep.DONE -> buildDone(body, text, ::spread)
        }
        if (ui.landscape) {
            val halves = ui.row(Gravity.TOP)
            halves.addView(plate, ui.lp(0, Ui.MATCH, 1f, right = D.SECTION, bottom = D.GUTTER))
            halves.addView(body, ui.lp(0, Ui.MATCH, 1.1f, bottom = D.GUTTER))
            ui.pad(halves, D.GUTTER, 0)
            scroll.addView(halves, ViewGroup.LayoutParams(Ui.MATCH, Ui.MATCH))
        } else {
            val column = ui.column()
            ui.pad(column, D.GUTTER, 0)
            // The picture takes the room the words leave.
            plate.minimumHeight = ui.dp(if (ui.short) 120 else 200)
            column.addView(plate, ui.lp(Ui.MATCH, 0, 1f, bottom = D.SECTION))
            column.addView(body, ui.lp(Ui.MATCH, bottom = D.INSET))
            scroll.addView(column, ViewGroup.LayoutParams(Ui.MATCH, Ui.MATCH))
        }
        return scroll
    }

    /** From the words to the button. */
    private val apart get() = if (ui.short) D.INSET else D.SECTION

    private fun wide(top: Int) = ui.lp(Ui.MATCH, top = top)

    private fun main(title: String, run: () -> Unit): TextView = ui.button(title, accent = true, size = D.LEAD, onClick = run).also { it.minimumHeight = ui.dp(BUTTON) }

    /** A way for those who want it, not to be mistaken for the main one. */
    private fun aside(title: String, run: () -> Unit): TextView = ui.label(title, D.SMALL, ui.p.ACCENT, bold = true).also {
        it.gravity = Gravity.CENTER
        ui.action(it, run)
        it.minimumHeight = ui.dp(48)
        Touch.lively(it, hover = 1f)
    }

    private fun why() = aside("Зачем это?") {
        val sheet = Sheet(ui, frame, "Зачем это?")
        sheet.words(
            "Android не даёт приложениям открывать чужие окна. Отладка вашего же телефона даёт это право. " +
                "Данные никуда не уходят, компьютер не нужен.",
        )
        sheet.button("Понятно", accent = true) {}
        sheet.end()
        sheet.show()
    }

    private fun buildCode(body: Settling, spread: () -> Unit) {
        codeState = ui.label("", D.SMALL, ui.p.ACCENT, bold = true)
        codeState.visibility = View.GONE
        body.addView(codeState, wide(top = D.SPACE))
        codeField = ui.field("Шесть цифр")
        codeField.inputType = InputType.TYPE_CLASS_NUMBER
        codeField.filters = arrayOf(InputFilter.LengthFilter(CODE_LENGTH))
        codeField.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, ui.sp(D.HEAD))
        codeField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(s: Editable) {
                // Nobody has to look for a button with the last digit typed.
                if (s.length == CODE_LENGTH) Pairing.submit(this@SetupActivity, s.toString())
            }
        })
        val card = ui.column()
        card.addView(codeField, ui.lp(Ui.MATCH))
        card.addView(ui.label("Разделите экран пополам: окно с кодом должно быть видно.", D.CAPTION, ui.p.TEXT_DIM), ui.lp(Ui.MATCH, top = D.GAP, left = D.TINY))
        card.visibility = View.GONE
        codeCard = card
        body.addView(card, wide(top = D.SPACE))
        spread()
        codeButton = main("") { if (codeAccepted) PrivilegedClient.ensureStarted(userInitiated = true) else begin(SetupStep.CODE) }
        body.addView(codeButton, wide(top = apart))
        instead = aside("Ввести код здесь") {
            typeHere()
            begin()
            codeField.requestFocus()
            codeField.windowInsetsController?.show(WindowInsets.Type.ime())
        }
        body.addView(instead, wide(top = D.TINY))
    }

    private fun typeHere() {
        typing = true
        showCodeState()
    }

    /** The phone knows the app by now, only what comes after that did not work: no code is needed for another try. */
    private val codeAccepted: Boolean get() = Pairing.step == Pairing.Step.FAILED && PrivilegedClient.isPaired

    private val chosen = Grant.entries.toMutableSet()

    private fun buildDone(body: Settling, text: TextView, spread: () -> Unit) {
        val due = AutoSetup.due(this, VisionSession.prefs)
        text.text = if (due.isEmpty()) SetupStep.next(VisionSession.glassesDisplay != null, VisionSession.prefs.autoStart)
        else "Остальное включу сам: ${due.joinToString(" и ") { it.title.lowercase() }}."
        val choices = ui.column()
        choices.background = ui.card()
        for (grant in due) {
            val row = ui.row()
            ui.pad(row, D.SPACE, D.TINY)
            row.minimumHeight = ui.dp(56)
            row.addView(ui.label(grant.title, D.LEAD), ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
            lateinit var toggle: Toggle
            toggle = Toggle(ui, true) { on ->
                if (on) chosen += grant else chosen -= grant
                toggle.set(on)
            }
            toggle.contentDescription = grant.title
            row.addView(toggle)
            choices.addView(row, ui.lp(Ui.MATCH))
        }
        choices.visibility = View.GONE
        body.addView(choices, wide(top = D.GUTTER))
        spread()
        body.addView(
            main("Хорошо") {
                AutoSetup.give(this, VisionSession.prefs, due.filter { it in chosen }, asked = due)
                finishAfterTransition()
            },
            wide(top = apart),
        )
        if (due.isNotEmpty()) {
            lateinit var pick: TextView
            pick = aside("Выбрать самому") {
                choices.visibility = View.VISIBLE
                pick.visibility = View.GONE
            }
            body.addView(pick, wide(top = D.TINY))
        }
    }

    // ------------------------------------------------------------ going on

    private fun refresh() {
        // Once done it stays done, also while the helper is started anew behind the page.
        val next = if (step == SetupStep.DONE) SetupStep.DONE else SetupPages.due(this)
        if (next != step) {
            val first = step == null
            // What the last page offers depends on what is missing now, not when the pages were made.
            if (next == SetupStep.DONE) {
                slides.replace(next.ordinal, slide(next))
                hideKeyboard()
            }
            step = next
            slides.show(next.ordinal, animate = !first)
            placeSwap.text(place, next.place)
            place.visibility = if (next == SetupStep.DONE) View.GONE else View.VISIBLE
            if (!first) slides.announceForAccessibility(next.title)
        }
        val online = wifi.connected
        say(wirelessText, if (online) SetupStep.WIRELESS.text else "Сначала подключитесь к любой сети Wi‑Fi. Интернет не нужен.")
        say(wirelessButton, if (online) "Открыть настройки" else "Открыть Wi‑Fi")
        showCodeState()
    }

    /** Once a second everything is looked at, and most of the time nothing has changed. */
    private fun say(on: TextView, text: String) {
        if (on.text.toString() != text) on.text = text
    }

    private fun showCodeState() {
        // Without notifications there is no other place for it.
        if (asked && !getSystemService(NotificationManager::class.java).areNotificationsEnabled()) typing = true
        val accepted = codeAccepted
        say(codeTitle, if (accepted) "Почти готово" else SetupStep.CODE.title)
        say(codeText, if (accepted) "Код подошёл. Осталось включить доступ." else if (typing) CODE_HERE else SetupStep.CODE.text)
        codeCard.visibility = if (typing && !accepted) View.VISIBLE else View.GONE
        instead.visibility = if (typing || accepted) View.GONE else View.VISIBLE
        val message = Pairing.message
        val starting = PrivilegedClient.state == PrivilegedClient.State.STARTING
        val working = Pairing.step == Pairing.Step.WORKING
        val said = when {
            working -> message.ifEmpty { "Проверяю код…" }
            starting -> "Запускаю…"
            accepted -> PrivilegedClient.lastError ?: message
            Pairing.step == Pairing.Step.CODE_NEEDED -> message.ifEmpty { "Вижу окно с кодом" }
            else -> message
        }
        codeState.setTextColor(if ((accepted || message.isNotEmpty()) && !working && !starting) ui.p.WARN else ui.p.ACCENT)
        say(codeButton, if (accepted) "Ещё раз" else "Открыть настройки")
        say(codeState, said)
        codeState.visibility = if (said.isEmpty()) View.GONE else View.VISIBLE
        codeField.isEnabled = !working
        if (message.isNotEmpty() && !working && codeField.length() == CODE_LENGTH) codeField.text.clear()
    }

    private fun hideKeyboard() {
        frame.windowInsetsController?.hide(WindowInsets.Type.ime())
    }

    /** Opens the settings of [which] step, with the notification beside them. */
    private fun begin(which: SetupStep) {
        if (Build.VERSION.SDK_INT >= 33 && !asked && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            // The steps are shown and the code is typed in a notification, so that has to be allowed first.
            asked = true
            waiting = which
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATIONS)
            return
        }
        openSettings(which)
    }

    private fun begin() {
        Pairing.acknowledge()
        if (!PairingService.start(this)) Pairing.begin(this)
    }

    private fun openSettings(which: SetupStep) {
        begin()
        open(SetupPages.settings(which))
    }

    private fun openWifi() = open(Intent(Settings.Panel.ACTION_WIFI))

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: android.content.ActivityNotFoundException) {
            startActivity(Intent(Settings.ACTION_SETTINGS))
        }
    }

    /** The pages side by side; the one that is due glides in from the right. */
    @SuppressLint("ViewConstructor")
    private inner class Slides(context: Context) : FrameLayout(context), Motion.Moving {
        private val at = Spring(0.0)
        private var target = 0.0

        fun show(index: Int, animate: Boolean) {
            target = index.toDouble()
            if (!animate || Motion.still) {
                at.snap(target)
                apply()
            } else {
                Motion.start(this)
            }
        }

        fun replace(index: Int, page: View) {
            val old = getChildAt(index)
            page.setPadding(old.paddingLeft, old.paddingTop, old.paddingRight, old.paddingBottom)
            removeViewAt(index)
            addView(page, index, ViewGroup.LayoutParams(Ui.MATCH, Ui.MATCH))
            apply()
        }

        fun settle(left: Int, top: Int, right: Int, bottom: Int) {
            for (i in 0 until childCount) getChildAt(i).setPadding(left, top, right, bottom)
        }

        override fun step(dt: Double): Boolean {
            at.step(target, dt, 0.46, 0.95)
            val rests = at.rests(target, 0.001) || !isAttachedToWindow
            if (rests) at.snap(target)
            apply()
            return !rests
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = apply()

        private fun apply() {
            dots.position = at.value.toFloat()
            dots.alpha = (dots.pages - at.value).toFloat().coerceIn(0f, 1f)
            for (i in 0 until childCount) {
                val page = getChildAt(i)
                val off = (i - at.value).toFloat()
                page.translationX = off * width * 0.6f
                page.alpha = (1f - abs(off) * 1.9f).coerceIn(0f, 1f)
                page.visibility = if (page.alpha > 0f) VISIBLE else INVISIBLE
            }
        }
    }

    private companion object {
        const val ASKED = "asked"
        const val TYPED = "typed"
        const val CODE_HERE = "Нажмите «Подключить с помощью кода» и не закрывайте окно. Шесть цифр введите ниже."
        const val NOTIFICATIONS = 2
        const val POLL_MS = 1000L
        const val CODE_LENGTH = 6
        const val HEAD = 68
        const val ROUND = 48
        const val BUTTON = 56
    }
}
