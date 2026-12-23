package com.unrealvision.phone

import android.app.Activity
import com.unrealvision.session.VisionSession
import com.unrealvision.session.phoneRate

/** While the glasses are in use this page lets the phone's screen keep pace with them, see [phoneRate]. */
internal fun Activity.keepPace() {
    val rate = if (VisionSession.active && VisionSession.glassesDisplay != null) phoneRate(this, VisionSession.displayRefreshRate) else 0f
    val attributes = window.attributes
    if (attributes.preferredRefreshRate == rate) return
    attributes.preferredRefreshRate = rate
    window.attributes = attributes
}
