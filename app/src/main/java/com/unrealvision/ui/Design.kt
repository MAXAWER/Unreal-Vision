package com.unrealvision.ui

import android.content.res.Configuration
import android.graphics.Typeface
import android.view.animation.PathInterpolator

/**
 * Parallax. The phone and the optical compositor can be on screen at the same
 * time. Never switch a process-wide colour table on a configuration change.
 */
class Scheme(
    val PANEL: Int, val CARD: Int, val CARD_PRESSED: Int, val STROKE: Int,
    val TEXT: Int, val TEXT_DIM: Int, val ACCENT: Int, val OK: Int,
    val WARN: Int, val DANGER: Int, val KEY: Int, val DOWN: Int, val INK: Int,
    val GRID: Int, val RIM: Int,
)

object Palette {
    // The uninterrupted black area around windows is transparent on the waveguide.
    const val BLACK = 0xFF000000.toInt()
    const val PANEL = 0xFF0A1417.toInt()
    const val CARD = 0xFF142328.toInt()
    const val CARD_PRESSED = 0xFF253D40.toInt()
    const val STROKE = 0xFF344B4F.toInt()
    const val TEXT = 0xFFF1F7F4.toInt()
    const val TEXT_DIM = 0xFFADC2C4.toInt()
    const val ACCENT = 0xFFC6F66B.toInt()
    const val INK = 0xFF122113.toInt()
    const val SCRIM = 0xC0000000.toInt()
    const val HANDLE = 0xCCC6F66B.toInt()
    const val BACKDROP = 0xF00A1417.toInt()
    const val FRAME = 0xFF071013.toInt()
    const val TRACK = 0x99628186.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()
    val night = Scheme(PANEL, CARD, CARD_PRESSED, STROKE, TEXT, TEXT_DIM, ACCENT,
        0xFF7AE5C6.toInt(), 0xFFFFC378.toInt(), 0xFFFFA39B.toInt(), ACCENT,
        0xFFA7DA4B.toInt(), INK, 0xFF243537.toInt(), 0xFF7E999E.toInt())
    val day = Scheme(0xFFF1F5F0.toInt(), WHITE, 0xFFDCECE3.toInt(), 0xFFC2D3CA.toInt(),
        0xFF102825.toInt(), 0xFF435C57.toInt(), 0xFF255D41.toInt(), 0xFF006549.toInt(),
        0xFF804400.toInt(), 0xFFA32330.toInt(), 0xFF173F35.toInt(), 0xFF255D41.toInt(),
        0xFFF5FFED.toInt(), 0xFFD9E5DD.toInt(), 0xFF607D72.toInt())

    fun phone(config: Configuration) =
        if ((config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES) night else day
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
    const val TILE_ICON = 54
    const val TILE = 112
    const val TASK_MAX = 170
    const val SWITCH = 72
    const val HERO = 156
    const val HERO_LOW = 104
    const val DIALOG = 520
    const val PAD_SPACE = 0.43f
    const val PAD_SPLIT = 0.9f
    const val LIST_SPACE = 0.52f
    const val MAP_DASH = 5f
    const val PEN = 1.5f
    const val HAIR_DP = 1
    const val GAP = 8
    const val INSET = 12
    const val SPACE = 16
    const val GUTTER = 20
    const val SECTION = 24
    const val END = 32
    const val HIT = 48
    const val ACTION = 56
    const val ICON = 22
    const val CONTROL = 14f
    const val PLATE = 24f
    const val CUT = 8f
    const val WINDOW = 18f
    const val FLOAT = 8f
    const val MAP = 176
    const val READING = 720
    const val REMOTE = 1024
    const val WIDE = 720
    const val OPTICAL_WIDTH = 320f
    const val OPTICAL_HEIGHT = 300f
    const val NARROW = 360
    const val LOW = 520
    const val TITLE = 28f
    const val HEAD = 20f
    const val LEAD = 17f
    const val BODY = 15f
    const val SMALL = 14f
    const val CAPTION = 13f
    const val MICRO = 12f
    const val BADGE = 10f
    const val BAR = 48f
    const val TASKBAR = 56f
    const val FEEDBACK = 110L
    const val REVEAL = 210L
    const val SETTLE = 280L
    const val DAMPING = 0.86f
    const val RESPONSE = 7.5f
    val easing = PathInterpolator(0.18f, 0.82f, 0.22f, 1f)
    val medium: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val display: Typeface = Typeface.create(Typeface.DEFAULT, 700, false)
    val digits: Typeface = Typeface.MONOSPACE

    // Lightly damped, single settling motion for a user-initiated selection.
    val settle = android.animation.TimeInterpolator { fraction ->
        if (fraction >= 1f) 1f else {
            val t = fraction * RESPONSE
            val w = kotlin.math.sqrt(1f - DAMPING * DAMPING)
            1f - kotlin.math.exp(-DAMPING * t) * (kotlin.math.cos(w * t) + DAMPING / w * kotlin.math.sin(w * t))
        }
    }
}
