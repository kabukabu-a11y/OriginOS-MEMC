package com.kabukabu.frameinterp

import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class FiTileService : TileService() {
    companion object { @Volatile var subtitle = "" }

    override fun onStartListening() { refresh() }

    private fun refresh() {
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
        if (!WatchService.shizukuReady()) { openApp(); return }
        val action = if (WatchService.running) WatchService.ACTION_STOP else WatchService.ACTION_START
        if (!WatchService.send(this, action)) { openApp(); return }
        WatchService.running = action == WatchService.ACTION_START
        refresh()
    }
}
