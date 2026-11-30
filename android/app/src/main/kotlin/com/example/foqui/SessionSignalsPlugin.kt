package com.example.foqui

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.lang.ref.WeakReference

/**
 * Silent countdown on the lock screen, with a bar that fills toward the end.
 * A separate alert rings when the session ends. The bar is redrawn while this
 * process is alive, and an alarm keeps it moving if the process is frozen.
 * The end alarm takes the notification down so it does not sit at full.
 */
class SessionCountdownReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        when (intent.action) {
            ACTION_TICK -> {
                if (LockScreen.refresh(app)) LockScreen.scheduleTick(app)
            }
            else -> LockScreen.dismiss(app)
        }
    }
}

class SessionSignalsPlugin(
    activity: Activity,
) : MethodChannel.MethodCallHandler {
    private val context = activity.applicationContext
    private val activityRef = WeakReference(activity)
    private val prefs = context.getSharedPreferences(
        "foqui.notifications",
        Context.MODE_PRIVATE,
    )
    private val handler = Handler(Looper.getMainLooper())
    private var ticking = false
    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!ticking) return
            if (!LockScreen.refresh(context)) {
                ticking = false
                return
            }
            handler.postDelayed(this, FOREGROUND_TICK_MS)
        }
    }

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "notificationPermission" -> result.success(notificationPermission())
            "markNotificationPrompted" -> {
                prefs.edit().putBoolean("prompted", true).apply()
                result.success(null)
            }
            "openAppSettings" -> result.success(openAppSettings())
            "sync" -> syncSession(call, result)
            else -> result.notImplemented()
        }
    }

    /** App info page, where this app's permissions are listed. */
    private fun openAppSettings(): Boolean {
        val activity = activityRef.get()
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
        return try {
            if (activity != null && !activity.isFinishing) {
                activity.startActivity(intent)
            } else {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
            true
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun syncSession(call: MethodCall, result: MethodChannel.Result) {
        val args = call.arguments as? Map<*, *>
        if (args == null) {
            result.error("BAD_ARGS", "Missing session signal.", null)
            return
        }
        sync(args)
        result.success(null)
    }

    /**
     * Granted only when alerts can actually post. Before Android 13 the
     * switch lives in Settings. After that, a refusal that can still show
     * the system dialog stays notDetermined.
     */
    private fun notificationPermission(): String {
        if (NotificationManagerCompat.from(context).areNotificationsEnabled()) {
            return "granted"
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return "denied"
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (ContextCompat.checkSelfPermission(context, permission) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            return "denied"
        }
        val activity = activityRef.get()
        if (activity != null &&
            !activity.isFinishing &&
            ActivityCompat.shouldShowRequestPermissionRationale(activity, permission)
        ) {
            return "notDetermined"
        }
        return if (prefs.getBoolean("prompted", false)) "denied" else "notDetermined"
    }

    private fun sync(args: Map<*, *>) {
        val kind = args["kind"] as? String ?: "closed"
        if (kind == "closed") {
            stopTicks()
            LockScreen.dismiss(context)
            return
        }
        val payload = payloadFrom(args, kind)
        LockScreen.publish(context, payload)
        val endsAt = payload.endsAt
        if (payload.mode == MODE_LIVE && endsAt > System.currentTimeMillis()) {
            LockScreen.arm(context, endsAt)
            startTicks()
        } else {
            LockScreen.disarm(context)
            stopTicks()
        }
    }

    private fun startTicks() {
        if (ticking) return
        ticking = true
        handler.postDelayed(tickRunnable, FOREGROUND_TICK_MS)
    }

    private fun stopTicks() {
        ticking = false
        handler.removeCallbacks(tickRunnable)
    }

    companion object {
        const val channelName = "foqui/session_signals"

        fun register(messenger: BinaryMessenger, activity: Activity) {
            val channel = MethodChannel(messenger, channelName)
            channel.setMethodCallHandler(SessionSignalsPlugin(activity))
        }
    }
}

private object LockScreen {
    fun publish(context: Context, payload: Payload) {
        save(context, payload)
        notify(context, payload)
    }

    /** Redraws the bar. Returns true while a timed session is still running. */
    fun refresh(context: Context): Boolean {
        val payload = load(context) ?: return false
        if (payload.mode == MODE_LIVE &&
            payload.endsAt <= System.currentTimeMillis()
        ) {
            dismiss(context)
            return false
        }
        notify(context, payload)
        return payload.mode == MODE_LIVE
    }

    fun arm(context: Context, endsAt: Long) {
        schedule(context, ACTION_END, END_REQUEST, endsAt)
        scheduleTick(context)
    }

    fun scheduleTick(context: Context) {
        val payload = load(context) ?: return
        if (payload.mode != MODE_LIVE) return
        val next = System.currentTimeMillis() + ALARM_TICK_MS
        if (next >= payload.endsAt) return
        schedule(context, ACTION_TICK, TICK_REQUEST, next)
    }

    fun disarm(context: Context) {
        cancelAlarm(context, ACTION_END, END_REQUEST)
        cancelAlarm(context, ACTION_TICK, TICK_REQUEST)
    }

    fun dismiss(context: Context) {
        disarm(context)
        prefs(context).edit().clear().commit()
        context.getSystemService(NotificationManager::class.java).cancel(ONGOING_ID)
    }

    private fun notify(context: Context, payload: Payload) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                payload.channelName,
                NotificationManager.IMPORTANCE_LOW,
            )
            channel.setSound(null, null)
            channel.enableVibration(false)
            channel.lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            manager.createNotificationChannel(channel)
        }
        val heading = if (payload.emoji.isBlank()) payload.title else "${payload.emoji} ${payload.title}"
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val openApp = launch?.let {
            PendingIntent.getActivity(
                context,
                OPEN_REQUEST,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_focus)
            .setContentTitle(heading)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setColor(0xFF8154E8.toInt())
            .setContentIntent(openApp)
        val body = when {
            payload.status.isNotBlank() && payload.detail.isNotBlank() ->
                "${payload.status} · ${payload.detail}"
            payload.listName.isNotBlank() -> payload.listName
            payload.status.isNotBlank() -> payload.status
            else -> ""
        }
        if (body.isNotBlank()) builder.setContentText(body)
        if (payload.detail.isBlank() &&
            payload.blocking.isNotBlank() &&
            payload.listName.isNotBlank()
        ) {
            builder.setSubText(payload.blocking)
        }
        if (payload.mode == MODE_LIVE) {
            builder
                .setWhen(payload.endsAt)
                .setShowWhen(true)
                .setUsesChronometer(true)
                .setChronometerCountDown(true)
                .setProgress(PROGRESS_MAX, fraction(payload), false)
        } else if (payload.mode == MODE_FROZEN) {
            builder.setProgress(PROGRESS_MAX, payload.frozen, false)
        }
        manager.notify(ONGOING_ID, builder.build())
    }

    private fun fraction(payload: Payload): Int {
        val total = payload.endsAt - payload.startedAt
        if (total <= 0L) return PROGRESS_MAX
        val elapsed = (System.currentTimeMillis() - payload.startedAt).coerceIn(0L, total)
        return ((elapsed * PROGRESS_MAX) / total).toInt()
    }

    private fun save(context: Context, payload: Payload) {
        prefs(context).edit()
            .putBoolean(KEY_ACTIVE, true)
            .putString(KEY_TITLE, payload.title)
            .putString(KEY_EMOJI, payload.emoji)
            .putString(KEY_DETAIL, payload.detail)
            .putString(KEY_BLOCKING, payload.blocking)
            .putString(KEY_LIST, payload.listName)
            .putString(KEY_STATUS, payload.status)
            .putString(KEY_CHANNEL, payload.channelName)
            .putLong(KEY_STARTED, payload.startedAt)
            .putLong(KEY_ENDS, payload.endsAt)
            .putInt(KEY_MODE, payload.mode)
            .putInt(KEY_FROZEN, payload.frozen)
            .commit()
    }

    private fun load(context: Context): Payload? {
        val stored = prefs(context)
        if (!stored.getBoolean(KEY_ACTIVE, false)) return null
        return Payload(
            title = stored.getString(KEY_TITLE, "") ?: "",
            emoji = stored.getString(KEY_EMOJI, "") ?: "",
            detail = stored.getString(KEY_DETAIL, "") ?: "",
            blocking = stored.getString(KEY_BLOCKING, "") ?: "",
            listName = stored.getString(KEY_LIST, "") ?: "",
            status = stored.getString(KEY_STATUS, "") ?: "",
            channelName = stored.getString(KEY_CHANNEL, "Focus session") ?: "Focus session",
            startedAt = stored.getLong(KEY_STARTED, 0L),
            endsAt = stored.getLong(KEY_ENDS, 0L),
            mode = stored.getInt(KEY_MODE, MODE_NONE),
            frozen = stored.getInt(KEY_FROZEN, 0),
        )
    }

    private fun schedule(context: Context, action: String, request: Int, at: Long) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        val pending = pending(context, action, request)
        try {
            alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        } catch (_: SecurityException) {
            alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
        }
    }

    private fun cancelAlarm(context: Context, action: String, request: Int) {
        val alarm = context.getSystemService(AlarmManager::class.java)
        alarm.cancel(pending(context, action, request))
    }

    private fun pending(context: Context, action: String, request: Int): PendingIntent {
        val intent = Intent(context, SessionCountdownReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            context,
            request,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}

private data class Payload(
    val title: String,
    val emoji: String,
    val detail: String,
    val blocking: String,
    val listName: String,
    val status: String,
    val channelName: String,
    val startedAt: Long,
    val endsAt: Long,
    val mode: Int,
    val frozen: Int,
)

private fun payloadFrom(args: Map<*, *>, kind: String): Payload {
    val startedAt = (args["startedAt"] as? Number)?.toLong() ?: 0L
    val endsAt = (args["endsAt"] as? Number)?.toLong() ?: 0L
    val progress = args["progress"] as? Number
    val pauseStartedAt = (args["pauseStartedAt"] as? Number)?.toLong() ?: 0L
    val pauseEndsAt = (args["pauseEndsAt"] as? Number)?.toLong() ?: 0L
    val now = System.currentTimeMillis()
    val timed = startedAt > 0L && endsAt > startedAt
    val pauseCountdown = kind == "paused" && pauseEndsAt > now && pauseEndsAt > pauseStartedAt
    val mode = when {
        kind == "running" && timed && endsAt > now -> MODE_LIVE
        pauseCountdown -> MODE_LIVE
        kind == "paused" && timed && progress != null -> MODE_FROZEN
        else -> MODE_NONE
    }
    val frozen = if (mode == MODE_FROZEN) {
        (progress!!.toDouble() * PROGRESS_MAX).toInt().coerceIn(0, PROGRESS_MAX)
    } else {
        0
    }
    return Payload(
        title = args["title"] as? String ?: "",
        emoji = args["emoji"] as? String ?: "",
        detail = if (pauseCountdown) "" else args["detail"] as? String ?: "",
        blocking = args["blockingTitle"] as? String ?: "",
        listName = args["blockListName"] as? String ?: "",
        status = args["status"] as? String ?: "",
        channelName = args["countdownChannel"] as? String ?: "Focus session",
        startedAt = if (pauseCountdown) pauseStartedAt else startedAt,
        endsAt = if (pauseCountdown) pauseEndsAt else endsAt,
        mode = mode,
        frozen = frozen,
    )
}

private const val CHANNEL_ID = "session_countdown"
private const val ONGOING_ID = 71041
private const val END_REQUEST = 71042
private const val OPEN_REQUEST = 71043
private const val TICK_REQUEST = 71044
private const val PREFS = "foqui.session_lock"
private const val KEY_ACTIVE = "active"
private const val KEY_TITLE = "title"
private const val KEY_EMOJI = "emoji"
private const val KEY_DETAIL = "detail"
private const val KEY_BLOCKING = "blocking"
private const val KEY_LIST = "list"
private const val KEY_STATUS = "status"
private const val KEY_CHANNEL = "channel"
private const val KEY_STARTED = "startedAt"
private const val KEY_ENDS = "endsAt"
private const val KEY_MODE = "mode"
private const val KEY_FROZEN = "frozen"
private const val MODE_NONE = 0
private const val MODE_LIVE = 1
private const val MODE_FROZEN = 2
private const val PROGRESS_MAX = 1000
private const val ACTION_TICK = "foqui.session.TICK"
private const val ACTION_END = "foqui.session.END"
private const val FOREGROUND_TICK_MS = 1_000L
private const val ALARM_TICK_MS = 30_000L
