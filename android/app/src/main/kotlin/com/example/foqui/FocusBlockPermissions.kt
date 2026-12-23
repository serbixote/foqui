package com.example.foqui

import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings

/**
 * Permissions established Android blockers ask for.
 *
 * AppBlock, Stay Focused, and similar apps detect the foreground app with
 * Usage Access, cover it with Display over other apps, and use Accessibility
 * for a faster reading. Xiaomi, Redmi, and POCO also need Autostart and
 * background pop-ups, or HyperOS swallows the block screen.
 */
object FocusBlockPermissions {
    fun canBlock(context: Context): Boolean {
        if (!hasOverlay(context) || !hasUsageAccess(context)) return false
        if (!FocusBlockStore.isServiceEnabled(context)) return false
        if (isXiaomi() && xiaomiPopupGranted(context) == false) return false
        return true
    }

    fun hasOverlay(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
    }

    fun hasUsageAccess(context: Context): Boolean {
        val ops = context.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ops.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun ignoringBatteryOptimizations(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val power = context.getSystemService(PowerManager::class.java) ?: return true
        return power.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun isXiaomi(): Boolean {
        val maker = Build.MANUFACTURER.lowercase()
        val brand = Build.BRAND.lowercase()
        return maker in XIAOMI || brand in XIAOMI
    }

    /**
     * Xiaomi's "Display pop-up windows while running in the background".
     * Null when this phone is not Xiaomi, or the hidden AppOp cannot be read.
     */
    fun xiaomiPopupGranted(context: Context): Boolean? {
        if (!isXiaomi()) return null
        return try {
            val ops = context.getSystemService(AppOpsManager::class.java) ?: return null
            val method = AppOpsManager::class.java.getMethod(
                "checkOpNoThrow",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                String::class.java,
            )
            val mode = method.invoke(
                ops,
                OP_BACKGROUND_START_ACTIVITY,
                Process.myUid(),
                context.packageName,
            ) as Int
            // MODE_DEFAULT is common on HyperOS even when the toggle is on.
            mode != AppOpsManager.MODE_IGNORED && mode != AppOpsManager.MODE_ERRORED
        } catch (_: Exception) {
            null
        }
    }

    fun snapshot(context: Context): Map<String, Any?> {
        return mapOf(
            "overlay" to hasOverlay(context),
            "usage" to hasUsageAccess(context),
            "accessibility" to FocusBlockStore.isServiceEnabled(context),
            "battery" to ignoringBatteryOptimizations(context),
            "xiaomi" to isXiaomi(),
            "xiaomiPopup" to xiaomiPopupGranted(context),
        )
    }

    /** Opens the next missing setup screen. Returns false when nothing is left. */
    fun openNext(activity: Activity?, context: Context): Boolean {
        val app = context.applicationContext
        val intent = nextIntent(app) ?: return false
        return start(activity, app, intent)
    }

    fun openBatterySettings(activity: Activity?, context: Context): Boolean {
        val app = context.applicationContext
        return start(activity, app, batteryIntent(app))
    }

    fun openXiaomiAutostart(activity: Activity?, context: Context): Boolean {
        val app = context.applicationContext
        for (intent in xiaomiAutostartIntents()) {
            if (start(activity, app, intent)) return true
        }
        return start(activity, app, appDetailsIntent(app))
    }

    private fun nextIntent(context: Context): Intent? {
        if (!hasOverlay(context)) return overlayIntent(context)
        if (!hasUsageAccess(context)) return usageIntent()
        if (!FocusBlockStore.isServiceEnabled(context)) {
            return Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        }
        if (isXiaomi() && xiaomiPopupGranted(context) == false) {
            return xiaomiPermissionIntent(context)
        }
        if (!ignoringBatteryOptimizations(context)) return batteryIntent(context)
        return null
    }

    private fun overlayIntent(context: Context): Intent {
        return Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}"),
        )
    }

    private fun usageIntent(): Intent {
        return Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
    }

    private fun batteryIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            appDetailsIntent(context)
        }
    }

    private fun xiaomiPermissionIntent(context: Context): Intent {
        return Intent("miui.intent.action.APP_PERM_EDITOR").apply {
            setClassName(
                "com.miui.securitycenter",
                "com.miui.permcenter.permissions.PermissionsEditorActivity",
            )
            putExtra("extra_pkgname", context.packageName)
        }
    }

    private fun xiaomiAutostartIntents(): List<Intent> {
        return listOf(
            Intent().setClassName(
                "com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity",
            ),
            Intent().setClassName(
                "com.miui.securitycenter",
                "com.miui.powercenter.PowerSettings",
            ),
        )
    }

    private fun appDetailsIntent(context: Context): Intent {
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
    }

    private fun start(activity: Activity?, context: Context, intent: Intent): Boolean {
        return try {
            if (activity != null && !activity.isFinishing) {
                activity.startActivity(intent)
            } else {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            }
            true
        } catch (_: RuntimeException) {
            try {
                val fallback = appDetailsIntent(context).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(fallback)
                true
            } catch (_: RuntimeException) {
                false
            }
        }
    }

    private val XIAOMI = setOf("xiaomi", "redmi", "poco", "blackshark")
    private const val OP_BACKGROUND_START_ACTIVITY = 10021
}
