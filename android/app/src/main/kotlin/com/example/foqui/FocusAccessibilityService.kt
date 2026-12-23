package com.example.foqui

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Tells [FocusBlockEngine] which app came to the front, the moment it does.
 *
 * A window-state event names the app whose window just opened. The window
 * list says whether that window belongs to an app, so a keyboard, the
 * notification shade, or another app's floating bubble is not mistaken for
 * the app in front. The service does not read the contents of the screen,
 * and it ignores every event while no session is running.
 */
class FocusAccessibilityService : AccessibilityService() {
    // The engine asks for the service from its own thread.
    @Volatile
    private var connected = false

    @Volatile
    private var connectionCheckedAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        markConnected()
        FocusBlockGuard.sync(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        markConnected()
        if (!FocusBlockEngine.isWatching) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> onWindowState(event)
            AccessibilityEvent.TYPE_WINDOWS_CHANGED -> FocusBlockEngine.onWindowsChanged(this)
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        release()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        release()
        super.onDestroy()
    }

    /**
     * The app the person is looking at, from the window list. Null when the
     * list cannot say, which includes the time the block cover is up. Call
     * it on the main thread.
     */
    fun topAppPackage(): String? {
        val all = interactiveWindows() ?: return null
        var top: AccessibilityWindowInfo? = null
        for (window in all) {
            if (!isAppWindow(window)) continue
            if (window.isFocused) {
                top = window
                break
            }
            if (top == null || window.layer > top.layer) top = window
        }
        return packageOf(top ?: return null)
    }

    private fun onWindowState(event: AccessibilityEvent) {
        val name = event.packageName?.toString()
        if (name.isNullOrEmpty() || name == packageName) return
        val window = interactiveWindows()?.firstOrNull { it.id == event.windowId }
        if (window != null && !isAppWindow(window)) return
        FocusBlockEngine.onWindow(this, name, wallTime(event), certain = window != null)
    }

    private fun interactiveWindows(): List<AccessibilityWindowInfo>? {
        return try {
            windows
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun isAppWindow(window: AccessibilityWindowInfo): Boolean {
        if (window.type != AccessibilityWindowInfo.TYPE_APPLICATION) return false
        // A blocked app left playing in a small floating window is not in front.
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || !window.isInPictureInPictureMode
    }

    private fun packageOf(window: AccessibilityWindowInfo): String? {
        val root = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // Only the root is needed. Do not fetch the views under it.
                window.getRoot(AccessibilityNodeInfo.FLAG_PREFETCH_ANCESTORS)
            } else {
                window.root
            }
        } catch (_: RuntimeException) {
            null
        }
        val name = root?.packageName?.toString()
        return if (name.isNullOrEmpty()) null else name
    }

    /** Event times count from boot. Readings are compared on the wall clock. */
    private fun wallTime(event: AccessibilityEvent): Long {
        val now = System.currentTimeMillis()
        if (event.eventTime <= 0L) return now
        val age = SystemClock.uptimeMillis() - event.eventTime
        return if (age in 0L..MAX_EVENT_AGE_MS) now - age else now
    }

    private fun markConnected() {
        if (!connected) Log.i(TAG, "accessibility service connected")
        connected = true
        connectionCheckedAt = SystemClock.uptimeMillis()
    }

    /**
     * Whether the system is still talking to this service.
     *
     * After the app's process is killed and restarted, Android can keep the
     * service bound and listed as on while it sends no events and refuses its
     * windows. Nothing calls [onUnbind] when that happens. The service
     * description is only readable over a live connection, so it tells.
     */
    private fun isConnected(): Boolean {
        val now = SystemClock.uptimeMillis()
        if (now - connectionCheckedAt < CONNECTION_CHECK_MS) return connected
        connectionCheckedAt = now
        val alive = try {
            serviceInfo != null
        } catch (_: RuntimeException) {
            false
        }
        if (connected && !alive) {
            Log.w(TAG, "Accessibility is on but the system stopped talking to it. Using Usage Access.")
        }
        connected = alive
        return alive
    }

    private fun release() {
        if (instance !== this) return
        instance = null
        // An accessibility overlay goes away with the service. The engine
        // draws the cover again on its next reading if it is still needed.
        FocusShieldOverlay.dismiss()
    }

    companion object {
        private const val TAG = "FoquiBlock"
        private const val MAX_EVENT_AGE_MS = 10_000L
        private const val CONNECTION_CHECK_MS = 1_000L
        @Volatile
        private var instance: FocusAccessibilityService? = null

        /**
         * The service, when the system has bound it and is still talking to
         * it. May be called from any thread.
         */
        fun bound(): FocusAccessibilityService? = instance?.takeIf { it.isConnected() }
    }
}
