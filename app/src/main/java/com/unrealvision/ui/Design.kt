package com.unrealvision.ui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Build
import android.view.animation.PathInterpolator

/**
 * The look of the app: calm neutral surfaces, one accent, generous corners, type that does the
 * work. On the glasses black is see-through, so surfaces there are lit glass rather than paint.
 *
 * The phone and the glasses are on screen at the same time and never share a colour table that
 * changes under them.
 */
class Scheme(
    val PANEL: Int, val CARD: Int, val CARD_PRESSED: Int, val STROKE: Int,
    val TEXT: Int, val TEXT_DIM: Int, val ACCENT: Int, val OK: Int,
    val WARN: Int, val DANGER: Int, val KEY: Int, val DOWN: Int, val INK: Int,
    val GRID: Int, val RIM: Int,
    /** Quiet fill of controls lying on a card: buttons, tracks, segment backgrounds. */
    val FILL: Int, val FILL_PRESSED: Int,
    val TEXT_FAINT: Int,
    /** The raised part of a segmented control, and what is written on it. */
    val RAISED: Int, val ON_RAISED: Int,
)

object Palette {
    /** Nothing: on the glasses the world shows through. */
    const val BLACK = 0xFF000000.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()

    // Glass surfaces and what lies on them.
    const val PANEL = 0xF21C1D21.toInt()
    const val CARD = 0x1AFFFFFF
    const val CARD_PRESSED = 0x38FFFFFF
    const val STROKE = 0x1FFFFFFF
    const val TEXT = 0xFFFFFFFF.toInt()
    const val TEXT_DIM = 0xA8FFFFFF.toInt()
    const val TEXT_FAINT = 0x70FFFFFF
    const val ACCENT = 0xFF2E8BFF.toInt()
    const val INK = 0xFFFFFFFF.toInt()
    const val SCRIM = 0x00000000
    const val HANDLE = 0xB3FFFFFF.toInt()
    const val BACKDROP = 0xEB232428.toInt()
    const val FRAME = 0x0DFFFFFF
    const val TRACK = 0x40FFFFFF

    /** Title bars of overlapping windows: solid, or the ones behind would show through. */
    const val TITLE = 0xFF232428.toInt()
    const val TITLE_FOCUSED = 0xFF3A3B41.toInt()

    /** Solid versions for places that must cover what is behind them (the phone at night). */
    val night = Scheme(
        PANEL = 0xFF000000.toInt(), CARD = 0xFF1B1C1F.toInt(), CARD_PRESSED = 0xFF2B2C30.toInt(), STROKE = 0x26FFFFFF,
        TEXT = WHITE, TEXT_DIM = 0xFF9A9BA2.toInt(), ACCENT = 0xFF3B93FF.toInt(), OK = 0xFF30D26B.toInt(),
        WARN = 0xFFFFA63D.toInt(), DANGER = 0xFFFF5A52.toInt(), KEY = 0xFF1F6FE0.toInt(), DOWN = 0xFF185AB8.toInt(), INK = WHITE,
        GRID = 0xFF2A2B2F.toInt(), RIM = 0xFF3B93FF.toInt(),
        FILL = 0xFF2B2C30.toInt(), FILL_PRESSED = 0xFF3C3D43.toInt(), TEXT_FAINT = 0xFF6C6D74.toInt(), RAISED = 0xFF5E5F66.toInt(),
        ON_RAISED = WHITE,
    )
    val day = Scheme(
        PANEL = 0xFFF3F3F7.toInt(), CARD = WHITE, CARD_PRESSED = 0xFFE4E4EA.toInt(), STROKE = 0x1F1B1C1F,
        TEXT = 0xFF141518.toInt(), TEXT_DIM = 0xFF5F6068.toInt(), ACCENT = 0xFF0A6CEB.toInt(), OK = 0xFF1E9E4A.toInt(),
        WARN = 0xFFB86200.toInt(), DANGER = 0xFFD9342B.toInt(), KEY = 0xFF0A6CEB.toInt(), DOWN = 0xFF0855BC.toInt(), INK = WHITE,
        GRID = 0xFFE0E0E6.toInt(), RIM = 0xFF0A6CEB.toInt(),
        FILL = 0xFFEBEBF0.toInt(), FILL_PRESSED = 0xFFDADAE1.toInt(), TEXT_FAINT = 0xFF9A9BA3.toInt(), RAISED = WHITE,
        ON_RAISED = 0xFF141518.toInt(),
    )

