package com.kabukabu.frameinterp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView
import org.json.JSONObject
import rikka.shizuku.Shizuku

/**
 * Owns the Shizuku connection and everything that must keep working after the
 * app screen is closed: status polling, FPS overlay, pill, notifications, tile.
 */
class WatchService : Service() {

    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val ACTION_PUSH = "push"
        const val ACTION_RESET = "reset"

        @Volatile var service: IFiService? = null
        @Volatile var running = false
        @Volatile var status: JSONObject? = null
        @Volatile var message = ""
        @Volatile var diagVisible = false

        fun args(pkg: String): Shizuku.UserServiceArgs =
            Shizuku.UserServiceArgs(ComponentName(pkg, FiService::class.java.name))
                .daemon(false).processNameSuffix("fi").debuggable(false).version(3)

        fun shizukuReady(): Boolean = try {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) { false }

        /** Returns false when Android refused to start the service from the background. */
        fun send(c: Context, action: String): Boolean = try {
            c.startForegroundService(Intent(c, WatchService::class.java).setAction(action)); true
        } catch (_: Throwable) {
            try { c.startService(Intent(c, WatchService::class.java).setAction(action)); true }
            catch (_: Throwable) { false }
        }

        /** Push the current settings straight away if connected. */
        fun push(c: Context) {
            val s = service ?: return
            val cfg = Config.build(c)
            Thread { try { s.configure(cfg) } catch (_: Exception) {} }.start()
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastNotifiedPid = 0
    private var lastMeasure: Boolean? = null
    private var lastFgHintClear = false
    private var overlayView: TextView? = null
    private var pillView: TextView? = null
    private var lastTile = ""

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = IFiService.Stub.asInterface(binder)
            service = s
            lastMeasure = null
            Thread { try { s.configure(Config.build(this@WatchService)) } catch (_: Exception) {} }.start()
            message = tr("稼働中", "Running")
            updateTile()
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            updateTile()
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        handler.post(poll)
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        startForeground(2, buildNotification(tr("OriginOS-MEMC 待機中", "OriginOS-MEMC idle"), null))
        when (i?.action) {
            ACTION_START -> start()
            ACTION_STOP -> stop()
            ACTION_PUSH -> push(this)
            ACTION_RESET -> reset()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        removeOverlay()
        pillHide.run()
        super.onDestroy()
    }

    private fun start() {
        if (!Shizuku.pingBinder()) { message = tr("Shizukuが起動していない", "Shizuku is not running"); return }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            message = tr("Shizukuの許可が必要", "Shizuku permission needed"); return
        }
        if (running && service != null) return
        try { Shizuku.bindUserService(args(packageName), conn) } catch (e: Throwable) {
            message = tr("接続に失敗: ", "Connect failed: ") + e.message; return
        }
        running = true
        Config.prefs(this).edit().putBoolean("running", true).apply()
        message = tr("接続中…", "Connecting…")
        updateTile()
    }

    private fun stop() {
        val s = service
        Thread {
            try { s?.destroy() } catch (_: Exception) {}
        }.start()
        try { Shizuku.unbindUserService(args(packageName), conn, true) } catch (_: Exception) {}
        service = null
        running = false
        status = null
        Config.prefs(this).edit().putBoolean("running", false).apply()
        message = tr("停止中", "Stopped")
        removeOverlay()
        updateTile()
    }

    private fun reset() {
        Config.prefs(this).edit().putInt("manualHz", 0).apply()
        val s = service
        Thread {
            try { s?.reset() } catch (_: Exception) {}
            Rms.release()
            // Keep the app list, but resend it after the reset.
            handler.postDelayed({ push(this) }, 1500)
        }.start()
        message = tr("全部解除した", "Everything reset")
    }

