package com.unrealvision.privileged

import android.content.Context
import android.hardware.Sensor
import android.hardware.display.VirtualDisplay
import android.hardware.display.VirtualDisplayConfig
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.view.Surface
import androidx.annotation.RequiresApi
import java.lang.reflect.Proxy
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Apps that only know an upright phone, or refuse to be resized, fill their window all the same
 * instead of standing in the middle of it as a strip. Android 16 and later.
 */
@RequiresApi(34)
internal fun VirtualDisplayConfig.Builder.letAppsFill() {
    if (Build.VERSION.SDK_INT < 36) return
    try {
        javaClass.getMethod("setIgnoreActivitySizeRestrictions", Boolean::class.javaPrimitiveType).invoke(this, true)
    } catch (t: Throwable) {
        Log.i("UnrealVision", "apps keep their own shape: ${t.cause ?: t}")
    }
}

/**
 * Lends the glasses' motion sensors to apps (experimental). Runs in the shell-uid helper.
 *
 * Android's virtual devices (the companion "app streaming" framework) may bring sensors of their
 * own: an app shown on a virtual device's display that asks for the gyroscope or the rotation
 * vector gets the device's sensors instead of the phone's. So 360° videos and Cardboard-style
 * apps follow the head, while the phone lies in a pocket.
 *
 * Everything here is system API, reached by reflection, and needs the shell's
 * CREATE_VIRTUAL_DEVICE and a companion association, which the shell can make for itself.
 * Whether the system lets it is only known on the phone; [status] says how far it got.
 */
internal class HeadSensors(private val context: Context, private val exec: (String) -> String) {

    private var device: Any? = null
    private val sensors = HashMap<Int, Any>()
    private val executor: Executor = Executors.newSingleThreadExecutor()

    /** What happened last, for the journal and the app's message. */
    @Volatile var status: String = "не запускалось"
        private set

    val ready: Boolean get() = device != null

    /** Creates a display of the virtual device (making the device first), or returns null. */
    @Synchronized
    fun createDisplay(name: String, width: Int, height: Int, dpi: Int, surface: Surface?, refreshRate: Float, flags: IntArray): VirtualDisplay? {
        if (Build.VERSION.SDK_INT < 34) {
            status = "нужен Android 14 или новее"
            return null
        }
        val created = device ?: createDevice() ?: return null
        var last: Throwable? = null
        for (candidate in flags) {
            try {
                val builder = VirtualDisplayConfig.Builder(name, width, height, dpi).setFlags(candidate)
                if (surface != null) builder.setSurface(surface)
                if (refreshRate > 0f) builder.setRequestedRefreshRate(refreshRate)
                builder.letAppsFill()
                val method = created.javaClass.getMethod(
                    "createVirtualDisplay", VirtualDisplayConfig::class.java, Executor::class.java, VirtualDisplay.Callback::class.java,
                )
                val display = method.invoke(created, builder.build(), executor, null) as? VirtualDisplay
                if (display != null) {
                    status = "работает: ${sensors.size} датчика"
                    return display
                }
            } catch (t: Throwable) {
                last = unwrap(t)
            }
        }
        status = "дисплей устройства не создан: ${describe(last)}"
        Log.w(TAG, status, last)
        return null
    }

    /** Hands the newest head sample to the apps: orientation (Android's world), rates, gravity. */
    fun send(qx: Float, qy: Float, qz: Float, qw: Float, gx: Float, gy: Float, gz: Float, ax: Float, ay: Float, az: Float, nanos: Long) {
        if (sensors.isEmpty()) return
        try {
            for ((type, sensor) in sensors) {
                val values = when (type) {
                    Sensor.TYPE_GAME_ROTATION_VECTOR -> floatArrayOf(qx, qy, qz, qw)
                    Sensor.TYPE_ROTATION_VECTOR -> floatArrayOf(qx, qy, qz, qw, 0f)
                    Sensor.TYPE_GYROSCOPE -> floatArrayOf(gx, gy, gz)
                    Sensor.TYPE_ACCELEROMETER -> floatArrayOf(ax, ay, az)
                    else -> continue
                }
                val builder = eventConstructor.newInstance(values)
                setTimestamp.invoke(builder, nanos)
                sendEvent.invoke(sensor, buildEvent.invoke(builder))
            }
        } catch (t: Throwable) {
            Log.w(TAG, "head sample not delivered", unwrap(t))
        }
    }

