package com.unrealvision.glasses

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import com.unrealvision.core.glasses.ButtonEvent
import com.unrealvision.core.glasses.GlassesDisplayMode
import com.unrealvision.core.glasses.ImuSample
import com.unrealvision.core.glasses.McuPacket
import com.unrealvision.core.glasses.NrealProtocol
import kotlin.math.abs

/**
 * Talks to the glasses' control interfaces over USB while the picture itself travels over
 * DisplayPort alt mode on the same cable.
 *
 * Gives access to what Android's display APIs cannot do: switching the panel timing (2D at up to
 * 120 Hz, side-by-side 3D), reading brightness and firmware, and streaming the built-in IMU.
 */
class NrealAirUsb(context: Context) {

    interface Listener {
        /** Connection state or one of the cached properties changed. Main thread. */
        fun onGlassesChanged()

        /** A button on the glasses was pressed. Main thread. */
        fun onGlassesButton(event: ButtonEvent) {}
    }

    /** Receives head rotation, about 200 times a second, on the main thread. */
    fun interface HeadMotionListener {
        fun onHeadMotion(yawRate: Float, pitchRate: Float, dtSeconds: Float)
    }

    /** Receives every raw IMU sample, about 1000 a second, on the USB reader thread. */
    fun interface ImuListener {
        fun onImuSample(sample: ImuSample, dtSeconds: Float, arrivalNanos: Long)
    }

    private val appContext = context.applicationContext
    private val usbManager = appContext.getSystemService(Context.USB_SERVICE) as UsbManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker: Handler by lazy {
        val thread = HandlerThread("glasses-usb")
        thread.start()
        Handler(thread.looper)
    }

    var listener: Listener? = null

    @Volatile var isConnected = false
        private set
    @Volatile var productName: String? = null
        private set
    @Volatile var firmware: String? = null
        private set
    @Volatile var serial: String? = null
        private set
    @Volatile var displayMode: GlassesDisplayMode? = null
        private set
    @Volatile var brightness: Int? = null
        private set

    /** The brightness buttons are used as controls: a press does not change the brightness. */
    @Volatile var buttonsAsControls = false

    private var connection: UsbDeviceConnection? = null
    private var mcuInterface: UsbInterface? = null
    private var mcuIn: UsbEndpoint? = null
    private var mcuOut: UsbEndpoint? = null
    private var mcuReader: Thread? = null

    private var imuInterface: UsbInterface? = null
    private var imuIn: UsbEndpoint? = null
    private var imuOut: UsbEndpoint? = null
    private var imuReader: Thread? = null
    @Volatile private var headListener: HeadMotionListener? = null
    @Volatile private var imuListener: ImuListener? = null

    private val responseLock = Object()
    private var awaitedMsgId = -1
    private var response: McuPacket? = null

    fun findDevice(): UsbDevice? = try {
        usbManager.deviceList.values.firstOrNull {
            it.vendorId == NrealProtocol.VENDOR_ID && NrealProtocol.isSupportedProduct(it.productId)
        }
    } catch (t: Throwable) {
        null
    }

    val isPresent: Boolean get() = findDevice() != null

    fun hasPermission(): Boolean = findDevice()?.let { usbManager.hasPermission(it) } ?: false

