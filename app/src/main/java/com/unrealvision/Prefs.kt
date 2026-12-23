package com.unrealvision

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import com.unrealvision.core.desk.DeskPreset
import com.unrealvision.core.layout.Video3d
import com.unrealvision.core.tracking.ViewGeometry
import kotlin.math.abs
import kotlin.math.ln
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** How apps are shown on the glasses. */
enum class WindowMode {
    /** Apps run directly on the glasses' display: native refresh rate, protected video works. */
    NATIVE,

    /** The desktop: screens and windows standing in space around the user, with a dock below. */
    SPACE,
}

/** Who sees a window that is pinned to the view. */
enum class PinnedEye { BOTH, LEFT, RIGHT }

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
enum class GlassesButtons {
    BRIGHTNESS,
    CONTROL,

    /** They control while there is nothing else to control with, and are for brightness otherwise. */
    AUTO,
}

/** All user settings, persisted in SharedPreferences. Read and written on the main thread. */
class Prefs(context: Context) {
    private val store: SharedPreferences =
        context.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val listeners = ArrayList<() -> Unit>()
    private var batchDepth = 0
    private var changedInBatch = false

    /** The keys of what the user chooses: [reset] forgets them, and nothing else. */
    private val choices = HashSet<String>()

    init {
        migrate()
    }

    // The desktop
    var windowMode: WindowMode by enumPref("window_mode", WindowMode.SPACE)

    /** Size of a new window, pixels. */
    var spaceWindowWidth: Int by intPref("space_window_width", 1392)
    var spaceWindowHeight: Int by intPref("space_window_height", 784)

    /** Density of the apps in windows: how large their text is. */
    var spaceWindowDpi: Int by intPref("space_window_dpi", 200)

    /** Angle between things that stand side by side, degrees. */
    var spaceGap: Int by intPref("space_gap", 2)

    /** How large everything on the desktop looks; 1 is pixel for pixel. */
    var windowSize: Float by floatPref("window_size", 1f)

    /**
     * How far away windows are, centimetres. It never changes how large they look: it shows when the
     * head moves, and in the difference between the eyes.
     */
    var windowDistanceCm: Int by intPref("window_distance_cm", DEFAULT_WINDOW_DISTANCE_CM)

    /** Who sees the window that stays before the eyes; one eye only leaves the other free. */
    var pinnedEye: PinnedEye by enumPref("pinned_eye", PinnedEye.BOTH)

    /** The windows and screens are put back at the next start, their apps with them. */
    var restoreDesk: Boolean by boolPref("restore_desk", true)

    /** The desktop starts by itself when the glasses are plugged in. */
    var autoStart: Boolean by boolPref("auto_start", true)

    /** A camera watches the head move: the phone stands on the desk and looks at the user. */
    var followHead: Boolean by boolPref("follow_head", false)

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
    /**
     * What the user wants the glasses to run at; 0: as they do by themselves. Changing it takes their
     * picture away for a moment, so nothing but his own choice does. (The former key held a wish of the app.)
     */
    var refreshRate: Int by intPref("glasses_rate", 0)

    /** The rate that earlier versions wrote into Android itself was taken out again. */
    var systemModeCleared: Boolean by boolPref("system_mode_cleared", false, chosen = false)
    var nativeDpi: Int by intPref("native_dpi", 0)

    // Head tracking through the glasses' IMU
    var stabilization: Stabilization by enumPref("stabilization", Stabilization.FOLLOW)
    var stabFollowTime: Float by floatPref("stab_follow_time", 0.3f)
    var stabDeadZone: Int by intPref("stab_dead_zone", 6)
    var stabHorizonLock: Boolean by boolPref("stab_horizon_lock", true)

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

    // The screen of the VR player's cinema, as a real object.
    /** Its diagonal, inches. */
    var screenDiagonal: Int by intPref("screen_diagonal", DEFAULT_DIAGONAL)

