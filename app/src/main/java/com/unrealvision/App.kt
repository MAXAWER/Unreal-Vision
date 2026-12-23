package com.unrealvision

import android.app.Application
import com.unrealvision.privileged.PowerButtonSetting
import com.unrealvision.session.VisionSession

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        // Only the main process hosts a session.
        if (getProcessName() != packageName) return
        CrashNote.install(this)
        VisionSession.init(this)
        // Left behind by a process that was killed in the middle of a session.
        PowerButtonSetting.restore(this, VisionSession.prefs)
    }
}
