package com.kabukabu.frameinterp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Presence makes the app appear in vivo's auto-start list; on boot, if
 *  auto-start is enabled, start the watcher (it connects once Shizuku is up). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED &&
            intent.action != "android.intent.action.QUICKBOOT_POWERON") return
        if (!Config.prefs(context).getBoolean("autoStart", false)) return
        if (!WatchService.send(context, WatchService.ACTION_BOOT)) {
            val launch = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { context.startActivity(launch) } catch (_: Exception) {}
        }
    }
}
