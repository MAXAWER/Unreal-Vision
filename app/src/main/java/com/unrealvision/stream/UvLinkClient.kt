package com.unrealvision.stream

import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.Surface
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** What to ask the PC for. [kind], [display]: the `UvProtocol.KIND_*` / `DISPLAY_*` values. */
data class StreamRequest(
    val kind: Int = UvProtocol.KIND_DESKTOP,
    val width: Int = 1920,
    val height: Int = 1080,
    val fps: Int = 60,
    val bitrateKbps: Int = 40_000,
    val audio: Boolean = true,
    val display: Int = UvProtocol.DISPLAY_VIRTUAL,
    val monitor: Int = 0,
    val makePrimary: Boolean = false,
    /** Diagnostics: ask the PC not to use its GPU encoder. */
    val softwareEncoder: Boolean = false,
)

/**
 * The phone's end of UVLink: pairs with an Unreal Vision PC, runs a stream session that shows
 * the PC's picture on a [Surface] and plays its sound, and sends mouse, keyboard and head pose.
 *
 * Public methods are called on the main thread, except the `send*` methods, which may be called
 * from any thread. [Listener] callbacks arrive on the main thread and only for the current
 * operation: after [disconnect], [pair] or [connect] nothing more arrives from the previous one.
 *
 * Threads: one worker runs pairing or a session (connect, handshake, then reading the control
 * connection until it ends) and its teardown, so a new session starts only after the previous one
 * has let go of the surface. A session adds a sending thread (input, ping and stats every second),
 * a media thread (video and audio datagrams), the decoder's thread and the audio thread.
 */
class UvLinkClient(context: Context, private val listener: Listener) {

    interface Listener {
        fun onState(state: State, message: String?)

        /** Size of the stream in pixels; [sendMouseAbs] and [Listener.onCursorPos] use this space. */
        fun onVideoSize(width: Int, height: Int)

        /** The PC's pointer image; draw it at [onCursorPos] minus the hot spot. */
        fun onCursorShape(bitmap: Bitmap, hotX: Int, hotY: Int)

        fun onCursorPos(x: Int, y: Int, visible: Boolean)

        /** Once a second while streaming. */
        fun onStats(stats: StreamStats)

        /** Pairing succeeded; [host] can now be passed to [connect]. */
        fun onPaired(host: HostInfo) {}
    }

    enum class State { IDLE, PAIRING_WAIT_PIN, CONNECTING, STREAMING, ERROR }

