package com.unrealvision.core.input

/** What an axis can report, and where it was when it was asked about. */
data class AbsInfo(val value: Int, val min: Int, val max: Int, val flat: Int)

/** One /dev/input/eventN as described by `getevent -i`. */
data class InputNode(
    val path: String,
    val name: String,
    val bus: Int,
    val vendor: Int,
    val product: Int,
    val location: String,
    val uniqueId: String,
    val keys: Set<Int>,
    val held: Set<Int>,
    val rels: Set<Int>,
    val axes: Map<Int, AbsInfo>,
    val props: Set<String>,
    /** The lines of getevent this was read from: how the helper hands the node to the app. */
    val source: String = "",
) {
    /** Plugged in or paired, as opposed to built into the phone or made up by software. */
    val external: Boolean get() = bus == Ev.BUS_USB || bus == Ev.BUS_BLUETOOTH

    val kind: NodeKind get() = NodeKind.of(this)
}

enum class NodeKind {
    MOUSE,
    KEYBOARD,

    /** Letters and a pointer in one node: taking the pointer would take the letters as well. */
    KEYBOARD_WITH_POINTER,
    GAMEPAD,
    TOUCHPAD,
    TOUCHSCREEN,

    /** A few keys: power, volume, a headset's button, a keyboard's media keys. */
    KEYS,
    SENSOR,
    OTHER;

    companion object {
        /** Follows EventHub::openDeviceLocked, so that Android and we agree on what a device is. */
        fun of(node: InputNode): NodeKind {
            val keys = node.keys
            fun prop(name: String, number: Int) = name in node.props || "%04x".format(number) in node.props

            if (prop("INPUT_PROP_ACCELEROMETER", Ev.PROP_ACCELEROMETER)) return SENSOR

            val padButtons = keys.any { it in Ev.BTN_MISC until Ev.BTN_LEFT || it in Ev.BTN_TRIGGER until 0x140 }
            val multiTouch = Ev.ABS_MT_POSITION_X in node.axes && Ev.ABS_MT_POSITION_Y in node.axes &&
                (Ev.BTN_TOUCH in keys || !padButtons)
            val singleTouch = Ev.BTN_TOUCH in keys && Ev.ABS_X in node.axes && Ev.ABS_Y in node.axes
            if (multiTouch || singleTouch) {
                val indirect = prop("INPUT_PROP_POINTER", Ev.PROP_POINTER) ||
                    (Ev.BTN_TOOL_FINGER in keys && !prop("INPUT_PROP_DIRECT", Ev.PROP_DIRECT))
                return if (indirect) TOUCHPAD else TOUCHSCREEN
            }

            val padFace = Ev.BTN_SOUTH in keys || Ev.BTN_TRIGGER in keys
            val padAxes = Ev.ABS_X in node.axes && Ev.ABS_Y in node.axes
            if (padFace && (padAxes || Ev.ABS_HAT0X in node.axes || Ev.BTN_DPAD_UP in keys)) return GAMEPAD

            val pointer = Ev.BTN_LEFT in keys && Ev.REL_X in node.rels && Ev.REL_Y in node.rels
            // Many receivers claim a stray letter or two; a keyboard has (nearly) all of them.
            val letters = keys.count { it in 16..25 || it in 30..38 || it in 44..50 }
            val alphabet = letters >= 24 && Ev.KEY_SPACE in keys && Ev.KEY_ENTER in keys
            return when {
                pointer && alphabet -> KEYBOARD_WITH_POINTER
                pointer -> MOUSE
                alphabet -> KEYBOARD
                keys.any { it < Ev.BTN_MISC || it >= 0x160 } -> KEYS
                else -> OTHER
            }
        }
    }
}

/**
 * Reads the output of `getevent -i`, the way capabilities are learnt without native code: the
 * ioctls that return them need buffers which Java's Os cannot pass, and getevent is allowed to
 * the shell and prints all of it.
 */
object GetEventParser {
    fun parse(text: String): List<InputNode> {
        val nodes = ArrayList<InputNode>()
        var builder: Builder? = null
        for (raw in text.lineSequence()) {
            val line = raw.trimEnd()
            if (line.isEmpty()) continue
            val added = ADD.find(line)
            if (added != null) {
                builder?.let { nodes += it.build() }
                builder = Builder(added.groupValues[1]).also { it.source.appendLine(line) }
                continue
            }
            builder?.line(line)
        }
        builder?.let { nodes += it.build() }
        return nodes
    }

    private class Builder(val path: String) {
        private var name = ""
        private var bus = 0
        private var vendor = 0
        private var product = 0
        private var location = ""
        private var uniqueId = ""
        private val keys = HashSet<Int>()
        private val held = HashSet<Int>()
        private val rels = HashSet<Int>()
        private val axes = HashMap<Int, AbsInfo>()
        private val props = HashSet<String>()
        private var section = -1
        private var inProps = false

        val source = StringBuilder()

        fun line(line: String) {
            source.appendLine(line)
            val text = line.trim()
            when {
                text.startsWith("bus:") -> bus = hex(text)
                text.startsWith("vendor") -> vendor = hex(text)
                text.startsWith("product") -> product = hex(text)
                text.startsWith("name:") -> name = quoted(text)
                text.startsWith("location:") -> location = quoted(text)
                text.startsWith("id:") -> uniqueId = quoted(text)
                text == "events:" -> inProps = false
                text == "input props:" -> {
                    inProps = true
                    section = -1
                }
                inProps -> if (text.isNotEmpty() && !text.startsWith("<")) props += text
                else -> {
                    val head = SECTION.find(line)
                    if (head != null) section = head.groupValues[1].toInt(16)
                    codes(if (head != null) line.substring(head.range.last + 1) else line)
                }
            }
        }

        private fun codes(rest: String) {
            when (section) {
                Ev.ABS -> AXIS.find(rest)?.let { m ->
                    val v = m.groupValues
                    axes[v[1].toInt(16)] = AbsInfo(v[2].toInt(), v[3].toInt(), v[4].toInt(), v[5].toInt())
                }
                Ev.KEY, Ev.REL -> for (m in CODE.findAll(rest)) {
                    val code = m.groupValues[1].toInt(16)
                    if (section == Ev.REL) rels += code else {
                        keys += code
                        if (m.groupValues[2] == "*") held += code
                    }
                }
            }
        }

        private fun hex(text: String) = text.substringAfterLast(' ').toIntOrNull(16) ?: 0

        private fun quoted(text: String) = text.substringAfter('"', "").substringBeforeLast('"')

        fun build() = InputNode(path, name, bus, vendor, product, location, uniqueId, keys, held, rels, axes, props, source.toString())
    }

    private val ADD = Regex("^add device \\d+: (/dev/input/\\S+)")
    private val SECTION = Regex("^ {4}\\S+\\s*\\(([0-9a-f]{4})\\):")
    private val CODE = Regex("\\b([0-9a-f]{4})([* ]|$)")
    private val AXIS = Regex("\\b([0-9a-f]{4})[* ]?\\s*: value (-?\\d+), min (-?\\d+), max (-?\\d+), fuzz -?\\d+, flat (-?\\d+)")
}
