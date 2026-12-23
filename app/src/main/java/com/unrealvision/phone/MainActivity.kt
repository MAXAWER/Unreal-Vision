package com.unrealvision.phone

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.CrashNote
import com.unrealvision.R
import com.unrealvision.a11y.VisionAccessibilityService
import com.unrealvision.core.desk.Workspace
import com.unrealvision.core.input.DeviceList
import com.unrealvision.core.input.NodeKind
import com.unrealvision.core.start.Access
import com.unrealvision.core.start.AccessFacts
import com.unrealvision.core.start.Fault
import com.unrealvision.core.start.Grant
import com.unrealvision.core.start.Situation
import com.unrealvision.core.start.StartMove
import com.unrealvision.core.start.StartState
import com.unrealvision.core.start.Words
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.Report
import com.unrealvision.session.SavedDesk
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Palette
import com.unrealvision.ui.PhonePage
import com.unrealvision.ui.Ui
import com.unrealvision.ui.settings.SettingsPage
import com.unrealvision.ui.spread
import com.unrealvision.vr.VrPlayback
import com.unrealvision.ui.Design as D

/**
 * The first page: one picture that says how things stand, with the one button that makes sense
 * now, and below it the ways to everything else. The page is built once; what changes is bound to
 * it, see [StartState].
 */
class MainActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var page: PhonePage
    private lateinit var hero: HeroView
    private lateinit var words: Settling
    private lateinit var headline: TextView
    private lateinit var line: TextView
    private lateinit var button: StartButton
    private lateinit var second: TextView
    private lateinit var saying: Swap
    private lateinit var telling: Swap
    private lateinit var offering: Swap
    private lateinit var faultRow: LinearLayout
    private lateinit var faultTitle: TextView
    private lateinit var faultAction: TextView
    private lateinit var faultSwap: Swap
    private lateinit var screens: Tile
    private lateinit var cinema: Tile
    private lateinit var control: Tile
    private lateinit var desk: DeskPicture
    private lateinit var wifi: WifiWatch

    private val handler = Handler(Looper.getMainLooper())
    private val listener: () -> Unit = { refresh() }
    private val later = Runnable { refresh() }
    private val takeOver = Runnable { if (VisionSession.active) open(ControllerActivity::class.java) }
    private var state: StartState? = null
    private var fault: Fault? = null

    /** The desktop that would come back; read when the page comes to the front. */
    private var saved: Workspace? = null

    /** A session ran when the page last looked, and when it was seen to be over. */
    private var wasRunning = false
    private var endedAt = NEVER

    /** Since when nothing has been heard of the access, neither good nor bad. */
    private var silentSince = NEVER

    /** Since when the glasses are on the cable without a picture. */
    private var darkSince = NEVER

    /** Glasses without a picture leave without a word: no display goes with them, and nobody may be talking to them. */
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    /** The glasses were just plugged in, which is what brought the app up. */
    private var plugged = false

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_UnrealVision)
        super.onCreate(savedInstanceState)
        VisionSession.init(this)
        ui = Ui.forPhone(this)
        wifi = WifiWatch(this) {
            // The one thing that was missing after a restart of the phone.
            if (wifi.connected && PrivilegedClient.isPaired) PrivilegedClient.ensureStarted(force = true)
            refresh()
        }
        page = PhonePage(ui, "Unreal Vision")
        page.action(R.drawable.uv_settings, "Настройки") { open(SettingsActivity::class.java) }
        val picture = buildPicture()
        val rest = buildRest()
        if (ui.landscape) {
            val halves = ui.row(Gravity.TOP)
            halves.clipChildren = false
            halves.addView(picture, ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
            halves.addView(rest, ui.lp(0, Ui.WRAP, 1f))
            page.column.addView(halves, ui.lp(Ui.MATCH))
        } else {
            page.column.addView(picture, ui.lp(Ui.MATCH, bottom = D.INSET))
            page.column.addView(rest, ui.lp(Ui.MATCH))
        }
        ui.spread(this, page)
    }

    override fun onStart() {
        super.onStart()
        wifi.start()
        VisionSession.addListener(listener)
        PrivilegedClient.addListener(listener)
        VrPlayback.addListener(listener)
        val gone = IntentFilter(UsbManager.ACTION_USB_DEVICE_DETACHED)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(unplugged, gone, RECEIVER_NOT_EXPORTED) else registerReceiver(unplugged, gone)
    }

    override fun onResume() {
        super.onResume()
        saved = SavedDesk.load(this)
        val scenery = VisionSession.prefs.scenery
        if (hero.scenery != scenery) {
            hero.scenery = scenery
            page.light(scenery)
        }
        // Reconnects to the helper process, or restarts it after a reboot (rate limited).
        PrivilegedClient.ensureStarted()
        // Attaching the glasses may have opened this activity, which grants access to them.
        if (VisionSession.usb.hasPermission()) VisionSession.usb.connect()
        if (intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            intent.action = null
            plugged = true
            // Into another port, maybe, while the page was away.
            darkSince = NEVER
            VisionSession.onGlassesPlugged()
        }
        refresh()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    override fun onPause() {
        // The user has gone somewhere else meanwhile: the remote is not to come up over that.
        plugged = false
        handler.removeCallbacks(takeOver)
        super.onPause()
    }

    override fun onStop() {
        wifi.stop()
        VisionSession.removeListener(listener)
        PrivilegedClient.removeListener(listener)
        VrPlayback.removeListener(listener)
        unregisterReceiver(unplugged)
        handler.removeCallbacksAndMessages(null)
        super.onStop()
    }

    // ------------------------------------------------------------ the picture and its words

    private fun buildPicture(): View {
        val plate = FrameLayout(this)
        plate.clipToOutline = true
        plate.background = ui.rounded(0xFF10121C.toInt(), D.END.toFloat())
        hero = HeroView(ui, VisionSession.prefs.scenery)
        plate.addView(hero, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))

        words = object : Settling(ui) {
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                super.onLayout(changed, l, t, r, b)
                hero.wordsTop = headline.top
            }
        }
        words.gravity = Gravity.BOTTOM
        // The picture keeps its room when the words need more of it: the card grows.
        val room = if (ui.short) 120 else 190
        words.setPadding(ui.dp(D.GUTTER), ui.dp(room), ui.dp(D.GUTTER), ui.dp(D.GUTTER))
        headline = ui.label("", D.SECTION.toFloat(), Palette.WHITE, bold = true)
        line = ui.label("", D.SMALL, 0xCCFFFFFF.toInt())
        words.addView(headline, ui.lp(Ui.MATCH))
        words.addView(line, ui.lp(Ui.MATCH, top = D.DENSE))
        button = StartButton(ui) { state?.button?.let { act(it) } }
        words.addView(button, ui.lp(Ui.MATCH, top = D.GUTTER))
        second = ui.label("", D.SMALL, Palette.WHITE, bold = true)
        second.gravity = Gravity.CENTER
        ui.action(second) { state?.second?.let { act(it) } }
        second.minimumHeight = ui.dp(48)
        give(second)
        words.addView(second, ui.lp(Ui.MATCH, top = D.TINY))
        saying = Swap(headline)
        telling = Swap(line)
        offering = Swap(second)
        plate.addView(words, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        words.minimumHeight = ui.dp(if (ui.short) 250 else (resources.configuration.screenHeightDp / 2).coerceIn(380, 470))
        return plate
    }

    private fun say(next: StartState) {
        val before = state
        state = next
        hero.light(next.lit)
        saying.text(headline, next.title)
        telling.text(line, next.line)
        if (next.button != null || next.busy) button.show(next.button?.title.orEmpty(), next.busy)
        button.visibility = if (next.button != null || next.busy) View.VISIBLE else View.GONE
        next.second?.let { offering.text(second, it.title) }
        second.visibility = if (next.second != null) View.VISIBLE else View.GONE
        if (before == null || before.title != next.title) headline.announceForAccessibility("${next.title}. ${next.line}")
    }

    // ------------------------------------------------------------ what lies below

    private fun buildRest(): View {
        val rest = Settling(ui)
        faultRow = ui.row()
        faultRow.background = ui.card(D.PLATE)
        ui.pad(faultRow, D.SPACE, D.GAP)
        val sign = ImageView(this)
        sign.setImageDrawable(ui.glyph(R.drawable.uv_warning, ui.p.WARN, 22))
        faultRow.addView(sign)
        faultTitle = ui.label("", D.SMALL, bold = true)
        faultRow.addView(faultTitle, ui.lp(0, Ui.WRAP, 1f, left = D.INSET, right = D.INSET))
        faultAction = ui.label("", D.SMALL, ui.p.ACCENT, bold = true)
        faultRow.addView(faultAction)
        ui.action(faultRow) { fault?.let { mend(it) } }
        faultRow.minimumHeight = ui.dp(56)
        faultRow.visibility = View.GONE
        faultSwap = Swap(faultRow)
        give(faultRow)
        rest.addView(faultRow, ui.lp(Ui.MATCH, bottom = D.INSET))

        desk = DeskPicture(ui)
        screens = Tile("Экраны", null) { open(ScreensActivity::class.java) }
        rest.addView(screens.wide(desk), ui.lp(Ui.MATCH, bottom = D.INSET))
        cinema = Tile("Кино и VR", R.drawable.uv_film) { open(VrPlayerActivity::class.java) }
        control = Tile("Управление", R.drawable.uv_mouse) { SettingsActivity.open(this, SettingsPage.CONTROL) }
        val pair = ui.row(Gravity.TOP)
        pair.clipChildren = false
        pair.addView(cinema.upright(), ui.lp(0, Ui.MATCH, 1f, right = D.INSET))
        pair.addView(control.upright(), ui.lp(0, Ui.MATCH, 1f))
        rest.addView(pair, ui.lp(Ui.MATCH))
        val journal = ui.label("Скопировать журнал", D.SMALL, ui.accentWords, bold = true)
        journal.gravity = Gravity.CENTER
        journal.minimumHeight = ui.dp(48)
        ui.action(journal) { Report.copy(this) }
        rest.addView(journal, ui.lp(Ui.MATCH, top = D.INSET))
        return rest
    }

    /** A card that leads somewhere, with a line on how things stand there. */
    private inner class Tile(private val name: String, private val icon: Int?, private val open: () -> Unit) {
        private val hint = ui.label("", D.CAPTION, ui.p.TEXT_DIM)
        private val swap = Swap(hint)
        private lateinit var card: LinearLayout

        private fun card(row: Boolean): LinearLayout = (if (row) ui.row() else ui.column()).also {
            it.background = ui.card(24f)
            ui.pad(it, D.SPACE)
            ui.action(it, open)
            give(it)
            card = it
        }

        fun wide(picture: View): View = card(row = true).also {
            it.addView(texts(), ui.lp(0, Ui.WRAP, 1f, right = D.SPACE))
            it.addView(picture, ui.lp(148, 72))
        }

        fun upright(): View = card(row = false).also {
            icon?.let { id -> it.addView(ui.mark(id), ui.lp(40, 40, bottom = D.INSET)) }
            it.addView(texts(), ui.lp(Ui.MATCH))
        }

        private fun texts(): View = ui.column().also {
            it.addView(ui.label(name, D.LEAD, bold = true))
            it.addView(hint, ui.lp(Ui.MATCH, top = D.TINY))
        }

        fun say(text: String) {
            swap.text(hint, text)
            card.contentDescription = "$name. $text"
        }
    }

    // ------------------------------------------------------------ how things stand

    private fun refresh() {
        val now = SystemClock.uptimeMillis()
        val running = VisionSession.active
        if (wasRunning && !running) {
            endedAt = now
            saved = SavedDesk.load(this)
        }
        wasRunning = running
        val ended = endedAt != NEVER && now - endedAt < StartState.ENDED_MS
        val windows = if (running) {
            val open = VisionSession.windows
            (listOfNotNull(open.focused) + open.windows.filter { it !== open.focused }).map { it.title }
        } else {
            saved?.takeIf { VisionSession.prefs.restoreDesk }?.let { desk ->
                val front = desk.windows.getOrNull(desk.focused)
                (listOfNotNull(front) + desk.windows.asReversed().filter { it !== front }).map { it.title }
            }.orEmpty()
        }

        val access = access(now)
        val glasses = VisionSession.glassesDisplay != null
        val wired = !glasses && VisionSession.usb.isPresent
        if (!wired) darkSince = NEVER else if (darkSince == NEVER) darkSince = now
        // The picture takes its time after the cable, and goes away for a moment on the way to 3D.
        val dark = wired && now - darkSince >= DARK_MS
        say(
            StartState.of(
                Situation(
                    access, glasses = glasses, dark = dark, running = running, ended = ended,
                    windows = windows.map { it.ifEmpty { "Окно" } }, autoStart = VisionSession.prefs.autoStart,
                    reason = PrivilegedClient.lastError,
                ),
            ),
        )
        show(Fault.worst(faults(access, running)))
        sayWhatIsBelow(running)

        handler.removeCallbacks(later)
        if (ended) handler.postDelayed(later, endedAt + StartState.ENDED_MS - now)
        else if (wired && !dark) handler.postDelayed(later, darkSince + DARK_MS - now)
        else if (silentSince != NEVER) handler.postDelayed(later, SILENCE_MS)
        if (plugged && running) {
            // The picture lights up first, then the phone becomes the remote.
            plugged = false
            handler.postDelayed(takeOver, LIGHT_UP_MS)
        }
    }

    private fun access(now: Long): Access {
        val client = PrivilegedClient
        val silent = client.state == PrivilegedClient.State.STOPPED && client.lastError == null && !client.stoppedByUser
        if (!silent) silentSince = NEVER else if (silentSince == NEVER) silentSince = now
        return AccessFacts(
            ready = client.isReady, starting = client.state == PrivilegedClient.State.STARTING, paired = client.isPaired,
            workedOnce = client.canStartAlone, stoppedByUser = client.stoppedByUser, wifi = wifi.connected,
            reachable = client.localPortSeen, failed = client.lastError != null, overdue = silent && now - silentSince >= SILENCE_MS,
        ).access
    }

    private fun faults(access: Access, running: Boolean): Set<Fault> {
        val found = HashSet<Fault>()
        val usb = VisionSession.usb
        val prefs = VisionSession.prefs
        if (CrashNote.crashed) found += Fault.CRASHED
        if (running && access != Access.READY && access != Access.STARTING) found += Fault.ACCESS
        if (usb.isPresent && !usb.isConnected && !usb.hasPermission()) found += Fault.GLASSES
        val wanted = prefs.volumeKeysAsButtons || VisionSession.devices.devices.any { !it.taken && (it.kind == NodeKind.MOUSE || it.kind == NodeKind.TOUCHPAD) }
        // With the right to change settings the app sees to this service by itself.
        if (wanted && VisionAccessibilityService.instance == null && !PrivilegedClient.canStartAlone) found += Fault.CONTROLS
        if (access == Access.READY) for (grant in AutoSetup.due(this, prefs)) found += when (grant) {
            Grant.NOTIFICATIONS -> Fault.NOTIFICATIONS
            Grant.OVERLAY -> Fault.OVERLAY
        }
        return found
    }

    private fun show(next: Fault?) {
        if (next == fault) return
        fault = next
        faultRow.visibility = if (next == null) View.GONE else View.VISIBLE
        next ?: return
        faultSwap.to(next) {
            faultTitle.text = next.title
            faultAction.text = next.action
            faultRow.contentDescription = "${next.title}. ${next.action}"
        }
    }

    private fun sayWhatIsBelow(running: Boolean) {
        val shown = when {
            running && !VisionSession.keeper.waiting -> VisionSession.windows.desk.screens
            saved == null || !VisionSession.prefs.restoreDesk -> DeskPicture.screensOf(VisionSession.prefs.firstScreens)
            else -> saved?.screens.orEmpty()
        }
        desk.screens = shown
        screens.say(if (shown.isEmpty()) "Окна стоят сами по себе" else Words.count(shown.size, "экран", "экрана", "экранов") + (if (shown.size == 1) " перед вами" else " вокруг вас"))
        cinema.say(if (VrPlayback.active) "Сейчас: ${VrPlayback.title.ifEmpty { "видео" }}" else "Фильмы в 3D и видео вокруг вас")
        VisionSession.devices.look()
        control.say(DeviceList.names(VisionSession.devices.devices).ifEmpty { "Мышь, клавиатура, голова или телефон" })
    }

    // ------------------------------------------------------------ what can be done

    private fun act(move: StartMove) = when (move) {
        StartMove.SET_UP -> open(SetupActivity::class.java)
        StartMove.LOOK, StartMove.BEGIN, StartMove.RESUME, StartMove.REMOTE -> open(ControllerActivity::class.java)
        StartMove.WIFI -> openSettings(Intent(Settings.Panel.ACTION_WIFI))
        StartMove.COMPUTER -> startActivity(AccessSetupActivity.at(this, AccessSetupActivity.COMPUTER))
        StartMove.REASON -> startActivity(AccessSetupActivity.at(this, AccessSetupActivity.JOURNAL))
        StartMove.SWITCH_ON, StartMove.RETRY -> PrivilegedClient.ensureStarted(userInitiated = true)
        StartMove.AFRESH -> {
            SavedDesk.forget(this)
            open(ControllerActivity::class.java)
        }
        StartMove.END -> VisionSession.stop()
    }

    private fun mend(what: Fault) {
        when (what) {
            Fault.CRASHED -> {
                CrashNote.told()
                startActivity(AccessSetupActivity.at(this, AccessSetupActivity.JOURNAL))
            }
            Fault.ACCESS -> open(if (PrivilegedClient.isPaired) AccessSetupActivity::class.java else SetupActivity::class.java)
            Fault.GLASSES -> VisionSession.usb.requestPermission()
            Fault.CONTROLS -> openSettings(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Fault.OVERLAY -> allow(Grant.OVERLAY, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            Fault.NOTIFICATIONS ->
                allow(Grant.NOTIFICATIONS, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    /** Takes [grant] itself, or leads to the [page] of the phone's settings where the user gives it. */
    private fun allow(grant: Grant, page: Intent) {
        val prefs = VisionSession.prefs
        AutoSetup.give(this, prefs, listOf(grant)) {
            if (isDestroyed) return@give
            if (!AutoSetup.has(this, grant)) {
                // From here on it is the user's decision, and not brought up again.
                prefs.grantsGiven = Grant.remember(prefs.grantsGiven, listOf(grant))
                openSettings(page)
            }
            refresh()
        }
    }

    private fun open(page: Class<out Activity>) = startActivity(Intent(this, page))

    private fun openSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: android.content.ActivityNotFoundException) {
            VisionSession.showMessage("Этой страницы настроек на телефоне нет.")
        }
    }

    private companion object {
        const val NEVER = -1L

        /** Finding a helper that runs already takes no longer. */
        const val SILENCE_MS = 6_000L

        /** By then a port that can has shown a picture. */
        const val DARK_MS = 5_000L
        const val LIGHT_UP_MS = 900L
    }
}
