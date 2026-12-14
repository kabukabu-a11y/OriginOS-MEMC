package com.kabukabu.frameinterp

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class FiTileService : TileService() {
    companion object { @Volatile var subtitle = "" }
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var pendingStop: Runnable? = null

    override fun onStartListening() { refresh() }

    private fun refresh() {
        Config.applyLang(this)
        val t = qsTile ?: return
        t.state = if (WatchService.running) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) t.subtitle = if (WatchService.running) subtitle else tr("停止中", "Off")
        t.updateTile()
    }

    override fun onClick() {
        val openApp = {
            val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(android.app.PendingIntent.getActivity(this, 0, i,
                    android.app.PendingIntent.FLAG_IMMUTABLE))
            } else {
                @Suppress("DEPRECATION") startActivityAndCollapse(i)
            }
        }
        if (!WatchService.rootMode(this) && !WatchService.shizukuReady()) { openApp(); return }
        if (!WatchService.running) {
            if (!WatchService.send(this, WatchService.ACTION_START)) { openApp(); return }
            WatchService.running = true; refresh(); return
        }
        // Running: single tap stops (after a short wait), double tap cycles mode.
        val pending = pendingStop
        if (pending != null) {
            handler.removeCallbacks(pending); pendingStop = null
            WatchService.send(this, WatchService.ACTION_CYCLE)
            return
        }
        val r = Runnable {
            pendingStop = null
            if (!WatchService.send(this, WatchService.ACTION_STOP)) { openApp(); return@Runnable }
            WatchService.running = false; refresh()
        }
        pendingStop = r
        handler.postDelayed(r, 700)
    }
}