    private val main = Handler(Looper.getMainLooper())
    private val store = HostStore(context)
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "uvlink-link") }
    private val io = Executors.newSingleThreadScheduledExecutor { Thread(it, "uvlink-io") }

    private var generation = 0 // main thread
    private var job: Job? = null // main thread
    private val session = AtomicReference<SessionJob?>()
    private val surfaceLock = Any()
    private var surface: Surface? = null // guarded by surfaceLock
    private val liveDecoders = HashSet<VideoDecoder>() // guarded by surfaceLock: not yet released

    /** The last state given to the listener. */
    var state: State = State.IDLE
        private set

    // Paired PCs

    fun pairedHosts(): List<HostInfo> = store.pairedHosts()

    fun isPaired(hostId: String): Boolean = store.isPaired(hostId)

    /** Forgets a paired PC (it has to be paired again). */
    fun forget(hostId: String) = store.remove(hostId)

    // Pairing

    /** Starts pairing: the PC shows a PIN, the state becomes [State.PAIRING_WAIT_PIN], then [submitPin]. */
    fun pair(host: HostInfo, deviceName: String) {
        stopJob()
        val gen = ++generation
        val pairing = PairingJob(gen, host, deviceName)
        job = pairing
        onWorker(pairing::run)
    }

    fun submitPin(pin: String) {
        val pairing = job as? PairingJob ?: return
        if (!UvPairing.isValidPin(pin)) {
            deliverState(generation, State.PAIRING_WAIT_PIN, UvMessages.PIN_FORMAT)
            return
        }
        onIo { pairing.submitPin(pin) }
    }

    // Streaming

    /** Connects to a paired PC and starts the stream; the picture goes to [surface] (or later via [setSurface]). */
    fun connect(host: HostInfo, request: StreamRequest, surface: Surface?) {
        stopJob()
        synchronized(surfaceLock) { this.surface = surface }
        val gen = ++generation
        if (!store.isPaired(host.id)) {
            deliverState(gen, State.ERROR, UvMessages.NOT_PAIRED)
            return
        }
        val s = SessionJob(gen, host, request)
        job = s
        session.set(s)
        onWorker(s::run)
    }

    /**
     * Changes where the picture goes. With null it returns once no decoder draws to the old surface
     * any more, including that of a session still shutting down (as `surfaceDestroyed` requires).
     */
    fun setSurface(surface: Surface?) {
        synchronized(surfaceLock) {
            this.surface = surface
            val current = session.get()?.decoder
            // A session that is ending gets no new surface; it only lets go of the old one.
            for (d in liveDecoders) if (d === current || surface == null) d.setSurface(surface)
        }
    }

    /** Ends pairing or the stream (the PC is told) and returns to [State.IDLE]. */
    fun disconnect() {
        val active = job != null
        stopJob()
        val gen = ++generation
        if (active || state != State.IDLE) deliverState(gen, State.IDLE, null)
    }

    /** Disconnects and stops the client's threads; it cannot be used afterwards. */
    fun release() {
        disconnect()
        worker.shutdown()
        io.shutdown()
    }

    // Input; any thread. Ignored unless streaming.

    fun sendMouseAbs(x: Int, y: Int) = send(UvProtocol.MOUSE_ABS, UvProtocol.mouseAbs(x, y))

    fun sendMouseRel(dx: Int, dy: Int) = send(UvProtocol.MOUSE_REL, UvProtocol.mouseRel(dx, dy))

    /** [button]: `UvProtocol.BUTTON_*`. */
    fun sendButton(button: Int, down: Boolean) = send(UvProtocol.MOUSE_BUTTON, UvProtocol.mouseButton(button, down))

    /** [v], [h]: 120 per notch, positive is up / right. */
    fun sendWheel(v: Int, h: Int) = send(UvProtocol.WHEEL, UvProtocol.wheel(v, h))

    /** A Windows virtual key (see [KeyMap]). */
    fun sendKey(vk: Int, down: Boolean, extended: Boolean = false) {
        val flags = (if (down) UvProtocol.KEY_DOWN else 0) or (if (extended) UvProtocol.KEY_EXTENDED else 0)
        send(UvProtocol.KEY, UvProtocol.key(vk, 0, flags))
    }

    /** An Android key code through [KeyMap]; false when it has no Windows equivalent. */
    fun sendAndroidKey(keyCode: Int, down: Boolean): Boolean {
        val vk = KeyMap.androidToVk(keyCode) ?: return false
        sendKey(vk, down, KeyMap.isExtended(keyCode))
        return true
    }

    /** Text typed as Unicode characters (on-screen keyboard, dictation). */
    fun sendText(text: String) {
        var start = 0
        while (start < text.length) {
            var end = minOf(text.length, start + TEXT_CHUNK)
            if (end < text.length && Character.isHighSurrogate(text[end - 1])) end--
            send(UvProtocol.TEXT, UvProtocol.text(text.substring(start, end)))
            start = end
        }
    }

    /** Asks the PC to change the video bitrate. */
    fun sendBitrate(kbps: Int) = send(UvProtocol.BITRATE, UvProtocol.bitrate(kbps))

    /** Head orientation for SteamVR sessions, in OpenVR's tracking space; [nanos] is `System.nanoTime()`. */
    fun sendPose(qx: Float, qy: Float, qz: Float, qw: Float, wx: Float, wy: Float, wz: Float, nanos: Long) {
        session.get()?.sendPose(qx, qy, qz, qw, wx, wy, wz, nanos)
    }

    private fun send(type: Int, payload: ByteArray) {
        session.get()?.send(type, payload)
    }

    // Plumbing

    private interface Job {
        fun cancel()
    }

    private fun stopJob() {
        job?.cancel()
        job = null
        session.set(null)
    }

    private fun onWorker(block: () -> Unit) {
        try {
            worker.execute(block)
        } catch (e: RejectedExecutionException) {
            Log.w(TAG, "client used after release()")
        }
    }

    private fun onIo(delayMillis: Long = 0, block: () -> Unit) {
        try {
            io.schedule(block, delayMillis, TimeUnit.MILLISECONDS)
        } catch (e: RejectedExecutionException) {
            if (delayMillis > 0) block() // a delayed close: do it now
        }
    }

    private fun post(gen: Int, block: () -> Unit) {
        main.post { if (gen == generation) block() }
    }

    private fun deliverState(gen: Int, newState: State, message: String?) = post(gen) {
        state = newState
        listener.onState(newState, message)
    }

    private inner class PairingJob(
        private val gen: Int,
        private val host: HostInfo,
        private val deviceName: String,
    ) : Job, PairingClient.Listener {
        @Volatile private var cancelled = false
        @Volatile private var socket: Socket? = null
        @Volatile private var client: PairingClient? = null

        fun run() {
            if (cancelled) return
            deliverState(gen, State.CONNECTING, null)
            val s = Socket()
            socket = s
            try {
                if (cancelled) return
                s.tcpNoDelay = true
                s.connect(InetSocketAddress(InetAddress.getByName(host.address), host.controlPort), CONNECT_TIMEOUT_MS)
                s.soTimeout = PAIRING_TICK_MS
                val c = PairingClient(ControlChannel(s.getInputStream(), s.getOutputStream()), store.deviceId, deviceName, this)
                client = c
                if (!cancelled) c.run()
            } catch (e: Exception) {
                if (!cancelled) deliverState(gen, State.ERROR, errorMessage(e, streaming = false))
            } finally {
                closeQuietly(s)
            }
        }

        fun submitPin(pin: String) {
            if (client?.submitPin(pin) != true && !cancelled) {
                Log.w(TAG, "PIN could not be sent")
            }
        }

        override fun cancel() {
            cancelled = true
            client?.cancel()
            closeQuietly(socket)
        }

        override fun onPinNeeded(message: String?) = deliverState(gen, State.PAIRING_WAIT_PIN, message)

        override fun onPaired(hostId: String, secret: ByteArray) {
            val paired = host.copy(id = hostId)
            if (!store.save(paired, secret)) {
                deliverState(gen, State.ERROR, UvMessages.STORE_FAILED)
                return
            }
            post(gen) { listener.onPaired(paired) }
            deliverState(gen, State.IDLE, UvMessages.PAIRED)
        }

        override fun onFailed(message: String) = deliverState(gen, State.ERROR, message)
    }

    private class VideoInfo(val width: Int, val height: Int, val fps: Int, val codec: Int)

    private inner class SessionJob(
        private val gen: Int,
        private val host: HostInfo,
        private val request: StreamRequest,
    ) : Job {
        @Volatile private var cancelled = false
        @Volatile private var streaming = false
        @Volatile private var tcp: Socket? = null
        @Volatile private var udp: DatagramSocket? = null
        @Volatile var decoder: VideoDecoder? = null
        @Volatile private var writer: Writer? = null
        @Volatile private var assembler: VideoAssembler? = null
        @Volatile private var started: UvProtocol.Started? = null
        @Volatile private var info = VideoInfo(request.width, request.height, request.fps, 0)
        @Volatile private var hostAddress: InetAddress? = null
        private var receiver: Thread? = null
        private var audio: AudioSink? = null
        private val clock = ClockSync()
        private var tracker = StreamStatsTracker(System.nanoTime())
        private var keyframes = KeyframeRequester(System.nanoTime())
        @Volatile private var cursorPos = UvProtocol.CursorPos(0, 0, false)
        private val cursorPosPosted = AtomicBoolean(false)

        fun run() {
            try {
                if (cancelled) return
                deliverState(gen, State.CONNECTING, null)
                val secret = store.secret(host.id) ?: throw UvLinkException(UvMessages.NOT_PAIRED)
                val codecs = VideoDecoder.supportedCodecs()
                if (codecs == 0) throw UvLinkException(UvMessages.DECODER_FAILED)
                val address = InetAddress.getByName(host.address)
                hostAddress = address
                val media = DatagramSocket(0).also { udp = it }
                media.receiveBufferSize = UDP_BUFFER_BYTES
                media.soTimeout = MEDIA_TICK_MS
                val socket = Socket().also { tcp = it }
                if (cancelled) return
                socket.tcpNoDelay = true
                try {
                    socket.trafficClass = TOS_LOW_DELAY
                } catch (e: IOException) {
                    // Only a hint for the Wi-Fi queue.
                }
                socket.connect(InetSocketAddress(address, host.controlPort), CONNECT_TIMEOUT_MS)
                socket.soTimeout = HANDSHAKE_TIMEOUT_MS
                val channel = ControlChannel(socket.getInputStream(), socket.getOutputStream())
                val result = SessionHandshake.run(channel, store.deviceId, secret, startMessage(media.localPort, codecs))
                store.updateAddress(host)
                begin(channel, result.started, media)
                socket.soTimeout = READ_TIMEOUT_MS
                for (message in result.pending) if (!handle(message)) return
                while (!cancelled) if (!handle(channel.read())) return
            } catch (e: Exception) {
                if (!cancelled) {
                    if (e is UvLinkException && e.rejectReason == UvProtocol.REJECT_UNKNOWN_DEVICE) store.remove(host.id)
                    if (e !is UvLinkException) Log.w(TAG, "session ended", e)
                    deliverState(gen, State.ERROR, errorMessage(e, streaming))
                }
            } finally {
                teardown()
            }
        }

        private fun startMessage(udpPort: Int, codecs: Int): UvProtocol.Start {
            var flags = 0
            if (request.audio) flags = flags or UvProtocol.START_AUDIO
            if (request.makePrimary) flags = flags or UvProtocol.START_MAKE_PRIMARY
            if (request.softwareEncoder) flags = flags or UvProtocol.START_SOFTWARE_ENCODER
            return UvProtocol.Start(
                request.kind, udpPort, request.width, request.height, request.fps, request.bitrateKbps,
                codecs, flags, request.display, request.monitor,
            )
        }

        private fun begin(channel: ControlChannel, started: UvProtocol.Started, media: DatagramSocket) {
            if (cancelled) throw IOException("cancelled")
            this.started = started
            info = VideoInfo(started.width, started.height, started.fps, started.codec)
            val now = System.nanoTime()
            tracker = StreamStatsTracker(now)
            keyframes = KeyframeRequester(now)
            assembler = VideoAssembler(started.sessionId)
            val d = VideoDecoder(decoderEvents)
            synchronized(surfaceLock) {
                decoder = d
                liveDecoders.add(d)
                d.setSurface(surface)
            }
            d.configure(started.codec, started.width, started.height)
            if (started.audio) audio = AudioSink().also { it.start() }
            writer = Writer(channel).also { it.start() }
            receiver = Thread({ receive(media, started.sessionId) }, "uvlink-media").also { it.start() }
            streaming = true
            post(gen) { listener.onVideoSize(started.width, started.height) }
            deliverState(gen, State.STREAMING, null)
        }

        /** Handles one control message; false when the host ended the session. */
        private fun handle(message: ControlChannel.Message): Boolean {
            when (message.type) {
                UvProtocol.CURSOR_SHAPE -> {
                    val shape = UvProtocol.CursorShape.decode(message.payload)
                    val bitmap = Bitmap.createBitmap(shape.argb(), shape.width, shape.height, Bitmap.Config.ARGB_8888)
                    post(gen) { listener.onCursorShape(bitmap, shape.hotX, shape.hotY) }
                }
                UvProtocol.CURSOR_POS -> {
                    cursorPos = UvProtocol.CursorPos.decode(message.payload)
                    // The host may send these at the mouse's rate: hand only the newest to the main thread.
                    if (cursorPosPosted.compareAndSet(false, true)) {
                        post(gen) {
                            cursorPosPosted.set(false)
                            val p = cursorPos
                            listener.onCursorPos(p.x, p.y, p.visible)
                        }
                    }
                }
                UvProtocol.DISPLAY_CHANGED -> {
                    val changed = UvProtocol.DisplayChanged.decode(message.payload)
                    info = VideoInfo(changed.width, changed.height, changed.fps, changed.codec)
                    assembler?.requireKeyframe()
                    decoder?.configure(changed.codec, changed.width, changed.height)
                    post(gen) { listener.onVideoSize(changed.width, changed.height) }
                }
                UvProtocol.PONG -> {
                    val pong = UvProtocol.Pong.decode(message.payload)
                    clock.onPong(pong.phoneNanos, pong.hostMicros, System.nanoTime())
                }
                UvProtocol.HOST_STATS -> tracker.hostStats = UvProtocol.HostStats.decode(message.payload)
                UvProtocol.STOP -> {
                    deliverState(gen, State.IDLE, UvMessages.stop(UvProtocol.stopReason(message.payload)))
                    return false
                }
                UvProtocol.ERROR -> {
                    deliverState(gen, State.ERROR, UvProtocol.HostError.decode(message.payload).message)
                    return false
                }
                // Anything else is from a newer host: ignore it.
            }
            return true
        }

        private fun receive(media: DatagramSocket, sessionId: Int) {
            try {
                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
            } catch (e: SecurityException) {
                // Normal priority then.
            }
            val assembler = assembler ?: return
            val buffer = ByteArray(MAX_DATAGRAM)
            val packet = DatagramPacket(buffer, buffer.size)
            while (!cancelled) {
                packet.length = buffer.size
                try {
                    media.receive(packet)
                } catch (e: SocketTimeoutException) {
                    askForKeyframe(assembler)
                    continue
                } catch (e: IOException) {
                    break
                }
                // Only the PC we are connected to; anything else is stray or forged.
                if (packet.address != hostAddress) continue
                val length = packet.length
                tracker.onBytes(length)
                when (buffer[0].toInt() and 0xFF) {
                    UvProtocol.VIDEO_MAGIC -> assembler.onPacket(buffer, length)?.let { decoder?.submit(it) }
                    UvProtocol.AUDIO_MAGIC -> audio?.let { sink -> AudioPacket.parse(buffer, length, sessionId)?.let(sink::push) }
                }
                askForKeyframe(assembler)
            }
        }

        private fun askForKeyframe(assembler: VideoAssembler) {
            if (keyframes.shouldRequest(assembler.needsKeyframe, System.nanoTime())) {
                writer?.send(UvProtocol.KEYFRAME_REQUEST, EMPTY)
            }
        }

        private val decoderEvents = object : VideoDecoder.Events {
            override fun onFrameShown(timeUs: Int, decodeMicros: Int) {
                val latency = if (clock.hasEstimate) {
                    clock.ageMicros(timeUs, System.nanoTime()).takeIf { it in 0..MAX_PLAUSIBLE_LATENCY_US } ?: -1
                } else {
                    -1
                }
                tracker.onFrameShown(decodeMicros, latency)
            }

            override fun onKeyframeNeeded() {
                assembler?.requireKeyframe()
            }

            override fun onDecoderFailed() {
                deliverState(gen, State.ERROR, UvMessages.DECODER_FAILED)
                cancel()
            }
        }

        fun send(type: Int, payload: ByteArray) {
            if (streaming) writer?.send(type, payload)
        }

        fun sendPose(qx: Float, qy: Float, qz: Float, qw: Float, wx: Float, wy: Float, wz: Float, nanos: Long) {
            if (!streaming || request.kind != UvProtocol.KIND_STEAMVR) return
            val s = started ?: return
            val socket = udp ?: return
            val address = hostAddress ?: return
            val port = if (s.poseUdpPort != 0) s.poseUdpPort else UvProtocol.POSE_PORT
            val bytes = PosePacket.encode(s.sessionId, nanos, qx, qy, qz, qw, wx, wy, wz)
            val packet = DatagramPacket(bytes, bytes.size, address, port)
            // The main thread may not touch the network.
            if (Looper.myLooper() == Looper.getMainLooper()) onIo { sendQuietly(socket, packet) } else sendQuietly(socket, packet)
        }

        override fun cancel() {
            if (cancelled) return
            cancelled = true
            val w = writer
            if (w != null && streaming) {
                // Let the sending thread tell the PC, then close; close anyway if that hangs.
                w.stopAndClose()
                onIo(STOP_GRACE_MS) { closeQuietly(tcp) }
            } else {
                closeQuietly(tcp)
            }
            closeQuietly(udp)
        }

        private fun teardown() {
            cancelled = true
            streaming = false
            session.compareAndSet(this, null)
            closeQuietly(tcp)
            closeQuietly(udp)
            // The surface first: a new session may be waiting for it.
            decoder?.let { d ->
                d.release()
                synchronized(surfaceLock) {
                    liveDecoders.remove(d)
                    decoder = null
                }
            }
            writer?.let {
                it.interrupt()
                it.join(JOIN_MS)
            }
            receiver?.join(JOIN_MS)
            audio?.release()
            writer = null
            receiver = null
            audio = null
        }

        /** Sends input in order, a PING (and a STATS report) every second, and STOP at the end. */
        private inner class Writer(private val channel: ControlChannel) : Thread("uvlink-send") {
            private inner class Outgoing(val type: Int, val payload: ByteArray)

            private val queue = LinkedBlockingQueue<Outgoing>()
            private val close = Outgoing(-1, EMPTY)

            fun send(type: Int, payload: ByteArray) {
                queue.offer(Outgoing(type, payload))
            }

            fun stopAndClose() {
                queue.offer(close)
            }

            override fun run() {
                var pings = 0
                var nextPing = System.nanoTime()
                var nextStats = nextPing + SECOND_NS
                try {
                    while (true) {
                        val wait = minOf(nextPing, nextStats) - System.nanoTime()
                        val item = if (wait > 0) queue.poll(wait, TimeUnit.NANOSECONDS) else queue.poll()
                        if (item === close) {
                            channel.write(UvProtocol.STOP, UvProtocol.stop(UvProtocol.STOP_USER))
                            break
                        }
                        if (item != null) channel.write(item.type, item.payload)
                        val now = System.nanoTime()
                        if (now >= nextPing) {
                            channel.write(UvProtocol.PING, UvProtocol.ping(now))
                            pings++
                            // A few quick round trips first, for an early clock estimate.
                            nextPing = now + if (pings < FAST_PINGS) SECOND_NS / 5 else SECOND_NS
                        }
                        if (now >= nextStats) {
                            report(channel, now)
                            nextStats = now + SECOND_NS
                        }
                    }
                } catch (e: InterruptedException) {
                    // Teardown.
                } catch (e: IOException) {
                    // The reading side reports the broken connection.
                } finally {
                    closeQuietly(tcp)
                }
            }

            private fun report(channel: ControlChannel, now: Long) {
                val video = assembler?.stats ?: return
                val i = info
                val stats = tracker.snapshot(
                    now, i.width, i.height, i.fps, i.codec,
                    video.framesLost + video.framesSkipped, video.packetsRecovered, clock.rttMicros,
                )
                channel.write(
                    UvProtocol.STATS,
                    UvProtocol.stats(stats.framesShown, stats.framesLost, stats.packetsRecovered, stats.decodeMicros, stats.latencyMicros),
                )
                post(gen) { listener.onStats(stats) }
            }
        }
    }

    private fun errorMessage(e: Exception, streaming: Boolean): String = when (e) {
        is UvLinkException -> e.userMessage
        is SocketTimeoutException -> UvMessages.NO_ANSWER
        is ConnectException, is NoRouteToHostException, is UnknownHostException, is PortUnreachableException ->
            UvMessages.CANNOT_CONNECT
        is UvProtocolException -> if (streaming) UvMessages.CONNECTION_BROKEN else UvMessages.INCOMPATIBLE
        is EOFException -> if (streaming) UvMessages.CONNECTION_LOST else UvMessages.HOST_CLOSED
        is IOException -> if (streaming) UvMessages.CONNECTION_LOST else UvMessages.CANNOT_CONNECT
        else -> UvMessages.CONNECTION_LOST
    }

    private companion object {
        const val TAG = "UvLink"
        val EMPTY = ByteArray(0)
        const val CONNECT_TIMEOUT_MS = 3000
        const val PAIRING_TICK_MS = 500
        const val HANDSHAKE_TIMEOUT_MS = 10_000 // the PC may plug in a monitor and start its encoder
        const val READ_TIMEOUT_MS = 5000 // PONG comes every second
        const val MEDIA_TICK_MS = 50
        const val UDP_BUFFER_BYTES = 4 shl 20
        const val MAX_DATAGRAM = 2048
        const val TOS_LOW_DELAY = 0x10
        const val STOP_GRACE_MS = 500L
        const val JOIN_MS = 1000L
        const val SECOND_NS = 1_000_000_000L
        const val FAST_PINGS = 5
        const val TEXT_CHUNK = 4096
        const val MAX_PLAUSIBLE_LATENCY_US = 2_000_000

        fun closeQuietly(c: Closeable?) {
            try {
                c?.close()
            } catch (e: IOException) {
                // Closing anyway.
            }
        }

        fun sendQuietly(socket: DatagramSocket, packet: DatagramPacket) {
            try {
                socket.send(packet)
            } catch (e: IOException) {
                // A lost pose is replaced by the next one a few milliseconds later.
            }
        }
    }
}
