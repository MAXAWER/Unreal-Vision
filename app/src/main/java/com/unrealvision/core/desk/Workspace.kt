package com.unrealvision.core.desk

import com.unrealvision.core.IRect
import com.unrealvision.core.Size

/** One window as it is remembered: which app it held, and where and how it stood. */
data class SavedWindow(
    /** The app's activity, as `package/class`. */
    val app: String,
    val title: String = "",
    /** The number in its display's name, by which a display that was kept for it is found. 0: none. */
    val key: Int = 0,
    /** The task that ran in it; never trusted without the package. */
    val task: Int = -1,
    /** Its picture's size, pixels. */
    val width: Int = 0,
    val height: Int = 0,
    /** Where a free window stands; the height is null at eye level. */
    val yaw: Double? = null,
    val pitch: Double? = null,
    val zoom: Double = 1.0,
    /** The size to go back to while it fills the view. */
    val restore: Size? = null,
    /** The screen it stands on, 0 for none. */
    val screen: Int = 0,
    /** On a screen: the part it fills, or null while it is loose at [loose]. */
    val zone: Zone? = null,
    val loose: IRect? = null,
    val minimized: Boolean = false,
    /** It never leaves the view; [yaw] and [pitch] count from where that points. */
    val pinned: Boolean = false,
) {
    val packageName: String get() = app.substringBefore('/')
}

