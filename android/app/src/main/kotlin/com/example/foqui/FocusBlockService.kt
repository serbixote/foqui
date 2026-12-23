package com.example.foqui

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat

/**
 * Keeps the process alive while a session is blocking apps.
 *
 * Detection still happens in [FocusAccessibilityService]. This service only
 * stops the phone from freezing that watcher after Foqui is left.
 */
class FocusBlockService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val store = FocusBlockStore.get(this@FocusBlockService)
            if (!store.hasActiveSession()) {
                FocusBlockGuard.sync(this@FocusBlockService)
                return
            }
            // watch() also starts the poll when the accessibility service
            // was not bound yet when the session began. recheck() alone
            // silently did nothing in that case, and nothing retried, so
            // the session ran without ever blocking an app.
            FocusAccessibilityService.watch()
            // Usage Access is how AppBlock keeps seeing the foreground app
            // after Xiaomi unbinds Accessibility but leaves the toggle on.
            FocusBlockEngine.recheckFromUsage(this@FocusBlockService)
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startInForeground()
        if (!FocusBlockStore.get(this).hasActiveSession()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    private fun startInForeground() {
        val notification = notification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.block_guard_channel),
                NotificationManager.IMPORTANCE_LOW,
            )
            channel.setSound(null, null)
            channel.enableVibration(false)
            manager.createNotificationChannel(channel)
        }
        val launch = packageManager.getLaunchIntentForPackage(packageName)
        val openApp = launch?.let {
            PendingIntent.getActivity(
                this,
                0,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(getString(R.string.block_guard_title))
            .setContentText(getString(R.string.block_guard_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(openApp)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "focus_blocking"
        private const val NOTIFICATION_ID = 71051
        private const val TICK_MS = 400L

        fun start(context: Context) {
            val intent = Intent(context, FocusBlockService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: RuntimeException) {
                // Android can refuse a background start. The accessibility
                // service still watches while the system keeps it bound.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FocusBlockService::class.java))
        }
    }
}
