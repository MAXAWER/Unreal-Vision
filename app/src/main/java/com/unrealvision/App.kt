package com.unrealvision

import android.app.Application
import com.unrealvision.session.VisionSession

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // The Shizuku user service runs in a process of its own and must not start a session.
        if (getProcessName() == packageName) VisionSession.init(this)
    }
}
