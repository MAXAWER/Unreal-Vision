package com.unrealvision.core.power

/** How the phone's screen is made dark while the glasses go on. */
enum class DarkWay {
    /** The panel has no power: nothing is lit, nothing is spent. */
    OFF,

    /**
     * The panel keeps its power and shows black at the lowest brightness. For phones on which a
     * panel without power leaves every app without the display's clock: Android then deals out
     * frames by a 16 ms timer, and the picture on the glasses moves in jerks.
     */
    BLACK,
}

/**
 * Which way was found to be right, as remembered from earlier sessions. It holds for one build of
 * the system and for one refresh rate of the glasses, so [text] keeps the build in its first line
 * and one line for each rate below it.
 */
class DarkWays(val text: String) {
    fun get(build: String, rate: Int): DarkWay? {
        val lines = text.lines()
        if (lines.first() != build) return null
        val name = lines.drop(1).firstOrNull { it.startsWith("$rate=") }?.substringAfter('=')
        return DarkWay.entries.firstOrNull { it.name == name }
    }

    fun with(build: String, rate: Int, way: DarkWay): DarkWays {
        val lines = text.lines()
        val others = if (lines.first() == build) lines.drop(1).filter { !it.startsWith("$rate=") } else emptyList()
        return DarkWays((listOf(build) + others + "$rate=${way.name}").joinToString("\n"))
    }

    companion object {
        /** So much longer than the glasses' own frame, and the difference is seen. */
        private const val SLOWER = 1.3

        /** Differences below this are chance. */
        private const val NOTICEABLE = 1.1

        /**
         * With the panel off frames come too seldom for the glasses. Only true when Android says
         * itself that it replaced the display's clock ([synthetic]), and when it was better while
         * the panel was [lit]: a scene that is slow by itself does not get faster by a lit panel.
         */
        fun tooSlow(synthetic: Boolean, off: FramePace, lit: FramePace?, frameMs: Double): Boolean =
            synthetic && off.medianMs > frameMs * SLOWER && (lit == null || off.medianMs > lit.medianMs * NOTICEABLE)

        /** Whether the black picture was worth it. */
        fun better(black: FramePace, off: FramePace): Boolean = black.medianMs * NOTICEABLE < off.medianMs
    }
}
