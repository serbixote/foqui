package com.example.foqui

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView

/**
 * The block screen drawn over a blocked app by the accessibility service.
 *
 * This used to be [ShieldActivity], but Android refuses to start an
 * activity from the background while another app is in front, and refuses
 * silently: TikTok stayed usable, and the shield only landed once Foqui
 * itself came to the front and granted the launch exemption. An
 * accessibility overlay needs no activity launch and no extra permission,
 * so it covers the blocked app the moment it is detected.
 */
object FocusShieldOverlay {
    @Volatile
    var isShowing: Boolean = false
        private set

    private var view: View? = null
    private var manager: WindowManager? = null

    /** Covers the screen. Returns false when the overlay could not be added. */
    fun show(service: AccessibilityService): Boolean {
        if (isShowing) return true
        val windowManager =
            service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
        val shield = try {
            LayoutInflater.from(service).inflate(R.layout.shield_activity, null)
        } catch (_: RuntimeException) {
            return false
        }
        shield.findViewById<TextView>(R.id.shield_message).text =
            ShieldCopy.message(service, FocusBlockStore.get(service).endsAtMillis())
        shield.findViewById<TextView>(R.id.shield_open).text = ShieldCopy.openFoqui(service)
        shield.findViewById<View>(R.id.shield_ok).setOnClickListener { goHome(service) }
        shield.findViewById<View>(R.id.shield_open).setOnClickListener { openFoqui(service) }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.OPAQUE,
        )
        return try {
            windowManager.addView(shield, params)
            view = shield
            manager = windowManager
            isShowing = true
            true
        } catch (_: RuntimeException) {
            false
        }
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
