package com.example.foqui

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.SystemClock
import android.util.Log

/**
 * The app in front, from Usage Access.
 *
 * Usage Access is a log of events, not a live state. Poll a short window
 * normally, but include any gap since the last successful query. Android
 * doesn't repeat a resume event just because our watcher started running again.
 */
object FocusUsage {
    class Reading(val packageName: String, val at: Long)

    private const val START_LOOKBACK_MS = 2 * 60 * 1000L
    private const val POLL_LOOKBACK_MS = 15_000L
    private const val ACCESS_CHECK_MS = 3_000L
    private const val QUERY_AHEAD_MS = 2_000L
    private const val CLOCK_SLACK_MS = 5_000L

    private var lastPollAt = 0L
    private var access = false
    private var accessCheckedAt = 0L

    /** Next poll looks back far enough to see the app already in front. */
    fun reset() {
        lastPollAt = 0L
        accessCheckedAt = 0L
    }

    /** The newest app that came to the front in the current window, if any. */
    fun poll(context: Context): Reading? {
        if (!hasAccess(context)) return null
        val manager = context.getSystemService(UsageStatsManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        // A cached permission check can outlive the grant. Android may return
        // empty results during that interval, so overlap it when catching up.
        val from = if (lastPollAt == 0L) {
            now - START_LOOKBACK_MS
        } else {
            minOf(now - POLL_LOOKBACK_MS, lastPollAt - ACCESS_CHECK_MS)
        }
        val events = try {
            manager.queryEvents(from, now + QUERY_AHEAD_MS)
        } catch (_: RuntimeException) {
            null
        } ?: return null

        val event = UsageEvents.Event()
        var newest: String? = null
        var newestAt = 0L
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType != UsageEvents.Event.ACTIVITY_RESUMED) continue
            if (event.timeStamp > now + CLOCK_SLACK_MS) continue
            if (event.timeStamp < newestAt) continue
            val name = event.packageName
            if (name.isNullOrEmpty()) continue
            newest = name
            newestAt = event.timeStamp
        }
        if (lastPollAt != 0L && now - lastPollAt > POLL_LOOKBACK_MS) {
            Log.i("FoquiBlock", "Usage polling resumed after ${now - lastPollAt} ms; foundResume=${newest != null}")
        }
        // Advance only after consuming the query, never on a denied or failed read.
        lastPollAt = now
        if (newest == null) return null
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
