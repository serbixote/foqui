package com.example.foqui

import android.app.Activity
import android.app.AlarmManager
import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import androidx.core.content.ContextCompat

/**
 * Permissions AppBlock asks for on Android to block apps.
 *
 * Usage Access sees the app in front. Display over other apps draws the lock
 * screen. Xiaomi, Redmi, and POCO also need background pop-ups and Autostart,
 * or HyperOS swallows that lock screen. Accessibility is not required.
 */
object FocusBlockPermissions {
    fun canBlock(context: Context): Boolean {
        if (!hasOverlay(context) || !hasUsageAccess(context)) return false
        if (!hasNotifications(context) || !hasExactAlarms(context)) return false
        if (!ignoringBatteryOptimizations(context)) return false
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

    fun hasNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                android.Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return true
        return manager.areNotificationsEnabled()
    }

    fun hasExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return true
        return alarms.canScheduleExactAlarms()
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
     * True only when the hidden AppOp is actually allowed. Null when this
     * phone is not Xiaomi, or the AppOp cannot be read.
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
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            null
        }
    }

    fun snapshot(context: Context): Map<String, Any?> {
        return mapOf(
            "overlay" to hasOverlay(context),
            "usage" to hasUsageAccess(context),
            "notifications" to hasNotifications(context),
            "exactAlarm" to hasExactAlarms(context),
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

    fun openStep(activity: Activity?, context: Context, step: String): Boolean {
        val app = context.applicationContext
        val intent = when (step) {
            "usage" -> usageIntent()
            "overlay" -> overlayIntent(app)
            "notifications" -> notificationIntent(app)
            "exactAlarm" -> exactAlarmIntent(app)
            "battery" -> batteryIntent(app)
            "xiaomiPopup" -> xiaomiPermissionIntent(app)
            "xiaomiAutostart" -> return openXiaomiAutostart(activity, app)
            else -> return false
        }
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
        if (!hasUsageAccess(context)) return usageIntent()
        if (!hasOverlay(context)) return overlayIntent(context)
        if (!hasNotifications(context)) return notificationIntent(context)
        if (isXiaomi() && xiaomiPopupGranted(context) != true) {
            return xiaomiPermissionIntent(context)
        }
        if (!ignoringBatteryOptimizations(context)) return batteryIntent(context)
        if (!hasExactAlarms(context)) return exactAlarmIntent(context)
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

    private fun notificationIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
        } else {
            appDetailsIntent(context)
        }
    }

    private fun exactAlarmIntent(context: Context): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
            }
        } else {
            appDetailsIntent(context)
        }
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
