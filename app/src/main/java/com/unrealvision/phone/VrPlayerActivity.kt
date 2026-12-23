package com.unrealvision.phone

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.InputType
import android.text.TextUtils
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.R
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Palette
import com.unrealvision.ui.PhonePage
import com.unrealvision.ui.Slider
import com.unrealvision.ui.Ui
import com.unrealvision.ui.spread
import com.unrealvision.vr.VrFormat
import com.unrealvision.vr.VrPlayback
import java.util.Locale
import com.unrealvision.ui.Design as D

/**
 * The phone's remote for the cinema: open a file or a link, choose how the picture is laid out,
 * play, pause and seek. The picture itself is on the glasses; playback goes on when this screen is
 * left or the phone's screen goes dark.
 */
class VrPlayerActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var page: PhonePage
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var naming: Swap
    private lateinit var playButton: ImageButton
    private lateinit var seek: Slider
    private lateinit var time: TextView
    private lateinit var transport: View
    private lateinit var options: View
    private lateinit var formatRow: LinearLayout
    private lateinit var formatValue: TextView
    private lateinit var begin: LinearLayout
    private lateinit var pick: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var seeking = false
    private val listener: () -> Unit = { refresh() }
    private val ticker = object : Runnable {
        override fun run() {
            refreshPosition()
            handler.postDelayed(this, 500L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VisionSession.init(this)
        ui = Ui.forPhone(this)
        page = PhonePage(ui, "Кино и VR") { finishAfterTransition() }
        val left = buildPicture()
        val right = buildRest()
        if (ui.landscape) {
            val halves = ui.row(Gravity.TOP)
            halves.addView(left, ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
            halves.addView(right, ui.lp(0, Ui.WRAP, 1f))
            page.column.addView(halves, ui.lp(Ui.MATCH))
        } else {
            page.column.addView(left, ui.lp(Ui.MATCH, bottom = D.INSET))
            page.column.addView(right, ui.lp(Ui.MATCH))
        }
        ui.spread(this, page)
        if (savedInstanceState == null) intent?.data?.let { openLent(it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.data?.let { openLent(it) }
    }

    override fun onResume() {
        super.onResume()
        VisionSession.setPhoneActivity(this)
        VrPlayback.addListener(listener)
        VisionSession.addListener(listener)
        handler.post(ticker)
        refresh()
    }

    override fun onPause() {
        VrPlayback.removeListener(listener)
        VisionSession.removeListener(listener)
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    // ------------------------------------------------------------ what is on

    private fun buildPicture(): View {
        val plate = FrameLayout(this)
        plate.clipToOutline = true
        plate.background = ui.rounded(0xFF0B0916.toInt(), D.END.toFloat())
        val hall = CinemaPicture(ui)
        plate.addView(hall, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        val words = ui.column()
        words.gravity = Gravity.BOTTOM
        words.setPadding(ui.dp(D.GUTTER), ui.dp(if (ui.short) 110 else 190), ui.dp(D.GUTTER), ui.dp(D.GUTTER))
        title = ui.label("", D.HEAD, Palette.WHITE, bold = true)
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        words.addView(title, ui.lp(Ui.MATCH))
        status = ui.label("", D.SMALL, 0xCCFFFFFF.toInt())
        words.addView(status, ui.lp(Ui.MATCH, top = D.TINY))
        naming = Swap(words)
        plate.addView(words, FrameLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        words.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> hall.floorAt = (title.top.toFloat() / v.height.coerceAtLeast(1)).coerceIn(0.3f, 1f) }
        return plate
    }

    // ------------------------------------------------------------ what can be done with it

    private fun buildRest(): View {
        val rest = Settling(ui)
        transport = buildTransport()
        rest.addView(transport, ui.lp(Ui.MATCH, bottom = D.INSET))
        begin = ui.row()
        begin.background = ui.card()
        ui.pad(begin, D.SPACE, D.GAP)
        begin.addView(ui.label("Начните, и видео появится в очках.", D.SMALL), ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
        val start = ui.button("Начать", size = D.SMALL) { startActivity(Intent(this, ControllerActivity::class.java)) }
        start.minimumHeight = ui.dp(48)
        begin.addView(start)
        rest.addView(begin, ui.lp(Ui.MATCH, bottom = D.INSET))
        options = buildOptions()
        rest.addView(options, ui.lp(Ui.MATCH, bottom = D.INSET))
        pick = ui.button("Выбрать видео", accent = true, size = D.LEAD) { pickFile() }
        pick.minimumHeight = ui.dp(56)
        rest.addView(pick, ui.lp(Ui.MATCH, top = D.TINY, bottom = D.GAP))
        val link = ui.button("Открыть по ссылке", size = D.LEAD) { askLink() }
        link.minimumHeight = ui.dp(56)
        rest.addView(link, ui.lp(Ui.MATCH))
        return rest
    }

    private fun buildTransport(): View {
        val card = ui.column()
        card.background = ui.card()
        ui.pad(card, D.SPACE, D.INSET)
        seek = Slider(ui, 0, 12f) { fraction, done ->
            seeking = !done
            time.text = formatTime((VrPlayback.durationMs * fraction).toLong(), VrPlayback.durationMs)
            if (done) VrPlayback.seekTo(fraction)
        }
        seek.contentDescription = "Место в видео"
        card.addView(seek, ui.lp(Ui.MATCH))
        time = ui.label("", D.CAPTION, ui.p.TEXT_DIM)
        time.typeface = D.digits
        time.gravity = Gravity.CENTER
        card.addView(time, ui.lp(Ui.MATCH))
        val keys = ui.row(Gravity.CENTER)
        keys.addView(ui.icon(R.drawable.uv_rewind, "Назад на 10 секунд") { VrPlayback.seekBy(-10_000) }, ui.lp(56, 56))
        playButton = ui.icon(R.drawable.uv_pause, "Пауза", ui.p.INK) { VrPlayback.togglePlay() }
        playButton.background = ui.pressable(ui.p.KEY, ui.p.DOWN, D.CAPSULE)
        keys.addView(playButton, ui.lp(72, 72, left = D.GUTTER, right = D.GUTTER))
        keys.addView(ui.icon(R.drawable.uv_ahead, "Вперёд на 10 секунд") { VrPlayback.seekBy(10_000) }, ui.lp(56, 56))
        card.addView(keys, ui.lp(Ui.MATCH, top = D.INSET, bottom = D.GAP))
        return card
    }

    private fun buildOptions(): View {
        val card = ui.column()
        card.background = ui.card()
        card.clipToOutline = true
        fun row(name: String, colour: Int = ui.p.TEXT, run: () -> Unit): LinearLayout {
            if (card.childCount > 0) card.addView(ui.rule(), LinearLayout.LayoutParams(Ui.MATCH, 1).also { it.leftMargin = ui.dp(D.SPACE) })
            val row = ui.row()
            ui.pad(row, D.SPACE, D.TINY)
            row.addView(ui.label(name, D.LEAD, colour), ui.lp(0, Ui.WRAP, 1f, right = D.INSET))
            row.contentDescription = name
            row.background = ui.pressable(0, ui.p.FILL, 0f)
            ui.action(row, run)
            row.minimumHeight = ui.dp(56)
            card.addView(row, ui.lp(Ui.MATCH))
            return row
        }
        formatValue = ui.label("", D.SMALL, ui.p.TEXT_DIM)
        formatValue.gravity = Gravity.END
        formatRow = row("Вид картинки") { chooseFormat() }
        formatRow.addView(formatValue, ui.lp(0, Ui.WRAP, 1.3f, right = D.GAP))
        formatRow.addView(ui.onward())
        row("Вперёд — туда, куда смотрю") { VisionSession.recenterView() }
        row("Закрыть видео", ui.p.DANGER) { VrPlayback.close() }
        return card
    }

    private fun chooseFormat() {
        val sheet = Sheet(ui, page, "Вид картинки")
        val now = if (VrPlayback.autoFormat) null else VrPlayback.format
        for ((name, format) in listOf<Pair<String, VrFormat?>>("Определить самому" to null) + VrFormat.CHOICES) {
            sheet.row(if (format == now) R.drawable.uv_check else 0, name, chosen = format == now) { VrPlayback.setFormat(format) }
        }
        sheet.end()
        sheet.show()
    }

    // ------------------------------------------------------------ opening

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PICK_VIDEO || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (ignored: SecurityException) {
        }
        open(uri)
    }

    private fun pickFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("video/*")
        @Suppress("DEPRECATION")
        startActivityForResult(intent, PICK_VIDEO)
    }

    private fun askLink() = Sheet.input(
        ui, page, "Видео по ссылке", "Нужна ссылка на само видео, а не на страницу с ним.", "https://",
        InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI, "Открыть",
    ) { text ->
        if (text.isNotEmpty()) open(Uri.parse(text))
        text.isNotEmpty()
    }

    /**
     * A film from another app is lent to this page only, but the player goes on when the page is
     * closed and reads it anew at every jump: the app passes the loan on to itself.
     */
    private fun openLent(uri: Uri) {
        try {
            if (uri.scheme == "content") grantUriPermission(packageName, uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            Log.i("UnrealVision", "the film may not be passed on: $e")
        }
        open(uri)
    }

    private fun open(uri: Uri) = VrPlayback.open(this, uri, displayName(uri))

    private fun displayName(uri: Uri): String {
        if (uri.scheme == "content") {
            try {
                contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) return cursor.getString(0) ?: ""
                }
            } catch (ignored: Exception) {
            }
        }
        return uri.lastPathSegment ?: uri.toString()
    }

    // ------------------------------------------------------------ state

    private fun refresh() {
        val active = VrPlayback.active
        val name = if (active) VrPlayback.title.ifEmpty { "Видео" } else "Кинозал на диване"
        val line = VrPlayback.error ?: when {
            !active -> "Фильмы, 3D и видео вокруг вас"
            VisionSession.glassesDisplay == null -> "Подключите очки, и видео появится в них."
            else -> ""
        }
        naming.to(name to line) {
            title.text = name
            status.text = line
            status.visibility = if (line.isEmpty()) View.GONE else View.VISIBLE
        }
        val format = VrFormat.CHOICES.firstOrNull { it.second == VrPlayback.format }?.first.orEmpty()
        formatValue.text = if (VrPlayback.autoFormat) "Само: ${format.lowercase()}" else format
        formatRow.contentDescription = "Вид картинки. ${formatValue.text}"
        transport.visibility = if (active) View.VISIBLE else View.GONE
        options.visibility = transport.visibility
        begin.visibility = if (active && !VisionSession.active && VisionSession.glassesDisplay != null) View.VISIBLE else View.GONE
        pick.text = if (active) "Выбрать другое видео" else "Выбрать видео"
        playButton.setImageDrawable(ui.glyph(if (VrPlayback.isPlaying) R.drawable.uv_pause else R.drawable.uv_play, ui.p.INK, 28))
        playButton.contentDescription = if (VrPlayback.isPlaying) "Пауза" else "Играть"
        refreshPosition()
    }

    private fun refreshPosition() {
        if (seeking) return
        val duration = VrPlayback.durationMs
        val position = VrPlayback.positionMs
        seek.value = if (duration > 0) position.toFloat() / duration else 0f
        time.text = formatTime(position, duration)
    }

    private fun formatTime(positionMs: Long, durationMs: Long): String {
        fun clock(ms: Long): String {
            val seconds = ms / 1000
            return if (seconds >= 3600) {
                String.format(Locale.US, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
            } else {
                String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60)
            }
        }
        return if (durationMs > 0) "${clock(positionMs)} / ${clock(durationMs)}" else clock(positionMs)
    }

    private companion object {
        const val PICK_VIDEO = 41
    }
}
