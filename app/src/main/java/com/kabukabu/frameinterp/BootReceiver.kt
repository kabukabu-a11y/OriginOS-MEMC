package com.kabukabu.frameinterp

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Presence makes the app appear in vivo's auto-start list. On boot /
 *  unlock / app update, if auto-start is enabled (or it was running),
 *  start the watcher (it connects once Shizuku is up) and arm the
 *  watchdog alarm as a backstop. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            // Before unlock, credential-encrypted prefs are unavailable:
            // just arm the watchdog; it re-checks after unlock.
            Intent.ACTION_LOCKED_BOOT_COMPLETED -> {
                Watchdog.schedule(context)
                return
            }
            // No USER_PRESENT here: it is not on the implicit-broadcast
            // exemption list, so a manifest receiver never gets it.
            // (WatchService registers it dynamically, which does work.)
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_USER_UNLOCKED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            "android.intent.action.QUICKBOOT_POWERON" -> Unit
            else -> return
        }
        Config.applyLang(context)
        val p = Config.prefs(context)
        val want = (p.getBoolean("autoStart", false) ||
            p.getBoolean("desiredRunning", false)) &&
            !p.getBoolean("manualStop", false)
        if (!want) return
        Watchdog.schedule(context)
        if (!WatchService.send(context, WatchService.ACTION_BOOT)) {
            val launch = Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try { context.startActivity(launch) } catch (_: Exception) {}
        }
    }
}
