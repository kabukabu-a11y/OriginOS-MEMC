package com.kabukabu.frameinterp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * External Intent API for Tasker / MacroDroid etc.
 *
 * Send a broadcast with one of these actions:
 *   com.kabukabu.frameinterp.action.START
 *   com.kabukabu.frameinterp.action.STOP
 *   com.kabukabu.frameinterp.action.PAUSE_ONCE
 *   com.kabukabu.frameinterp.action.CYCLE_MODE
 *   com.kabukabu.frameinterp.action.REMEASURE_AUTO
 *   com.kabukabu.frameinterp.action.TOGGLE_SR
 *   com.kabukabu.frameinterp.action.TOGGLE_HZ
 *   com.kabukabu.frameinterp.action.RESET
 *
 * The sender must hold the permission
 * com.kabukabu.frameinterp.permission.CONTROL (normal protection level;
 * declare it with <uses-permission> in the sending app), so random apps
 * cannot stop or reset interpolation. They only start/stop interpolation
 * with the settings already configured in the app; no settings can be
 * changed through this API.
 *
 * Starting from the background can still be refused by Android 12+; when
 * START fails that way a notification says so instead of failing silently.
 * Actions sent while already running are delivered to the live service.
 */
class ApiReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = when (intent.action) {
            "com.kabukabu.frameinterp.action.START" -> WatchService.ACTION_START
            "com.kabukabu.frameinterp.action.STOP" -> WatchService.ACTION_STOP
            "com.kabukabu.frameinterp.action.PAUSE_ONCE" -> WatchService.ACTION_PAUSE_ONCE
            "com.kabukabu.frameinterp.action.CYCLE_MODE" -> WatchService.ACTION_CYCLE
            "com.kabukabu.frameinterp.action.REMEASURE_AUTO" -> WatchService.ACTION_REMEASURE
            "com.kabukabu.frameinterp.action.TOGGLE_SR" -> WatchService.ACTION_TOGGLE_SR
            "com.kabukabu.frameinterp.action.TOGGLE_HZ" -> WatchService.ACTION_TOGGLE_HZ
            "com.kabukabu.frameinterp.action.RESET" -> WatchService.ACTION_RESET
            else -> return
        }
        if (!WatchService.send(context, action) && action == WatchService.ACTION_START) {
            notifyStartFailed(context)
        }
    }

    private fun notifyStartFailed(c: Context) {
        try {
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(
                NotificationChannel("fi", "OriginOS-MEMC", NotificationManager.IMPORTANCE_LOW))
            val n = Notification.Builder(c, "fi")
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("OriginOS-MEMC")
                .setContentText(tr("バックグラウンドから開始できなかった。アプリを開いて開始して",
                    "Could not start from the background. Open the app to start"))
                .setContentIntent(PendingIntent.getActivity(c, 31,
                    Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
                .setAutoCancel(true)
                .build()
            nm.notify(5, n)
        } catch (_: Exception) {}
    }
}
