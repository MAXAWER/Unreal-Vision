package com.unrealvision.session

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import com.unrealvision.core.display.ModeInfo
import com.unrealvision.core.display.ModePicker

/**
 * What to ask of the phone's screen, as a window's preferredRefreshRate, so that it keeps pace with
 * the glasses at [glassesRate]. All of the app's frames go by one clock; a faster screen of the phone
 * would only make pictures for the glasses that wait in a queue, and the desktop would trail behind
 * the head. Android looks for exactly the number it is given, and the two screens spell theirs a
 * little differently, so it is taken from the phone's own list. 0: no wish.
 */
internal fun phoneRate(context: Context, glassesRate: Float): Float {
    if (glassesRate <= 0f) return 0f
    val display = context.getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY) ?: return 0f
    val now = display.mode
    val modes = display.supportedModes
        .filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
        .map { ModeInfo(it.modeId, it.physicalWidth, it.physicalHeight, it.refreshRate) }
    return ModePicker.pace(modes, glassesRate)?.refreshRate ?: 0f
}
