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
 * Notices when a blocked app comes to the front and covers it with
 * [FocusShieldOverlay].
 *
 * Window-state events name the app that just came to the front. While a
 * session is running, the service also rechecks that app, so a missed
 * event cannot leave a blocked app open. The service does not read the
 * contents of the screen.
 */
class FocusAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var lastLaunchAt = 0L
    private var lastFrontPackage = ""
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
            // front, so its package can be shielded right away.
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val fromEvent = event.packageName?.toString().orEmpty()
                if (fromEvent.isNotEmpty()) {
                    // The overlay is drawn by this app, so its window-state
                    // event names Foqui. Treating that as leaving Chrome
                    // dismissed the shield immediately, then the poll put
                    // it back, and the blocked app stayed usable.
                    if (fromEvent != packageName || !FocusShieldOverlay.isShowing) {
                        lastFrontPackage = fromEvent
                    }
                    onForeground(fromEvent)
                } else {
                    foregroundPackage()?.let {
                        lastFrontPackage = it
                        onForeground(it)
                    }
                }
            }
            // A windows change names whichever window changed, which is
            // often an app sitting in the background. While the overlay is
            // up, leave it alone: the windows underneath are no longer a
            // reliable reading of what the user is looking at.
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                if (FocusShieldOverlay.isShowing) return
                foregroundPackage()?.let { front ->
                    if (shouldBlock(front, FocusBlockStore.get(this))) {
                        lastFrontPackage = front
                        onForeground(front)
                    }
                }
            }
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
        // The overlay holds focus, so the focused window is Foqui even
        // while Chrome or TikTok is still the app underneath. The top
        // application window is the app the user actually opened.
        if (FocusShieldOverlay.isShowing) {
            val top = topApplicationPackage()
            if (!top.isNullOrEmpty()) {
                lastFrontPackage = top
                onForeground(top)
                return
            }
            if (lastFrontPackage.isNotEmpty()) onForeground(lastFrontPackage)
            return
        }
        val front = foregroundPackage() ?: lastFrontPackage
        if (front.isNotEmpty()) {
            lastFrontPackage = front
            onForeground(front)
        }
    }

    private fun onForeground(packageName: String) {
        val store = FocusBlockStore.get(this)
        if (store.clearIfExpired()) {
            FocusBlockGuard.sync(this)
            return
        }
        if (store.activePackages().isEmpty()) {
            ShieldActivity.dismiss()
            return
        }
        if (shouldBlock(packageName, store)) {
            maybeShield(packageName)
        } else if (packageName == this.packageName) {
            // Opening Foqui itself should uncover the app. The overlay
            // window also belongs to Foqui, so only dismiss when Foqui's
            // own activity is the app underneath the shield.
            if (FocusShieldOverlay.isShowing && foquiActivityInFront()) {
                lastFrontPackage = this.packageName
                FocusShieldOverlay.dismiss()
            }
        } else if (FocusShieldOverlay.isShowing && !isTransientSystem(packageName)) {
            // Home or another unblocked app came to the front.
            // Keyboard and System UI windows should not uncover TikTok.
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

        if (FocusShieldOverlay.show(this)) return

        // Starting ShieldActivity from here is a background activity
        // launch. Android drops it while TikTok is in front, then shows
        // the shield later on top of Foqui. If the overlay cannot be
        // added, leave the blocked app instead of launching that activity.
        performGlobalAction(GLOBAL_ACTION_HOME)
    }

    private fun shouldBlock(packageName: String, store: FocusBlockStore): Boolean {
        if (packageName.isEmpty() || packageName == this.packageName) return false
        if (packageName in allowedPackages()) return false
        return packageName in store.activePackages()
    }

    private fun isTransientSystem(packageName: String): Boolean {
        if (packageName.isEmpty()) return true
        if (packageName == "android" || packageName == "com.android.systemui") return true
        if (packageName == "com.android.permissioncontroller") return true
        if (packageName == "com.google.android.permissioncontroller") return true
        val ime = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        val imePackage = ime?.substringBefore('/')
        return !imePackage.isNullOrEmpty() && packageName == imePackage
    }

    /**
     * The package of the focused app window, or null when none is focused.
     *
     * Guessing from an active-but-unfocused window names apps sitting
     * behind the launcher, which put the shield up when no blocked app
     * was open.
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

    /**
     * The app window under the overlay, or the focused app when no overlay
     * is up. Overlay and system windows are ignored: they sit above the
     * app and would otherwise hide which app the user opened.
     */
    private fun topApplicationPackage(): String? {
        val windows = windows ?: return null
        var top: AccessibilityWindowInfo? = null
        for (window in windows) {
            if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
            if (top == null || window.layer > top.layer) top = window
        }
        val packageName = top?.root?.packageName?.toString()
        if (!packageName.isNullOrEmpty()) return packageName
        return null
    }

    /** True when Foqui's own activity is on screen, not just the overlay. */
    private fun foquiActivityInFront(): Boolean {
        return topApplicationPackage() == this.packageName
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
