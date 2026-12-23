package com.unrealvision.core.input

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

enum class PadButton { A, B, X, Y, LB, RB, LT, RT, VIEW, MENU, GUIDE, L3, R3, UP, DOWN, LEFT, RIGHT }

/** Which axis and which button is what. Drivers disagree about the right stick and the triggers. */
class PadLayout private constructor(
    private val node: InputNode,
    private var rightX: Int,
    private var rightY: Int,
    private var triggerL: Int,
    private var triggerR: Int,
    private val swapXy: Boolean,
) {
    private var triggersSeen = false

    fun leftX() = Ev.ABS_X
    fun leftY() = Ev.ABS_Y
    fun rightX() = rightX
    fun rightY() = rightY
    fun triggerL() = triggerL
    fun triggerR() = triggerR

    /** -1..1 for a stick. */
    fun stick(code: Int, value: Int): Float {
        val info = node.axes[code] ?: return 0f
        val half = (info.max - info.min) / 2f
        if (half <= 0f) return 0f
        return ((value - info.min) / half - 1f).coerceIn(-1f, 1f)
    }

    /** 0..1 for a trigger. */
    fun trigger(code: Int, value: Int): Float {
        val info = node.axes[code] ?: return 0f
        val range = (info.max - info.min).toFloat()
        return if (range <= 0f) 0f else ((value - info.min) / range).coerceIn(0f, 1f)
    }

    /**
     * A PlayStation pad that Linux drives as a nameless HID device has the two pairs the other
     * way round: its "triggers" then rest half way. Both at once is no finger. Judged once, from
     * the first values both of them reported.
     */
    fun checkTriggers(left: Int, right: Int) {
        if (triggersSeen || triggerL < 0 || rightX < 0) return
        triggersSeen = true
        if (trigger(triggerL, left) in 0.4f..0.6f && trigger(triggerR, right) in 0.4f..0.6f) {
            val x = rightX
            val y = rightY
            rightX = triggerL
            rightY = triggerR
            triggerL = x
            triggerR = y
        }
    }

    fun button(code: Int): PadButton? = when (code) {
        Ev.BTN_SOUTH -> PadButton.A
        Ev.BTN_EAST -> PadButton.B
        Ev.BTN_NORTH -> if (swapXy) PadButton.Y else PadButton.X
        Ev.BTN_WEST -> if (swapXy) PadButton.X else PadButton.Y
        Ev.BTN_TL -> PadButton.LB
        Ev.BTN_TR -> PadButton.RB
        // Only where there is no analogue trigger; otherwise it would count twice.
        Ev.BTN_TL2 -> if (triggerL < 0) PadButton.LT else null
        Ev.BTN_TR2 -> if (triggerR < 0) PadButton.RT else null
        Ev.BTN_SELECT -> PadButton.VIEW
        Ev.BTN_START -> PadButton.MENU
        Ev.BTN_MODE -> PadButton.GUIDE
        Ev.BTN_THUMBL -> PadButton.L3
        Ev.BTN_THUMBR -> PadButton.R3
        Ev.BTN_DPAD_UP -> PadButton.UP
        Ev.BTN_DPAD_DOWN -> PadButton.DOWN
        Ev.BTN_DPAD_LEFT -> PadButton.LEFT
        Ev.BTN_DPAD_RIGHT -> PadButton.RIGHT
        else -> null
    }

    companion object {
        private const val SONY = 0x054c
        private const val NINTENDO = 0x057e

        fun of(node: InputNode): PadLayout {
            fun both(a: Int, b: Int) = a in node.axes && b in node.axes
            val z = both(Ev.ABS_Z, Ev.ABS_RZ)
            val r = both(Ev.ABS_RX, Ev.ABS_RY)
            // BTN_NORTH is the upper button for Sony and Nintendo, and "X" (the left one) for the rest.
            val swap = node.vendor == SONY || node.vendor == NINTENDO
            return when {
                // Xbox over Bluetooth: triggers are GAS and BRAKE, the stick is Z/RZ.
                both(Ev.ABS_GAS, Ev.ABS_BRAKE) -> {
                    val x = if (z) Ev.ABS_Z else if (r) Ev.ABS_RX else -1
                    val y = if (z) Ev.ABS_RZ else if (r) Ev.ABS_RY else -1
                    PadLayout(node, x, y, Ev.ABS_BRAKE, Ev.ABS_GAS, swap)
                }
                // Xbox over USB, PlayStation with its driver.
                z && r -> PadLayout(node, Ev.ABS_RX, Ev.ABS_RY, Ev.ABS_Z, Ev.ABS_RZ, swap)
                z -> PadLayout(node, Ev.ABS_Z, Ev.ABS_RZ, -1, -1, swap)
                r -> PadLayout(node, Ev.ABS_RX, Ev.ABS_RY, -1, -1, swap)
                else -> PadLayout(node, -1, -1, -1, -1, swap)
            }
        }
    }
}

