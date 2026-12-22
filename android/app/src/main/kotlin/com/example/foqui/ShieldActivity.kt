package com.example.foqui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.TextView
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/**
 * The screen shown over an app this session is blocking.
 *
 * OK leaves the blocked app. Go to Foqui opens this app. The block lifts
 * itself when the session timer runs out, even if Foqui is not open.
 */
class ShieldActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val liftBlock = Runnable {
        FocusBlockStore.get(this).clearIfExpired()
        FocusBlockGuard.sync(this)
        finish()
        overridePendingTransition(0, 0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (FocusBlockStore.get(this).clearIfExpired()) {
            FocusBlockGuard.sync(this)
            finish()
            return
        }
        setContentView(R.layout.shield_activity)
        findViewById<TextView>(R.id.shield_message).text =
            ShieldCopy.message(this, FocusBlockStore.get(this).endsAtMillis())
        findViewById<TextView>(R.id.shield_open).text = ShieldCopy.openFoqui(this)
        findViewById<View>(R.id.shield_ok).setOnClickListener { goHome() }
        findViewById<View>(R.id.shield_open).setOnClickListener { openFoqui() }
        scheduleLift()
    }

    override fun onResume() {
        super.onResume()
        current = this
        isShowing = true
    }

    override fun onPause() {
        if (current == this) isShowing = false
        super.onPause()
        // No recheck here: a pause also fires for the notification shade,
        // recents, and leaving through the buttons below, and rechecking
        // instantly re-shielded from whatever window was underneath. The
        // accessibility watcher rechecks on its own when a blocked app
        // really comes back to the front.
    }

    override fun onDestroy() {
        handler.removeCallbacks(liftBlock)
        if (current == this) {
            current = null
            isShowing = false
        }
        super.onDestroy()
    }

    @Deprecated("The shield closes the blocked app instead of returning to it.")
    override fun onBackPressed() {
        goHome()
    }

    private fun scheduleLift() {
        val ends = FocusBlockStore.get(this).endsAtMillis()
        if (ends <= 0L) return
        val delay = ends - System.currentTimeMillis()
        if (delay <= 0L) {
            liftBlock.run()
            return
        }
        handler.postDelayed(liftBlock, delay)
    }

    private fun goHome() {
        suppressBriefly()
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(home)
        finish()
        overridePendingTransition(0, 0)
    }

    private fun openFoqui() {
        suppressBriefly()
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
        finish()
        overridePendingTransition(0, 0)
    }

    companion object {
        @Volatile
        var isShowing: Boolean = false

        @Volatile
        var suppressUntil: Long = 0L

        private var current: ShieldActivity? = null

        fun show(context: Context) {
            val intent = Intent(context, ShieldActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION,
                )
            }
            try {
                context.startActivity(intent)
            } catch (_: RuntimeException) {
                isShowing = false
            }
        }

        fun dismiss() {
            FocusShieldOverlay.dismiss()
            current?.runOnUiThread {
                current?.finish()
                current?.overridePendingTransition(0, 0)
            }
            isShowing = false
        }

        fun suppressBriefly() {
            suppressUntil = SystemClock.uptimeMillis() + 700L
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
