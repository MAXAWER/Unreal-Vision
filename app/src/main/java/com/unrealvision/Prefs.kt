package com.unrealvision

import android.content.Context
import android.content.SharedPreferences
import com.unrealvision.core.layout.Anchor
import com.unrealvision.core.layout.Arrangement
import com.unrealvision.core.layout.Eye
import com.unrealvision.core.layout.ScreenLayout
import com.unrealvision.core.layout.ScreenSpec
import com.unrealvision.core.layout.Video3d
import com.unrealvision.core.tracking.ViewGeometry
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** How apps are shown on the glasses. */
enum class WindowMode(val needsPrivileges: Boolean) {
    /** Apps run directly on the glasses' display: native refresh rate, protected video works. */
    NATIVE(false),

    /** One virtual screen with a freely chosen resolution, size and position. */
    VIRTUAL(true),

    /** Movable, resizable windows over a black (see-through) background. */
    FLOATING(true),

    /** Two apps side by side. */
    SPLIT(true),

    /** One small window shown to a single eye. */
    MONO(true),

    /** Several virtual screens standing around the user, with windows and a taskbar on each. */
    DESKTOPS(true),

    /** The spatial desktop: every window stands on its own around the user, with a dock below. */
    SPACE(true),
}

/** What surrounds the windows of the spatial desktop; the room is what the glasses let through. */
enum class Scenery { ROOM, DUSK, AURORA, NIGHT, STUDIO }

enum class PointerStyle { TOUCH, MOUSE }

enum class ControlMode {
    /** The phone's screen is a touchpad. */
    TOUCHPAD,

    /** The phone is waved like a remote. */
    AIR_MOUSE,

    /** The head points, nothing has to be held: for a phone that stays in the pocket. */
    HEAD,
}

enum class GyroSource { PHONE, GLASSES }

/** How the picture drawn by this app is held against head movement. */
enum class Stabilization {
    /** The picture is glued to the glasses, as on any monitor. */
    OFF,

    /** The screen floats in front of the user: shake is taken out, turning away brings it along. */
    FOLLOW,

    /** The screen is pinned in space until it is re-centred. */
    FIXED,
}

/** When the row of hands-free buttons is shown on the glasses. */
enum class DockMode { AUTO, ALWAYS, OFF }

/** Where letting the head pointer rest clicks. */
enum class DwellScope { OFF, DOCK, EVERYWHERE }

/** What the brightness buttons on the glasses do. */
enum class GlassesButtons { BRIGHTNESS, CONTROL }

/** All user settings, persisted in SharedPreferences. Read and written on the main thread. */
class Prefs(context: Context) {
    private val store: SharedPreferences =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val listeners = ArrayList<() -> Unit>()
    private var batchDepth = 0
    private var changedInBatch = false

    init {
        migrate()
    }

    // Display
    /** «Пространство» by default: every app in a window of its own around the user, stabilised. */
    var windowMode: WindowMode by enumPref("window_mode", WindowMode.SPACE)

    // The spatial desktop.
    /** Width of a new window, pixels; its height follows from [spaceWindowHeight]. */
    var spaceWindowWidth: Int by intPref("space_window_width", 1392)
    var spaceWindowHeight: Int by intPref("space_window_height", 784)
    var spaceWindowDpi: Int by intPref("space_window_dpi", 200)

    /** Angle between neighbouring windows, degrees. */
    var spaceGap: Int by intPref("space_gap", 2)

    /** What surrounds the windows. */
    var scenery: Scenery by enumPref("scenery", Scenery.ROOM)

    /** Apps that always stand in the dock, in order. */
    var dockApps: List<String>
        get() = store.getString("dock_apps", "").orEmpty().split('|').filter { it.isNotEmpty() }
        set(value) {
            val text = value.distinct().joinToString("|")
            if (text == store.getString("dock_apps", "")) return
            store.edit().putString("dock_apps", text).apply()
            changed()
        }
    var refreshRate: Int by intPref("refresh_rate", 120)
    var nativeDpi: Int by intPref("native_dpi", 0)

    // Virtual screen
    var virtualWidth: Int by intPref("virtual_width", 1920)
    var virtualHeight: Int by intPref("virtual_height", 1080)
    var virtualDpi: Int by intPref("virtual_dpi", 240)
    var screenScale: Int by intPref("screen_scale", 100)
    var screenOffsetX: Int by intPref("screen_offset_x", 0)
    var screenOffsetY: Int by intPref("screen_offset_y", 0)

    // Screen in space (head tracking through the glasses' IMU)
    var stabilization: Stabilization by enumPref("stabilization", Stabilization.FOLLOW)
    var stabFollowTime: Float by floatPref("stab_follow_time", 0.3f)
    var stabDeadZone: Int by intPref("stab_dead_zone", 6)
    var stabHorizonLock: Boolean by boolPref("stab_horizon_lock", true)
    var stabAutoRecenter: Boolean by boolPref("stab_auto_recenter", true)

