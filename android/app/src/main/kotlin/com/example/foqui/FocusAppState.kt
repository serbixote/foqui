package com.example.foqui

import android.app.Activity

/**
 * Whether one of Foqui's own screens is in front.
 *
 * This comes from the activities themselves, so it is exact. Events and
 * usage readings that name Foqui are ignored in favour of it, because the
 * block cover also belongs to Foqui and would be mistaken for the app.
 * [ShieldActivity] is tracked separately and does not count here.
 */
object FocusAppState {
    // Only the main thread touches this. The engine reads [inFront].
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
