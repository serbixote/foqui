package com.example.foqui

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Decides when the block screen goes up and when it comes down.
 *
 * Every reading of the app in front arrives here with the time it was true,
 * from an accessibility event, the window list, or Usage Access. A reading
 * older than the one already held is dropped, so a slow source cannot undo
 * what a fast one already reported. Foqui's own screens are not readings.
 * They are known exactly from [FocusAppState] and [ShieldActivity]. While
 * the block screen is up, the app in front stays the app underneath it.
 *
 * No single source is trusted to be alive. A phone can leave the
 * accessibility service switched on and stop talking to it, so Usage Access
 * is read on every tick as well.
 *
 * Blocking follows the established pattern. A cover is drawn over the blocked
 * app at once, then [ShieldActivity] opens behind it and takes over, which
 * also pauses the blocked app. The engine checks that the activity really
 * came to the front. When it did not, the cover stays as the block screen if
 * it is known to be visible, and otherwise the blocked app is sent home.
 *
 * The engine has a thread of its own. Flutter keeps the main thread busy for
 * a second or more while Foqui opens, and a blocked app opened in that time
 * must still be caught. Every decision is made on the engine thread, and the
 * public functions may be called from any thread unless they say otherwise.
 * Only the accessibility window list is read on the main thread, because the
 * system answers it there.
 *
 * To see each decision on a phone: `adb shell setprop log.tag.FoquiBlock DEBUG`.
 */
object FocusBlockEngine {
    private const val TAG = "FoquiBlock"

    private const val TICK_MS = 250L
    private const val WINDOW_READ_MS = 1_000L
    private const val WINDOW_EVENT_READ_MS = 200L

    // The cover is already up while the activity opens, so a slow phone is
    // given time before the launch is repeated or counted as failed.
    private const val RELAUNCH_MS = 1_000L
    private const val MAX_LAUNCHES = 3
    private const val ACTIVITY_DEADLINE_MS = 2_000L
    private const val ACTIVITY_DEADLINE_AFTER_FAILURE_MS = 500L
    private const val HOME_EVERY_MS = 1_000L
    private const val LEAVE_GRACE_MS = 700L
    private const val LISTS_MS = 5_000L

    private val engine: Handler by lazy {
        val thread = HandlerThread("FoquiBlock")
        thread.start()
        Handler(thread.looper)
    }
    private val main = Handler(Looper.getMainLooper())
    private val watching = AtomicBoolean(false)

    @Volatile
    private var host: Context? = null

    /** True while a session is stored and the app in front is being followed. */
    val isWatching: Boolean
        get() = watching.get()

    // From here to the window read time, only the engine thread touches these.

    /** The app in front and when that was last known to be true. Empty when unknown. */
    private var front = ""
    private var frontAt = 0L

    /** The app the block screen is up for. Empty when nothing is being blocked. */
    @Volatile
    private var blocking = ""

    /**
     * True while the engine holds that a blocked app is in front. A block
     * screen that opens while this is false arrived too late and closes.
     */
    val isBlocking: Boolean
        get() = blocking.isNotEmpty()

    /** When [ShieldActivity] last came to the front, on the wall clock. */
    private var shieldShownAt = 0L
    private var launches = 0
    private var firstLaunchAt = 0L
    private var lastLaunchAt = 0L
    private var activityFailed = false
    private var lastHomeAt = 0L
    private var graceUntil = 0L
    private var lastWindowAskAt = 0L

