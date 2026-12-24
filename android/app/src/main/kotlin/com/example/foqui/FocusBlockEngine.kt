package com.example.foqui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Decides when the lock screen goes up and when it comes down.
 *
 * Usage Access is the source of truth for which app is in front. Foqui's own
 * screens are known from [FocusAppState]. The lock screen is a full-screen
 * overlay; it stays up until Home, Foqui, or another allowed app is confirmed.
 *
 * Accessibility may report a faster reading when it is already on, but a
 * session still blocks with that service off.
 *
 * To see each decision on a phone: `adb shell setprop log.tag.FoquiBlock DEBUG`.
 */
object FocusBlockEngine {
    private const val TAG = "FoquiBlock"
    private const val TICK_MS = 250L
    private const val LISTS_MS = 5_000L
    private const val LEAVE_RETRY_MS = 400L

    private val engine: Handler by lazy {
        val thread = HandlerThread("FoquiBlock")
        thread.start()
        Handler(thread.looper)
    }
    private val watching = AtomicBoolean(false)

    @Volatile
    private var host: Context? = null

    val isWatching: Boolean
        get() = watching.get()

    private var front = ""
    private var frontAt = 0L
    private var leaving = Leave.NONE
    private var lastLeaveAt = 0L

    private enum class Leave { NONE, HOME, FOQUI }

    private val tick = object : Runnable {
        override fun run() {
            val context = host ?: return
            if (!isWatching) return
            if (!FocusBlockStore.get(context).hasActiveSession()) {
                FocusBlockGuard.sync(context)
                return
            }
            if (isScreenOn(context)) {
                readUsage(context)
                evaluate(context)
            }
            engine.postDelayed(this, TICK_MS)
        }
    }

    fun start(context: Context) {
        val app = context.applicationContext
        host = app
        if (!watching.compareAndSet(false, true)) {
            engine.post { evaluate(app) }
            return
        }
        engine.post {
            FocusUsage.reset()
            Log.i(
                TAG,
                "watching usage=${FocusBlockPermissions.hasUsageAccess(app)}" +
                    " overlay=${FocusBlockPermissions.hasOverlay(app)}" +
                    " xiaomi=${FocusBlockPermissions.isXiaomi()}" +
                    " popup=${FocusBlockPermissions.xiaomiPopupGranted(app)}",
            )
            engine.removeCallbacks(tick)
            tick.run()
        }
    }

    fun stop() {
        if (!watching.compareAndSet(true, false)) return
        Log.i(TAG, "stopped")
        engine.post {
            if (isWatching) return@post
            engine.removeCallbacks(tick)
            front = ""
            frontAt = 0L
            leaving = Leave.NONE
            FocusShieldOverlay.dismiss()
        }
    }

    /**
     * Optional faster reading from Accessibility. Ignored when the service is
     * off, and ignored for Foqui itself because the overlay belongs to Foqui.
     */
    fun onWindow(context: Context, packageName: String, at: Long, certain: Boolean) {
        if (!isWatching || packageName == context.packageName) return
        val app = context.applicationContext
        if (!certain && packageName in lists(app).passing) return
        engine.post {
            note(packageName, at, "event")
            evaluate(app)
        }
    }

    fun onWindowsChanged(context: Context) {
        if (!isWatching) return
        val service = FocusAccessibilityService.bound() ?: return
        if (FocusAppState.inFront) return
        val top = service.topAppPackage() ?: return
        if (top == context.packageName) return
        val at = System.currentTimeMillis()
        engine.post {
            note(top, at, "windows")
            evaluate(context.applicationContext)
        }
    }

    /** Foqui itself, or its app picker, came to the front. */
    fun onOwnScreen(context: Context) {
        FocusShieldOverlay.dismiss()
        if (!isWatching) return
        val app = context.applicationContext
        engine.post {
            leaving = Leave.NONE
            note(app.packageName, System.currentTimeMillis(), "own")
            evaluate(app)
        }
    }

