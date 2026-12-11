package com.kabukabu.frameinterp

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku

class FiTileService : TileService() {
    companion object { var active = false }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = IFiService.Stub.asInterface(binder)
            val prefs = getSharedPreferences("fi", MODE_PRIVATE)
            val raw = prefs.getString("entries", "[]") ?: "[]"
            val src = JSONArray(raw)
            val arr = JSONArray()
            for (i in 0 until src.length()) {
                val o = src.getJSONObject(i)
                arr.put(JSONObject().put("pkg", o.getString("pkg")).put("src", o.getInt("src")).put("dst", o.getInt("dst")))
            }
            try {
                s.configure(JSONObject().put("games", arr)
                    .put("hzLock", prefs.getBoolean("hzLock", true))
                    .put("sr", prefs.getBoolean("sr", false))
                    .put("hot", prefs.getInt("hot", 450)).toString())
            } catch (_: Exception) {}
        }
        override fun onServiceDisconnected(name: ComponentName?) {}
    }

    override fun onStartListening() {
        qsTile?.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        qsTile?.updateTile()
    }

    override fun onClick() {
        if (!Shizuku.pingBinder() || Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            val i = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivityAndCollapse(i)
            return
        }
        val args = Shizuku.UserServiceArgs(ComponentName(packageName, FiService::class.java.name))
            .daemon(false).processNameSuffix("fi").debuggable(false).version(1)
        if (active) {
            try { Shizuku.unbindUserService(args, conn, true) } catch (_: Exception) {}
            Rms.release()
            active = false
        } else {
            Shizuku.bindUserService(args, conn)
            active = true
        }
        qsTile?.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        qsTile?.updateTile()
    }
}