    /** Asks the user for access to the glasses; the answer arrives at [UsbPermissionReceiver]. */
    fun requestPermission() {
        val device = findDevice() ?: return
        if (usbManager.hasPermission(device)) {
            connect()
            return
        }
        val intent = Intent(appContext, UsbPermissionReceiver::class.java).setAction(UsbPermissionReceiver.ACTION)
        val pending = PendingIntent.getBroadcast(
            appContext, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        usbManager.requestPermission(device, pending)
    }

    /** Opens the control interface if the glasses are attached and access was granted. */
    fun connect() {
        worker.post {
            if (isConnected) return@post
            val device = findDevice() ?: return@post
            if (!usbManager.hasPermission(device)) return@post
            try {
                open(device)
            } catch (t: Throwable) {
                Log.e(TAG, "could not open glasses", t)
                closeInternal()
            }
            notifyChanged()
        }
    }

    fun disconnect() {
        worker.post {
            closeInternal()
            notifyChanged()
        }
    }

    /** Switches the panel timing. [done] gets true when the glasses accepted the mode. */
    fun setDisplayMode(mode: GlassesDisplayMode, done: ((Boolean) -> Unit)? = null) {
        worker.post {
            var ok = false
            if (isConnected) {
                if (displayMode == mode) {
                    ok = true
                } else {
                    val reply = mcuCommand(NrealProtocol.MCU_W_DISP_MODE, byteArrayOf(mode.code.toByte()))
                    ok = reply?.isOk == true
                    if (ok) displayMode = mode else Log.w(TAG, "glasses refused display mode $mode")
                }
            }
            notifyChanged()
            if (done != null) mainHandler.post { done(ok) }
        }
    }

    /** Sets the panels' [level], 0 (dim) to [MAX_BRIGHTNESS]. */
    fun setBrightness(level: Int) {
        val wanted = level.coerceIn(0, MAX_BRIGHTNESS)
        if (brightness == wanted) return
        brightness = wanted
        worker.post {
            // Only the newest of a slider's values is worth sending.
            if (connection == null || brightness != wanted) return@post
            val reply = mcuCommand(NrealProtocol.MCU_W_BRIGHTNESS, byteArrayOf(wanted.toByte()))
            if (reply?.isOk != true) Log.w(TAG, "glasses refused brightness $wanted")
        }
    }

    /** Starts streaming head motion from the glasses' IMU to [listener]. */
    fun startHeadTracking(listener: HeadMotionListener) {
        headListener = listener
        syncImu()
    }

    fun stopHeadTracking() {
        headListener = null
        syncImu()
    }

    /** Sets (or, with null, removes) the receiver of raw IMU samples. */
    fun setImuListener(listener: ImuListener?) {
        imuListener = listener
        syncImu()
    }

    private val wantsImu: Boolean get() = headListener != null || imuListener != null

    /** The IMU streams exactly while somebody listens to it. */
    private fun syncImu() {
        worker.post {
            if (!wantsImu) {
                closeImu()
                return@post
            }
            if (!isConnected || imuReader != null) return@post
            try {
                openImu()
            } catch (t: Throwable) {
                Log.e(TAG, "could not start the IMU", t)
                closeImu()
            }
        }
    }

    // ---------------------------------------------------------------- MCU

    private fun open(device: UsbDevice) {
        val mcuId = NrealProtocol.mcuInterfaceId(device.productId)
        val usbInterface = findInterface(device, mcuId) ?: throw IllegalStateException("MCU interface $mcuId not found")
        val opened = usbManager.openDevice(device) ?: throw IllegalStateException("openDevice failed")
        connection = opened
        if (!opened.claimInterface(usbInterface, true)) throw IllegalStateException("claimInterface failed")
        mcuInterface = usbInterface
        mcuIn = findEndpoint(usbInterface, UsbConstants.USB_DIR_IN)
            ?: throw IllegalStateException("MCU has no IN endpoint")
        mcuOut = findEndpoint(usbInterface, UsbConstants.USB_DIR_OUT)
        productName = NrealProtocol.productName(device.productId)
        isConnected = true
        startMcuReader(opened, mcuIn!!)

        firmware = mcuCommand(NrealProtocol.MCU_R_MCU_FW_VERSION)?.takeIf { it.isOk }?.payloadText()
        serial = mcuCommand(NrealProtocol.MCU_R_GLASS_ID)?.takeIf { it.isOk }?.payloadText()
        brightness = mcuCommand(NrealProtocol.MCU_R_BRIGHTNESS)?.takeIf { it.isOk }?.payload?.firstOrNull()?.toInt()
        displayMode = readDisplayMode()
        Log.i(TAG, "glasses connected: $productName fw=$firmware mode=$displayMode")
        if (wantsImu) {
            try {
                openImu()
            } catch (t: Throwable) {
                Log.e(TAG, "could not start the IMU", t)
                closeImu()
            }
        }
    }

    private fun readDisplayMode(): GlassesDisplayMode? {
        val reply = mcuCommand(NrealProtocol.MCU_R_DISP_MODE)?.takeIf { it.isOk } ?: return null
        val code = reply.payload.firstOrNull()?.toInt()?.and(0xFF) ?: return null
        return GlassesDisplayMode.fromCode(code)
    }

    private fun mcuCommand(msgId: Int, data: ByteArray = ByteArray(0)): McuPacket? {
        val conn = connection ?: return null
        synchronized(responseLock) {
            awaitedMsgId = msgId
            response = null
        }
        if (!write(conn, mcuInterface, mcuOut, NrealProtocol.buildMcuPacket(msgId, data))) {
            synchronized(responseLock) { awaitedMsgId = -1 }
            return null
        }
        synchronized(responseLock) {
            val deadline = System.currentTimeMillis() + COMMAND_TIMEOUT_MS
            while (response == null) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) break
                try {
                    responseLock.wait(remaining)
                } catch (e: InterruptedException) {
                    break
                }
            }
            awaitedMsgId = -1
            return response
        }
    }

    private fun startMcuReader(conn: UsbDeviceConnection, endpoint: UsbEndpoint) {
        val thread = Thread({
            val buffer = ByteArray(NrealProtocol.PACKET_SIZE)
            var failures = 0
            while (!Thread.currentThread().isInterrupted && connection === conn) {
                val read = conn.bulkTransfer(endpoint, buffer, buffer.size, READ_TIMEOUT_MS)
                if (read <= 0) {
                    // A timeout is normal (the glasses only talk when asked); a gone device is not.
                    if (findDevice() == null && ++failures > 3) break
                    continue
                }
                failures = 0
                val packet = NrealProtocol.parseMcuPacket(buffer.copyOf(), read) ?: continue
                val consumed = synchronized(responseLock) {
                    if (packet.msgId == awaitedMsgId && response == null) {
                        response = packet
                        responseLock.notifyAll()
                        true
                    } else {
                        false
                    }
                }
                if (!consumed) onMcuPush(packet)
            }
            if (connection === conn) {
                worker.post {
                    closeInternal()
                    notifyChanged()
                }
            }
        }, "glasses-mcu-reader")
        thread.isDaemon = true
        mcuReader = thread
        thread.start()
    }

    private fun onMcuPush(packet: McuPacket) {
        val button = packet.asButtonEvent() ?: return
        when (button.virtual) {
            NrealProtocol.BUTTON_BRIGHTNESS_UP, NrealProtocol.BUTTON_BRIGHTNESS_DOWN -> {
                val before = brightness
                if (buttonsAsControls && before != null && before != button.value) {
                    // The glasses changed their brightness by themselves; the buttons are meant
                    // as controls now, so the brightness goes back to what it was.
                    worker.post { mcuCommand(NrealProtocol.MCU_W_BRIGHTNESS, byteArrayOf(before.toByte())) }
                } else {
                    brightness = button.value
                }
            }
            NrealProtocol.BUTTON_MODE_2D, NrealProtocol.BUTTON_MODE_3D -> worker.post {
                displayMode = readDisplayMode()
                notifyChanged()
            }
        }
        mainHandler.post {
            listener?.onGlassesButton(button)
            listener?.onGlassesChanged()
        }
    }

    // ---------------------------------------------------------------- IMU

    private fun openImu() {
        val conn = connection ?: return
        val device = findDevice() ?: return
        val imuId = NrealProtocol.imuInterfaceId(device.productId)
        val usbInterface = findInterface(device, imuId) ?: throw IllegalStateException("IMU interface $imuId not found")
        if (!conn.claimInterface(usbInterface, true)) throw IllegalStateException("claim IMU interface failed")
        imuInterface = usbInterface
        val input = findEndpoint(usbInterface, UsbConstants.USB_DIR_IN) ?: throw IllegalStateException("IMU has no IN endpoint")
        imuIn = input
        imuOut = findEndpoint(usbInterface, UsbConstants.USB_DIR_OUT)
        write(conn, usbInterface, imuOut, NrealProtocol.imuStreamCommand(true))

        val thread = Thread({ readImu(conn, input) }, "glasses-imu-reader")
        thread.isDaemon = true
        imuReader = thread
        thread.start()
    }

    private fun readImu(conn: UsbDeviceConnection, endpoint: UsbEndpoint) {
        val buffer = ByteArray(maxOf(NrealProtocol.PACKET_SIZE, endpoint.maxPacketSize))
        var lastTimestamp = 0L
        var biasYaw = 0f
        var biasPitch = 0f
        var stillSamples = 0
        var sumYaw = 0f
        var sumPitch = 0f
        var sumDt = 0f
        val self = Thread.currentThread()
        var failures = 0
        while (!self.isInterrupted && imuReader === self) {
            val read = conn.bulkTransfer(endpoint, buffer, buffer.size, READ_TIMEOUT_MS)
            if (read <= 0) {
                // A timeout is the normal pause between samples; a failure that returns at once
                // would otherwise spin this thread.
                failures = if (read < 0) failures + 1 else 0
                if (failures > 3) {
                    try {
                        Thread.sleep(20)
                    } catch (e: InterruptedException) {
                        // How closeImu ends it; uncaught it would end the whole app.
                        return
                    }
                }
                continue
            }
            failures = 0
            val sample = NrealProtocol.parseImuSample(buffer, read) ?: continue
            val previous = lastTimestamp
            lastTimestamp = sample.timestampNs
            if (previous == 0L) continue
            val dt = (sample.timestampNs - previous) / 1e9f
            if (dt <= 0f || dt > 0.1f) continue
            imuListener?.onImuSample(sample, dt, System.nanoTime())

            // Slowly learn the gyroscope's resting offset whenever the head is nearly still.
            val yaw = sample.yawRate
            val pitch = sample.pitchRate
            if (abs(yaw - biasYaw) < STILL_RATE && abs(pitch - biasPitch) < STILL_RATE) {
                if (++stillSamples > STILL_SAMPLES) {
                    biasYaw += (yaw - biasYaw) * BIAS_GAIN
                    biasPitch += (pitch - biasPitch) * BIAS_GAIN
                }
            } else {
                stillSamples = 0
            }

            sumYaw += (yaw - biasYaw) * dt
            sumPitch += (pitch - biasPitch) * dt
            sumDt += dt
            if (sumDt >= HEAD_REPORT_INTERVAL) {
                val yawRate = sumYaw / sumDt
                val pitchRate = sumPitch / sumDt
                val elapsed = sumDt
                sumYaw = 0f
                sumPitch = 0f
                sumDt = 0f
                if (headListener != null) mainHandler.post { headListener?.onHeadMotion(yawRate, pitchRate, elapsed) }
            }
        }
    }

    private fun closeImu() {
        val reader = imuReader
        imuReader = null
        reader?.interrupt()
        val conn = connection
        val usbInterface = imuInterface
        if (conn != null && usbInterface != null) {
            try {
                write(conn, usbInterface, imuOut, NrealProtocol.imuStreamCommand(false))
                conn.releaseInterface(usbInterface)
            } catch (t: Throwable) {
                Log.w(TAG, "closing the IMU failed: $t")
            }
        }
        imuInterface = null
        imuIn = null
        imuOut = null
    }

    // ---------------------------------------------------------------- shared

    private fun closeInternal() {
        closeImu()
        isConnected = false
        val conn = connection
        connection = null
        mcuReader?.interrupt()
        mcuReader = null
        try {
            mcuInterface?.let { conn?.releaseInterface(it) }
            conn?.close()
        } catch (t: Throwable) {
            Log.w(TAG, "closing the glasses failed: $t")
        }
        mcuInterface = null
        mcuIn = null
        mcuOut = null
        displayMode = null
        brightness = null
    }

    /**
     * Sends an output report: through the interrupt OUT endpoint when the interface has one,
     * otherwise as a HID SET_REPORT control request.
     */
    private fun write(conn: UsbDeviceConnection, usbInterface: UsbInterface?, out: UsbEndpoint?, packet: ByteArray): Boolean {
        val sent = if (out != null) {
            conn.bulkTransfer(out, packet, packet.size, WRITE_TIMEOUT_MS)
        } else {
            conn.controlTransfer(
                HID_SET_REPORT_REQUEST_TYPE, HID_SET_REPORT, HID_OUTPUT_REPORT,
                usbInterface?.id ?: 0, packet, packet.size, WRITE_TIMEOUT_MS,
            )
        }
        return sent >= 0
    }

    private fun findInterface(device: UsbDevice, id: Int): UsbInterface? {
        for (i in 0 until device.interfaceCount) {
            val usbInterface = device.getInterface(i)
            if (usbInterface.id == id && usbInterface.interfaceClass == UsbConstants.USB_CLASS_HID) return usbInterface
        }
        return null
    }

    private fun findEndpoint(usbInterface: UsbInterface, direction: Int): UsbEndpoint? {
        for (i in 0 until usbInterface.endpointCount) {
            val endpoint = usbInterface.getEndpoint(i)
            if (endpoint.direction == direction && endpoint.type == UsbConstants.USB_ENDPOINT_XFER_INT) return endpoint
        }
        return null
    }

    private fun notifyChanged() {
        mainHandler.post { listener?.onGlassesChanged() }
    }

    companion object {
        /** The brightest of the glasses' steps. */
        const val MAX_BRIGHTNESS = 7

        private const val TAG = "UnrealVisionUsb"
        private const val COMMAND_TIMEOUT_MS = 1000L
        private const val READ_TIMEOUT_MS = 200
        private const val WRITE_TIMEOUT_MS = 500
        private const val HID_SET_REPORT_REQUEST_TYPE = 0x21
        private const val HID_SET_REPORT = 0x09
        private const val HID_OUTPUT_REPORT = 0x0200

        /** rad/s; below this the head counts as resting for offset learning. */
        private const val STILL_RATE = 0.035f
        private const val STILL_SAMPLES = 300
        private const val BIAS_GAIN = 0.002f
        private const val HEAD_REPORT_INTERVAL = 0.005f
    }
}
