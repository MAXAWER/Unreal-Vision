package com.unrealvision.core.input

/** Writes down what a device asked for. */
class Recorder : IntentSink {
    private val seen = ArrayList<String>()

    override fun move(dx: Float, dy: Float) {
        seen += "move %.1f %.1f".format(dx, dy)
    }

    override fun press(button: PointerButton) {
        seen += "press $button"
    }

    override fun release(button: PointerButton) {
        seen += "release $button"
    }

    override fun scroll(horizontal: Float, vertical: Float) {
        seen += "scroll %.2f %.2f".format(horizontal, vertical)
    }

    override fun act(act: Act, argument: Int) {
        seen += "$act $argument"
    }

    /** What came since the last call. */
    fun take(): List<String> = seen.toList().also { seen.clear() }
}

fun key(code: Int) = Ev.id(Ev.KEY, code)

fun rel(code: Int) = Ev.id(Ev.REL, code)

fun abs(code: Int) = Ev.id(Ev.ABS, code)

fun node(
    keys: Set<Int> = emptySet(),
    rels: Set<Int> = emptySet(),
    axes: Map<Int, AbsInfo> = emptyMap(),
    vendor: Int = 0,
    product: Int = 0,
    name: String = "device",
) = InputNode("/dev/input/event9", name, Ev.BUS_USB, vendor, product, "", "", keys, emptySet(), rels, axes, emptySet())