    /** Only the main thread touches this. */
    private var lastWindowReadAt = 0L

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
                askForWindows()
                evaluate(context)
            }
            engine.postDelayed(this, TICK_MS)
        }
    }

    private val readWindowsOnMain = Runnable {
        val context = host
        if (context != null && isWatching) readWindows(context, WINDOW_READ_MS)
    }

    /** Follows the app in front for the stored session. Safe to call again. */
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
                "watching accessibility=${FocusAccessibilityService.bound() != null}" +
                    " usage=${FocusBlockPermissions.hasUsageAccess(app)}" +
                    " overlay=${FocusBlockPermissions.hasOverlay(app)}",
            )
            engine.removeCallbacks(tick)
            tick.run()
        }
    }

    fun stop() {
        if (!watching.compareAndSet(true, false)) return
        Log.i(TAG, "stopped")
        engine.post {
            // A start that came right after this stop keeps its tick.
            if (isWatching) return@post
            engine.removeCallbacks(tick)
            front = ""
            frontAt = 0L
            endBlock()
            lift()
        }
    }

    /**
     * A window of [packageName] came to the front at [at]. Called on the main
     * thread by the accessibility service.
     *
     * [certain] is false when the window list could not confirm the event
     * came from an app window, which is the case for a window that is covered.
     */
    fun onWindow(context: Context, packageName: String, at: Long, certain: Boolean) {
        // The block cover is a window of Foqui too. See FocusAppState.
        if (!isWatching || packageName == context.packageName) return
        val app = context.applicationContext
        if (!certain) {
            if (packageName in lists(app).passing) return
            // A blocked app can report a window after it has left the screen.
            if (blocks(app, packageName) && windowsSayOtherwise(packageName)) return
        }
        engine.post {
            note(packageName, at, "event")
            evaluate(app)
        }
    }

    /**
     * The set of windows on screen changed, which can happen without an app
     * event. Called on the main thread by the accessibility service.
     */
    fun onWindowsChanged(context: Context) {
        if (isWatching) readWindows(context.applicationContext, WINDOW_EVENT_READ_MS)
    }

    /** Foqui itself, or its app picker, came to the front. */
    fun onOwnScreen(context: Context) {
        if (!isWatching) return
        val app = context.applicationContext
        // The cover is never left over Foqui, however busy the engine is.
        FocusShieldOverlay.dismiss()
        engine.post { evaluate(app) }
    }

    /** [ShieldActivity] is in front, so launching it works on this phone. */
    fun onShieldShown() {
        val at = System.currentTimeMillis()
        engine.post {
            shieldShownAt = at
            launches = 0
            activityFailed = false
            debug { "block screen in front" }
            host?.let { evaluate(it) }
        }
    }

    /**
     * [ShieldActivity] is leaving the front without a tap on its buttons,
     * for example through the home gesture. The reading that raised it is
     * spent, so it cannot raise the block screen again over whatever comes
     * next. The next reading decides.
     */
    fun onShieldHidden() {
        engine.post {
            // A launch since it was last shown means it is already being brought back.
            if (launches > 0) return@post
            if (front == blocking && frontAt <= shieldShownAt) front = ""
        }
    }

    /**
     * The person dismissed the block screen and is on the way out of the app.
     * Readings from before the tap say nothing about where they went.
     */
    fun leave() {
        val until = SystemClock.uptimeMillis() + LEAVE_GRACE_MS
        val at = System.currentTimeMillis()
        FocusShieldOverlay.dismiss()
        engine.post {
            graceUntil = until
            front = ""
            frontAt = at
            endBlock()
            // The engine may have asked for the cover again before this ran.
            FocusShieldOverlay.dismiss()
        }
    }

    fun goHome(context: Context) {
        val service = FocusAccessibilityService.bound()
        if (service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) == true) return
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
            // No session, or the session is paused.
            endBlock()
            lift()
            return
        }
        when {
            FocusAppState.inFront -> {
                endBlock()
                FocusShieldOverlay.dismiss()
            }
            front.isEmpty() || front == context.packageName -> Unit
            front in blocked && front !in lists(context).neverBlocked -> {
                // The block screen takes the cover down itself once it has drawn.
                if (!ShieldActivity.isInFront) block(context, front)
            }
            ShieldActivity.isInFront -> {
                // The person left the blocked app before the block screen
                // arrived, so it opened over an app that is not blocked.
                if (frontAt < shieldShownAt) {
                    debug { "block screen opened over $front, closing it" }
                    endBlock()
                    lift()
                }
            }
            else -> {
                endBlock()
                FocusShieldOverlay.dismiss()
            }
        }
    }

    private fun block(context: Context, target: String) {
        val now = SystemClock.uptimeMillis()
        if (now < graceUntil) return
        if (blocking != target) {
            blocking = target
            launches = 0
            debug { "blocking $target" }
        }
        val service = FocusAccessibilityService.bound()
        FocusShieldOverlay.show(context, service)

        if (launches == 0) firstLaunchAt = now
        if (launches == 0 || (launches < MAX_LAUNCHES && now - lastLaunchAt >= RELAUNCH_MS)) {
            launches++
            lastLaunchAt = now
            ShieldActivity.show(service ?: context)
            return
        }

        val deadline = if (activityFailed) {
            ACTIVITY_DEADLINE_AFTER_FAILURE_MS
        } else {
            ACTIVITY_DEADLINE_MS
        }
        if (now - firstLaunchAt < deadline) return
        val covered = FocusShieldOverlay.isConfirmed
        if (!activityFailed) {
            activityFailed = true
            Log.w(
                TAG,
                "The block screen did not open as an activity." +
                    " cover=$covered accessibility=${service != null}",
            )
        }
        // A cover that took the window focus is on screen and blocks on its own.
        if (covered) return
        if (now - lastHomeAt < HOME_EVERY_MS) return
        lastHomeAt = now
        Log.w(TAG, "No block screen is visible. Leaving the blocked app.")
        FocusShieldOverlay.dismiss()
        goHome(context)
    }

    private fun endBlock() {
        blocking = ""
        launches = 0
    }

    private fun lift() {
        FocusShieldOverlay.dismiss()
        ShieldActivity.dismiss()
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

    private fun askForWindows() {
        val now = SystemClock.uptimeMillis()
        if (now - lastWindowAskAt < WINDOW_READ_MS) return
        lastWindowAskAt = now
        main.removeCallbacks(readWindowsOnMain)
        main.post(readWindowsOnMain)
    }

    /**
     * Looks for a blocked app in the window list, on the main thread. This
     * only ever adds a block. Taking one down is left to events and Usage
     * Access, which name the app that replaced it.
     */
    private fun readWindows(context: Context, every: Long) {
        val service = FocusAccessibilityService.bound() ?: return
        if (FocusShieldOverlay.isShowing || ShieldActivity.isInFront || FocusAppState.inFront) {
            return
        }
        val now = SystemClock.uptimeMillis()
        if (now - lastWindowReadAt < every) return
        lastWindowReadAt = now
        val top = service.topAppPackage() ?: return
        if (!blocks(context, top)) return
        val at = System.currentTimeMillis()
        engine.post {
            note(top, at, "windows")
            evaluate(context)
        }
    }

    private fun windowsSayOtherwise(packageName: String): Boolean {
        val top = FocusAccessibilityService.bound()?.topAppPackage() ?: return false
        return top != packageName
    }

    private fun blocks(context: Context, packageName: String): Boolean {
        if (packageName == context.packageName) return false
        if (packageName in lists(context).neverBlocked) return false
        return packageName in FocusBlockStore.get(context).activePackages()
    }

    private fun isScreenOn(context: Context): Boolean {
        val power = context.getSystemService(PowerManager::class.java) ?: return true
        return power.isInteractive
    }

    private inline fun debug(message: () -> String) {
        if (Log.isLoggable(TAG, Log.DEBUG)) Log.d(TAG, message())
    }

    /**
     * [passing] are system surfaces that appear over an app without replacing
     * it. [neverBlocked] are apps a block list can never cover, so the phone
     * stays usable.
     */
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
