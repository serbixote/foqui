package com.example.foqui

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Notices when a blocked app comes to the front and covers it with
 * [FocusShieldOverlay].
 *
 * Window-state events name the app that just came to the front. While a
 * session is running, the service also rechecks that app, so a missed
 * event cannot leave a blocked app open. The service does not read the
 * contents of the screen. Usage Access in [FocusBlockService] is the
 * fallback when this service is unbound.
 */
class FocusAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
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
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                val fromEvent = event.packageName?.toString().orEmpty()
                if (fromEvent.isNotEmpty()) {
                    // The overlay is drawn by this app, so its window-state
                    // event names Foqui. Treating that as leaving the blocked
                    // app dismissed the shield immediately.
                    if (fromEvent != packageName || !FocusShieldOverlay.isShowing) {
                        FocusBlockEngine.onForeground(this, fromEvent, this)
                    } else if (FocusBlockEngine.lastFrontPackage.isNotEmpty()) {
                        FocusBlockEngine.onForeground(
                            this,
                            FocusBlockEngine.lastFrontPackage,
                            this,
                        )
                    }
                } else {
                    foregroundPackage()?.let {
                        FocusBlockEngine.onForeground(this, it, this)
                    }
                }
            }
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> {
                if (FocusShieldOverlay.isShowing) return
                foregroundPackage()?.let { front ->
                    if (FocusBlockEngine.shouldBlock(this, front, FocusBlockStore.get(this))) {
                        FocusBlockEngine.onForeground(this, front, this)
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
        if (FocusShieldOverlay.isShowing) {
            val top = topApplicationPackage()
            if (!top.isNullOrEmpty()) {
                FocusBlockEngine.onForeground(this, top, this)
                return
            }
            if (FocusBlockEngine.lastFrontPackage.isNotEmpty()) {
                FocusBlockEngine.onForeground(this, FocusBlockEngine.lastFrontPackage, this)
            }
            return
        }
        val front = foregroundPackage()
            ?: FocusUsage.foregroundPackage(this)
            ?: FocusBlockEngine.lastFrontPackage
        if (front.isNotEmpty()) {
            FocusBlockEngine.onForeground(this, front, this)
        }
    }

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

    companion object {
        private const val WATCH_MS = 250L
        private var instance: FocusAccessibilityService? = null

        fun bound(): FocusAccessibilityService? = instance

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