    /** How far away it is, centimetres. */
    var screenDistanceCm: Int by intPref("screen_distance_cm", DEFAULT_DISTANCE_CM)

    /** Each eye gets its own picture, so that things are seen at their distance. */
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
    var pcLastHost: String by stringPref("pc_last_host", "", chosen = false)

    // Pointer
    var controlMode: ControlMode by enumPref("control_mode", ControlMode.TOUCHPAD)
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
    var dwellMs: Int by intPref("dwell_ms", 900)
    var dockMode: DockMode by enumPref("dock_mode", DockMode.AUTO)
    var pocketLock: Boolean by boolPref("pocket_lock", true)
    var externalMouse: Boolean by boolPref("external_mouse", true)
    var dwellScope: DwellScope by enumPref("dwell_scope", DwellScope.DOCK)
    var headNodClick: Boolean by boolPref("head_nod_click", true)
    var headShakeBack: Boolean by boolPref("head_shake_back", true)

    /** Seconds without deliberate pointing after which the head pointer rests (hidden, still); 0 = never. */
    var headRestSeconds: Int by intPref("head_rest_seconds", 4)
    var glassesButtons: GlassesButtons by enumPref("glasses_buttons", GlassesButtons.AUTO)

    // Behaviour
    var keyboardOnPhone: Boolean by boolPref("keyboard_on_phone", true)
    var closeAppsWithWindow: Boolean by boolPref("close_apps_with_window", true)
    var touchpadWhileScreenOff: Boolean by boolPref("touchpad_while_screen_off", true)
    var volumeKeysAsButtons: Boolean by boolPref("volume_keys_as_buttons", false)
    var uiScale: Float by floatPref("ui_scale", 1f)
    var screenOffHintSeen: Boolean by boolPref("screen_off_hint_seen", false, chosen = false)

    /**
     * Not a setting: remembers that the glasses' density is overridden right now, so the override
     * can still be undone after the glasses were unplugged or the app was restarted.
     */
    var densityOverridden: Boolean
        get() = store.getBoolean("density_overridden", false)
        set(value) {
            store.edit().putBoolean("density_overridden", value).apply()
        }

    /** Not a setting: what the app has given itself once, see [com.unrealvision.core.start.Grant]. */
    var grantsGiven: String by stringPref("grants_given", "", chosen = false)

    /** Not a setting: how often the remote was opened for a new session; its hints end after a few. */
    var remoteVisits: Int by intPref("remote_visits", 0, chosen = false)

    /** Not a setting: the user knows that the lock button leaves the glasses alone. */
    var lockButtonTold: Boolean by boolPref("lock_button_told", false, chosen = false)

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

    /** The phone's notifications appear on the glasses for a moment. */
    var notices: Boolean by boolPref("notices", false)

    /** Not a setting: the screens to set up while no desktop has been kept yet. */
    var firstScreens: DeskPreset by enumPref("first_screens", DeskPreset.ONE, chosen = false)

    /** Not a setting: the user has been shown the choice of screens. */
    var screensOffered: Boolean by boolPref("screens_offered", false, chosen = false)

    /** Not a setting: a session was running and was not ended by the user. */
    var sessionWanted: Boolean
        get() = store.getBoolean("session_wanted", false)
        set(value) {
            store.edit().putBoolean("session_wanted", value).apply()
        }

