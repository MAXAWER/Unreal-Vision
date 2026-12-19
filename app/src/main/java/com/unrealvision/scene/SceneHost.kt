package com.unrealvision.scene

/** Whatever window carries the [GlassesScene] on the glasses: an activity or a presentation. */
interface SceneHost {
    /** Asks the display for the mode with the given id (resolution and refresh rate). */
    fun setPreferredDisplayMode(modeId: Int)

    /** Makes room for an app that is about to start directly on the glasses' display. */
    fun yieldToApps()

    /** Puts the scene back on top. Returns false when the host cannot do that by itself. */
    fun bringToFront(): Boolean

    fun close()
}