/** Round dead zone and a curve that is fine near the middle: r in, 0..1 out along the same direction. */
class StickCurve(var deadZone: Float = 0.14f, var exponent: Float = 2.2f, var linear: Float = 0.12f) {
    var x = 0f
        private set
    var y = 0f
        private set

    val active: Boolean get() = x != 0f || y != 0f

    fun set(rawX: Float, rawY: Float) {
        val r = hypot(rawX, rawY)
        if (r <= deadZone) {
            x = 0f
            y = 0f
            return
        }
        // Outer dead zone: worn sticks do not reach the edge.
        val t = ((r - deadZone) / (0.96f - deadZone)).coerceAtMost(1f)
        val out = linear * t + (1f - linear) * t.pow(exponent)
        x = rawX / r * out
        y = rawY / r * out
    }
}

/** A gamepad that steers the desktop: left stick points, right stick scrolls, buttons act. */
class GamepadInput(private val node: InputNode, private val sink: IntentSink) {
    private val layout = PadLayout.of(node)
    private val held = HashSet<PadButton>()
    private val axis = HashMap<Int, Int>()
    private val pointer = StickCurve()
    private val wheel = StickCurve(deadZone = 0.2f, exponent = 1.8f)
    private var fullFor = 0f

    /** The app has the pad; only the way back is watched. */
    var givenAway = false
        private set
    private var chordFor = -1f

    init {
        for ((code, info) in node.axes) axis[code] = info.value
    }

    /** True while [tick] has something to do: call it every frame then, and only then. */
    val busy: Boolean get() = (!givenAway && (pointer.active || wheel.active)) || chordFor >= 0f

    fun onFrame(ids: IntArray, values: IntArray, count: Int) {
        var axes = false
        for (i in 0 until count) {
            val code = ids[i] and 0xffff
            when (ids[i] ushr 16) {
                Ev.KEY -> layout.button(code)?.let { button(it, values[i] != 0) }
                Ev.ABS -> {
                    axis[code] = values[i]
                    axes = true
                }
            }
        }
        if (axes) readAxes(ids, count)
    }

    private fun readAxes(ids: IntArray, count: Int) {
        val l = layout.triggerL()
        val r = layout.triggerR()
        if (l >= 0) {
            val seen = (0 until count).count { ids[it] == Ev.id(Ev.ABS, l) || ids[it] == Ev.id(Ev.ABS, r) }
            if (seen == 2) layout.checkTriggers(place(l), place(r))
            trigger(PadButton.LT, layout.trigger(layout.triggerL(), place(layout.triggerL())))
            trigger(PadButton.RT, layout.trigger(layout.triggerR(), place(layout.triggerR())))
        }
        pointer.set(stick(layout.leftX()), stick(layout.leftY()))
        wheel.set(stick(layout.rightX()), stick(layout.rightY()))
        if (Ev.ABS_HAT0X in node.axes) {
            val x = axis[Ev.ABS_HAT0X] ?: 0
            val y = axis[Ev.ABS_HAT0Y] ?: 0
            button(PadButton.LEFT, x < 0)
            button(PadButton.RIGHT, x > 0)
            button(PadButton.UP, y < 0)
            button(PadButton.DOWN, y > 0)
        }
    }

    /** Where a trigger is; one that has not been heard of is not pulled. */
    private fun place(trigger: Int): Int = axis[trigger] ?: node.axes[trigger]?.min ?: 0

    /** An axis nobody has touched yet reads 0, which for an unsigned one is not its middle. */
    private val touched = HashSet<Int>()

    private fun stick(code: Int): Float {
        if (code < 0) return 0f
        val value = axis[code] ?: return 0f
        if (value != 0) touched += code
        return if (code in touched) layout.stick(code, value) else 0f
    }

    private fun trigger(button: PadButton, value: Float) =
        button(button, if (button in held) value > 0.25f else value > 0.4f)

