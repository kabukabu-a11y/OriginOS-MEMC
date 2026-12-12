package com.kabukabu.frameinterp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Presence makes the app appear in vivo's auto-start list; on boot, if
 *  auto-start is enabled in settings, bring the app up so Shizuku binding
 *  and the interpolation service can resume. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences("fi", Context.MODE_PRIVATE)
        if (!prefs.getBoolean("autoStart", false)) return
        val launch = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { context.startActivity(launch) } catch (_: Exception) {}
    }
}
