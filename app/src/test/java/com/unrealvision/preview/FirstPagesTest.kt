package com.unrealvision.preview

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.Display
import android.widget.TextView
import com.unrealvision.adb.Pairing
import com.unrealvision.core.desk.DeskPreset
import com.unrealvision.core.desk.SavedWindow
import com.unrealvision.core.desk.Workspace
import com.unrealvision.core.glasses.NrealProtocol
import com.unrealvision.phone.DeskPicture
import com.unrealvision.phone.MainActivity
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.session.SavedDesk
import com.unrealvision.session.ScreensChoice
import com.unrealvision.session.VisionSession
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.util.ReflectionHelpers
import java.net.InetAddress
import java.net.ServerSocket

/** What the phone's first pages make of a world that changes around them. Checks, not looks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h914dp-xxhdpi")
class FirstPagesTest : Stage() {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val network get() = shadowOf(app.getSystemService(ConnectivityManager::class.java))

    private fun client(name: String) = PrivilegedClient::class.java.getDeclaredField(name).also { it.isAccessible = true }

    private fun access(state: PrivilegedClient.State, error: String?) {
        app.getSharedPreferences("privileged", Context.MODE_PRIVATE).edit().putBoolean("paired", true).commit()
        client("appContext").set(PrivilegedClient, app)
        client("service").set(PrivilegedClient, null)
        client("state").set(PrivilegedClient, state)
        client("lastError").set(PrivilegedClient, error)
        // An attempt is under way for ever: what else is asked for meanwhile is only noted.
        client("starting").set(PrivilegedClient, true)
        client("queuedForce").set(PrivilegedClient, false)
    }

    private fun glasses(there: Boolean) = set(
        "glassesDisplay",
        if (there) app.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) else null,
    )

    private fun says(page: Activity, text: String) = all(page.window.decorView).any { it.isShown && (it as? TextView)?.text?.contains(text) == true }

    @Before
    fun begin() {
        val motion = com.unrealvision.ui.Motion
        (motion::class.java.getDeclaredField("moving").also { it.isAccessible = true }.get(motion) as ArrayList<*>).clear()
        motion::class.java.getDeclaredField("running").also { it.isAccessible = true }.set(motion, false)
        VisionSession.init(app)
    }

    @After
    fun end() {
        set("active", false)
        glasses(false)
        // A helper that answers nothing is not left to the pictures that are drawn after this.
        client("service").set(PrivilegedClient, null)
        SavedDesk.forget(app)
    }

    /** The page saw the session begin, with nothing open yet, and then lay behind the remote until its end. */
    @Test
    fun whatIsSaidAtTheEndIsWhatWasKept() {
        access(PrivilegedClient.State.READY, null)
        client("service").set(PrivilegedClient, com.unrealvision.privileged.IPrivilegedService.Default())
        glasses(true)
        set("active", true)
        val page = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle()
        assertTrue(says(page.get(), "Очки работают"))
        page.pause().stop()

        val names = listOf("Код", "Почта", "Заметки")
        SavedDesk.keep(app, Workspace(DeskPicture.screensOf(DeskPreset.ONE), names.mapIndexed { i, it -> SavedWindow("demo.app$i/Main", title = it) }, focused = 0))
        set("active", false)
        page.restart().start().resume()
        idle()
        assertTrue(says(page.get(), "3 окна вернутся"))
    }

    /** The phone was restarted; the user goes to its settings, switches Wi-Fi on there and comes back. */
    @Test
    fun wifiThatCameWhileThePageWasAwayIsNoticed() {
        network.clearAllNetworks()
        access(PrivilegedClient.State.STOPPED, "Нужен Wi‑Fi на минуту.")
        val page = Robolectric.buildActivity(MainActivity::class.java).setup()
        idle()
        assertTrue(says(page.get(), "Нужен Wi‑Fi на минуту"))
        page.pause().stop()

        val wifi = ShadowNetwork.newInstance(7)
        network.addNetwork(wifi, null)
        val able = ShadowNetworkCapabilities.newInstance()
        shadowOf(able).addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        network.setNetworkCapabilities(wifi, able)
        page.restart().start().resume()
        idle()
        assertEquals("the access is brought up without waiting for its turn", true, client("queuedForce").get(PrivilegedClient))
    }

    /** Tried in the port that carries no picture, pulled out, and put into the other one. */
    @Test
    fun glassesWithoutAPictureArePulledOutAndTriedElsewhere() {
        val cable = shadowOf(ReflectionHelpers.getField<UsbManager>(VisionSession.usb, "usbManager"))
        val device = ReflectionHelpers.newInstance(UsbDevice::class.java)
        ReflectionHelpers.setField(device, "mName", "/dev/bus/usb/001/002")
        ReflectionHelpers.setField(device, "mVendorId", NrealProtocol.VENDOR_ID)
        ReflectionHelpers.setField(device, "mProductId", NrealProtocol.PID_AIR)
        access(PrivilegedClient.State.READY, null)
        client("service").set(PrivilegedClient, com.unrealvision.privileged.IPrivilegedService.Default())
        val page = Robolectric.buildActivity(MainActivity::class.java).setup()
        cable.addOrUpdateUsbDevice(device, false)
        page.pause().newIntent(Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)).resume()
        idle()
        assertFalse("the picture takes its time", says(page.get(), "Очки без картинки"))
        idle(5_000)
        assertTrue(says(page.get(), "Очки без картинки"))

        cable.removeUsbDevice(device)
        app.sendBroadcast(Intent(UsbManager.ACTION_USB_DEVICE_DETACHED))
        idle()
        assertTrue("nothing hangs on the cable any more", says(page.get(), "Подключите очки"))

        cable.addOrUpdateUsbDevice(device, false)
        page.pause().newIntent(Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED)).resume()
        idle()
        assertFalse("the other port has its time as well", says(page.get(), "Очки без картинки"))
        page.pause().stop()
        cable.removeUsbDevice(device)
    }

    /** Without Android's keystore, as here, there is no key to pair with. */
    @Test
    fun aKeyThatCannotBeReadIsNoCrash() {
        var crash: Throwable? = null
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, error -> crash = error }
        try {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { window ->
                Pairing.submit(app, "123456", manualPort = window.localPort)
                val patience = System.currentTimeMillis() + 5_000
                while (Pairing.step == Pairing.Step.WORKING && crash == null && System.currentTimeMillis() < patience) {
                    Thread.sleep(50)
                    idle(50)
                }
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
        assertEquals(null, crash)
        assertEquals(Pairing.Step.SEARCHING, Pairing.step)
        Pairing.cancel()
    }

    /** Whoever has set up screens on the phone is not asked on the glasses how many there shall be. */
    @Test
    fun aScreenAddedOnThePhoneAnswersTheQuestion() {
        VisionSession.prefs.screensOffered = false
        ScreensChoice(app).add()
        assertTrue(VisionSession.prefs.screensOffered)
    }

    /** The same while a session waits for the access: with that the question would come up. */
    @Test
    fun aScreenAddedInASessionAnswersItToo() {
        VisionSession.prefs.screensOffered = false
        set("active", true)
        ScreensChoice(app).add()
        assertTrue(VisionSession.prefs.screensOffered)
        // The session lets go of the phone while this app is still there.
        set("active", false)
        VisionSession.prefs.screensOffered = false
    }

    /** The session was resumed without a picture on the glasses: its desktop is still in the file, and is what is changed. */
    @Test
    fun screensChosenBeforeTheGlassesComeAreKept() {
        SavedDesk.keep(app, Workspace(DeskPicture.screensOf(DeskPreset.ONE), listOf(SavedWindow("demo.app/Main", title = "Код"))))
        set("active", true)
        VisionSession.keeper.begin()
        ScreensChoice(app).apply(DeskPreset.THREE)
        val kept = SavedDesk.load(app)!!
        VisionSession.keeper.end()
        assertEquals(3, kept.screens.size)
        assertEquals(listOf("Код"), kept.windows.map { it.title })
        set("active", false)
        VisionSession.prefs.screensOffered = false
    }

    /** Setting straight what is there says nothing of how many there shall be. */
    @Test
    fun tidyingLeavesTheQuestionOpen() {
        VisionSession.prefs.screensOffered = false
        ScreensChoice(app).tidy()
        assertFalse(VisionSession.prefs.screensOffered)
    }
}
