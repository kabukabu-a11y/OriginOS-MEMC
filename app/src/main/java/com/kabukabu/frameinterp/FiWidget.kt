package com.kabukabu.frameinterp

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Home-screen widget: current state plus start/stop, off-once and
 *  mode-switch buttons. Buttons go straight to WatchService. */
class FiWidget : AppWidgetProvider() {
    override fun onUpdate(c: Context, mgr: AppWidgetManager, ids: IntArray) {
        for (id in ids) mgr.updateAppWidget(id, views(c))
    }

    companion object {
        @Volatile var lastText = ""

        fun views(c: Context): RemoteViews {
            Config.applyLang(c)
            val rv = RemoteViews(c.packageName, R.layout.widget_fi)
            rv.setTextViewText(R.id.widget_status, statusText(c))
            // getForegroundService: a plain getService start is refused while
            // the app is in the background (stopped), so Start did nothing.
            // WatchService calls startForeground first in onStartCommand.
            fun act(action: String, code: Int): PendingIntent = PendingIntent.getForegroundService(
                c, code, Intent(c, WatchService::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            rv.setOnClickPendingIntent(R.id.widget_start, act(WatchService.ACTION_START, 41))
            rv.setOnClickPendingIntent(R.id.widget_stop, act(WatchService.ACTION_STOP, 42))
            rv.setOnClickPendingIntent(R.id.widget_pause, act(WatchService.ACTION_PAUSE_ONCE, 43))
            rv.setOnClickPendingIntent(R.id.widget_cycle, act(WatchService.ACTION_CYCLE, 44))
            rv.setTextViewText(R.id.widget_start, tr("開始", "Start"))
            rv.setTextViewText(R.id.widget_stop, tr("停止", "Stop"))
            rv.setTextViewText(R.id.widget_pause, tr("今回だけオフ", "Off once"))
            rv.setTextViewText(R.id.widget_cycle, tr("モード切替", "Mode"))
            return rv
        }

        fun statusText(c: Context): String {
            val o = WatchService.status
            return when {
                !WatchService.running -> tr("停止中", "Stopped")
                o == null -> tr("接続中…", "Connecting…")
                o.optString("pauseReason") == "battery" -> tr("電池条件で停止中", "Paused (battery)")
                o.optString("pauseReason") == "hotGuard" -> tr("高温停止（再開しない）", "Hot stop (no resume)")
                o.optBoolean("paused") -> tr("高温停止中", "Paused (hot)")
                o.optBoolean("autoPending") -> tr("自動: 計測中", "Auto: measuring")
                o.optInt("pid") != 0 && o.optInt("src") > 0 ->
                    "${o.optInt("src")}→${o.optInt("dst")}fps  ${o.optInt("battery") / 10}℃"
                else -> tr("待機中", "Waiting")
            }
        }

        /** Called from WatchService when the visible state changes. */
        fun refresh(c: Context) {
            val text = statusText(c) + "|" + WatchService.running
            if (text == lastText) return
            lastText = text
            try {
                val mgr = AppWidgetManager.getInstance(c)
                val ids = mgr.getAppWidgetIds(ComponentName(c, FiWidget::class.java))
                for (id in ids) mgr.updateAppWidget(id, views(c))
            } catch (_: Exception) {}
        }
    }
}