    /** The glasses: glass, whatever the phone's theme. */
    val glass = Scheme(
        PANEL, CARD, CARD_PRESSED, STROKE, TEXT, TEXT_DIM, 0xFF6DB1FF.toInt(), 0xFF3DDC7C.toInt(),
        0xFFFFB454.toInt(), 0xFFFF6B63.toInt(), ACCENT, 0xFF1F6FD8.toInt(), INK, 0x24FFFFFF, WHITE,
        FILL = 0x24FFFFFF, FILL_PRESSED = 0x47FFFFFF, TEXT_FAINT = TEXT_FAINT, RAISED = 0xFFE6E8EC.toInt(),
        ON_RAISED = 0xFF1B1C20.toInt(),
    )

    fun phone(config: Configuration) =
        if ((config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES) night else day
}

/**
 * Inter (SIL OFL), cut for its size: the optical size axis gives large titles their tight,
 * high-contrast shapes and small text its open ones.
 */
object Fonts {
    private const val FILE = "fonts/Inter.ttf"
    private val cache = HashMap<Int, Typeface>()
    @Volatile private var context: Context? = null

    fun init(from: Context) {
        if (context == null) context = from.applicationContext
    }

    /** [weight] 400 regular, 500 medium, 600 semibold, 700 bold; [size] picks the optical cut. */
    fun get(weight: Int, size: Float): Typeface {
        val optical = if (size >= Design.HEAD) 32 else 14
        val key = weight * 100 + optical
        cache[key]?.let { return it }
        val assets = context?.assets
        val made = try {
            assets?.let {
                Typeface.Builder(it, FILE)
                    .setFontVariationSettings("'wght' $weight, 'opsz' $optical")
                    .setWeight(weight)
                    .setFallback("sans-serif")
                    .build()
            }
        } catch (e: RuntimeException) {
            null
        } ?: Typeface.create(Typeface.DEFAULT, weight, false)
        cache[key] = made
        return made
    }
}

object Design {
    const val HAIR = 1f
    const val FINE = 2
    const val TINY = 4
    const val DENSE = 6
    const val COMPACT = 10
    const val OFFSET = 14
    const val EDGE = 18
    const val INDENT = 28
    const val ICON_SMALL = 36
    const val APP_ICON = 40
    const val TILE_ICON = 64
    const val TILE = 112
    const val TASK_MAX = 170
    const val SWITCH = 51
    const val HERO = 188
    const val HERO_LOW = 116
    const val DIALOG = 520
    const val PAD_SPACE = 0.46f
    const val PAD_SPLIT = 0.9f
    const val LIST_SPACE = 0.52f
    const val MAP_DASH = 5f
    const val PEN = 1.5f
    const val HAIR_DP = 1
    const val GAP = 8
    const val INSET = 12
    const val SPACE = 16
    const val GUTTER = 20
    const val SECTION = 28
    const val END = 32
    const val HIT = 44
    const val ACTION = 52
    const val ICON = 20
    const val CONTROL = 14f
    const val PLATE = 22f
    const val CUT = 10f
    const val WINDOW = 28f
    const val CAPSULE = 999f
    const val FLOAT = 8f
    const val MAP = 176
    const val READING = 720
    const val REMOTE = 1024
    const val WIDE = 720
    const val OPTICAL_WIDTH = 320f
    const val OPTICAL_HEIGHT = 300f
    const val NARROW = 360
    const val LOW = 520
    const val TITLE = 32f
    const val HEAD = 22f
    const val LEAD = 17f
    const val BODY = 16f
    const val SMALL = 15f
    const val CAPTION = 13f
    const val MICRO = 12f
    const val BADGE = 11f
    const val BAR = 48f
    const val TASKBAR = 56f
    const val FEEDBACK = 110L
    const val REVEAL = 320L
    const val SETTLE = 380L
    const val DAMPING = 0.82f
    const val RESPONSE = 8.5f

    /** Grown by this much under the pointer, shrunk by this much under a press. */
    const val HOVER_SCALE = 1.06f
    const val PRESS_SCALE = 0.94f

    val easing = PathInterpolator(0.22f, 1f, 0.36f, 1f)
    val medium: Typeface get() = Fonts.get(600, BODY)
    val display: Typeface get() = Fonts.get(700, TITLE)
    val digits: Typeface get() = Fonts.get(500, BODY)

    // Lightly damped, single settling motion for a user-initiated selection.
    val settle = android.animation.TimeInterpolator { fraction ->
        if (fraction >= 1f) 1f else {
            val t = fraction * RESPONSE
            val w = kotlin.math.sqrt(1f - DAMPING * DAMPING)
            1f - kotlin.math.exp(-DAMPING * t) * (kotlin.math.cos(w * t) + DAMPING / w * kotlin.math.sin(w * t))
        }
    }

    val variableFonts: Boolean get() = Build.VERSION.SDK_INT >= 26
}