/** Everything that stands on the desktop, to be put back after a restart. */
data class Workspace(
    val screens: List<DeskScreen> = emptyList(),
    /** From the bottom to the top. */
    val windows: List<SavedWindow> = emptyList(),
    /** Which of [windows] was in use, or -1. */
    val focused: Int = -1,
    /** The direction of the desktop that lay straight ahead. */
    val front: Double = 0.0,
    /** How often the phone had been started when this was written: tells a restart from a crash. */
    val boot: Int = -1,
) {
    val isEmpty: Boolean get() = screens.isEmpty() && windows.isEmpty()

    /**
     * This desktop together with those of [others], windows from an earlier one that were left shut,
     * whose apps have no window here: so that they are still there the next time. They go below, and
     * claim no display, which may be somebody else's by now.
     */
    fun withUnopened(others: List<SavedWindow>): Workspace {
        val left = others.filter { old -> windows.none { it.packageName == old.packageName } }.map { it.copy(key = 0) }
        return copy(windows = left + windows, focused = if (focused < 0) -1 else focused + left.size)
    }

    /**
     * The workspace as text, one thing per line with named values. A reader skips names it does
     * not know and lines it cannot read, so an older app opens what a newer one wrote.
     */
    fun format(): String = buildString {
        append("desk v=").append(VERSION).append(" front=").append(number(front))
        if (boot >= 0) append(" boot=").append(boot)
        append('\n')
        for (screen in screens) {
            append("screen id=").append(screen.id).append(" w=").append(screen.width).append(" h=").append(screen.height)
            append(" yaw=").append(number(screen.yaw)).append(" pitch=").append(number(screen.pitch))
            if (screen.zoom != 1.0) append(" zoom=").append(number(screen.zoom))
            append('\n')
        }
        windows.forEachIndexed { index, window ->
            append("window app=").append(escape(window.app))
            if (window.title.isNotEmpty()) append(" title=").append(escape(window.title))
            if (window.key > 0) append(" key=").append(window.key)
            if (window.task >= 0) append(" task=").append(window.task)
            append(" w=").append(window.width).append(" h=").append(window.height)
            window.yaw?.let { append(" yaw=").append(number(it)) }
            window.pitch?.let { append(" pitch=").append(number(it)) }
            if (window.zoom != 1.0) append(" zoom=").append(number(window.zoom))
            window.restore?.let { append(" back=").append(it.width).append(',').append(it.height) }
            if (window.screen != 0) append(" screen=").append(window.screen)
            window.zone?.let { append(" zone=").append(it.left).append(',').append(it.top).append(',').append(it.right).append(',').append(it.bottom) }
            window.loose?.let { append(" loose=").append(it.left).append(',').append(it.top).append(',').append(it.right).append(',').append(it.bottom) }
            if (window.minimized) append(" min=1")
            if (window.pinned) append(" pin=1")
            if (index == focused) append(" focus=1")
            append('\n')
        }
    }

    companion object {
        const val VERSION = 1

        /** More than the desktop ever holds: a damaged file must not open windows without end. */
        private const val MAX_WINDOWS = 24
        private val APP = Regex("[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+")

        /** Reads what [format] wrote; null when [text] is not a workspace at all. */
        fun parse(text: String?): Workspace? {
            val lines = text.orEmpty().lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
            val head = lines.firstOrNull() ?: return null
            if (!head.startsWith("desk ")) return null
            val screens = ArrayList<DeskScreen>()
            val windows = ArrayList<SavedWindow>()
            var focused = -1
            for (line in lines.drop(1)) {
                val values = values(line)
                when (line.substringBefore(' ')) {
                    "screen" -> screen(values)?.let { screen ->
                        if (screens.size < DeskScreen.MAX && screens.none { it.id == screen.id }) screens += screen
                    }
                    "window" -> window(values)?.let { window ->
                        if (windows.size >= MAX_WINDOWS) return@let
                        if (values["focus"] == "1") focused = windows.size
                        // Two windows cannot have one display.
                        windows += if (window.key > 0 && windows.any { it.key == window.key }) window.copy(key = 0) else window
                    }
                }
            }
            // A window whose screen is gone stands on its own.
            val placed = windows.map { if (it.screen != 0 && screens.none { s -> s.id == it.screen }) it.copy(screen = 0, zone = null, loose = null) else it }
            val first = values(head)
            return Workspace(screens, placed, focused, first["front"].angle() ?: 0.0, first["boot"]?.toIntOrNull()?.coerceAtLeast(-1) ?: -1)
        }

        private fun screen(v: Map<String, String>): DeskScreen? {
            val id = v["id"]?.toIntOrNull()?.takeIf { it > 0 } ?: return null
            val width = v["w"]?.toIntOrNull() ?: return null
            val height = v["h"]?.toIntOrNull() ?: return null
            return DeskScreen(id, width, height, v["yaw"].angle() ?: 0.0, v["pitch"].angle() ?: 0.0, v["zoom"].zoom()).resized(Size(width, height))
        }

        private fun window(v: Map<String, String>): SavedWindow? {
            // It ends up in a command of the shell: nothing but what such a name is made of.
            val app = v["app"]?.let { unescape(it) }?.takeIf { APP.matches(it) } ?: return null
            val zone = numbers(v["zone"], 4)?.let { (l, t, r, b) ->
                try {
                    Zone(l.toFloat(), t.toFloat(), r.toFloat(), b.toFloat())
                } catch (e: IllegalArgumentException) {
                    null
                }
            }
            return SavedWindow(
                app = app,
                title = v["title"]?.let { unescape(it) }.orEmpty(),
                key = v["key"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
                task = v["task"]?.toIntOrNull()?.coerceAtLeast(-1) ?: -1,
                width = v["w"]?.toIntOrNull()?.coerceIn(0, 8192) ?: 0,
                height = v["h"]?.toIntOrNull()?.coerceIn(0, 8192) ?: 0,
                yaw = v["yaw"].angle(),
                pitch = v["pitch"].angle(),
                zoom = v["zoom"].zoom(),
                restore = numbers(v["back"], 2)?.let { (w, h) -> Size(w.toInt(), h.toInt()) }?.takeIf { it.width > 0 && it.height > 0 },
                screen = v["screen"]?.toIntOrNull() ?: 0,
                zone = zone,
                loose = numbers(v["loose"], 4)?.let { (l, t, r, b) -> IRect(l.toInt(), t.toInt(), r.toInt(), b.toInt()) }?.takeIf { !it.isEmpty },
                minimized = v["min"] == "1",
                pinned = v["pin"] == "1",
            )
        }

        private fun values(line: String): Map<String, String> =
            line.split(' ').mapNotNull { part ->
                val at = part.indexOf('=')
                if (at > 0) part.substring(0, at) to part.substring(at + 1) else null
            }.toMap()

        private fun numbers(text: String?, count: Int): List<Double>? =
            text?.split(',')?.mapNotNull { it.toDoubleOrNull()?.takeIf { n -> n.isFinite() } }?.takeIf { it.size == count }

        private fun String?.angle(): Double? = this?.toDoubleOrNull()?.takeIf { it.isFinite() }?.coerceIn(-Math.PI, Math.PI)

        private fun String?.zoom(): Double = this?.toDoubleOrNull()?.takeIf { it.isFinite() }?.coerceIn(0.2, 5.0) ?: 1.0

        private fun number(value: Double): String = (Math.round(value * 1e6) / 1e6).toString()

        /** Spaces and line ends mark the parts of a line, so they cannot stand in a value as they are. */
        private fun escape(text: String): String = buildString {
            for (c in text) if (c == '%' || c == '=' || c.isWhitespace() || c.isISOControl()) append('%').append("%04x".format(c.code)) else append(c)
        }

        private fun unescape(text: String): String = buildString {
            var i = 0
            while (i < text.length) {
                val code = if (text[i] == '%' && i + 5 <= text.length) text.substring(i + 1, i + 5).toIntOrNull(16) else null
                if (code != null) {
                    append(code.toChar())
                    i += 5
                } else {
                    append(text[i++])
                }
            }
        }
    }
}
