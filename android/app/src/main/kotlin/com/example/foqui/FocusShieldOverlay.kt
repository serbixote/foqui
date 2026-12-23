package com.example.foqui

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/**
 * The block screen drawn over a blocked app.
 *
 * AppBlock and Stay Focused cover the blocked app with Display over other
 * apps. An accessibility overlay is the fallback when that permission is
 * missing. Starting [ShieldActivity] from the background is refused while
 * another app is in front.
 */
object FocusShieldOverlay {
    private const val TAG = "FoquiShield"

    @Volatile
    var isShowing: Boolean = false
        private set

    private var view: View? = null
    private var manager: WindowManager? = null
    private var host: Context? = null
    private var accessibility: AccessibilityService? = null

    /** Covers the screen. Returns false when the overlay could not be added. */
    fun show(context: Context, service: AccessibilityService?): Boolean {
        if (isShowing && view?.isAttachedToWindow == true) return true
        if (isShowing) dismiss()

        host = context.applicationContext
        accessibility = service

        // Established blockers draw with Display over other apps. Xiaomi
        // also needs that permission, plus background pop-ups, or HyperOS
        // swallows the window and the blocked app stays usable.
        if (FocusBlockPermissions.hasOverlay(context)) {
            if (addFrom(context, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)) {
                return true
            }
        }
        if (service != null &&
            addFrom(service, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
        ) {
            return true
        }
        return false
    }

    fun dismiss() {
        val shield = view
        view = null
        isShowing = false
        if (shield != null) {
            try {
                manager?.removeView(shield)
            } catch (_: RuntimeException) {
                // Already detached, e.g. the service was destroyed first.
            }
        }
        manager = null
        host = null
        accessibility = null
    }

    private fun addFrom(context: Context, type: Int): Boolean {
        val windowManager = context.getSystemService(WindowManager::class.java) ?: return false
        val shield = inflateShield(context) ?: return false
        bindShield(context, shield)
        if (!addShield(windowManager, shield, overlayParams(type))) return false
        remember(windowManager, shield)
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
        shield.findViewById<TextView>(R.id.shield_message).text =
            ShieldCopy.message(context, FocusBlockStore.get(context).endsAtMillis())
        shield.findViewById<TextView>(R.id.shield_open).text = ShieldCopy.openFoqui(context)
        shield.findViewById<View>(R.id.shield_ok).setOnClickListener { goHome() }
        shield.findViewById<View>(R.id.shield_open).setOnClickListener { openFoqui() }
        shield.isFocusableInTouchMode = true
        shield.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                goHome()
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setFitInsetsTypes(0)
            }
        }
    }

    private fun addShield(
        windowManager: WindowManager,
        shield: View,
        params: WindowManager.LayoutParams,
    ): Boolean {
        return try {
            windowManager.addView(shield, params)
            true
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not add the block overlay type=${params.type}", error)
            false
        }
    }

    private fun remember(windowManager: WindowManager, shield: View) {
        view = shield
        manager = windowManager
        isShowing = true
        shield.requestFocus()
    }

    private fun goHome() {
        ShieldActivity.suppressBriefly()
        dismiss()
        val service = accessibility
        if (service?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) == true) {
            return
        }
        val context = host ?: return
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            context.startActivity(home)
        } catch (_: RuntimeException) {
            // The overlay is gone; the watcher rechecks on its own.
        }
    }

    private fun openFoqui() {
        ShieldActivity.suppressBriefly()
        dismiss()
        val context = host ?: return
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        try {
            context.startActivity(intent)
        } catch (_: RuntimeException) {
            // A tap on the overlay is a user action, so this normally opens.
        }
    }
}