    /** Milliseconds the head pose is predicted ahead; 0 picks a value from the refresh rate. */
    var stabPredictionMs: Int by intPref("stab_prediction_ms", 0)

    /** Diagonal field of view of the glasses, degrees. */
    var glassesFov: Int by intPref("glasses_fov", 46)

    /**
     * How strongly tremor and vibration are kept out of the picture's movement: 0 off, 1 light,
     * 2 medium, 3 strong (also used while walking).
     */
    var stabSmoothing: Int by intPref("stab_smoothing", 2)

    // Flips the sense of one axis of the glasses' gyroscope, should a model report it the other way.
    var stabInvertYaw: Boolean by boolPref("stab_invert_yaw", false)
    var stabInvertPitch: Boolean by boolPref("stab_invert_pitch", false)
    var stabInvertRoll: Boolean by boolPref("stab_invert_roll", false)

    // The screen as a real object: its diagonal and how far away it is.
    /** Diagonal of the screen in space, inches. */
    var screenDiagonal: Int by intPref("screen_diagonal", DEFAULT_DIAGONAL)

    /** Distance of the screen in space, centimetres. */
    var screenDistanceCm: Int by intPref("screen_distance_cm", DEFAULT_DISTANCE_CM)

    /** Each eye gets its own picture, so the screen is seen at [screenDistanceCm]. */
    var stereoDepth: Boolean by boolPref("stereo_depth", false)

    /** Distance between the pupils, millimetres. */
    var ipdMm: Int by intPref("ipd_mm", 63)

    /** Where the glasses' optics make both eyes' pictures meet, centimetres (calibration). */
    var stereoZeroCm: Int by intPref("stereo_zero_cm", DEFAULT_DISTANCE_CM)

    /**
     * Experimental: apps in windows get the glasses' gyroscope, accelerometer and rotation as
     * if they were the phone's, through an Android virtual device.
     */
    var headSensorsForApps: Boolean by boolPref("head_sensors_for_apps", false)

    /** The focused window shows a 3D video: each eye gets its half of the picture. */
    var video3d: Video3d by enumPref("video_3d", Video3d.OFF)
    var video3dSwap: Boolean by boolPref("video_3d_swap", false)

    /** How much larger than the glasses' own picture the screen looks; 1 = pixel for pixel. */
    val screenSizeFactor: Double
        get() = ViewGeometry.sizeFactor(screenDiagonal.toFloat(), screenDistanceCm / 100f, glassesFov.toFloat())

    /** Both eyes get their own picture: for depth, or for a 3D video. */
    val stereoWanted: Boolean get() = stereoDepth || video3d != Video3d.OFF

    // The computer (UVLink): how its screen is asked for.
    /** 0 extra virtual monitor, 1 the PC's monitor number [pcMonitor], 2 virtual and primary. */
    var pcDisplay: Int by intPref("pc_display", 0)
    var pcMonitor: Int by intPref("pc_monitor", 0)
    var pcWidth: Int by intPref("pc_width", 1920)
    var pcHeight: Int by intPref("pc_height", 1080)
    var pcFps: Int by intPref("pc_fps", 60)
    var pcBitrateMbps: Int by intPref("pc_bitrate_mbps", 40)
    var pcAudio: Boolean by boolPref("pc_audio", true)

    /** The PC connected to last, by its host id. */
    var pcLastHost: String by stringPref("pc_last_host", "")

    // Multi-display: several virtual screens around the user, with windows on them.
    var desktopCount: Int by intPref("desktop_count", 3)
    var desktopArrangement: Arrangement by enumPref("desktop_arrangement", Arrangement.ARC)

    /** Shape and size of each screen, as ScreenSpec.formatList writes it. */
    var desktopScreensText: String by stringPref("desktop_screens", "WIDE@100,WIDE@100,WIDE@100")

    /** Angle between neighbouring screens, degrees. */
    var desktopGap: Int by intPref("desktop_gap", 3)

    /** The screen that stands straight ahead after centring (-1: the middle one). */
    var desktopPrimary: Int by intPref("desktop_primary", -1)
    var desktopTaskbar: Boolean by boolPref("desktop_taskbar", true)

    /** Choosing an app on a screen out of view turns the screens until it is in front. */
    var desktopBringToFront: Boolean by boolPref("desktop_bring_to_front", true)

    /** The mode to go back to when the multi-display mode is switched off. */
    var desktopPreviousMode: WindowMode by enumPref("desktop_previous_mode", WindowMode.VIRTUAL)

