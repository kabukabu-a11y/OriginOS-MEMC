package com.kabukabu.frameinterp

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.view.accessibility.AccessibilityEvent

/** Tells FiService which app is in front, instantly and without dumpsys. */
class AppSwitchService : AccessibilityService() {
    companion object {
        @Volatile var instance: AppSwitchService? = null
        @Volatile var foreground = ""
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
        val s = WatchService.service ?: return
        Thread { try { s.setForeground(pkg) } catch (_: Exception) {} }.start()
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        instance = null
        foreground = ""
        super.onDestroy()
    }
}
