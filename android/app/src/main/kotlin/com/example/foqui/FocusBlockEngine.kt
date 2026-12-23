package com.example.foqui

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings

/**
 * Decides whether the app in front should be covered.
 *
 * Accessibility reports the change first. The session service also asks
 * Usage Access, which is how AppBlock keeps blocking after the OEM pauses
 * the accessibility service.
 */
object FocusBlockEngine {
    @Volatile
    private var lastLaunchAt = 0L

    @Volatile
    var lastFrontPackage: String = ""
        private set

    fun onForeground(
        context: Context,
        packageName: String,
        accessibility: AccessibilityService?,
    ) {
        val app = context.applicationContext
        val store = FocusBlockStore.get(app)
        if (store.clearIfExpired()) {
            FocusBlockGuard.sync(app)
            return
        }
        if (store.activePackages().isEmpty()) {
            ShieldActivity.dismiss()
            return
        }
        if (packageName.isNotEmpty()) lastFrontPackage = packageName
        if (shouldBlock(app, packageName, store)) {
            maybeShield(app, packageName, accessibility)
        } else if (packageName == app.packageName) {
            if (FocusShieldOverlay.isShowing && FocusAppState.mainResumed) {
                lastFrontPackage = app.packageName
                FocusShieldOverlay.dismiss()
            }
        } else if (FocusShieldOverlay.isShowing && !isTransientSystem(app, packageName)) {
            FocusShieldOverlay.dismiss()
        }
    }

    fun recheckFromUsage(context: Context) {
        val front = FocusUsage.foregroundPackage(context) ?: lastFrontPackage
        if (front.isEmpty()) return
        // Overlay windows belong to Foqui. While the shield is up and Foqui's
        // activity is not resumed, a Foqui reading is the overlay itself.
        if (FocusShieldOverlay.isShowing &&
            front == context.packageName &&
            !FocusAppState.mainResumed
        ) {
            if (lastFrontPackage.isNotEmpty()) {
                onForeground(context, lastFrontPackage, FocusAccessibilityService.bound())
            }
            return
        }
        onForeground(context, front, FocusAccessibilityService.bound())
    }

    fun shouldBlock(context: Context, packageName: String, store: FocusBlockStore): Boolean {
        if (packageName.isEmpty() || packageName == context.packageName) return false
        if (packageName in allowedPackages(context)) return false
        return packageName in store.activePackages()
    }

    private fun maybeShield(
        context: Context,
        packageName: String,
        accessibility: AccessibilityService?,
    ) {
        if (AppPickerActivity.isOpen) return
        if (ShieldActivity.isShowing || FocusShieldOverlay.isShowing) return
        if (SystemClock.uptimeMillis() < ShieldActivity.suppressUntil) return

        val store = FocusBlockStore.get(context)
        if (store.clearIfExpired()) {
            FocusBlockGuard.sync(context)
            return
        }
        if (!shouldBlock(context, packageName, store)) return

        val now = SystemClock.uptimeMillis()
        if (now - lastLaunchAt < 200L) return
        lastLaunchAt = now

        if (FocusShieldOverlay.show(context, accessibility)) return

        // Starting ShieldActivity from the background is refused while
        // another app is in front. Leave the blocked app instead.
        if (accessibility?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) == true) {
            return
        }
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        try {
            context.startActivity(home)
        } catch (_: RuntimeException) {
            // The next usage tick tries again.
        }
    }

    private fun isTransientSystem(context: Context, packageName: String): Boolean {
        if (packageName.isEmpty()) return true
        if (packageName == "android" || packageName == "com.android.systemui") return true
        if (packageName == "com.android.permissioncontroller") return true
        if (packageName == "com.google.android.permissioncontroller") return true
        val ime = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD,
        )
        val imePackage = ime?.substringBefore('/')
        return !imePackage.isNullOrEmpty() && packageName == imePackage
    }

    private var allowedCache: Set<String> = emptySet()
    private var allowedAt = 0L

    private fun allowedPackages(context: Context): Set<String> {
        val now = SystemClock.uptimeMillis()
        if (allowedCache.isNotEmpty() && now - allowedAt < 5_000L) return allowedCache
        val allowed = mutableSetOf(
            "android",
            "com.android.systemui",
            "com.android.settings",
            "com.android.permissioncontroller",
            "com.google.android.permissioncontroller",
            "com.android.intentresolver",
        )
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val homes = context.packageManager.queryIntentActivities(
            home,
            PackageManager.MATCH_DEFAULT_ONLY,
        )
        for (info in homes) {
            allowed.add(info.activityInfo.packageName)
        }
        val ime = Settings.Secure.getString(
            context.contentResolver,
            Settings.Secure.DEFAULT_INPUT_METHOD,
        )
        val imePackage = ime?.substringBefore('/')
        if (!imePackage.isNullOrEmpty()) allowed.add(imePackage)
        allowedCache = allowed
        allowedAt = now
        return allowed
    }
}
