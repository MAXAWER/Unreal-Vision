package com.unrealvision.preview

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Binder
import android.os.Handler
import android.os.Looper
import com.unrealvision.Prefs
import com.unrealvision.core.workspace.WindowPhase
import com.unrealvision.privileged.IPrivilegedService
import com.unrealvision.privileged.PrivilegedClient
import com.unrealvision.scene.VdWindow
import com.unrealvision.scene.WindowController
import com.unrealvision.session.SavedDesk
import com.unrealvision.session.WorkspaceKeeper
import com.unrealvision.ui.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Proxy
import java.time.Duration

/**
 * A desktop being kept and put back, with a made-up helper that has displays and tasks but no phone.
 * A check, not a look; it is here because it needs Android's own classes, as the pictures do.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WorkspaceKeeperTest {
    /** The helper's displays by id, and Android's tasks: which display each is on, by package. */
    private val displays = LinkedHashMap<Int, String>()
    private val tasks = LinkedHashMap<String, Int>()

    /** Android says what runs where, not only what was used lately. */
    private var tasksKnown = true
    private val helper = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(IPrivilegedService::class.java)) { _, method, args ->
        when (method.name) {
            "createVirtualDisplay" -> (20 + displays.size).also { displays[it] = args[0] as String }
            "closeVirtualDisplay" -> displays.remove(args[0]).let { null }
            "listVirtualDisplays" -> displays.map { "${it.key}\t${it.value}\t800\t600\t200" }
            "listTasks" -> tasks.entries.mapIndexed { id, (name, display) -> if (tasksKnown) "$id\t$display\t$name\t1\t1" else "$id\t-1\t$name\t0\t0" }
            "startActivityOnDisplay" -> true.also { tasks[(args[0] as Intent).component!!.packageName] = args[1] as Int }
            "bringTask" -> true.also { tasks[tasks.keys.elementAt(args[0] as Int)] = args[1] as Int }
            "asBinder" -> Binder()
            else -> when (method.returnType) {
                java.lang.Boolean.TYPE -> true
                Integer.TYPE -> 0
                String::class.java -> ""
                else -> null
            }
        }
    } as IPrivilegedService

    private lateinit var app: Context
    private lateinit var windows: WindowController
    private lateinit var keeper: WorkspaceKeeper
    private var showing = true
    private val folder get() = File(app.filesDir, "workspace").also { it.mkdirs() }
    private val file get() = File(folder, "current.txt")

    private val session = object : WorkspaceKeeper.Session {
        override val showing: Boolean get() = this@WorkspaceKeeperTest.showing
        override fun distanceTo(window: VdWindow) = 0.0
        override fun inView(window: VdWindow) = true
        override fun pictureOf(window: VdWindow): Bitmap? = null
        override fun onPutBack() {}
        override fun standsAlone(packageName: String) = true
        override fun onStray(packageName: String, task: Int) {}
        override fun say(text: String) {}
    }

    @Before
    fun twoWindowsWereLeft() {
        app = Robolectric.buildActivity(Activity::class.java).get().applicationContext
        PrivilegedClient.init(app)
        set("service", helper)
        set("state", PrivilegedClient.State.READY)
        for (name in listOf("a.mail/.Main", "a.maps/.Main")) shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName.unflattenFromString(name)!!)
        file.writeText(
            """
            desk v=1 front=0.0
            screen id=1 w=1600 h=900 yaw=0.0 pitch=0.0
            window app=a.mail/.Main title=Mail key=3 w=800 h=600 screen=1 zone=0,0,1,1
            window app=a.maps/.Main title=Maps key=4 w=800 h=600 yaw=1.0 pitch=0.0 focus=1
            """.trimIndent(),
        )
        val prefs = Prefs(app)
        windows = WindowController(prefs)
        keeper = WorkspaceKeeper(app, prefs, windows, session)
        windows.listener = object : WindowController.Listener {
            override fun onWindowsChanged() = keeper.changed()
            override fun onWindowFocused(window: VdWindow?) {}
            override fun onWindowContentResized(window: VdWindow) {}
            override fun onWindowSettled(window: VdWindow) = keeper.onSettled(window)
            override fun onWindowClosed(window: VdWindow) = keeper.onClosed(window)
            override fun onWindowError(message: String) {}
        }
    }

    private fun set(name: String, value: Any?) = PrivilegedClient::class.java.getDeclaredField(name).also { it.isAccessible = true }.set(PrivilegedClient, value)

    /** Lets [ms] go by, with the helper's answers coming in between. */
    private fun idle(ms: Long) {
        val worker = PrivilegedClient::class.java.getDeclaredMethod("getWorker").also { it.isAccessible = true }.invoke(PrivilegedClient) as Handler
        for (i in 0 until ms / 50) {
            shadowOf(worker.looper).idle()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
        }
    }

    /** The file is written on a thread of its own, in real time. */
    private fun written(): String {
        idle(6_000)
        Thread.sleep(300)
        return file.readText()
    }

    private fun begin(attempts: Int = 0) {
        File(folder, "guard.txt").delete()
        if (attempts > 0) {
            File(folder, "guard.txt").writeText("$attempts|${System.currentTimeMillis()}")
            keeper = WorkspaceKeeper(app, Prefs(app), windows, session)
        }
        keeper.begin()
        keeper.putBack()
        idle(25_000)
    }

    @Test
    fun `the apps come back into their windows`() {
        begin()
        assertEquals(listOf(WindowPhase.LIVE, WindowPhase.LIVE), windows.windows.map { it.phase })
        assertEquals(setOf("UnrealVision#3", "UnrealVision#4"), displays.values.toSet())
    }

    @Test
    fun `an app opened before the desktop was back keeps a display of its own`() {
        file.writeText(file.readText().replace("key=3", "key=1"))
        windows.launch(AppEntry("Notes", ComponentName("a.notes", ".Main")), 0.0, 0.0)
        idle(1_000)
        begin()
        assertEquals(3, windows.windows.map { it.key }.toSet().size)
        assertEquals(3, windows.windows.map { it.displayId }.toSet().size)
        assertEquals(3, displays.size)
    }

    @Test
    fun `an app in use on the phone is not taken away by the next helper`() {
        begin()
        tasks["a.maps"] = 0
        idle(6_000)
        assertEquals(listOf(WindowPhase.LIVE, WindowPhase.ELSEWHERE), windows.windows.map { it.phase })
        // The helper dies, and its displays drop their apps on the phone's screen.
        set("service", null)
        windows.onPrivilegesLost()
        keeper.onHelper()
        displays.clear()
        tasks["a.mail"] = 0
        set("service", helper)
        keeper.onHelper()
        idle(25_000)
        assertEquals(listOf(WindowPhase.LIVE, WindowPhase.ELSEWHERE), windows.windows.map { it.phase })
        assertEquals(0, tasks["a.maps"])
    }

    @Test
    fun `not to know what runs does not close the windows`() {
        begin()
        tasksKnown = false
        idle(12_000)
        assertEquals(2, windows.windows.size)
    }

    @Test
    fun `a picture is not taken over by another window of the same number`() {
        val pictures = File(folder, "pictures").also { it.mkdirs() }
        for (key in listOf(3, 9)) File(pictures, "$key.webp").writeText("")
        begin()
        Thread.sleep(300)
        assertEquals(listOf("3.webp"), pictures.list()!!.toList())
    }

    @Test
    fun `after three falls nothing starts by itself, but does when asked for`() {
        begin(attempts = 2)
        assertEquals(listOf(WindowPhase.ASLEEP, WindowPhase.ASLEEP), windows.windows.map { it.phase })
        assertTrue(displays.isEmpty())
        keeper.wake(windows.windows[0])
        idle(1_000)
        assertEquals(1, displays.size)
    }

    @Test
    fun `windows that were too much are not forgotten`() {
        begin(attempts = 3)
        assertTrue(windows.windows.isEmpty())
        windows.change {
            frontYaw = 0.3
            layOut()
        }
        val text = written()
        assertTrue(text, "a.mail/.Main" in text && "a.maps/.Main" in text && "front=0.3" in text)
    }

    @Test
    fun `an app that was opened again and closed does not come back with those that were too much`() {
        begin(attempts = 3)
        windows.close(windows.launch(AppEntry("Mail", ComponentName("a.mail", ".Main")), 0.0, 0.0)!!)
        val text = written()
        assertTrue(text, "a.mail/.Main" !in text && "a.maps/.Main" in text)
    }

    @Test
    fun `ended and begun anew at once, an answer from before closes nobody's display`() {
        begin()
        keeper.onHelper()
        keeper.end()
        windows.leaveAll()
        showing = false
        keeper.begin()
        idle(500)
        assertEquals(2, displays.size)
        showing = true
        keeper.putBack()
        idle(1_000)
        assertEquals(displays.keys, windows.windows.map { it.displayId }.toSet())
        assertEquals(listOf(WindowPhase.LIVE, WindowPhase.LIVE), windows.windows.map { it.phase })
    }

    @Test
    fun `a window that was being made as the session ended is found by the next one`() {
        begin()
        windows.launch(AppEntry("Notes", ComponentName("a.notes", ".Main")), 0.0, 0.0)
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName("a.notes", "a.notes.Main"))
        keeper.changed()
        keeper.end()
        windows.leaveAll()
        keeper.begin()
        keeper.putBack()
        idle(25_000)
        val notes = windows.windows.first { it.packageName == "a.notes" }
        assertEquals("UnrealVision#${notes.key}", displays[notes.displayId])
    }

    @Test
    fun `begun afresh right after the end, the old desktop does not come back`() {
        begin()
        windows.change { frontYaw = 0.3 }
        keeper.end()
        windows.leaveAll()
        SavedDesk.forget(app)
        keeper.begin()
        keeper.putBack()
        idle(1_000)
        assertTrue(windows.windows.isEmpty())
    }

    @Test
    fun `screens chosen between two sessions are those of the next`() {
        begin()
        keeper.end()
        windows.leaveAll()
        val kept = SavedDesk.load(app)!!
        SavedDesk.keep(app, kept.copy(screens = kept.screens + kept.screens[0].copy(id = 2, yaw = 0.8)))
        keeper.begin()
        keeper.putBack()
        idle(1_000)
        assertEquals(listOf(1, 2), windows.desk.screens.map { it.id })
        assertEquals(2, windows.windows.size)
    }

    @Test
    fun `screens chosen while the session waits for the glasses are there when they come`() {
        showing = false
        keeper.begin()
        keeper.putBack()
        val kept = SavedDesk.load(app)!!
        SavedDesk.keep(app, kept.copy(screens = kept.screens + kept.screens[0].copy(id = 2, yaw = 0.8)))
        showing = true
        keeper.putBack()
        idle(1_000)
        assertEquals(listOf(1, 2), windows.desk.screens.map { it.id })
        assertEquals(2, windows.windows.size)
    }
}
