package com.kabukabu.frameinterp

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock

/**
 * Alarm backstop: vivo may kill the watcher despite every exemption.
 * While the user wants it running (auto-start on or it was running and
 * not manually stopped), an inexact alarm checks every ~15 minutes and
 * restarts it. If Android refuses the background start, one quiet
 * notification (at most every 6 hours) asks the user to open the app.
 */
object Watchdog {
    private const val REQUEST = 41
    private const val INTERVAL_MS = 15 * 60 * 1000L

    fun wanted(c: Context): Boolean {
        val p = Config.prefs(c)
        return (p.getBoolean("autoStart", false) ||
            p.getBoolean("desiredRunning", false)) &&
            !p.getBoolean("manualStop", false)
    }

    fun schedule(c: Context) {
        try {
            val am = c.getSystemService(AlarmManager::class.java) ?: return
            val at = SystemClock.elapsedRealtime() + INTERVAL_MS
            // SCHEDULE_EXACT_ALARM is declared, so use it when granted
            // (API 31+ it is not automatic); otherwise inexact is fine
            // for a 15-minute backstop.
            if (android.os.Build.VERSION.SDK_INT >= 31 && am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(c))
            } else {
                am.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pending(c))
            }
        } catch (_: Exception) {}
    }

    fun cancel(c: Context) {
        try {
            c.getSystemService(AlarmManager::class.java)?.cancel(pending(c))
        } catch (_: Exception) {}
    }

    private fun pending(c: Context): PendingIntent = PendingIntent.getBroadcast(
        c, REQUEST, Intent(c, WatchdogReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
}

class WatchdogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Config.applyLang(context)
        if (!Watchdog.wanted(context)) return
        Watchdog.schedule(context)
        if (WatchService.running) return
        // Only restart when the connection can actually come up; with
        // Shizuku down the disconnect notification already covers it.
        if (!WatchService.rootMode(context) && !WatchService.shizukuReady()) return
        if (WatchService.send(context, WatchService.ACTION_BOOT)) return
        val p = Config.prefs(context)
        val now = System.currentTimeMillis()
        if (now - p.getLong("watchdogNotifiedAt", 0) < 6 * 60 * 60 * 1000L) return
        p.edit().putLong("watchdogNotifiedAt", now).apply()
        try {
            val nm = context.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel(
                "fi", "OriginOS-MEMC", NotificationManager.IMPORTANCE_LOW))
            val n = Notification.Builder(context, "fi")
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(tr("OriginOS-MEMCが停止している", "OriginOS-MEMC has stopped"))
                .setContentText(tr("開くと再開する。自動起動と電池最適化の除外も確認してね",
                    "Open it to resume. Also check auto-start and battery optimization exemption"))
                .setContentIntent(PendingIntent.getActivity(context, 42,
                    Intent(context, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true).build()
            nm.notify(8, n)
        } catch (_: Exception) {}
    }
}