    /** The screens' shapes, exactly [desktopCount] of them. */
    var desktopScreens: List<ScreenSpec>
        get() = ScreenSpec.fit(ScreenSpec.parseList(desktopScreensText), desktopCount.coerceIn(1, ScreenLayout.MAX_SCREENS))
        set(value) {
            desktopScreensText = ScreenSpec.formatList(value)
        }

    /** Not a setting: the screen that was in front last. */
    var desktopCurrent: Int
        get() = store.getInt("desktop_current", 0)
        set(value) {
            store.edit().putInt("desktop_current", value).apply()
        }

    // Floating windows
    var floatWidth: Int by intPref("float_width", 1000)
    var floatHeight: Int by intPref("float_height", 640)
    var floatDpi: Int by intPref("float_dpi", 240)

    // Split screen
    var splitRatio: Int by intPref("split_ratio", 50)
    var splitDpi: Int by intPref("split_dpi", 240)

    // Single-eye mini window
    var monoEye: Eye by enumPref("mono_eye", Eye.RIGHT)
    var monoAnchor: Anchor by enumPref("mono_anchor", Anchor.BOTTOM_RIGHT)
    var monoWidth: Int by intPref("mono_width", 480)
    var monoHeight: Int by intPref("mono_height", 860)
    var monoDpi: Int by intPref("mono_dpi", 200)

    // Pointer
    var controlMode: ControlMode by enumPref("control_mode", ControlMode.TOUCHPAD)
    var pointerStyle: PointerStyle by enumPref("pointer_style", PointerStyle.TOUCH)
    var touchpadSensitivity: Float by floatPref("touchpad_sensitivity", 1f)
    var touchpadAcceleration: Float by floatPref("touchpad_acceleration", 1f)
    var scrollSpeed: Float by floatPref("scroll_speed", 1f)
    var naturalScroll: Boolean by boolPref("natural_scroll", true)
    var tapDrag: Boolean by boolPref("tap_drag", false)
    var cursorScale: Float by floatPref("cursor_scale", 1f)
    var cursorArrow by boolPref("cursor_arrow", false)
    var cursorAutoHideSeconds: Int by intPref("cursor_auto_hide", 4)
    var haptics: Boolean by boolPref("haptics", true)

    // Gyroscope (air mouse)
    var gyroSource: GyroSource by enumPref("gyro_source", GyroSource.PHONE)
    var gyroSensitivityX: Float by floatPref("gyro_sensitivity_x", 1f)
    var gyroSensitivityY: Float by floatPref("gyro_sensitivity_y", 1f)
    var gyroSmoothing: Float by floatPref("gyro_smoothing", 0.5f)
    var gyroDeadZone: Float by floatPref("gyro_dead_zone", 0.012f)
    var gyroAcceleration: Float by floatPref("gyro_acceleration", 0.3f)
    var gyroInvertX: Boolean by boolPref("gyro_invert_x", false)
    var gyroInvertY: Boolean by boolPref("gyro_invert_y", false)
    var gyroRollCompensation: Boolean by boolPref("gyro_roll_compensation", true)

    // Hands-free control
    var headPointerGain: Float by floatPref("head_pointer_gain", 1.6f)
    var dwellClick: Boolean by boolPref("dwell_click", true)
    var dwellMs: Int by intPref("dwell_ms", 900)
    var dockMode: DockMode by enumPref("dock_mode", DockMode.AUTO)
    var pocketLock: Boolean by boolPref("pocket_lock", true)
    var externalMouse: Boolean by boolPref("external_mouse", true)
    var dwellScope: DwellScope by enumPref("dwell_scope", DwellScope.DOCK)
    var headNodClick: Boolean by boolPref("head_nod_click", true)
    var headShakeBack: Boolean by boolPref("head_shake_back", true)

    /** Seconds without deliberate pointing after which the head pointer rests (hidden, still); 0 = never. */
    var headRestSeconds: Int by intPref("head_rest_seconds", 4)
    var glassesButtons: GlassesButtons by enumPref("glasses_buttons", GlassesButtons.BRIGHTNESS)

    // Behaviour
    var keyboardOnPhone: Boolean by boolPref("keyboard_on_phone", true)
    var closeAppsWithWindow: Boolean by boolPref("close_apps_with_window", true)
    var touchpadWhileScreenOff: Boolean by boolPref("touchpad_while_screen_off", true)
    var volumeKeysAsButtons: Boolean by boolPref("volume_keys_as_buttons", false)
    var uiScale: Float by floatPref("ui_scale", 1f)
    var screenOffHintSeen: Boolean by boolPref("screen_off_hint_seen", false)

    /**
     * Not a setting: remembers that the glasses' density is overridden right now, so the override
     * can still be undone after the glasses were unplugged or the app was restarted.
     */
    var densityOverridden: Boolean
        get() = store.getBoolean("density_overridden", false)
        set(value) {
            store.edit().putBoolean("density_overridden", value).apply()
        }