    /**
     * Settings written by an older version that a newer one replaces, once.
     * 7 (0.6.0): direct mode and the single screen give way to the desktop in space.
     * 8 (0.7.0): one desktop instead of six modes. Monitors become its screens, the size of the
     * picture becomes the size of the windows, and their distance a thing of its own. What can no
     * longer be chosen is forgotten, so that nothing odd lives on where nobody can see it.
     */
    private fun migrate() {
        val version = store.getInt("defaults_version", 0)
        if (version >= DEFAULTS_VERSION) return
        val editor = store.edit()
        val mode = store.getString("window_mode", null)
        if (version < 7 && mode == WindowMode.NATIVE.name || mode != null && mode != WindowMode.NATIVE.name) {
            editor.putString("window_mode", WindowMode.SPACE.name)
        }
        if (version in 1..7) {
            editor.putString(
                "first_screens",
                when {
                    mode == "DESKTOPS" -> when (store.getInt("desktop_count", 3)) {
                        1 -> DeskPreset.ONE
                        2 -> DeskPreset.TWO
                        3 -> DeskPreset.THREE
                        else -> DeskPreset.FOUR
                    }
                    mode == null || mode == WindowMode.SPACE.name -> DeskPreset.FREE
                    else -> DeskPreset.ONE
                }.name,
            )
            val diagonal = store.getInt("screen_diagonal", DEFAULT_DIAGONAL)
            val distance = store.getInt("screen_distance_cm", DEFAULT_DISTANCE_CM)
            val size = ViewGeometry.sizeFactor(diagonal.toFloat(), distance / 100f, store.getInt("glasses_fov", 46).toFloat()).toFloat()
            if (diagonal != DEFAULT_DIAGONAL || distance != DEFAULT_DISTANCE_CM) editor.putFloat("window_size", size.coerceIn(MIN_WINDOW_SIZE, MAX_WINDOW_SIZE))
            if (distance != DEFAULT_DISTANCE_CM) editor.putInt("window_distance_cm", distance.coerceIn(70, 400))
            // The cinema of the VR player keeps them, unless it would be a stamp or a wall.
            if (size !in 0.6f..2f) editor.remove("screen_diagonal").remove("screen_distance_cm")

            // One speed for everything that moves the cursor, and what the new controls can show.
            val speed = store.getFloat("touchpad_sensitivity", 1f)
            val step = CURSOR_SPEEDS.minBy { abs(ln(it / speed)) }
            editor.putFloat("touchpad_sensitivity", step).putFloat("pointer_speed", step)
            editor.putInt("stab_smoothing", store.getInt("stab_smoothing", 2).coerceIn(1, 3))
            editor.putInt("glasses_fov", store.getInt("glasses_fov", 46).coerceIn(40, 56))
        }
        for (key in RETIRED) editor.remove(key)
        // Left on by mistake it would turn every 3D video inside out, and its switch has moved.
        editor.remove("video_3d_swap")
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

    // The phone's own screen during a session
    /** The lock button darkens only the phone while the glasses are in use. */
    var lockButton: Boolean by boolPref("lock_button", true)

    /** Not a setting: how a dark screen turned out to be best made on this phone, see DarkWays. */
    var darkWays: String
        get() = store.getString("dark_ways", "").orEmpty()
        set(value) {
            store.edit().putString("dark_ways", value).apply()
        }

    /**
     * Not a setting: Android's own handling of the power button is set aside right now and has to
     * be put back. Written at once, not some time later: it must survive the end of the process.
     */
    var powerButtonSetAside: Boolean
        get() = store.getBoolean("power_button_set_aside", false)
        @SuppressLint("ApplySharedPref")
        set(value) {
            store.edit().putBoolean("power_button_set_aside", value).commit()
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

    /**
     * The usual settings again. What is no choice stays: the windows, the dock and its favourites,
     * the access, the apps known to refuse windows, and everything the app remembers for itself.
     */
    fun reset() {
        val editor = store.edit()
        for (key in choices) editor.remove(key)
        editor.apply()
        changed()
    }

    private fun changed() {
        if (batchDepth > 0) {
            changedInBatch = true
            return
        }
        for (listener in ArrayList(listeners)) listener()
    }

    private fun intPref(key: String, default: Int, chosen: Boolean = true) = object : ReadWriteProperty<Prefs, Int> {
        init {
            if (chosen) choices += key
        }

        override fun getValue(thisRef: Prefs, property: KProperty<*>): Int = store.getInt(key, default)

        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Int) {
            if (store.getInt(key, default) == value) return
            store.edit().putInt(key, value).apply()
            changed()
        }
    }

    private fun stringPref(key: String, default: String, chosen: Boolean = true) = object : ReadWriteProperty<Prefs, String> {
        init {
            if (chosen) choices += key
        }

        override fun getValue(thisRef: Prefs, property: KProperty<*>): String = store.getString(key, default) ?: default

        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: String) {
            if (getValue(thisRef, property) == value) return
            store.edit().putString(key, value).apply()
            changed()
        }
    }

