package com.kabukabu.frameinterp
import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
class AppSwitchService : AccessibilityService() {
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
