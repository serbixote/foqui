package com.example.foqui

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build

/**
 * Foreground app from Usage Access.
 *
 * AppBlock treats this as the reading that blocking cannot do without.
 * Accessibility is faster, but Xiaomi can leave that service listed as on
 * after HyperOS has already unbound it.
 */
object FocusUsage {
    fun foregroundPackage(context: Context): String? {
        if (!FocusBlockPermissions.hasUsageAccess(context)) return null
        val manager = context.getSystemService(UsageStatsManager::class.java) ?: return null
        val end = System.currentTimeMillis()
        val events = manager.queryEvents(end - LOOKBACK_MS, end)
        val event = UsageEvents.Event()
        var lastPackage: String? = null
        var lastAt = 0L
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (!isForegroundEvent(event.eventType)) continue
            if (event.timeStamp < lastAt) continue
            val packageName = event.packageName ?: continue
            if (packageName.isEmpty()) continue
            lastAt = event.timeStamp
            lastPackage = packageName
        }
        if (!lastPackage.isNullOrEmpty()) return lastPackage
        return lastUsedPackage(manager, end)
    }

    private fun lastUsedPackage(manager: UsageStatsManager, end: Long): String? {
        val stats = manager.queryUsageStats(
            UsageStatsManager.INTERVAL_BEST,
            end - LOOKBACK_MS,
            end,
        ) ?: return null
        return stats.maxByOrNull { it.lastTimeUsed }?.packageName
    }

    private fun isForegroundEvent(type: Int): Boolean {
        if (type == UsageEvents.Event.MOVE_TO_FOREGROUND) return true
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            type == UsageEvents.Event.ACTIVITY_RESUMED
    }

    private const val LOOKBACK_MS = 15_000L
}
