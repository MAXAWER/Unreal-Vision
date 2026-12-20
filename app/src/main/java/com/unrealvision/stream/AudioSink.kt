package com.unrealvision.stream

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.util.Log

/**
 * Plays the PC's sound: 48 kHz PCM from [AudioPacket]s through a [AudioJitter] of about
 * [TARGET_MILLIS], into a low-latency [AudioTrack] fed by its own thread.
 */
class AudioSink {
    @Volatile private var jitter: AudioJitter? = null
    @Volatile private var running = true
    private val thread = Thread(::play, "uvlink-audio")
    private var track: AudioTrack? = null // playback thread only
    private var trackChannels = 0

    fun start() = thread.start()

    /** Network thread. */
    fun push(packet: AudioPacket) {
        val j = jitter ?: synchronized(this) {
            jitter ?: AudioJitter(AudioJitter.packetsFor(TARGET_MILLIS, packet.frames)).also { jitter = it }
        }
        j.push(packet)
    }

    /** Stops playback and frees the track; blocks briefly. */
    fun release() {
        running = false
        thread.interrupt()
        try {
            thread.join(500)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun play() {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        } catch (e: SecurityException) {
            // Normal priority then.
        }
        try {
            while (running) {
                val j = jitter
                if (j == null) {
                    Thread.sleep(5)
                    continue
                }
                val packet = j.take(WAIT_MILLIS) ?: continue
                val t = trackFor(packet.channels) ?: continue
                t.write(packet.pcm, 0, packet.pcm.size, AudioTrack.WRITE_BLOCKING)
            }
        } catch (e: InterruptedException) {
            // Released.
        } catch (e: RuntimeException) {
            Log.w(TAG, "audio playback stopped", e)
        } finally {
            closeTrack()
        }
    }

    private fun trackFor(channels: Int): AudioTrack? {
        track?.let { if (trackChannels == channels) return it }
        closeTrack()
        val mask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuffer = AudioTrack.getMinBufferSize(UvProtocol.AUDIO_SAMPLE_RATE, mask, AudioFormat.ENCODING_PCM_16BIT)
        return try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_GAME)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(UvProtocol.AUDIO_SAMPLE_RATE)
                        .setChannelMask(mask)
                        .build(),
                )
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setBufferSizeInBytes(if (minBuffer > 0) minBuffer else FALLBACK_PACKETS * 240 * channels * 2)
                .build()
                .also {
                    it.play()
                    track = it
                    trackChannels = channels
                }
        } catch (e: Exception) {
            Log.w(TAG, "cannot open audio output", e)
            running = false
            null
        }
    }

    private fun closeTrack() {
        val t = track ?: return
        track = null
        try {
            t.pause()
            t.flush()
            t.release()
        } catch (e: Exception) {
            // Already gone.
        }
    }

    private companion object {
        const val TAG = "UvLink"
        const val TARGET_MILLIS = 30
        const val WAIT_MILLIS = 20L
        const val FALLBACK_PACKETS = 4
    }
}
