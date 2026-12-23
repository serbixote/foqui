package com.example.foqui

import android.content.Context

/**
 * Starts or stops blocking after the stored session changes.
 *
 * [FocusBlockEngine] follows the app in front. The foreground service keeps
 * the process alive so the engine keeps running after Foqui leaves the screen.
 */
object FocusBlockGuard {
    fun sync(context: Context) {
        val app = context.applicationContext
        if (FocusBlockStore.get(app).hasActiveSession()) {
            FocusBlockService.start(app)
            FocusBlockEngine.start(app)
        } else {
            FocusBlockEngine.stop()
            FocusBlockService.stop(app)
        }
    }
}
