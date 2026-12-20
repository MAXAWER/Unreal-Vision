package com.unrealvision.phone

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.unrealvision.session.VisionSession
import com.unrealvision.ui.Design as D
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
    private lateinit var playButton: TextView
    private lateinit var seek: SeekBar
    private lateinit var time: TextView
    private lateinit var controls: View
    private val formatChips = ArrayList<Pair<VrFormat?, TextView>>()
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
        root.setPadding(ui.dp(D.GUTTER), ui.dp(D.INSET), ui.dp(D.GUTTER), ui.dp(D.INSET))
        root.addView(ui.header("VR-плеер") { finish() }, ui.lp(Ui.MATCH, bottom = D.INSET))

        val open = ui.row()
        open.addView(ui.button("Открыть файл", accent = true) { pickFile() }, ui.lp(0, Ui.WRAP, 1f, right = D.GAP))
        open.addView(ui.button("Ссылка") { askLink() }, ui.lp(0, Ui.WRAP, 1f))
        root.addView(open, ui.lp(Ui.MATCH))

        title = ui.label("", D.BODY, bold = true)
        root.addView(title, ui.lp(Ui.MATCH, top = D.INSET))
        status = ui.label("", D.CAPTION, ui.p.TEXT_DIM)
        root.addView(status, ui.lp(Ui.MATCH, top = D.TINY))

        val panel = ui.column()
        val buttons = ui.row()
        buttons.addView(ui.button("−10 с") { VrPlayback.seekBy(-10_000) }, ui.lp(0, Ui.WRAP, 1f, right = D.GAP))
        playButton = ui.button("Пауза", accent = true) { VrPlayback.togglePlay() }
        buttons.addView(playButton, ui.lp(0, Ui.WRAP, 1f, right = D.GAP))
        buttons.addView(ui.button("+10 с") { VrPlayback.seekBy(10_000) }, ui.lp(0, Ui.WRAP, 1f))
        panel.addView(buttons, ui.lp(Ui.MATCH, top = D.INSET))

        seek = SeekBar(this)
        seek.max = SEEK_STEPS
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) time.text = formatTime(VrPlayback.durationMs * progress / SEEK_STEPS, VrPlayback.durationMs)
            }

            override fun onStartTrackingTouch(bar: SeekBar) {
                seeking = true
            }

            override fun onStopTrackingTouch(bar: SeekBar) {
                seeking = false
                VrPlayback.seekTo(bar.progress.toFloat() / SEEK_STEPS)
            }
        })
        panel.addView(seek, ui.lp(Ui.MATCH, top = D.GAP))
        time = ui.label("", D.CAPTION, ui.p.TEXT_DIM)
        panel.addView(time, ui.lp(Ui.MATCH))

        panel.addView(ui.label("Формат", D.BODY, bold = true), ui.lp(Ui.MATCH, top = D.INSET))
        val chips = ui.flow(2, equal = true)
        val choices: List<Pair<String, VrFormat?>> = listOf("Авто" to null) + VrFormat.CHOICES
        for ((name, format) in choices) {
            val chip = ui.chip(name, false) { VrPlayback.setFormat(format) }
            ui.pad(chip, D.TINY, D.TINY)
            chips.addView(chip)
            formatChips += format to chip
        }
        panel.addView(chips, ui.lp(Ui.MATCH, top = D.GAP))

        val bottom = ui.row()
        bottom.addView(ui.button("Вперёд — сюда") { VisionSession.recenterView() }, ui.lp(0, Ui.WRAP, 1f, right = D.GAP))
        bottom.addView(ui.button("Закрыть") { VrPlayback.close() }, ui.lp(0, Ui.WRAP, 1f))
        panel.addView(bottom, ui.lp(Ui.MATCH, top = D.INSET))
        panel.addView(
            ui.label(
                "Плоские фильмы показываются на экране с размером и расстоянием из настроек «Размер, расстояние и объём». " +
                    "Видео 360° и 180° окружают вас — оглядывайтесь. «Вперёд — сюда» делает передом то, куда вы смотрите. " +
                    "Очки сами переходят в 3D-режим.",
                D.CAPTION, ui.p.TEXT_DIM,
            ),
            ui.lp(Ui.MATCH, top = D.INSET),
        )
        controls = panel
        val scroll = android.widget.ScrollView(this)
        scroll.addView(panel)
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
            status.text = "Запустите вывод на очки на главном экране — видео появится в очках."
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
        title.text = if (active) VrPlayback.title.ifEmpty { "Видео" } else "Ничего не открыто"
        val size = if (VrPlayback.videoWidth > 0) "${VrPlayback.videoWidth}×${VrPlayback.videoHeight}" else ""
        status.text = VrPlayback.error ?: if (active) {
            val name = VrFormat.CHOICES.firstOrNull { it.second == VrPlayback.format }?.first ?: ""
            listOf(size, if (VrPlayback.autoFormat) "авто: $name" else name).filter { it.isNotEmpty() }.joinToString(" · ")
        } else {
            "Откройте видео: файл на телефоне или ссылку. Поддерживаются 2D, 3D (SBS, верх-низ), 360° и VR180."
        }
        controls.visibility = if (active) View.VISIBLE else View.GONE
        playButton.text = if (VrPlayback.isPlaying) "Пауза" else "Играть"
        for ((format, chip) in formatChips) {
            val selected = if (format == null) VrPlayback.autoFormat else !VrPlayback.autoFormat && VrPlayback.format == format
            ui.setChipSelected(chip, selected)
        }
        refreshPosition()
    }

    private fun refreshPosition() {
        if (seeking) return
        val duration = VrPlayback.durationMs
        val position = VrPlayback.positionMs
        seek.progress = if (duration > 0) (position * SEEK_STEPS / duration).toInt() else 0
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
        const val SEEK_STEPS = 1000
    }
}
