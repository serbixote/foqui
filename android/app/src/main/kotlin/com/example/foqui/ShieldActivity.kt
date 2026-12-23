package com.example.foqui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.TextView
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * The screen shown in place of an app this session is blocking.
 *
 * Being an activity, it sends the blocked app to the background, so the app
 * stops playing and cannot be used behind it. OK leaves the blocked app. Go
 * to Foqui opens this app. The block lifts itself when the session timer
 * runs out, even if Foqui is not open.
 */
class ShieldActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private var leaving = false
    private val liftBlock = Runnable {
        FocusBlockStore.get(this).clearIfExpired()
        FocusBlockGuard.sync(this)
        close()
    }
    private val dropCover = Runnable {
        // If something else is in front by now, the engine decides about the cover.
        if (isInFront) FocusShieldOverlay.dismiss()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
        setContentView(R.layout.shield_activity)
        findViewById<View>(R.id.shield_ok).setOnClickListener { goHome() }
        findViewById<View>(R.id.shield_open).setOnClickListener { openFoqui() }
        bind()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        bind()
    }

    override fun onResume() {
        super.onResume()
        if (FocusBlockStore.get(this).activePackages().isEmpty()) {
            // The session ended or was paused while this screen was away.
            FocusBlockGuard.sync(this)
            close()
            return
        }
        if (!FocusBlockEngine.isBlocking) {
            // The person had already left the blocked app when this opened.
            close()
            return
        }
        leaving = false
        isInFront = true
        FocusBlockEngine.onShieldShown()
        // The cover is drawn over this screen. It comes down once this
        // screen has had time to draw, so the blocked app never shows between.
        handler.removeCallbacks(dropCover)
        handler.postDelayed(dropCover, COVER_HANDOFF_MS)
    }

    override fun onPause() {
        // Told before the flag drops, so the engine never sees this screen
        // gone while still holding the reading that raised it.
        if (isInFront && !leaving && !isFinishing) FocusBlockEngine.onShieldHidden()
        isInFront = false
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(liftBlock)
        handler.removeCallbacks(dropCover)
        if (current === this) current = null
        super.onDestroy()
    }

    @Deprecated("The shield closes the blocked app instead of returning to it.")
    override fun onBackPressed() {
        goHome()
    }

    private fun bind() {
        val ends = FocusBlockStore.get(this).endsAtMillis()
        findViewById<TextView>(R.id.shield_message).text = ShieldCopy.message(this, ends)
        findViewById<TextView>(R.id.shield_open).text = ShieldCopy.openFoqui(this)
        handler.removeCallbacks(liftBlock)
        if (ends <= 0L) return
        handler.postDelayed(liftBlock, (ends - System.currentTimeMillis()).coerceAtLeast(0L))
    }

    private fun goHome() {
        leaving = true
        FocusBlockEngine.leave()
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(home)
        close()
    }

    private fun openFoqui() {
        leaving = true
        FocusBlockEngine.leave()
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
        close()
    }

    private fun close() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        private const val TAG = "FoquiBlock"
        private const val COVER_HANDOFF_MS = 150L

        /** True while this screen is the one in front. */
        @Volatile
        var isInFront: Boolean = false
            private set

        // Only the main thread touches this.
        private var current: ShieldActivity? = null

        /**
         * Opens the block screen over whatever is in front. [context] should
         * be the accessibility service when it is running, because the system
         * always lets that service open a screen from the background. May be
         * called from any thread.
         */
        fun show(context: Context) {
            val intent = Intent(context, ShieldActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    // Not the person leaving the app, so a video app does not
                    // shrink into a floating window and keep playing.
                    Intent.FLAG_ACTIVITY_NO_USER_ACTION,
            )
            try {
                context.startActivity(intent)
            } catch (error: RuntimeException) {
                Log.w(TAG, "Could not open the block screen", error)
            }
        }

        /** Closes the block screen if it is open. May be called from any thread. */
        fun dismiss() {
            if (Looper.myLooper() == Looper.getMainLooper()) {
                current?.close()
            } else {
                Handler(Looper.getMainLooper()).post { current?.close() }
            }
        }
    }
}

/** Same words as the iPhone shield. Shared with the accessibility overlay. */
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
