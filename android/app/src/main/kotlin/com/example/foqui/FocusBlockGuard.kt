package com.example.foqui

import android.content.Context

/**
 * Starts or stops the session watcher after the stored block changes.
 *
 * The accessibility service notices the app in front. The foreground service
 * keeps that watcher alive after Foqui leaves the screen.
 */
object FocusBlockGuard {
    fun sync(context: Context) {
        val app = context.applicationContext
        val store = FocusBlockStore.get(app)
        store.clearIfExpired()
        if (store.hasActiveSession()) {
            FocusBlockService.start(app)
            FocusAccessibilityService.watch()
        } else {
            FocusAccessibilityService.idle()
            FocusBlockService.stop(app)
            ShieldActivity.dismiss()
        }
    }
}
