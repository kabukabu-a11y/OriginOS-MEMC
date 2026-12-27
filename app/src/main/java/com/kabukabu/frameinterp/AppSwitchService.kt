package com.kabukabu.frameinterp

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.view.accessibility.AccessibilityEvent

/** Tells FiService which app is in front, instantly and without dumpsys. */
class AppSwitchService : AccessibilityService() {
    companion object {
        @Volatile var instance: AppSwitchService? = null
        @Volatile var foreground = ""
        /** Last foreground app that is not this app itself. The test-apply
         *  button lives in our own UI, so by the time it is tapped
         *  [foreground] is always us; this remembers the game behind. */
        @Volatile var lastExternalForeground = ""
    }

    override fun onServiceConnected() { instance = this }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        val cls = e.className?.toString() ?: return
        // Only real activities count; keyboards, the shade and dialogs do not.
        val isActivity = try {
            packageManager.getActivityInfo(ComponentName(pkg, cls), 0); true
        } catch (_: Exception) { false }
        if (!isActivity || pkg == foreground) return
        foreground = pkg
        // Skip the launcher and System UI: opening this app from the home
        // screen would otherwise make the launcher the test-apply target.
        if (pkg != packageName && pkg != "com.android.systemui" && pkg !in homePackages())
            lastExternalForeground = pkg
        // Hide the FPS overlay instantly when the game leaves the front,
        // even in Shizuku detection mode (local UI only, see WatchService).
        WatchService.onForegroundChanged(pkg)
        // In Shizuku detection mode the hint must not reach FiService
        // (dumpsys polling only); the vars above still feed test-apply.
        if (Config.prefs(this).getString("detectMode", "shizuku") == "shizuku") return
        val s = WatchService.service ?: return
        Thread { try { s.setForeground(pkg) } catch (_: Exception) {} }.start()
    }

    private var homePkgs: Set<String>? = null
    private fun homePackages(): Set<String> = homePkgs ?: try {
        val i = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_HOME)
        @Suppress("DEPRECATION")
        packageManager.queryIntentActivities(i, 0).map { it.activityInfo.packageName }.toSet()
    } catch (_: Exception) { emptySet() }.also { homePkgs = it }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        foreground = ""
        super.onDestroy()
    }
}
