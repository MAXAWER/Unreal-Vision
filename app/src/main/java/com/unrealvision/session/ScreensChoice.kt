package com.unrealvision.session

import android.content.Context
import android.util.Log
import com.unrealvision.core.desk.Desk
import com.unrealvision.core.desk.DeskPreset
import com.unrealvision.core.desk.DeskScreen
import com.unrealvision.core.desk.DeskWindow
import com.unrealvision.core.desk.Workspace
import com.unrealvision.phone.SavedDesk

/**
 * The screens of the desktop, wherever they are chosen: on the one that stands on the glasses now,
 * or, before a session, on the one that will come up with the next. That one keeps its windows, too.
 */
class ScreensChoice(context: Context) {
    private val app = context.applicationContext
    private val live: Boolean get() = VisionSession.active
    private var resting: Desk<DeskWindow>? = null
    private var kept: Workspace? = null

    private val desk: Desk<out DeskWindow> get() = if (live) VisionSession.windows.desk else resting ?: load()

    val screens: List<DeskScreen> get() = desk.screens

    /** The set they are in, or null for the user's own arrangement. */
    val preset: DeskPreset? get() = desk.preset

    /** Another one has room, and would be kept. */
    val canAdd: Boolean get() = screens.size < DeskScreen.MAX && (live || VisionSession.prefs.restoreDesk)

    /** The desktop may have been used, or changed elsewhere, since. */
    fun refresh() {
        resting = null
    }

    fun apply(preset: DeskPreset) {
        if (live) return VisionSession.desktop.apply(preset)
        VisionSession.prefs.batch {
            // What a desktop without anything on it begins with.
            firstScreens = preset
            screensOffered = true
        }
        change { apply(preset) }
    }

    fun add() {
        if (live) VisionSession.desktop.addScreen() else change { addScreen() }
    }

    fun tidy() {
        if (live) VisionSession.desktop.tidy() else change { tidy() }
    }

    // ------------------------------------------------------------ the desktop that will come up

    private fun load(): Desk<DeskWindow> {
        val made = Desk<DeskWindow>()
        made.metrics = VisionSession.windows.measure()
        val saved = SavedDesk.load(app)?.takeIf { !it.isEmpty && VisionSession.prefs.restoreDesk }
        kept = saved
        if (saved == null) {
            made.apply(VisionSession.prefs.firstScreens)
        } else {
            made.restore(saved)
            for (window in saved.windows) made.place(DeskWindow(window.key), window)
            made.layOut()
        }
        resting = made
        return made
    }

    private fun change(edit: Desk<DeskWindow>.() -> Unit) {
        val changed = resting ?: load()
        val windows = changed.windows.toList()
        changed.edit()
        if (!VisionSession.prefs.restoreDesk) return
        val before = kept ?: Workspace()
        val next = before.copy(
            screens = changed.screens, front = changed.frontYaw,
            windows = before.windows.mapIndexed { index, window -> changed.save(windows[index], window.app, window.title, window.task) },
        )
        kept = next
        try {
            if (next.isEmpty) SavedDesk.forget(app) else SavedDesk.file(app).write(next.format())
        } catch (t: Exception) {
            Log.w("UnrealVision", "the desktop to come was not written: $t")
        }
    }
}
