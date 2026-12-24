package com.example.foqui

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
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * The full-screen lock screen drawn over a blocked app.
 *
 * Android has no Screen Time shield. The established blocker pattern is a
 * [WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY] that covers the
 * distracting app until the person leaves it. This overlay is that screen:
 * it takes focus, receives taps, and stays up until Home or Foqui is confirmed.
 */
object FocusShieldOverlay {
    private const val TAG = "FoquiBlock"

    private val main = Handler(Looper.getMainLooper())
    private val apply = Runnable { applyRequest() }

    /** True while the lock screen should be on screen. */
    @Volatile
    private var wanted = false

    @Volatile
    private var appContext: Context? = null

    /** True while the lock screen is attached. */
    @Volatile
    var isShowing: Boolean = false
        private set

    // Only the main thread touches the window.
    private var view: View? = null
    private var manager: WindowManager? = null

    /** Covers the screen as soon as the main thread is free. */
    fun show(context: Context) {
        appContext = context.applicationContext
        wanted = true
        runOnMain()
    }

    /** Takes the lock screen down. */
    fun dismiss() {
        if (!wanted && !isShowing) return
        wanted = false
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

    private fun applyRequest() {
        if (!wanted) {
            remove()
            return
        }
        if (view != null) {
            refreshCopy()
            return
        }
        val context = appContext ?: return
        if (!FocusBlockPermissions.hasOverlay(context)) {
            Log.w(TAG, "Display over other apps is off. The lock screen cannot be drawn.")
            return
        }
        add(context)
    }

    private fun remove() {
        val shield = view
        view = null
        isShowing = false
        if (shield != null) {
            try {
                manager?.removeView(shield)
            } catch (_: RuntimeException) {
                // Already detached.
            }
        }
        manager = null
    }

    private fun add(context: Context) {
        val windowManager = context.getSystemService(WindowManager::class.java) ?: return
        val shield = inflateShield(context) ?: return
        bindShield(context, shield)
        try {
            windowManager.addView(shield, overlayParams())
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not add the lock screen", error)
            return
        }
        view = shield
        manager = windowManager
        isShowing = true
        shield.requestFocus()
        Log.i(TAG, "lock screen shown")
    }

    private fun inflateShield(context: Context): View? {
        val themed = ContextThemeWrapper(context, R.style.ShieldTheme)
        return try {
            LayoutInflater.from(themed).inflate(R.layout.shield_activity, null)
        } catch (error: RuntimeException) {
            Log.e(TAG, "Could not inflate the lock screen", error)
            null
        }
    }

    private fun bindShield(context: Context, shield: View) {
        refreshCopy(shield, context)
        shield.findViewById<View>(R.id.shield_ok).setOnClickListener { goHome(context) }
        shield.findViewById<View>(R.id.shield_open).setOnClickListener { openFoqui(context) }
        shield.isClickable = true
        shield.isFocusable = true
        shield.isFocusableInTouchMode = true
        shield.setOnKeyListener { _, keyCode, event ->
            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                goHome(context)
                true
            } else {
                false
            }
        }
    }

    private fun refreshCopy() {
        val shield = view ?: return
        val context = appContext ?: return
        refreshCopy(shield, context)
    }

    private fun refreshCopy(shield: View, context: Context) {
        shield.findViewById<TextView>(R.id.shield_message).text =
            ShieldCopy.message(context, FocusBlockStore.get(context).endsAtMillis())
        shield.findViewById<TextView>(R.id.shield_open).text = ShieldCopy.openFoqui(context)
    }

    private fun overlayParams(): WindowManager.LayoutParams {
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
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
        FocusBlockEngine.leaveToHome(context)
    }

    private fun openFoqui(context: Context) {
        FocusBlockEngine.leaveToFoqui(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        try {
            context.startActivity(intent)
        } catch (error: RuntimeException) {
            Log.w(TAG, "Could not open Foqui from the lock screen", error)
        }
    }
}

/** Same words as the iPhone shield. */
internal object ShieldCopy {
    fun message(context: Context, endsAtMillis: Long): String {
        val whenText = if (endsAtMillis > System.currentTimeMillis()) {
            context.getString(R.string.shield_timed, clock(endsAtMillis))
        } else {
            context.getString(R.string.shield_until_finish)
        }
        return "${context.getString(R.string.shield_blocking)} $whenText"
    }

    fun openFoqui(context: Context): String {
        return context.getString(R.string.shield_open)
    }

    private fun clock(endsAtMillis: Long): String {
        val format = DateFormat.getTimeInstance(DateFormat.SHORT, Locale.getDefault())
        return format.format(Date(endsAtMillis))
    }
}
