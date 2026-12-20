package com.unrealvision.stream

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import java.util.ArrayDeque
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Hardware H.264 / HEVC decoding onto a [Surface], tuned for latency: the codec runs in
 * asynchronous mode with `KEY_LOW_LATENCY`, real-time priority and the highest operating rate
 * (plus Qualcomm's own low-latency switches), frames are queued as soon as an input buffer is free,
 * and every decoded picture is released to the surface at once. At most [MAX_PENDING] frames wait
 * for input buffers; beyond that the decoder is behind, the queue is dropped and a keyframe is
 * asked for. The host must not use B-frames (pictures are output in decoding order on Qualcomm).
 *
 * All codec work happens on one HandlerThread. A codec error recreates the codec and asks for a
 * keyframe; repeated errors give up through [Events.onDecoderFailed].
 */
class VideoDecoder(private val events: Events) {

    interface Events {
        /** A picture went to the surface; [timeUs] is its host capture time. Decoder thread. */
        fun onFrameShown(timeUs: Int, decodeMicros: Int)

        /** Decoding has to restart from a keyframe. Any thread. */
        fun onKeyframeNeeded()

        /** The codec keeps failing; streaming should stop. Decoder thread. */
        fun onDecoderFailed()
    }

    private class Pending(val frame: Frame, val receivedNanos: Long)

    private val thread = HandlerThread("uvlink-decoder", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)

    private val lock = Any()
    private val pending = ArrayDeque<Pending>() // guarded by lock
    private var drainPosted = false // guarded by lock
    private var needKeyframe = true // guarded by lock
    @Volatile private var accepting = false

    // Decoder thread only.
    private var codec: MediaCodec? = null
    private var surface: Surface? = null
    private var configured = false
    private var hevc = false
    private var width = 0
    private var height = 0
    private var maxInputSize = 0
    private val freeInputs = ArrayDeque<Int>()
    private val captureTimes = HashMap<Long, Int>()
    private var lastPts = 0L
    private var failures = 0
    private var failureWindowStart = 0L
    private var failed = false

    /** Sets the stream's codec ([UvProtocol.CODEC_H264] or [UvProtocol.CODEC_HEVC]) and size. */
    fun configure(codec: Int, width: Int, height: Int) {
        handler.post {
            val newHevc = codec == UvProtocol.CODEC_HEVC
            if (configured && newHevc == hevc && width == this.width && height == this.height) return@post
            configured = true
            hevc = newHevc
            this.width = width
            this.height = height
            maxInputSize = maxOf(1 shl 20, width * height * 3 / 2)
            recreate()
        }
    }

    /**
     * Changes the output surface. With null the call returns only once the codec has stopped
     * drawing to the old surface, as `SurfaceHolder.Callback.surfaceDestroyed` requires.
     */
    fun setSurface(surface: Surface?) {
        if (Looper.myLooper() == thread.looper) {
            applySurface(surface)
            return
        }
        val done = CountDownLatch(1)
        val posted = handler.post {
            try {
                applySurface(surface)
            } finally {
                done.countDown()
            }
        }
        if (posted && surface == null) done.await(1, TimeUnit.SECONDS)
    }

    /** Hands over a complete frame; called on the network thread right after it was assembled. */
    fun submit(frame: Frame) {
        if (!accepting) return
        var overflow = false
        var post = false
        synchronized(lock) {
            if (needKeyframe && !frame.keyframe) return
            when {
                // Nothing queued before a keyframe is still needed: decoding it would only delay the picture.
                frame.keyframe -> pending.clear()
                pending.size >= MAX_PENDING -> overflow = true
            }
            if (overflow) {
                pending.clear()
                needKeyframe = true
            } else {
                needKeyframe = false
                pending.addLast(Pending(frame, System.nanoTime()))
                if (!drainPosted) {
                    drainPosted = true
                    post = true
                }
            }
        }
        if (overflow) {
            Log.w(TAG, "decoder is behind, waiting for a keyframe")
            events.onKeyframeNeeded()
        } else if (post) {
            handler.post(drainRunnable)
        }
    }

    /** Stops and frees the codec and its thread; blocks up to a second. */
    fun release() {
        accepting = false
        val done = CountDownLatch(1)
        val posted = handler.post {
            try {
                releaseCodec()
                configured = false
            } finally {
                done.countDown()
            }
        }
        if (posted) done.await(1, TimeUnit.SECONDS)
        thread.quitSafely()
        thread.join(500)
    }

    private val drainRunnable = Runnable { drain() }

    private fun applySurface(newSurface: Surface?) {
        if (newSurface === surface) return
        val old = surface
        surface = newSurface
        if (newSurface == null) {
            releaseCodec()
            return
        }
        val c = codec
        if (c != null && old != null) {
            try {
                c.setOutputSurface(newSurface)
                return
            } catch (e: RuntimeException) {
                Log.w(TAG, "could not switch the output surface, recreating the decoder", e)
            }
        }
        recreate()
    }

    /**
     * Builds a codec for the current settings. It starts from an empty queue and a keyframe: frames
     * that came while there was no codec cannot be decoded by the new one.
     */
    private fun recreate() {
        releaseCodec()
        synchronized(lock) {
            pending.clear()
            needKeyframe = true
        }
        if (!configured || surface == null || failed) return
        events.onKeyframeNeeded()
        accepting = true
        if (!createCodec()) {
            accepting = false
            giveUp()
        }
    }

    private fun createCodec(): Boolean {
        val mime = if (hevc) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
        for (name in decoderNames(mime, width, height)) {
            val created = try {
                MediaCodec.createByCodecName(name)
            } catch (e: Exception) {
                Log.w(TAG, "cannot create $name", e)
                continue
            }
            for (tuned in listOf(true, false)) {
                try {
                    created.setCallback(callback, handler)
                    created.configure(format(created, mime, tuned), surface, null, 0)
                    created.start()
                    codec = created
                    Log.i(TAG, "decoding $mime ${width}x$height with $name${if (tuned) "" else " (plain settings)"}")
                    return true
                } catch (e: Exception) {
                    Log.w(TAG, "$name refused the ${if (tuned) "low-latency" else "plain"} format", e)
                    try {
                        created.reset()
                    } catch (e2: Exception) {
                        break
                    }
                }
            }
            try {
                created.release()
            } catch (e: Exception) {
                // Nothing left to free.
            }
        }
        return false
    }

    private fun format(codec: MediaCodec, mime: String, tuned: Boolean): MediaFormat {
        val format = MediaFormat.createVideoFormat(mime, width, height)
        format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxInputSize)
        if (!tuned) return format
        format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
        format.setInteger(MediaFormat.KEY_PRIORITY, 0)
        format.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
        val vendor = vendorParameters(codec)
        for (key in QUALCOMM_KEYS) {
            if (vendor.contains(key) || vendor.contains(key.removePrefix("vendor.")) ||
                (vendor.isEmpty() && isQualcomm(codec.name))
            ) {
                format.setInteger(key, 1)
            }
        }
        return format
    }

    private fun vendorParameters(codec: MediaCodec): List<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                codec.supportedVendorParameters
            } catch (e: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }

    private fun releaseCodec() {
        accepting = false
        val c = codec ?: return
        codec = null
        freeInputs.clear()
        captureTimes.clear()
        synchronized(lock) {
            pending.clear()
            needKeyframe = true
        }
        try {
            c.stop()
        } catch (e: Exception) {
            // Already stopped or broken.
        }
        try {
            c.release()
        } catch (e: Exception) {
            // Nothing left to free.
        }
    }

    private fun drain() {
        synchronized(lock) { drainPosted = false }
        val c = codec ?: return
        while (freeInputs.isNotEmpty()) {
            val item = synchronized(lock) { pending.pollFirst() } ?: return
            val index = freeInputs.pollFirst()!!
            try {
                val buffer = c.getInputBuffer(index) ?: continue
                val data = item.frame.data
                if (data.size > buffer.capacity()) {
                    // A keyframe larger than the codec's input buffers: make them bigger.
                    Log.w(TAG, "frame of ${data.size} bytes does not fit ${buffer.capacity()}")
                    maxInputSize = data.size + data.size / 2
                    recreate()
                    return
                }
                buffer.clear()
                buffer.put(data)
                val pts = maxOf(item.receivedNanos / 1000, lastPts + 1)
                lastPts = pts
                if (captureTimes.size > MAX_TRACKED) captureTimes.clear()
                captureTimes[pts] = item.frame.timeUs
                val flags = if (item.frame.keyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                c.queueInputBuffer(index, 0, data.size, pts, flags)
            } catch (e: Exception) {
                onCodecError(e)
                return
            }
        }
    }

    private val callback = object : MediaCodec.Callback() {
        override fun onInputBufferAvailable(c: MediaCodec, index: Int) {
            if (c !== codec) return
            freeInputs.addLast(index)
            drain()
        }

        override fun onOutputBufferAvailable(c: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
            if (c !== codec) return
            try {
                c.releaseOutputBuffer(index, true)
            } catch (e: Exception) {
                onCodecError(e)
                return
            }
            if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) return
            val timeUs = captureTimes.remove(info.presentationTimeUs) ?: return
            failures = 0
            val decodeMicros = (System.nanoTime() / 1000 - info.presentationTimeUs).coerceIn(0, Int.MAX_VALUE.toLong())
            events.onFrameShown(timeUs, decodeMicros.toInt())
        }

        override fun onError(c: MediaCodec, e: MediaCodec.CodecException) {
            if (c !== codec) return
            onCodecError(e)
        }

        override fun onOutputFormatChanged(c: MediaCodec, format: MediaFormat) {
            Log.i(TAG, "decoder output format $format")
        }
    }

    private fun onCodecError(e: Exception) {
        Log.w(TAG, "decoder error, restarting it", e)
        accepting = false
        val now = SystemClock.elapsedRealtime()
        if (now - failureWindowStart > FAILURE_WINDOW_MS) {
            failureWindowStart = now
            failures = 0
        }
        failures++
        if (failures > MAX_FAILURES) {
            giveUp()
            return
        }
        // Not from inside the codec's own callback.
        handler.post { recreate() }
    }

    private fun giveUp() {
        failed = true
        releaseCodec()
        events.onDecoderFailed()
    }

    companion object {
        private const val TAG = "UvLink"
        const val MAX_PENDING = 2
        private const val MAX_TRACKED = 64
        private const val MAX_FAILURES = 5
        private const val FAILURE_WINDOW_MS = 10_000L
        private val QUALCOMM_KEYS = listOf("vendor.qti-ext-dec-low-latency.enable", "vendor.qti-ext-dec-picture-order.enable")

        private fun isQualcomm(name: String) = name.startsWith("c2.qti.") || name.startsWith("OMX.qcom.")

        /** Hardware decoders first, those with low-latency support before the others; software last. */
        private fun decoderNames(mime: String, width: Int, height: Int): List<String> {
            val infos = try {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.toList()
            } catch (e: Exception) {
                emptyList()
            }
            val candidates = infos.filter { info ->
                !info.isEncoder && !info.isAlias && info.supportedTypes.any { it.equals(mime, ignoreCase = true) } &&
                    try {
                        info.getCapabilitiesForType(mime).videoCapabilities?.isSizeSupported(width, height) != false
                    } catch (e: Exception) {
                        false
                    }
            }
            fun lowLatency(info: MediaCodecInfo) = try {
                info.getCapabilitiesForType(mime).isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_LowLatency)
            } catch (e: Exception) {
                false
            }
            return candidates.sortedWith(
                compareBy<MediaCodecInfo>({ !it.isHardwareAccelerated }, { !lowLatency(it) }),
            ).map { it.name }
        }

        /** The START `codecs` bits for what this phone decodes in hardware (software as a last resort). */
        fun supportedCodecs(): Int {
            val infos = try {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder }
            } catch (e: Exception) {
                emptyList()
            }
            fun has(mime: String, hardware: Boolean) = infos.any { info ->
                (!hardware || info.isHardwareAccelerated) && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
            }
            var bits = 0
            if (has(MediaFormat.MIMETYPE_VIDEO_AVC, true)) bits = bits or UvProtocol.CODECS_H264
            if (has(MediaFormat.MIMETYPE_VIDEO_HEVC, true)) bits = bits or UvProtocol.CODECS_HEVC
            if (bits == 0 && has(MediaFormat.MIMETYPE_VIDEO_AVC, false)) bits = UvProtocol.CODECS_H264
            return bits
        }
    }
}
