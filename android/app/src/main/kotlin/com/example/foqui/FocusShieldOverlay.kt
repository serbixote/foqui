package com.example.foqui

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/**
 * The block screen drawn over a blocked app by the accessibility service.
 *
 * Starting [ShieldActivity] from the background is refused while another
 * app is in front, and refused silently: TikTok stayed usable, and the
 * shield only landed once Foqui itself came to the front. An overlay
 * added by this service covers the blocked app without that launch.
 */
object FocusShieldOverlay {
    private const val TAG = "FoquiShield"

    @Volatile
    var isShowing: Boolean = false
        private set

    private var view: View? = null
    private var manager: WindowManager? = null

    /** Covers the screen. Returns false when the overlay could not be added. */
    fun show(service: AccessibilityService): Boolean {
        if (isShowing && view?.isAttachedToWindow == true) return true
        if (isShowing) dismiss()

        val windowManager = service.getSystemService(WindowManager::class.java) ?: return false
        val shield = inflateShield(service) ?: return false
        bindShield(service, shield)

        if (addShield(windowManager, shield, overlayParams(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY))) {
            remember(windowManager, shield)
            return true
        }
        // Some phones refuse the accessibility overlay unless this app can
        // also draw over other apps. Use that window type when the user
        // has already granted it, still without starting an activity.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.canDrawOverlays(service)) {
            val fallback = inflateShield(service) ?: return false
            bindShield(service, fallback)
            if (addShield(windowManager, fallback, overlayParams(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY))) {
                remember(windowManager, fallback)
                return true
            }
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
    }

    private fun inflateShield(service: AccessibilityService): View? {
        val themed = ContextThemeWrapper(service, R.style.ShieldTheme)
        return try {
            LayoutInflater.from(themed).inflate(R.layout.shield_activity, null)
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not inflate the block screen", error)
            null
        }
    }

    private fun bindShield(service: AccessibilityService, shield: View) {
        shield.findViewById<TextView>(R.id.shield_message).text =
            ShieldCopy.message(service, FocusBlockStore.get(service).endsAtMillis())
        shield.findViewById<TextView>(R.id.shield_open).text = ShieldCopy.openFoqui(service)
        shield.findViewById<View>(R.id.shield_ok).setOnClickListener { goHome(service) }
        shield.findViewById<View>(R.id.shield_open).setOnClickListener { openFoqui(service) }
        shield.isFocusableInTouchMode = true
        shield.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                goHome(service)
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

    private fun goHome(service: AccessibilityService) {
        ShieldActivity.suppressBriefly()
        dismiss()
        if (!service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)) {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            try {
                service.startActivity(home)
            } catch (_: RuntimeException) {
                // The overlay is gone; the watcher rechecks on its own.
            }
        }
    }

    private fun openFoqui(service: AccessibilityService) {
        ShieldActivity.suppressBriefly()
        dismiss()
        val intent = Intent(service, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        try {
            service.startActivity(intent)
        } catch (_: RuntimeException) {
            // A tap on the overlay is a user action, so this normally opens.
        }
    }
}
