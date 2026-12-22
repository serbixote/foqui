package com.example.foqui

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Notices when a blocked app comes to the front and covers it with [ShieldActivity].
 *
 * Window events supply the package name. While a session is running, the
 * service also rechecks the app in front, so a missed event cannot leave a
 * blocked app open. The service does not read the contents of the screen.
 */
class FocusAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastLaunchAt = 0L
    private var allowedCache: Set<String> = emptySet()
    private var allowedAt = 0L
    private val watchTick = object : Runnable {
        override fun run() {
            recheckNow()
            if (watching) handler.postDelayed(this, WATCH_MS)
        }
    }
    private var watching = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        FocusBlockGuard.sync(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            // A window-state change names the window that just came to the
            // front, so its package can be shielded right away, with no
            // window lookup on the hot path.
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ->
                event.packageName?.toString()?.let { maybeShield(it) }
            // A windows change names whichever window changed, which is
            // often an app sitting in the background. Only the focused
            // window says what is actually in front, so check that alone.
            // Shielding the event package here covered the launcher with
            // the shield at random moments during a session.
            AccessibilityEvent.TYPE_WINDOWS_CHANGED ->
                foregroundPackage()?.let { maybeShield(it) }
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        stopWatching()
        FocusShieldOverlay.dismiss()
        if (instance == this) instance = null
        super.onDestroy()
    }

    private fun startWatching() {
        if (watching) {
            recheckNow()
            return
        }
        watching = true
        handler.removeCallbacks(watchTick)
        handler.post(watchTick)
    }

    private fun stopWatching() {
        watching = false
        handler.removeCallbacks(watchTick)
    }

    private fun recheckNow() {
        val store = FocusBlockStore.get(this)
        if (!store.hasActiveSession()) {
            FocusBlockGuard.sync(this)
            return
        }
        if (store.activePackages().isEmpty()) {
            ShieldActivity.dismiss()
            return
        }
        val front = foregroundPackage() ?: return
        if (shouldBlock(front, store)) {
            maybeShield(front)
        } else if (FocusShieldOverlay.isShowing && front != packageName) {
            // The user left the blocked app underneath the overlay, e.g.
            // with a home gesture. Nothing is blocked here, so uncover it.
            FocusShieldOverlay.dismiss()
        }
    }

    private fun maybeShield(packageName: String) {
        if (AppPickerActivity.isOpen) return
        if (ShieldActivity.isShowing || FocusShieldOverlay.isShowing) return
        if (SystemClock.uptimeMillis() < ShieldActivity.suppressUntil) return

        val store = FocusBlockStore.get(this)
        if (store.clearIfExpired()) {
            FocusBlockGuard.sync(this)
            return
        }
        if (!shouldBlock(packageName, store)) return

        val now = SystemClock.uptimeMillis()
        if (now - lastLaunchAt < 200L) return
        lastLaunchAt = now
        // Cover the app with an overlay drawn by this service. Starting
        // ShieldActivity from here is a background activity launch, which
        // Android silently drops while another app is in front; the shield
        // then only appeared once Foqui itself came to the front. The
        // activity remains as a fallback for devices that refuse overlays.
        if (!FocusShieldOverlay.show(this)) {
            ShieldActivity.show(this)
        }
    }

    private fun shouldBlock(packageName: String, store: FocusBlockStore): Boolean {
        if (packageName.isEmpty() || packageName == this.packageName) return false
        if (packageName in allowedPackages()) return false
        return packageName in store.activePackages()
    }

    /**
     * The package of the focused app window, or null when none is focused.
     *
     * Guessing from an active-but-unfocused window or the last active root
     * names apps sitting behind the launcher or the shield itself, which
     * put the shield up when no blocked app was open. During transitions
     * nothing is focused; the next event or poll tick answers instead.
     */
    private fun foregroundPackage(): String? {
        val windows = windows
        if (!windows.isNullOrEmpty()) {
            val focused = windows.firstOrNull {
                it.isFocused && it.type == AccessibilityWindowInfo.TYPE_APPLICATION
            } ?: return null
            val packageName = focused.root?.packageName?.toString()
            if (!packageName.isNullOrEmpty()) return packageName
            return null
        }
        return rootInActiveWindow?.packageName?.toString()
    }

    private fun allowedPackages(): Set<String> {
        val now = SystemClock.uptimeMillis()
        if (allowedCache.isNotEmpty() && now - allowedAt < 5_000L) return allowedCache
        val allowed = mutableSetOf(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.intentresolver",
        )
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val homes = packageManager.queryIntentActivities(home, PackageManager.MATCH_DEFAULT_ONLY)
        for (info in homes) {
            allowed.add(info.activityInfo.packageName)
        }
        val ime = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val imePackage = ime?.substringBefore('/')
        if (!imePackage.isNullOrEmpty()) allowed.add(imePackage)
        allowedCache = allowed
        allowedAt = now
        return allowed
    }

    companion object {
        private const val WATCH_MS = 250L
        private var instance: FocusAccessibilityService? = null

        /**
         * Starts the poll when the service is bound, and rechecks at once
         * when it is already running. Safe to call on a timer: a session
         * started before the system finished binding this service still
         * picks up its watcher on the next call instead of never blocking.
         */
        fun watch() {
            instance?.startWatching()
        }

        fun idle() {
            instance?.stopWatching()
        }

        fun recheck() {
            instance?.recheckNow()
        }
    }
}
