package com.unrealvision

import android.app.Application
import com.unrealvision.session.VisionSession

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Only the main process hosts a session.
        if (getProcessName() == packageName) VisionSession.init(this)
    }
}