    /** Closes the device once its last display is gone. */
    @Synchronized
    fun close() {
        val current = device ?: return
        device = null
        sensors.clear()
        try {
            current.javaClass.getMethod("close").invoke(current)
        } catch (t: Throwable) {
            Log.w(TAG, "virtual device close failed", unwrap(t))
        }
    }

    // Looked up once: events go out a few hundred times a second.
    private val eventClass by lazy { Class.forName("android.companion.virtual.sensor.VirtualSensorEvent") }
    private val eventBuilder by lazy { Class.forName("android.companion.virtual.sensor.VirtualSensorEvent\$Builder") }
    private val eventConstructor by lazy { eventBuilder.getConstructor(FloatArray::class.java) }
    private val setTimestamp by lazy { eventBuilder.getMethod("setTimestampNanos", Long::class.javaPrimitiveType) }
    private val buildEvent by lazy { eventBuilder.getMethod("build") }
    private val sendEvent by lazy { Class.forName("android.companion.virtual.sensor.VirtualSensor").getMethod("sendEvent", eventClass) }

    private fun createDevice(): Any? {
        val association = associationId() ?: return null
        for (types in SENSOR_SETS) {
            try {
                val created = newDevice(association, types)
                device = created
                sensors.clear()
                @Suppress("UNCHECKED_CAST")
                val list = created.javaClass.getMethod("getVirtualSensorList").invoke(created) as List<Any>
                for (sensor in list) sensors[sensor.javaClass.getMethod("getType").invoke(sensor) as Int] = sensor
                Log.i(TAG, "virtual device with sensors ${sensors.keys} (association $association)")
                return created
            } catch (t: Throwable) {
                val cause = unwrap(t)
                status = "виртуальное устройство не создано: ${describe(cause)}"
                Log.w(TAG, status, cause)
            }
        }
        return null
    }

    private fun newDevice(association: Int, types: IntArray): Any {
        val configBuilder = Class.forName("android.companion.virtual.sensor.VirtualSensorConfig\$Builder")
        val paramsBuilderClass = Class.forName("android.companion.virtual.VirtualDeviceParams\$Builder")
        val callbackClass = Class.forName("android.companion.virtual.sensor.VirtualSensorCallback")
        val params = paramsBuilderClass.getConstructor().newInstance()
        paramsBuilderClass.getMethod("setName", String::class.java).invoke(params, "Unreal Vision")
        // POLICY_TYPE_SENSORS = 0, DEVICE_POLICY_CUSTOM = 1.
        paramsBuilderClass.getMethod("setDevicePolicy", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType).invoke(params, 0, 1)
        for (type in types) {
            val builder = configBuilder.getConstructor(Int::class.javaPrimitiveType, String::class.java)
                .newInstance(type, "Unreal Vision ${sensorName(type)}")
            fun call(name: String, kind: Class<*>, value: Any) {
                try {
                    configBuilder.getMethod(name, kind).invoke(builder, value)
                } catch (ignored: NoSuchMethodException) {
                }
            }
            call("setVendor", String::class.java, "Unreal Vision")
            call("setMaximumRange", Float::class.javaPrimitiveType!!, if (type == Sensor.TYPE_ACCELEROMETER) 39.2f else 34.9f)
            call("setResolution", Float::class.javaPrimitiveType!!, 0.001f)
            call("setPower", Float::class.javaPrimitiveType!!, 0.5f)
            call("setMinDelay", Int::class.javaPrimitiveType!!, 2_500)
            call("setMaxDelay", Int::class.javaPrimitiveType!!, 200_000)
            val config = configBuilder.getMethod("build").invoke(builder)
            paramsBuilderClass.getMethod("addVirtualSensorConfig", config.javaClass).invoke(params, config)
        }
        // The system tells which sensors apps listen to; all are fed regardless.
        val callback = Proxy.newProxyInstance(callbackClass.classLoader, arrayOf(callbackClass)) { proxy, method, args ->
            when (method.name) {
                "toString" -> "UnrealVisionSensorCallback"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                else -> null
            }
        }
        paramsBuilderClass.getMethod("setVirtualSensorCallback", Executor::class.java, callbackClass).invoke(params, executor, callback)
        val built = paramsBuilderClass.getMethod("build").invoke(params)
        val manager = manager()
        val method = manager.javaClass.getMethod("createVirtualDevice", Int::class.javaPrimitiveType, built.javaClass)
        return method.invoke(manager, association, built) ?: error("createVirtualDevice returned null")
    }

