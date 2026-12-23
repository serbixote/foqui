package com.example.foqui

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/**
 * The cover drawn over a blocked app the moment it is noticed.
 *
 * It looks the same as [ShieldActivity], which opens behind it and takes
 * over. Drawing a window is immediate, while opening an activity takes a few
 * frames in which the blocked app would show. On a phone that refuses the
 * activity, the cover stays up and is the block screen.
 *
 * An accessibility overlay is used when the service is running. It needs no
 * other permission and phone makers do not hide it. Display over other apps
 * is the fallback for when the service has been stopped.
 */
object FocusShieldOverlay {
    private const val TAG = "FoquiBlock"

    private class Request(val app: Context, val service: AccessibilityService?)

    private val main = Handler(Looper.getMainLooper())
    private val apply = Runnable { applyRequest() }

    /** What was last asked for. Null when no cover is wanted. */
    @Volatile
    private var request: Request? = null

    /** True while the cover is on screen. */
    @Volatile
    var isShowing: Boolean = false
        private set

    /**
     * True once the cover has taken the window focus. Adding a window does
     * not fail when the phone hides it, but a hidden window is never focused.
     */
    @Volatile
    var isConfirmed: Boolean = false
        private set

    // Only the main thread touches the window.
    private var view: View? = null
    private var manager: WindowManager? = null

    /**
     * Covers the screen as soon as the main thread is free. May be called
     * from any thread, and again while the cover is wanted.
     */
    fun show(context: Context, service: AccessibilityService?) {
        val held = request
        if (held != null && held.service === service && isShowing) return
        request = Request(context.applicationContext, service)
        runOnMain()
    }

    /** Takes the cover down. May be called from any thread. */
    fun dismiss() {
        if (request == null && !isShowing) return
        request = null
        runOnMain()
    }

    private fun runOnMain() {
        if (Looper.myLooper() == main.looper) {
            applyRequest()
        } else {
            main.removeCallbacks(apply)
            main.post(apply)
        }
    }

    /** Makes the window match the last request, whatever order they came in. */
    private fun applyRequest() {
        val wanted = request
        if (wanted == null) {
            remove()
            return
        }
        if (view != null) return
        val service = wanted.service
        if (service != null &&
            addFrom(service, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        ) {
            return
        }
        if (FocusBlockPermissions.hasOverlay(wanted.app)) {
            addFrom(wanted.app, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        }
    }

    private fun remove() {
        val shield = view
        view = null
        isShowing = false
        isConfirmed = false
        if (shield != null) {
            try {
                manager?.removeView(shield)
            } catch (_: RuntimeException) {
                // Already detached, e.g. the service was destroyed first.
            }
        }
        manager = null
    }

    private fun addFrom(context: Context, type: Int): Boolean {
        val windowManager = context.getSystemService(WindowManager::class.java) ?: return false
        val shield = inflateShield(context) ?: return false
        bindShield(context, shield)
        try {
            windowManager.addView(shield, overlayParams(type))
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not add the block cover type=$type", error)
            return false
        }
        view = shield
        manager = windowManager
        isShowing = true
        isConfirmed = false
        shield.viewTreeObserver.addOnWindowFocusChangeListener { focused ->
            if (focused && view === shield) isConfirmed = true
        }
        shield.requestFocus()
        return true
    }

    private fun inflateShield(context: Context): View? {
        val themed = ContextThemeWrapper(context, R.style.ShieldTheme)
        return try {
            LayoutInflater.from(themed).inflate(R.layout.shield_activity, null)
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not inflate the block screen", error)
            null
        }
    }

    private fun bindShield(context: Context, shield: View) {
        val app = context.applicationContext
        shield.findViewById<TextView>(R.id.shield_message).text =
            ShieldCopy.message(context, FocusBlockStore.get(context).endsAtMillis())
        shield.findViewById<TextView>(R.id.shield_open).text = ShieldCopy.openFoqui(context)
        shield.findViewById<View>(R.id.shield_ok).setOnClickListener { goHome(app) }
        shield.findViewById<View>(R.id.shield_open).setOnClickListener { openFoqui(context) }
        shield.isFocusableInTouchMode = true
        shield.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                goHome(app)
                true
            } else {
                false
            }
        }
    }

    private fun overlayParams(type: Int): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            windowAnimations = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setFitInsetsTypes(0)
            }
        }
    }

    private fun goHome(context: Context) {
        FocusBlockEngine.leave()
        FocusBlockEngine.goHome(context)
    }

    /** [context] is the one the cover was added from, which may open activities. */
    private fun openFoqui(context: Context) {
        FocusBlockEngine.leave()
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        try {
            context.startActivity(intent)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not open Foqui from the block cover", error)
        }
    }
}
