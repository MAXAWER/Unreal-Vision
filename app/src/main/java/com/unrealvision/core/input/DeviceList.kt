package com.unrealvision.core.input

/** An input device as the user knows it: one thing, however many nodes it brings. */
data class ConnectedDevice(
    val kind: NodeKind,
    val name: String,
    /** Read by the helper instead of by Android; otherwise it is Android's, with our shortcuts. */
    val taken: Boolean,
)

/** Puts together what Android lists and what the helper has taken over. */
object DeviceList {
    /** A device in Android's own list; one that was taken over stays in it, but is silent. */
    data class Listed(
        val name: String,
        val vendor: Int,
        val product: Int,
        val sources: Int,
        val letters: Boolean,
    )

    fun of(listed: List<Listed>, taken: List<InputNode>): List<ConnectedDevice> {
        val result = LinkedHashSet<ConnectedDevice>()
        for (node in taken) result += ConnectedDevice(node.kind, tidy(node.name), taken = true)
        for (device in listed) {
            for (kind in kinds(device)) {
                val ours = taken.any {
                    it.kind == kind && it.vendor == device.vendor && it.product == device.product
                }
                if (!ours) result += ConnectedDevice(kind, tidy(device.name), taken = false)
            }
        }
        return result.sortedWith(compareBy({ ORDER.indexOf(it.kind) }, { it.name }))
    }

    /** The kinds that are there, each once, as a line: «Мышь и клавиатура». Empty when there are none. */
    fun names(devices: List<ConnectedDevice>): String {
        val names = ORDER.filter { kind -> devices.any { it.kind == kind } }.map { NAMES.getValue(it) }
        if (names.isEmpty()) return ""
        val line = if (names.size == 1) names[0] else names.dropLast(1).joinToString(", ") + " и " + names.last()
        return line.replaceFirstChar { it.uppercase() }
    }

    /** Android makes one device of a keyboard and the mouse that came with it. */
    private fun kinds(device: Listed): List<NodeKind> {
        fun has(source: Int) = device.sources and source == source
        return buildList {
            if (has(SOURCE_TOUCHPAD)) add(NodeKind.TOUCHPAD) else if (has(SOURCE_MOUSE)) add(NodeKind.MOUSE)
            if (device.letters) add(NodeKind.KEYBOARD)
            // Keyboards and remotes claim a directional pad of their own; only sticks make a gamepad.
            if (has(SOURCE_GAMEPAD) && has(SOURCE_JOYSTICK)) add(NodeKind.GAMEPAD)
        }
    }

    /** Drivers add what kind of node it is to the name; the kind is shown beside it anyway. */
    private fun tidy(name: String): String =
        name.removeSuffix(" Mouse").removeSuffix(" Keyboard").trim().ifEmpty { name.trim() }

    private val ORDER = listOf(NodeKind.MOUSE, NodeKind.TOUCHPAD, NodeKind.KEYBOARD, NodeKind.GAMEPAD)
    private val NAMES = mapOf(
        NodeKind.MOUSE to "мышь", NodeKind.TOUCHPAD to "тачпад", NodeKind.KEYBOARD to "клавиатура", NodeKind.GAMEPAD to "геймпад",
    )

    // android.view.InputDevice.SOURCE_*
    private const val SOURCE_MOUSE = 0x2002
    private const val SOURCE_TOUCHPAD = 0x100008
    private const val SOURCE_GAMEPAD = 0x401
    private const val SOURCE_JOYSTICK = 0x1000010
}
