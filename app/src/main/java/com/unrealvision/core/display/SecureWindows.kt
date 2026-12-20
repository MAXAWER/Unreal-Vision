package com.unrealvision.core.display

/**
 * Finds the apps that forbid capturing their picture (WindowManager's FLAG_SECURE): on a virtual
 * display such an app is drawn black, so it has to be shown directly on the glasses instead.
 *
 * Reads the text of `dumpsys window windows`, cut down by [COMMAND] to the lines used here.
 */
object SecureWindows {

    /** The shell command whose output [securePackages] reads (ASCII only, see AdbLink). */
    const val COMMAND = "dumpsys window windows | grep -E 'Window #|mDisplayId=|package=| fl='"

    private val windowTitle = Regex("""Window #\d+ Window\{\S+ \S+ ([^/\s}]+)""")
    private val displayId = Regex("""mDisplayId=(\d+)""")
    private val packageName = Regex("""(?:^|\s)package=(\S+)""")
    private val flags = Regex("""(?:^|\s)fl=([A-Z_ ]+)""")

    /** Packages with a secure window on display [display]. */
    fun securePackages(dump: String, display: Int): Set<String> {
        val found = LinkedHashSet<String>()
        var pkg: String? = null
        var onDisplay = false
        var secure = false
        fun close() {
            if (onDisplay && secure) pkg?.let { found += it }
        }
        for (line in dump.lineSequence()) {
            val title = windowTitle.find(line)
            if (title != null) {
                close()
                pkg = title.groupValues[1]
                onDisplay = false
                secure = false
                continue
            }
            displayId.find(line)?.let { onDisplay = it.groupValues[1].toIntOrNull() == display }
            packageName.find(line)?.let { pkg = it.groupValues[1] }
            flags.find(line)?.let { match ->
                if (match.groupValues[1].split(' ').any { it == "SECURE" }) secure = true
            }
        }
        close()
        return found
    }
}
