package com.unrealvision.preview

import android.content.Context
import android.view.Display
import android.view.View
import android.view.WindowManager
import com.unrealvision.Prefs
import com.unrealvision.session.BlackScreen
import com.unrealvision.session.PhonePanel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDisplayManager
import org.robolectric.shadows.ShadowSettings
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** The phone's own screen beside the glasses. Checks, not looks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class PhonePanelTest : Stage() {
    private var rate = 119.88f

    private val host = object : PhonePanel.Host {
        override val sessionRunning = true
        override val glassesThere = true
        override val glassesRate get() = rate

        override fun onPanelChanged() = Unit

        override fun onTouchesBlocked(blocked: Boolean) = Unit

        override fun haptic(strong: Boolean) = Unit

        override fun showMessage(text: String) = Unit
    }

    /** The phone lies there black, and a film in 3D takes the glasses from 120 Hz to 60. */
    @Test
    fun theBlackScreenGoesAlongWithTheGlasses() {
        val app: Context = RuntimeEnvironment.getApplication()
        val now = app.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).mode
        val modes = listOf(60f, 120.00001f, 165f).mapIndexed { id, hz ->
            ReflectionHelpers.callConstructor(
                Display.Mode::class.java, ClassParameter.from(Int::class.java, id + 1), ClassParameter.from(Int::class.java, now.physicalWidth),
                ClassParameter.from(Int::class.java, now.physicalHeight), ClassParameter.from(Float::class.java, hz),
            )
        }
        ShadowDisplayManager.setSupportedModes(Display.DEFAULT_DISPLAY, *modes.toTypedArray())
        ShadowSettings.setCanDrawOverlays(true)
        val panel = PhonePanel(app, Prefs(app), host)
        panel.sync()
        panel.setDark(true)
        val black = ReflectionHelpers.getField<BlackScreen>(panel, "black")
        black.show(takeTouches = false, rate = rate)
        val asked = { (ReflectionHelpers.getField<View>(black, "view").layoutParams as WindowManager.LayoutParams).preferredRefreshRate }
        assertEquals("as the phone itself spells it", 120.00001f, asked(), 0f)
        rate = 60.000004f
        panel.sync()
        assertEquals(60f, asked(), 0f)
        panel.setDark(false)
    }
}
