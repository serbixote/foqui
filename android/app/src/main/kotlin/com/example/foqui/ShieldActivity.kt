package com.example.foqui

import android.app.Activity
import android.os.Bundle

/**
 * Unused leftover from the activity-based shield. The Android lock screen is
 * now [FocusShieldOverlay]. The activity stays declared so an old task cannot
 * crash if the system recreates it; it closes immediately.
 */
class ShieldActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        finish()
    }
}
