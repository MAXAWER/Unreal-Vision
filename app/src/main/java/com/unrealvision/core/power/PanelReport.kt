package com.unrealvision.core.power

/** One physical panel as SurfaceFlinger describes it. [external] is null where it does not say. */
data class PanelState(val name: String, val external: Boolean?, val off: Boolean?)

/**
 * What the helper answers when asked how the panels are: whether Android considers the phone's
 * display awake, and SurfaceFlinger's own word on every physical panel. The latter is the only
 * place that knows about a panel switched off behind Android's back.
 */
data class PanelReport(val awake: Boolean, val panels: List<PanelState>) {
    /** Everything that is not built into the phone is dark: the switch took the glasses along. */
    val glassesDark: Boolean
        get() = panels.filter { it.external == true }.let { outside -> outside.isNotEmpty() && outside.all { it.off == true } }

    /** For the journal. */
    val line: String
        get() = "телефон для Android ${if (awake) "включён" else "спит"}; " + panels.joinToString(", ") {
            val where = when (it.external) {
                true -> "внешний"
                false -> "встроенный"
                null -> "экран"
            }
            "$where ${it.name}: ${if (it.off == null) "неизвестно" else if (it.off) "выкл" else "вкл"}"
        }.ifEmpty { "панели не названы" }

    companion object {
        const val AWAKE = "awake="

        /** Shell pattern for the lines of `dumpsys SurfaceFlinger --displays` that [parse] reads. */
        const val LINES = "^ *((Virtual )?Display [0-9]|name=|connectionType=|powerMode=)"

        fun parse(text: String): PanelReport {
            val panels = ArrayList<PanelState>()
            var awake = true
            var physical = false
            for (raw in text.lineSequence()) {
                val line = raw.trim()
                val value = line.substringAfter('=', "")
                when {
                    line.startsWith(AWAKE) -> awake = value != "false"
                    line.startsWith("Display ") -> {
                        physical = true
                        panels += PanelState("?", null, null)
                    }
                    // Windows of ours and of others: they have a power mode too, but no panel.
                    line.startsWith("Virtual Display ") -> physical = false
                    !physical || panels.isEmpty() -> {}
                    line.startsWith("name=") -> change(panels) { it.copy(name = value.trim('"')) }
                    line.startsWith("connectionType=") -> change(panels) { it.copy(external = value.equals("External", ignoreCase = true)) }
                    line.startsWith("powerMode=") -> change(panels) { it.copy(off = value == "0" || value.startsWith("OFF", ignoreCase = true)) }
                }
            }
            return PanelReport(awake, panels)
        }

        private inline fun change(panels: MutableList<PanelState>, how: (PanelState) -> PanelState) {
            panels[panels.lastIndex] = how(panels.last())
        }
    }
}