    // ---- polling ----
    private val poll = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, 2000)
        }
    }

    private fun tick() {
        val p = Config.prefs(this)
        if (service == null && !running && p.getBoolean("autoStart", false) && shizukuReady()) start()
        val s = service
        if (s == null) { status = null; updateOverlay(null); updateTile(); return }

        val overlayOn = p.getBoolean("overlay", false)
        val measure = diagVisible || (overlayOn && (p.getBoolean("showFps", true) ||
                p.getBoolean("showCpuTemp", true) || p.getBoolean("showGpuTemp", true)))
        val fg = AppSwitchService.foreground
        Thread {
            try {
                if (measure != lastMeasure) { s.setMeasure(measure); lastMeasure = measure }
                if (AppSwitchService.instance == null) {
                    if (!lastFgHintClear) { s.setForeground(""); lastFgHintClear = true }
                } else {
                    lastFgHintClear = false
                    if (fg.isNotEmpty()) s.setForeground(fg)
                }
                val o = JSONObject(s.status())
                handler.post { onStatus(o) }
            } catch (_: Exception) {}
        }.start()
    }

    private fun onStatus(o: JSONObject) {
        status = o
        val p = Config.prefs(this)
        val pid = o.optInt("pid")
        val src = o.optInt("src"); val dst = o.optInt("dst")
        if (pid != 0 && src > 0 && pid != lastNotifiedPid) {
            lastNotifiedPid = pid
            val g = o.optString("game")
            val label = Config.load(this).firstOrNull { it.pkg == g }?.label ?: g
            notifyFi(label, src, dst)
            showPill("$src→$dst", tr("フレーム補間", "Frame interpolation"))
        }
        if (pid == 0) lastNotifiedPid = 0
        updateOverlay(o)
        updateTile()
        if (p.getBoolean("running", false) != running) p.edit().putBoolean("running", running).apply()
    }

    // ---- notifications ----
    private fun channel() {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("fi", "OriginOS-MEMC", NotificationManager.IMPORTANCE_LOW))
    }

    private fun buildNotification(title: String, text: String?): Notification {
        channel()
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, "fi")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .apply { if (text != null) setContentText(text) }
            .setContentIntent(pi)
            .build()
    }

    private fun notifyFi(label: String, src: Int, dst: Int) {
        val n = Notification.Builder(this, "fi").also { channel() }
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr("フレーム補間ON", "Frame interpolation on"))
            .setContentText("$label $src→${dst}fps")
            .setAutoCancel(true)
            .build()
        getSystemService(NotificationManager::class.java).notify(1, n)
    }

    // ---- tile ----
    private fun tileText(): String {
        val o = status
        return when {
            !running -> ""
            o == null -> tr("接続中", "Connecting")
            o.optBoolean("paused") -> tr("高温停止中", "Paused (hot)")
            o.optBoolean("autoPending") -> tr("自動: 計測中", "Auto: measuring")
            o.optInt("pid") != 0 && o.optInt("src") > 0 -> "${o.optInt("src")}→${o.optInt("dst")}"
            else -> tr("待機中", "Waiting")
        }
    }

    private fun updateTile() {
        val key = "$running|${tileText()}"
        if (key == lastTile) return
        lastTile = key
        FiTileService.subtitle = tileText()
        try { TileService.requestListeningState(this, ComponentName(this, FiTileService::class.java)) } catch (_: Exception) {}
    }

    // ---- overlay ----
    private fun overlayText(o: JSONObject): String {
        val p = Config.prefs(this)
        val fps = o.optInt("fps", -1)
        val cpuT = o.optInt("cpuTemp", -1)
        val gpuT = o.optInt("gpuTemp", -1)
        val head = when {
            !p.getBoolean("showFps", true) || fps < 0 -> "FI"
            o.optInt("pid") != 0 && o.optInt("src") > 0 -> "${fps}→${o.optInt("dst")}fps"
            else -> "${fps}fps"
        }
        return head + buildString {
            if (p.getBoolean("showCpuTemp", true) && cpuT > 0) append(" CPU ").append(cpuT).append("℃")
            if (p.getBoolean("showGpuTemp", true) && gpuT > 0) append(" GPU ").append(gpuT).append("℃")
            if (p.getBoolean("showBattTemp", true)) append(" ").append(o.optInt("battery") / 10).append("℃")
            if (p.getBoolean("showHz", true)) append(" ").append(Rms.rate().toInt()).append("Hz")
        }
    }

    private fun updateOverlay(o: JSONObject?) {
        val p = Config.prefs(this)
        val want = o != null && p.getBoolean("overlay", false) && Settings.canDrawOverlays(this) &&
                (!p.getBoolean("overlayOnlySelected", false) || o.optInt("pid") != 0)
        if (!want) { removeOverlay(); return }
        val wm = getSystemService(WindowManager::class.java)
        val text = overlayText(o!!)
        val tv = overlayView ?: TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0x66000000)
            setPadding(16, 8, 16, 8)
            textSize = 13f
            maxLines = 1
        }.also {
            val lp = WindowManager.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START; x = 24; y = 120 }
            it.text = text
            try { wm.addView(it, lp); overlayView = it } catch (_: Exception) { return }
        }
        if (tv.text != text) {
            tv.text = text
            try { wm.updateViewLayout(tv, tv.layoutParams) } catch (_: Exception) {}
        }
    }

    private fun removeOverlay() {
        overlayView?.let { try { getSystemService(WindowManager::class.java).removeView(it) } catch (_: Exception) {} }
        overlayView = null
    }

    // ---- pill ----
    private val pillHide = Runnable {
        pillView?.let { try { getSystemService(WindowManager::class.java).removeView(it) } catch (_: Exception) {} }
        pillView = null
    }

    fun showPill(title: String, content: String) {
        if (!Config.prefs(this).getBoolean("island", true)) return
        if (!Settings.canDrawOverlays(this)) return
        val wm = getSystemService(WindowManager::class.java)
        val tv = pillView ?: TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(36, 16, 36, 16)
            background = GradientDrawable().apply { setColor(0xE6000000.toInt()); cornerRadius = 100f }
        }.also { pillView = it }
        tv.text = "$title  $content"
        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 24 }
        try { if (tv.parent == null) wm.addView(tv, lp) else wm.updateViewLayout(tv, lp) } catch (_: Exception) {}
        handler.removeCallbacks(pillHide)
        handler.postDelayed(pillHide, 1800)
    }
}
