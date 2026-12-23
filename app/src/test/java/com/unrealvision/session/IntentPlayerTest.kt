package com.unrealvision.session

import android.os.Handler
import android.os.Looper
import com.unrealvision.core.input.PointerButton
import com.unrealvision.core.input.Recorder
import org.junit.Assert.assertEquals
import org.junit.Test

/** The handler here never calls back, so every click stands still with its button down. */
class IntentPlayerTest {
    private val seen = Recorder()
    private val player = IntentPlayer(Handler(Looper.getMainLooper()), seen)

    @Test
    fun `a click that is broken off lets go of its button`() {
        player.click(PointerButton.PRIMARY)
        player.stop()
        assertEquals(listOf("press PRIMARY", "release PRIMARY"), seen.take())
    }

    @Test
    fun `with nothing to break off the button a hand holds is left alone`() {
        player.stop()
        assertEquals(emptyList<String>(), seen.take())
    }
}
