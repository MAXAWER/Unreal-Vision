package com.unrealvision.phone

import android.app.Activity
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.unrealvision.R
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
import com.unrealvision.ui.Form
import com.unrealvision.ui.Palette
import com.unrealvision.ui.Slider
import com.unrealvision.ui.Ui
import com.unrealvision.vr.VrFormat
import com.unrealvision.vr.VrPlayback
import java.util.Locale

/**
 * The phone's remote for the VR player: open a file or a link, choose how the picture is laid
 * out, play, pause and seek. The picture itself is on the glasses; playback goes on when this
 * screen is left or the phone's screen goes dark.
 */
class VrPlayerActivity : Activity() {
    private lateinit var ui: Ui
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var playButton: ImageButton
    private lateinit var seek: Slider
    private lateinit var form: Form
    private lateinit var time: TextView
    private lateinit var controls: View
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
        val root = ui.column()
        root.setPadding(ui.dp(D.SPACE), ui.dp(D.INSET), ui.dp(D.SPACE), 0)
        root.addView(ui.header("VR-плеер") { finish() }, ui.lp(Ui.MATCH, left = D.TINY, right = D.TINY, bottom = D.SPACE))
        val page = ui.column()
        page.setPadding(0, 0, 0, ui.dp(D.END))

        // What is on: a picture of it, its name, and the transport below.
        val stage = ui.column()
        stage.gravity = Gravity.CENTER
        stage.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF3A2A6B.toInt(), 0xFF7A3A78.toInt(), 0xFFC9596B.toInt()))
            .also { it.cornerRadius = ui.dp(D.WINDOW).toFloat() }
        ui.pad(stage, D.GUTTER, D.SECTION)
        val symbol = ImageView(this)
        symbol.setImageDrawable(ui.glyph(R.drawable.uv_headset, Palette.WHITE, 72))
        stage.addView(symbol)
        title = ui.label("", D.HEAD, Palette.WHITE, bold = true)
        title.gravity = Gravity.CENTER
        title.maxLines = 2
        title.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        stage.addView(title, ui.lp(Ui.MATCH, top = D.INSET))
        status = ui.label("", D.SMALL, 0xCCFFFFFF.toInt())
        status.gravity = Gravity.CENTER
        stage.addView(status, ui.lp(Ui.MATCH, top = D.TINY))
        page.addView(stage, ui.lp(Ui.MATCH))

        val panel = ui.column()
        seek = Slider(ui, 0, 12f) { fraction, done ->
            seeking = !done
            time.text = formatTime((VrPlayback.durationMs * fraction).toLong(), VrPlayback.durationMs)
            if (done) VrPlayback.seekTo(fraction)
        }
        seek.contentDescription = "Место в видео"
        panel.addView(seek, ui.lp(Ui.MATCH, top = D.GAP))
        time = ui.label("", D.CAPTION, ui.p.TEXT_DIM)
        time.typeface = D.digits
        time.gravity = Gravity.CENTER
        panel.addView(time, ui.lp(Ui.MATCH))
        val transport = ui.row(Gravity.CENTER)
        transport.addView(ui.icon(R.drawable.uv_rewind, "Назад на 10 секунд") { VrPlayback.seekBy(-10_000) }, ui.lp(56, 56))
        playButton = ui.icon(R.drawable.uv_pause, "Пауза", ui.p.INK) { VrPlayback.togglePlay() }
        playButton.background = ui.pressable(ui.p.KEY, ui.p.DOWN, D.CAPSULE)
        transport.addView(playButton, ui.lp(72, 72, left = D.GUTTER, right = D.GUTTER))
        transport.addView(ui.icon(R.drawable.uv_ahead, "Вперёд на 10 секунд") { VrPlayback.seekBy(10_000) }, ui.lp(56, 56))
        panel.addView(transport, ui.lp(Ui.MATCH, top = D.INSET, bottom = D.GUTTER))

        form = Form(ui)
        form.choice("Формат", listOf<Pair<String, VrFormat?>>("Авто" to null) + VrFormat.CHOICES, { if (VrPlayback.autoFormat) null else VrPlayback.format }) {
            VrPlayback.setFormat(it)
        }
        form.action("Вперёд — туда, куда смотрю") { VisionSession.recenterView() }
        form.action("Закрыть видео", danger = true) { VrPlayback.close() }
        form.gap()
        panel.addView(form.column, ui.lp(Ui.MATCH))
        controls = panel
        page.addView(panel, ui.lp(Ui.MATCH))

        val open = ui.row()
        open.addView(ui.button("Открыть файл", accent = true, size = D.LEAD) { pickFile() }, ui.lp(0, D.ACTION, 1f, right = D.GAP))
        open.addView(ui.button("Ссылка", size = D.LEAD) { askLink() }, ui.lp(0, D.ACTION, 1f))
        page.addView(open, ui.lp(Ui.MATCH, top = D.SPACE))
        page.addView(
            ui.label(
                "Фильм встанет экраном с размером и расстоянием из настроек. Видео 360° и VR180 окружит вас — оглядывайтесь.",
                D.CAPTION, ui.p.TEXT_DIM,
            ),
            ui.lp(Ui.MATCH, top = D.INSET, left = D.SPACE, right = D.SPACE),
        )
        val scroll = android.widget.ScrollView(this)
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(page)
        root.addView(scroll, ui.lp(Ui.MATCH, 0, 1f))
        ui.install(this, root)

        intent?.data?.let { open(it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.data?.let { open(it) }
    }

    override fun onResume() {
        super.onResume()
        VisionSession.setPhoneActivity(this)
        VrPlayback.addListener(listener)
        handler.post(ticker)
        refresh()
    }

    override fun onPause() {
        VrPlayback.removeListener(listener)
        handler.removeCallbacks(ticker)
        super.onPause()
    }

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

    private fun askLink() {
        val content = ui.column()
        val input = ui.field("https://…/video.mp4 или .m3u8")
        content.addView(input, LinearLayout.LayoutParams(Ui.MATCH, Ui.WRAP))
        content.setPadding(ui.dp(D.GUTTER), 0, ui.dp(D.GUTTER), 0)
        android.app.AlertDialog.Builder(this)
            .setTitle("Видео по ссылке")
            .setMessage("Прямая ссылка на файл MP4/MKV/WebM или поток HLS/DASH. Страницы YouTube так не открыть — 3D-ролики YouTube смотрите в самом YouTube с включённым «3D-видео».")
            .setView(content)
            .setPositiveButton("Открыть") { _, _ ->
                val text = input.text.toString().trim()
                if (text.isNotEmpty()) open(Uri.parse(text))
            }
            .setNegativeButton("Отмена", null)
            .show()
    }

    private fun open(uri: Uri) {
        VrPlayback.open(this, uri, displayName(uri))
        if (!VisionSession.active) {
            status.text = "Нажмите «Начать» на главном экране — видео появится в очках."
        }
    }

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

    private fun refresh() {
        val active = VrPlayback.active
        title.text = if (active) VrPlayback.title.ifEmpty { "Видео" } else "Кино вокруг вас"
        val size = if (VrPlayback.videoWidth > 0) "${VrPlayback.videoWidth}×${VrPlayback.videoHeight}" else ""
        status.text = VrPlayback.error ?: if (active) {
            val name = VrFormat.CHOICES.firstOrNull { it.second == VrPlayback.format }?.first ?: ""
            listOf(size, if (VrPlayback.autoFormat) "авто: $name" else name).filter { it.isNotEmpty() }.joinToString(" · ")
        } else {
            "Обычные фильмы, 3D, видео 360° и VR180"
        }
        controls.visibility = if (active) View.VISIBLE else View.GONE
        playButton.setImageDrawable(ui.glyph(if (VrPlayback.isPlaying) R.drawable.uv_pause else R.drawable.uv_play, ui.p.INK, 28))
        playButton.contentDescription = if (VrPlayback.isPlaying) "Пауза" else "Играть"
        form.refresh()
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