    private fun button(button: PadButton, down: Boolean) {
        if (!(if (down) held.add(button) else held.remove(button))) return
        val chord = PadButton.VIEW in held && PadButton.MENU in held
        // Another button pressed meanwhile does not start the wait anew.
        if (button == PadButton.VIEW || button == PadButton.MENU) chordFor = if (chord) 0f else -1f
        if (givenAway) return
        when (button) {
            PadButton.A, PadButton.RT -> primary()
            PadButton.X -> if (down) sink.press(PointerButton.SECONDARY) else sink.release(PointerButton.SECONDARY)
            PadButton.B -> if (down) sink.act(Act.BACK)
            PadButton.Y -> if (down) sink.act(Act.OVERVIEW)
            PadButton.LB -> if (down) sink.act(Act.WINDOW_STEP, -1)
            PadButton.RB -> if (down) sink.act(Act.WINDOW_STEP, 1)
            PadButton.LT -> {} // Precision, see tick.
            // These two act when let go, so that holding both means something else.
            PadButton.MENU -> if (!down && !chordDone) sink.act(Act.HOME)
            PadButton.VIEW -> if (!down && !chordDone) sink.act(Act.QUICK_PANEL)
            PadButton.GUIDE -> if (down) sink.act(Act.HOME)
            PadButton.L3 -> if (down) sink.act(Act.RECENTER)
            PadButton.R3 -> sink.act(if (down) Act.LISTEN_START else Act.LISTEN_STOP)
            PadButton.UP -> if (down) sink.act(Act.KEY, Keys.UP)
            PadButton.DOWN -> if (down) sink.act(Act.KEY, Keys.DOWN)
            PadButton.LEFT -> if (down) sink.act(Act.KEY, Keys.LEFT)
            PadButton.RIGHT -> if (down) sink.act(Act.KEY, Keys.RIGHT)
        }
        if (chord) chordDone = true
        if (PadButton.VIEW !in held && PadButton.MENU !in held) chordDone = false
    }

    private var chordDone = false
    private var primaryDown = false

    private fun primary() {
        val want = PadButton.A in held || PadButton.RT in held
        if (want == primaryDown) return
        primaryDown = want
        if (want) sink.press(PointerButton.PRIMARY) else sink.release(PointerButton.PRIMARY)
    }

    /** Moves the pointer and scrolls for one frame. [width] is that of the area the pointer crosses. */
    fun tick(dtSeconds: Float, width: Float) {
        if (chordFor >= 0f) {
            chordFor += dtSeconds
            if (chordFor >= CHORD_SECONDS) {
                chordFor = -1f
                if (!givenAway) release()
                givenAway = !givenAway
                chordDone = true
                sink.act(Act.PAD_TO_APP, if (givenAway) 1 else 0)
            }
        }
        if (givenAway) return
        if (pointer.active) {
            // Held at the edge for a while the pointer picks up speed: far targets, same precision.
            fullFor = if (hypot(pointer.x, pointer.y) > 0.95f) fullFor + dtSeconds else 0f
            val boost = 1f + 0.8f * ((fullFor - 0.25f) / 0.4f).coerceIn(0f, 1f)
            val slow = if (PadButton.LT in held) 0.28f else 1f
            val v = width * WIDTHS_PER_SECOND * boost * slow * dtSeconds
            sink.move(pointer.x * v, pointer.y * v)
        } else {
            fullFor = 0f
        }
        if (wheel.active) {
            // One axis at a time: thumbs do not go straight.
            val v = NOTCHES_PER_SECOND * dtSeconds
            if (abs(wheel.y) >= abs(wheel.x)) sink.scroll(0f, -wheel.y * v) else sink.scroll(-wheel.x * v, 0f)
        }
    }

    /** The pad is gone or its events were lost: nothing stays held, nothing goes on moving. */
    fun release() {
        if (primaryDown) sink.release(PointerButton.PRIMARY)
        primaryDown = false
        if (PadButton.X in held) sink.release(PointerButton.SECONDARY)
        if (PadButton.R3 in held) sink.act(Act.LISTEN_STOP)
        held.clear()
        pointer.set(0f, 0f)
        wheel.set(0f, 0f)
        chordFor = -1f
        // The way back of a stick may be among what was lost, and is not reported again.
        axis.clear()
        touched.clear()
    }

    private companion object {
        const val WIDTHS_PER_SECOND = 0.75f
        const val NOTCHES_PER_SECOND = 14f
        const val CHORD_SECONDS = 0.7f
    }
}