    private fun floatPref(key: String, default: Float) = object : ReadWriteProperty<Prefs, Float> {
        init {
            choices += key
        }

        override fun getValue(thisRef: Prefs, property: KProperty<*>): Float = store.getFloat(key, default)

        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Float) {
            if (store.getFloat(key, default) == value) return
            store.edit().putFloat(key, value).apply()
            changed()
        }
    }

    private fun boolPref(key: String, default: Boolean, chosen: Boolean = true) = object : ReadWriteProperty<Prefs, Boolean> {
        init {
            if (chosen) choices += key
        }

        override fun getValue(thisRef: Prefs, property: KProperty<*>): Boolean = store.getBoolean(key, default)

        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Boolean) {
            if (store.getBoolean(key, default) == value) return
            store.edit().putBoolean(key, value).apply()
            changed()
        }
    }

    private inline fun <reified T : Enum<T>> enumPref(key: String, default: T, chosen: Boolean = true) =
        object : ReadWriteProperty<Prefs, T> {
            init {
                if (chosen) choices += key
            }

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

    // Mouse, keyboard, gamepad, head and voice: control without the phone
    /** The head points while there is nothing for a hand; otherwise it only looks around. */
    var headWhenAway: Boolean by boolPref("head_when_away", true)

    /** Of a mouse and a gamepad; the touchpad has a speed of its own. */
    var pointerSpeed: Float by floatPref("pointer_speed", 1f)

    /** To the user the cursor has one speed, whatever moves it. One of [CURSOR_SPEEDS]. */
    var cursorSpeed: Float
        get() = touchpadSensitivity
        set(value) = batch {
            touchpadSensitivity = value
            pointerSpeed = value
        }

    /** The wheel moves the content the way it turns, as a finger would. */
    var mouseNaturalScroll: Boolean by boolPref("mouse_natural_scroll", false)

    /** The second button goes back instead of opening a menu. */
    var mouseRightIsBack: Boolean by boolPref("mouse_right_is_back", false)

    /** Listens when asked to: head held to a shoulder, right stick held, Meta+H. */
    var voice: Boolean by boolPref("voice", false)

    companion object {
        private const val MAX_RECENT = 12
        private const val DEFAULTS_VERSION = 8

        /** 100″ at 3 m: the size at which the glasses show their picture pixel for pixel. */
        const val DEFAULT_DIAGONAL = 100
        const val DEFAULT_DISTANCE_CM = 300

        /** An arm's length and a half: near enough for leaning over to be felt. */
        const val DEFAULT_WINDOW_DISTANCE_CM = 150
        const val MIN_WINDOW_SIZE = 0.5f
        const val MAX_WINDOW_SIZE = 2f

        /** From slow to fast, in steps that feel alike. */
        val CURSOR_SPEEDS = listOf(0.6f, 0.8f, 1f, 1.35f, 1.8f)

        /** Written by older versions, read by none any more. */
        private val RETIRED = listOf(
            "desktop_arrangement", "desktop_bring_to_front", "desktop_count", "desktop_current", "desktop_gap",
            "desktop_previous_mode", "desktop_primary", "desktop_rows", "desktop_screens", "desktop_taskbar",
            "dwell_click", "float_dpi", "float_height", "float_width", "head_pointer_gain",
            "mono_anchor", "mono_dpi", "mono_eye", "mono_height", "mono_width", "pointer_style",
            "screen_offset_x", "screen_offset_y", "screen_scale", "split_dpi", "split_ratio", "stab_auto_recenter",
            "virtual_dpi", "virtual_height", "virtual_width",
        )
    }
}
