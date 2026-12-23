package com.unrealvision.phone

import android.app.Activity
import com.unrealvision.session.VisionSession

/**
 * While the glasses are in use this page asks the phone's screen for the glasses' own rate. All of
 * the app's frames go by one clock; a faster screen of the phone would only make pictures for the
 * glasses that wait in a queue, and the desktop would trail behind the head.
 */
internal fun Activity.keepPace() {
    val rate = if (VisionSession.active && VisionSession.glassesDisplay != null) VisionSession.displayRefreshRate else 0f
    val attributes = window.attributes
    if (attributes.preferredRefreshRate == rate) return
    attributes.preferredRefreshRate = rate
    window.attributes = attributes
}
