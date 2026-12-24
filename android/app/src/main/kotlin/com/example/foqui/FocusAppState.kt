package com.example.foqui

import android.app.Activity

/**
 * Whether one of Foqui's own screens is in front.
 *
 * This comes from the activities themselves, so it is exact. The lock-screen
 * overlay also belongs to Foqui, so usage and accessibility readings that name
 * Foqui are not treated as proof that the Flutter UI is in front.
 */
object FocusAppState {
    private val resumed = HashSet<Int>()

    @Volatile
    var inFront: Boolean = false
        private set

    fun resumed(activity: Activity) {
        resumed.add(System.identityHashCode(activity))
        inFront = true
        FocusBlockEngine.onOwnScreen(activity)
    }

    fun paused(activity: Activity) {
        resumed.remove(System.identityHashCode(activity))
        inFront = resumed.isNotEmpty()
    }
}
