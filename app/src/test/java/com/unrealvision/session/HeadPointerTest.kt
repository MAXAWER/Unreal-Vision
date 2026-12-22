package com.unrealvision.session

import com.unrealvision.Prefs
import com.unrealvision.core.IRect
import com.unrealvision.core.input.PointerArbiter
import com.unrealvision.fakePrefs
import com.unrealvision.input.CursorEngine
import com.unrealvision.input.PointerTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class HeadPointerTest {
    private val seen = ArrayList<String>()
    private val arbiter = PointerArbiter()
    private var walks = false
    private var known = true
    private var pitch = 0.0
    private var tilt = 0f
    private var now = 10_000L

    private val target = object : PointerTarget {
        override fun press(x: Float, y: Float) {
            seen += "click at ${x.toInt()}"
        }

        override fun drag(x: Float, y: Float) {}

        override fun release(x: Float, y: Float) {}

        override fun scrollStart(x: Float, y: Float) {}

        override fun scrollBy(dx: Float, dy: Float) {}

        override fun scrollEnd() {}

        override fun pinchStart(x: Float, y: Float, span: Float) {}

        override fun pinchTo(span: Float, dx: Float, dy: Float) {}

        override fun pinchEnd() {}

        override fun cancel() {}
    }

    private val host = object : HeadPointer.Host {
        override val tracked get() = known
        override val walking get() = walks
        override val roll get() = tilt
        override val viewHeight = 1000
        override val pointerBusy = false

        override fun headRates(out: DoubleArray) {
            out[0] = pitch
            out[1] = 0.0
            out[2] = 0.0
        }

        override fun back() {
            seen += "back"
        }

        override fun haptic() {}

        override fun onOtherInput() {}

        override fun listen(on: Boolean) {
            seen += if (on) "listen" else "enough"
        }

        override fun onHeadPointerChanged() {}
    }

    private fun engine(prefs: Prefs) = CursorEngine(
        prefs,
        object : CursorEngine.Host {
            override val cursorBounds = IRect(0, 0, 1000, 1000)

            override fun pointerTarget() = target

            override fun onCursorChanged() {}

            override fun onBack() {}

            override fun onHome() {}

            override fun onThreeFingerHold() {}

            override fun haptic(strong: Boolean) {}
        },
    )

    private fun head(prefs: Prefs = fakePrefs(), engine: CursorEngine = engine(prefs)) = HeadPointer(prefs, engine, arbiter, host)

    /** Runs frames for [ms]; returns whether the head may move the cursor at the end of it. */
    private fun HeadPointer.run(ms: Int, rate: (Double) -> Double = { 0.0 }): Boolean {
        var may = false
        for (i in 0 until ms / 8) {
            pitch = rate(i * 0.008)
            may = frame(now)
            now += 8
        }
        return may
    }

    /** Down by fourteen degrees and up again, in less than half a second. */
    private fun nod(t: Double): Double =
        if (t > 0.45) 0.0 else -Math.toRadians(14.0) * PI / 0.45 * sin(2 * PI * t / 0.45)

    @Test
    fun `with nothing for a hand the head points`() {
        val head = head()
        assertTrue(head.run(100))
        assertTrue(head.pointing)
    }

    @Test
    fun `a head whose movements are not known points at nothing`() {
        known = false
        assertFalse(head().run(100))
    }

    @Test
    fun `with a mouse there the head only looks around until it nods`() {
        arbiter.handDevice = true
        val head = head()
        assertFalse(head.run(1000))
        assertTrue(head.run(700, ::nod))
        assertEquals("the nod that asks for the pointer does not click", emptyList<String>(), seen)
        arbiter.moved(PointerArbiter.Source.MOUSE, now)
        assertFalse(head.run(100))
    }

    @Test
    fun `a nod clicks where the pointer was before it`() {
        val prefs = fakePrefs()
        val engine = engine(prefs)
        val head = head(prefs, engine)
        engine.placeAt(500f, 500f)
        head.run(500)
        for (i in 0 until 88) {
            pitch = nod(i * 0.008)
            if (pitch < -0.5) engine.moveTo(500f + i, 500f + i)
            head.frame(now)
            now += 8
        }
        assertEquals(listOf("click at 500"), seen)
    }

    @Test
    fun `left alone the pointer goes to rest, and a nod only wakes it`() {
        val head = head()
        assertFalse(head.run(5000))
        assertFalse(head.awake)
        assertTrue(head.pointing)
        assertTrue(head.run(700, ::nod))
        assertEquals(emptyList<String>(), seen)
    }

    @Test
    fun `walking keeps the pointer still`() {
        val head = head()
        head.run(100)
        walks = true
        assertFalse(head.run(100))
        assertFalse(head.awake)
    }

    @Test
    fun `an ear held to the shoulder listens while it is there, if voice is on`() {
        tilt = 30f
        head().run(1000)
        assertEquals(emptyList<String>(), seen)

        val head = head(fakePrefs("voice" to true))
        head.run(1000)
        assertEquals(listOf("listen"), seen)
        known = false
        head.run(100)
        assertEquals("and the microphone is not left open", listOf("listen", "enough"), seen)
    }

    @Test
    fun `told to only look around it does`() {
        val head = head(fakePrefs("head_when_away" to false))
        assertFalse(head.needed)
        assertFalse(head.run(1000))
        assertFalse(head.run(700, ::nod))
    }
}
