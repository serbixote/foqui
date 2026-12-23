package com.example.foqui

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.SystemClock

/**
 * The app in front, from Usage Access.
 *
 * This is the reading that still works when the phone has stopped the
 * accessibility service. Usage Access is a log of events, not a state, so
 * each poll reads only what happened since the last one and reports the
 * newest app that came to the front. No new event means nothing changed.
 */
object FocusUsage {
    class Reading(val packageName: String, val at: Long)

    private const val FIRST_LOOKBACK_MS = 6 * 60 * 60 * 1000L
    private const val ACCESS_CHECK_MS = 3_000L

    // A phone whose clock once ran ahead files events under a later day.
    // Asking past now still finds them. Events dated later than this are not trusted.
    private const val QUERY_AHEAD_MS = 24 * 60 * 60 * 1000L
    private const val CLOCK_SLACK_MS = 5_000L
    private val SHIELD = ShieldActivity::class.java.name

    private var cursor = 0L
    private var access = false
    private var accessCheckedAt = 0L

    /** Starts over, so the next poll looks back for the app already in front. */
    fun reset() {
        cursor = 0L
        accessCheckedAt = 0L
    }

    /** The newest app that came to the front since the last poll, if any did. */
    fun poll(context: Context): Reading? {
        if (!hasAccess(context)) return null
        val manager = context.getSystemService(UsageStatsManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        if (cursor > now + CLOCK_SLACK_MS) cursor = 0L
        val begin = if (cursor > 0L) cursor + 1 else now - FIRST_LOOKBACK_MS
        val events = try {
            manager.queryEvents(begin, now + QUERY_AHEAD_MS)
        } catch (_: RuntimeException) {
            null
        } ?: return null

        val event = UsageEvents.Event()
        var newest: String? = null
        var newestAt = cursor
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType != UsageEvents.Event.ACTIVITY_RESUMED) continue
            // The block screen covers the app in front. It does not replace it.
            if (event.className == SHIELD) continue
            if (event.timeStamp <= newestAt || event.timeStamp > now + CLOCK_SLACK_MS) continue
            val name = event.packageName
            if (name.isNullOrEmpty()) continue
            newest = name
            newestAt = event.timeStamp
        }
        if (newest == null) return null
        cursor = newestAt
        return Reading(newest, newestAt)
    }

    private fun hasAccess(context: Context): Boolean {
        val now = SystemClock.uptimeMillis()
        if (accessCheckedAt == 0L || now - accessCheckedAt >= ACCESS_CHECK_MS) {
            access = FocusBlockPermissions.hasUsageAccess(context)
            accessCheckedAt = now
        }
        return access
    }
}
