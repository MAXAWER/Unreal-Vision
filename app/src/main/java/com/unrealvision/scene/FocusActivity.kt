package com.unrealvision.scene

import android.app.Activity
import android.os.Bundle

/**
 * Android gives key focus to one display at a time, and a dialog or a settings page on the phone
 * takes it. Starting this invisible activity on the glasses hands the focus back to whatever is
 * shown there; it closes again at once.
 */
class FocusActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
