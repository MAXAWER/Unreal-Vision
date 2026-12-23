package com.unrealvision.vr

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Surface
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer

/**
 * The VR player's playback, kept apart from any screen: it goes on while the phone's screen is
 * dark or shows something else. The picture goes to [VrView] on the glasses, which the session
 * puts up while something is open here. All on the main thread.
 */
object VrPlayback {
    private const val TAG = "UnrealVision"

    private var player: ExoPlayer? = null
    private var surface: Surface? = null
    private val listeners = ArrayList<() -> Unit>()
    private val handler = Handler(Looper.getMainLooper())

    /** Called whenever something opens, closes, or the picture's layout changes. */
    var onChanged: (() -> Unit)? = null

    var title = ""
        private set
    var uri: Uri? = null
        private set

    /** The layout in use, and whether it was guessed (true) or chosen by the user. */
    var format: VrFormat = VrFormat.FLAT_2D
        private set
    var autoFormat = true
        private set
    var videoWidth = 0
        private set
    var videoHeight = 0
        private set

    /** The last playback error, for the screen to show; null while there is none. */
    var error: String? = null
        private set

    val active: Boolean get() = player != null
    val isPlaying: Boolean get() = player?.isPlaying == true
    val positionMs: Long get() = player?.currentPosition?.coerceAtLeast(0L) ?: 0L
    val durationMs: Long get() = player?.duration?.takeIf { it > 0 } ?: 0L

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    /** Opens [source] (a file, content or http(s) link) named [name], replacing what played. */
    fun open(context: Context, source: Uri, name: String) {
        release()
        title = name
        uri = source
        error = null
        videoWidth = 0
        videoHeight = 0
        autoFormat = true
        format = VrFormat.guess(name, 0, 0)
        val created = ExoPlayer.Builder(context.applicationContext).build()
        created.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width <= 0 || videoSize.height <= 0) return
                videoWidth = (videoSize.width * videoSize.pixelWidthHeightRatio).toInt()
                videoHeight = videoSize.height
                if (autoFormat) format = VrFormat.guess(title, videoWidth, videoHeight)
                changed()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) = notifyListeners()

            override fun onPlaybackStateChanged(playbackState: Int) = notifyListeners()

            override fun onPlayerError(failure: PlaybackException) {
                Log.w(TAG, "VR playback failed", failure)
                error = "Не удалось воспроизвести: ${failure.errorCodeName}"
                notifyListeners()
            }
        })
        created.setMediaItem(MediaItem.fromUri(source))
        created.repeatMode = Player.REPEAT_MODE_OFF
        surface?.let { created.setVideoSurface(it) }
        created.prepare()
        created.playWhenReady = true
        player = created
        changed()
    }

    /** The glasses' picture is ready to take the video. */
    fun onSurface(target: Surface) {
        surface = target
        player?.setVideoSurface(target)
    }

    /** The picture that drew on [target] is gone; often only after the next one has come. */
    fun onSurfaceGone(target: Surface) {
        if (surface !== target) return
        surface = null
        player?.clearVideoSurface()
    }

    /** Uses [chosen] as the layout, or guesses it again with null. */
    fun setFormat(chosen: VrFormat?) {
        autoFormat = chosen == null
        format = chosen ?: VrFormat.guess(title, videoWidth, videoHeight)
        changed()
    }

    /** Also a film that is still loading and would begin by itself; [togglePlay] goes on. */
    fun pause() {
        player?.playWhenReady = false
    }

    fun togglePlay() {
        val current = player ?: return
        if (current.playbackState == Player.STATE_ENDED) current.seekTo(0)
        current.playWhenReady = !current.playWhenReady
        notifyListeners()
    }

    fun seekBy(deltaMs: Long) {
        val current = player ?: return
        current.seekTo((current.currentPosition + deltaMs).coerceIn(0L, durationMs.takeIf { it > 0 } ?: Long.MAX_VALUE))
    }

    fun seekTo(fraction: Float) {
        val current = player ?: return
        val duration = durationMs
        if (duration > 0) current.seekTo((duration * fraction.coerceIn(0f, 1f)).toLong())
    }

    /** Stops and forgets what played; the glasses go back to the scene. */
    fun close() {
        release()
        title = ""
        uri = null
        error = null
        changed()
    }

    private fun release() {
        val current = player ?: return
        player = null
        current.clearVideoSurface()
        current.release()
    }

    private fun changed() {
        onChanged?.invoke()
        notifyListeners()
    }

    private fun notifyListeners() {
        handler.post { for (listener in ArrayList(listeners)) listener() }
    }
}
