package com.unrealvision.privileged

import android.annotation.SuppressLint
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import java.io.FileDescriptor
import java.nio.ByteBuffer
import java.nio.ByteOrder

@SuppressLint("DiscouragedPrivateApi", "BlockedPrivateApi", "PrivateApi")
object Evdev {
    const val EV_KEY = 1

    /** _IOW('E', 0x90, int) */
    private const val EVIOCGRAB = 0x40044590
    /** struct input_event: timeval (2 longs), __u16 type, __u16 code, __s32 value. */
    val EVENT_SIZE = if (android.os.Process.is64Bit()) 24 else 16

    /** Read-only is all shell may have, and all a grab needs. Closed again by [Os.close]. */
    fun open(path: String): FileDescriptor =
        Os.open(path, OsConstants.O_RDONLY or OsConstants.O_NONBLOCK or OsConstants.O_CLOEXEC, 0)

    /**
     * Takes the device for this file alone. The ioctl looks only at whether its argument is a null
     * pointer; the platform's ioctlInt always hands over the address of a local int. For the same
     * reason it cannot let go again: closing the file does that.
     */
    fun grab(fd: FileDescriptor) {
        try {
            val int = Int::class.javaPrimitiveType
            if (Build.VERSION.SDK_INT >= 31) {
                Os::class.java.getMethod("ioctlInt", FileDescriptor::class.java, int).invoke(null, fd, EVIOCGRAB)
            } else {
                val ref = Class.forName("android.system.Int32Ref")
                val one = ref.getConstructor(int).newInstance(1)
                Os::class.java.getMethod("ioctlInt", FileDescriptor::class.java, int, ref).invoke(null, fd, EVIOCGRAB, one)
            }
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException
        }
    }

    /** Calls [onEvent] with type, code and value of everything there is to read now. */
    inline fun drain(fd: FileDescriptor, buffer: ByteBuffer, onEvent: (Int, Int, Int) -> Unit) {
        while (true) {
            buffer.clear()
            val read = try {
                Os.read(fd, buffer)
            } catch (e: ErrnoException) {
                if (e.errno == OsConstants.EAGAIN) return
                throw e
            }
            if (read < EVENT_SIZE) return
            var at = 0
            while (at + EVENT_SIZE <= read) {
                val body = at + EVENT_SIZE - 8
                onEvent(
                    buffer.getShort(body).toInt() and 0xffff,
                    buffer.getShort(body + 2).toInt() and 0xffff,
                    buffer.getInt(body + 4),
                )
                at += EVENT_SIZE
            }
        }
    }

    fun buffer(): ByteBuffer = ByteBuffer.allocateDirect(EVENT_SIZE * 64).order(ByteOrder.nativeOrder())

    fun pollIn(fd: FileDescriptor) = StructPollfd().apply {
        this.fd = fd
        events = OsConstants.POLLIN.toShort()
    }
}