    /**
     * Not a setting: the resting offset of the glasses' gyroscope (rad/s per axis) as last
     * learned, so that tracking is steady from the first second of the next session.
     */
    var gyroBias: FloatArray?
        get() {
            val parts = store.getString("gyro_bias", null)?.split(',') ?: return null
            if (parts.size != 3) return null
            val values = parts.map { it.toFloatOrNull() ?: return null }
            return floatArrayOf(values[0], values[1], values[2])
        }
        set(value) {
            val text = value?.takeIf { it.size == 3 }?.joinToString(",")
            store.edit().putString("gyro_bias", text).apply()
        }

    /**
     * Apps that forbid capturing their picture and are therefore opened directly on the glasses
     * rather than in a window of the scene.
     */
    var directApps: Set<String>
        get() = store.getString("direct_apps", "").orEmpty().split('|').filter { it.isNotEmpty() }.toSet()
        set(value) {
            val text = value.sorted().joinToString("|")
            if (text == store.getString("direct_apps", "")) return
            store.edit().putString("direct_apps", text).apply()
            changed()
        }

    /**
     * Settings written by an older version that the defaults of a newer one replace, once.
     * 7 (0.6.0): direct mode and the single screen give way to «Пространство», where apps are
     * stabilised and each has a window of its own.
     */
    private fun migrate() {
        val version = store.getInt("defaults_version", 0)
        if (version >= DEFAULTS_VERSION) return
        val editor = store.edit()
        val mode = store.getString("window_mode", null)
        if (version < 7 && (mode == WindowMode.NATIVE.name || mode == WindowMode.VIRTUAL.name)) {
            editor.putString("window_mode", WindowMode.SPACE.name)
        }
        editor.putInt("defaults_version", DEFAULTS_VERSION).apply()
    }

    /** Packages launched recently, most recent first. */
    var recentApps: List<String>
        get() = store.getString("recent_apps", "").orEmpty().split('|').filter { it.isNotEmpty() }
        set(value) {
            store.edit().putString("recent_apps", value.take(MAX_RECENT).joinToString("|")).apply()
        }

    fun noteAppLaunched(packageName: String) {
        recentApps = listOf(packageName) + recentApps.filter { it != packageName }
    }

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    /** Applies several changes and notifies the listeners once, at the end. */
    fun batch(block: Prefs.() -> Unit) {
        batchDepth++
        try {
            block()
        } finally {
            batchDepth--
            if (batchDepth == 0 && changedInBatch) {
                changedInBatch = false
                changed()
            }
        }
    }

    private fun changed() {
        if (batchDepth > 0) {
            changedInBatch = true
            return
        }
        for (listener in ArrayList(listeners)) listener()
    }

    private fun intPref(key: String, default: Int) = object : ReadWriteProperty<Prefs, Int> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>): Int = store.getInt(key, default)

        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Int) {
            if (store.getInt(key, default) == value) return
            store.edit().putInt(key, value).apply()
            changed()
        }
    }

    private fun stringPref(key: String, default: String) = object : ReadWriteProperty<Prefs, String> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>): String = store.getString(key, default) ?: default

        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: String) {
            if (getValue(thisRef, property) == value) return
            store.edit().putString(key, value).apply()
            changed()
        }
    }

    private fun floatPref(key: String, default: Float) = object : ReadWriteProperty<Prefs, Float> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>): Float = store.getFloat(key, default)

        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Float) {
            if (store.getFloat(key, default) == value) return
            store.edit().putFloat(key, value).apply()
            changed()
        }
    }

    private fun boolPref(key: String, default: Boolean) = object : ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>): Boolean = store.getBoolean(key, default)

        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Boolean) {
            if (store.getBoolean(key, default) == value) return
            store.edit().putBoolean(key, value).apply()
            changed()
        }
    }

    private inline fun <reified T : Enum<T>> enumPref(key: String, default: T) =
        object : ReadWriteProperty<Prefs, T> {
            override fun getValue(thisRef: Prefs, property: KProperty<*>): T {
                val name = store.getString(key, null) ?: return default
                return enumValues<T>().firstOrNull { it.name == name } ?: default
            }

            override fun setValue(thisRef: Prefs, property: KProperty<*>, value: T) {
                if (getValue(thisRef, property) == value) return
                store.edit().putString(key, value.name).apply()
                changed()
            }
        }

    companion object {
        private const val MAX_RECENT = 12
        private const val DEFAULTS_VERSION = 7

        /** 100″ at 3 m: the size at which the glasses show their picture pixel for pixel. */
        const val DEFAULT_DIAGONAL = 100
        const val DEFAULT_DISTANCE_CM = 300
    }
}