    private fun manager(): Any {
        val binder = Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
            .invoke(null, "virtualdevice") as IBinder
        val serviceClass = Class.forName("android.companion.virtual.IVirtualDeviceManager")
        val service = Class.forName("android.companion.virtual.IVirtualDeviceManager\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        val managerClass = Class.forName("android.companion.virtual.VirtualDeviceManager")
        val constructor = managerClass.getDeclaredConstructor(serviceClass, Context::class.java)
        constructor.isAccessible = true
        return constructor.newInstance(service, context)
    }

    /** The shell's companion association, made first if there is none. */
    private fun associationId(): Int? {
        findAssociation()?.let { return it }
        val result = exec("cmd companiondevice associate 0 $PACKAGE $MAC $PROFILE")
        Log.i(TAG, "companion associate: ${result.trim()}")
        findAssociation()?.let { return it }
        // Older shells take no profile.
        exec("cmd companiondevice associate 0 $PACKAGE $MAC")
        findAssociation()?.let { return it }
        status = "не удалось создать связь companion: ${result.trim().take(160)}"
        return null
    }

    private fun findAssociation(): Int? {
        val list = exec("cmd companiondevice list 0")
        for (line in list.lineSequence()) {
            if (!line.contains(PACKAGE)) continue
            Regex("""mId=(\d+)""").find(line)?.let { return it.groupValues[1].toInt() }
            line.trim().split(Regex("\\s+")).lastOrNull()?.toIntOrNull()?.let { return it }
        }
        return null
    }

    private fun sensorName(type: Int): String = when (type) {
        Sensor.TYPE_GAME_ROTATION_VECTOR -> "Game Rotation Vector"
        Sensor.TYPE_ROTATION_VECTOR -> "Rotation Vector"
        Sensor.TYPE_GYROSCOPE -> "Gyroscope"
        Sensor.TYPE_ACCELEROMETER -> "Accelerometer"
        else -> "Sensor $type"
    }

    private fun unwrap(t: Throwable?): Throwable? =
        if (t is java.lang.reflect.InvocationTargetException) t.targetException ?: t else t

    private fun describe(t: Throwable?): String =
        t?.let { "${it.javaClass.simpleName}: ${it.message.orEmpty().take(200)}" } ?: "нет ответа"

    private companion object {
        const val TAG = "UnrealVision"
        const val PACKAGE = "com.android.shell"
        const val MAC = "02:55:56:00:00:01"
        const val PROFILE = "android.app.role.COMPANION_DEVICE_APP_STREAMING"

        /** Tried in turn: some releases accept only some sensor types for virtual devices. */
        val SENSOR_SETS = arrayOf(
            intArrayOf(Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_ROTATION_VECTOR, Sensor.TYPE_GYROSCOPE, Sensor.TYPE_ACCELEROMETER),
            intArrayOf(Sensor.TYPE_GYROSCOPE, Sensor.TYPE_ACCELEROMETER),
        )
    }
}