    /** OK / Back: go Home and keep the lock screen until the launcher is confirmed. */
    fun leaveToHome(context: Context) {
        val app = context.applicationContext
        engine.post {
            leaving = Leave.HOME
            lastLeaveAt = 0L
            goHome(app)
        }
    }

    /** Go to Foqui: keep the lock screen until Foqui resumes. */
    fun leaveToFoqui(context: Context) {
        engine.post {
            leaving = Leave.FOQUI
            lastLeaveAt = SystemClock.uptimeMillis()
        }
    }

    fun goHome(context: Context) {
        val home = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(home)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not open the home screen", error)
        }
    }

    private fun evaluate(context: Context) {
        if (!isWatching) return
        val blocked = FocusBlockStore.get(context).activePackages()
        if (blocked.isEmpty()) {
            leaving = Leave.NONE
            FocusShieldOverlay.dismiss()
            return
        }
        if (FocusAppState.inFront || front == context.packageName) {
            leaving = Leave.NONE
            FocusShieldOverlay.dismiss()
            return
        }
        if (leaving != Leave.NONE) {
            retryLeave(context)
            if (leftToAllowedApp(context)) {
                leaving = Leave.NONE
                FocusShieldOverlay.dismiss()
            } else {
                FocusShieldOverlay.show(context)
            }
            return
        }
        if (front.isNotEmpty() && front in blocked && front !in lists(context).neverBlocked) {
            if (!FocusShieldOverlay.isShowing) debug { "blocking $front" }
            FocusShieldOverlay.show(context)
            return
        }
        if (front.isNotEmpty() && front !in blocked) {
            FocusShieldOverlay.dismiss()
        }
    }

    private fun retryLeave(context: Context) {
        val now = SystemClock.uptimeMillis()
        if (now - lastLeaveAt < LEAVE_RETRY_MS) return
        lastLeaveAt = now
        if (leaving == Leave.HOME) goHome(context)
    }

    private fun leftToAllowedApp(context: Context): Boolean {
        if (FocusAppState.inFront) return true
        if (front.isEmpty() || front == context.packageName) return FocusAppState.inFront
        if (front in lists(context).neverBlocked) return true
        val blocked = FocusBlockStore.get(context).activePackages()
        return front !in blocked
    }

    private fun note(packageName: String, at: Long, source: String) {
        if (packageName.isEmpty() || !isWatching) return
        if (at < frontAt) return
        frontAt = at
        if (packageName == front) return
        front = packageName
        debug { "front=$packageName ($source)" }
    }

    private fun readUsage(context: Context) {
        val reading = FocusUsage.poll(context) ?: return
        note(reading.packageName, reading.at, "usage")
    }

    private fun isScreenOn(context: Context): Boolean {
        val power = context.getSystemService(PowerManager::class.java) ?: return true
        return power.isInteractive
    }

    private inline fun debug(message: () -> String) {
        if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, message())
    }

    private class Lists(val passing: Set<String>, val neverBlocked: Set<String>, val at: Long)

    @Volatile
    private var lists: Lists? = null

    private fun lists(context: Context): Lists {
        val now = SystemClock.uptimeMillis()
        val held = lists
        if (held != null && now - held.at < LISTS_MS) return held

        val passing = mutableSetOf(
            "android",
            "com.android.systemui",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
        )
        val keyboard = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD,
        )?.substringBefore('/')
        if (!keyboard.isNullOrEmpty()) passing.add(keyboard)

        val never = passing.toMutableSet()
        never.add("com.android.settings")
        never.add("com.android.intentresolver")
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launchers = context.packageManager.queryIntentActivities(
            home,
            PackageManager.MATCH_DEFAULT_ONLY,
        )
        for (info in launchers) never.add(info.activityInfo.packageName)

        val fresh = Lists(passing, never, now)
        lists = fresh
        return fresh
    }
}
