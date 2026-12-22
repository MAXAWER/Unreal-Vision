package com.unrealvision.input

import com.unrealvision.PointerStyle
import com.unrealvision.core.IRect
import com.unrealvision.core.input.PointerArbiter
import com.unrealvision.core.input.PointerButton
import com.unrealvision.fakePrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CursorEngineTest {
    /** Writes down what reaches it; a mouse there has all its buttons, a finger has none. */
    private inner class Target(private val name: String) : PointerTarget {
        override var style = PointerStyle.TOUCH
        private var hovering = false

        override fun hover(x: Float, y: Float) {
            if (style != PointerStyle.MOUSE) return
            hovering = true
            seen += "$name hover"
        }

        override fun press(x: Float, y: Float) {
            seen += "$name press as $style"
        }

        override fun pressOther(x: Float, y: Float, button: PointerButton): Boolean {
            if (style != PointerStyle.MOUSE) return false
            seen += "$name press $button"
            return true
        }

        override fun wheel(x: Float, y: Float, horizontal: Float, vertical: Float): Boolean {
            if (style != PointerStyle.MOUSE) return false
            seen += "$name wheel $vertical"
            return true
        }

        override fun drag(x: Float, y: Float) {
            seen += "$name drag"
        }

        override fun release(x: Float, y: Float) {
            seen += "$name release"
        }

        override fun scrollStart(x: Float, y: Float) {
            seen += "$name swipe"
        }

        override fun scrollBy(dx: Float, dy: Float) {
            seen += "$name by $dy"
        }

        override fun scrollEnd() {}

        override fun pinchStart(x: Float, y: Float, span: Float) {}

        override fun pinchTo(span: Float, dx: Float, dy: Float) {}

        override fun pinchEnd() {}

        override fun cancel() {
            if (hovering) seen += "$name hover ends"
            hovering = false
        }
    }

    private val seen = ArrayList<String>()
    private val window = Target("window")
    private val other = Target("other")
    private var front: PointerTarget? = window
    private var menu = false
    private var computer = false

    private val engine = CursorEngine(
        fakePrefs(),
        object : CursorEngine.Host {
            override val cursorBounds = IRect(0, 0, 1000, 1000)

            override fun pointerTarget() = front

            override val mouseOnly get() = computer

            override fun onCursorChanged() {}

            override fun interceptOther(x: Float, y: Float, button: PointerButton) = menu

            override fun onBack() {}

            override fun onHome() {}

            override fun onThreeFingerHold() {}

            override fun haptic(strong: Boolean) {}
        },
    )

    private fun take() = seen.toList().also { seen.clear() }

    private fun mouse() = engine.pointedBy(PointerArbiter.Source.MOUSE)

    @Test
    fun `a mouse is a mouse with all its buttons`() {
        mouse()
        engine.press(PointerButton.SECONDARY)
        assertTrue(engine.pressed)
        engine.moveBy(5f, 0f)
        engine.release(PointerButton.SECONDARY)
        engine.press(PointerButton.MIDDLE)
        engine.release(PointerButton.MIDDLE)
        assertEquals(
            listOf("window press SECONDARY", "window drag", "window release", "window press MIDDLE", "window release"),
            take(),
        )
    }

    @Test
    fun `the second button of anything else is a finger that holds still`() {
        engine.pointedBy(PointerArbiter.Source.GAMEPAD)
        engine.press(PointerButton.SECONDARY)
        engine.release(PointerButton.SECONDARY)
        assertFalse(engine.pressed)
        engine.moveBy(5f, 0f)
        assertEquals("lifted by time, not by the button", listOf("window press as TOUCH"), take())
    }

    @Test
    fun `a finger lifted too early is no click`() {
        engine.press(PointerButton.SECONDARY)
        take()
        engine.press(PointerButton.PRIMARY)
        assertEquals(listOf("window press as TOUCH"), take())
    }

    @Test
    fun `a computer's window sees a mouse whatever moves the pointer`() {
        computer = true
        engine.pointedBy(PointerArbiter.Source.GAMEPAD)
        engine.press(PointerButton.SECONDARY)
        engine.release(PointerButton.SECONDARY)
        engine.wheelNotches(0f, 1f, 100f)
        assertEquals(listOf("window press SECONDARY", "window release", "window wheel 1.0"), take())
    }

    @Test
    fun `a menu of our own keeps the second button from the app`() {
        menu = true
        mouse()
        engine.press(PointerButton.SECONDARY)
        assertFalse(engine.pressed)
        assertEquals(emptyList<String>(), take())
    }

    @Test
    fun `one button at a time`() {
        mouse()
        engine.press(PointerButton.PRIMARY)
        engine.press(PointerButton.SECONDARY)
        engine.release(PointerButton.SECONDARY)
        assertTrue(engine.pressed)
        engine.release(PointerButton.PRIMARY)
        assertEquals(listOf("window press as MOUSE", "window release"), take())
    }

    @Test
    fun `what was pressed keeps the pointer until it is let go`() {
        engine.press(PointerButton.PRIMARY)
        front = other
        engine.moveBy(5f, 0f)
        engine.release(PointerButton.PRIMARY)
        engine.press(PointerButton.PRIMARY)
        assertEquals(
            listOf("window press as TOUCH", "window drag", "window release", "other press as TOUCH"),
            take(),
        )
    }

    @Test
    fun `the hover ends when there is nothing to point at any more`() {
        mouse()
        engine.moveBy(5f, 0f)
        front = null
        engine.moveBy(5f, 0f)
        assertEquals(listOf("window hover", "window hover ends"), take())
    }

    @Test
    fun `a mouse turns its wheel in notches and a finger swipes pixels`() {
        mouse()
        engine.wheelNotches(0f, 0.5f, 100f)
        engine.pointedBy(PointerArbiter.Source.GAMEPAD)
        engine.wheelNotches(0f, 0.5f, 100f)
        assertEquals(listOf("window wheel 0.5", "window swipe", "window by 50.0"), take())
    }

    @Test
    fun `movement is taken as it is`() {
        engine.placeAt(100f, 100f)
        engine.moveBy(3f, -40f)
        assertEquals(103f, engine.x)
        assertEquals(60f, engine.y)
    }
}
