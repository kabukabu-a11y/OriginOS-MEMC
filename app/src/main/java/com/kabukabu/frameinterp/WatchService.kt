package com.kabukabu.frameinterp

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService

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
        const val ACTION_PAUSE_ONCE = "pause_once"
        const val ACTION_CYCLE = "cycle_mode"
        const val ACTION_BOOT = "boot_start"
        const val ACTION_OVERLAY_ADJUST = "overlay_adjust"
        const val ACTION_TOGGLE_SR = "toggle_sr_once"
        const val ACTION_TOGGLE_HZ = "toggle_hz_once"
        const val ACTION_REMEASURE = "remeasure_auto"
        const val ACTION_PROFILE = "switch_profile"
        const val ACTION_TEST_FG = "test_foreground"
        @Volatile var overlayAdjust = false
        @Volatile var instance: WatchService? = null

        /** Accessibility saw a real activity come to the front. This is
         *  only for hiding the FPS overlay the moment the game leaves
         *  the foreground; it does not feed FiService, so Shizuku
         *  detection mode keeps its dumpsys-only semantics. */
        fun onForegroundChanged(pkg: String) {
            val s = instance ?: return
            s.handler.post { s.handleForeground(pkg) }
        }

        @Volatile var service: IFiService? = null
        @Volatile var running = false
        @Volatile var status: JSONObject? = null
        @Volatile var message = ""
        @Volatile var diagVisible = false

        fun args(pkg: String): Shizuku.UserServiceArgs =
            Shizuku.UserServiceArgs(ComponentName(pkg, FiService::class.java.name))
                .daemon(false).processNameSuffix("fi").debuggable(false).version(6)

        fun rootMode(c: Context): Boolean = Config.prefs(c).getBoolean("rootMode", false)
        /** Last non-self foreground package the service saw (dumpsys
         *  polling in Shizuku detection mode); test-apply target. */
        @Volatile var lastSeenFg = ""

        /** Test-apply interpolation to the app currently in front, even if
         *  it is not in the list. Toggles off when already testing it. */
        fun testForeground(c: Context) {
            val p = Config.prefs(c)
            // Tapping the in-app button makes us the foreground app, so fall
            // back to the last external app seen. Toggling off must work
            // from our UI too, so check the active test entry first.
            val active = p.getString("tempPkg", "") ?: ""
            val seen0 = if (AppSwitchService.foreground != c.packageName)
                AppSwitchService.foreground else AppSwitchService.lastExternalForeground
            // In Shizuku detection mode there is no accessibility memory;
            // use the last foreground package the service saw via dumpsys.
            val seen = if (seen0.isEmpty() || seen0 == c.packageName) lastSeenFg else seen0
            // No external app seen yet: still allow toggling an active test off.
            val fg = if (seen.isEmpty() || seen == c.packageName) active else seen
            if (fg.isEmpty() || fg == c.packageName) {
                message = tr("前面アプリが分からない（ユーザー補助をオンにして）",
                    "Foreground app unknown (turn on accessibility)")
                return
            }
            if (p.getString("tempPkg", "") == fg) {
                p.edit().remove("tempPkg").apply()
                message = tr("テスト適用を解除した", "Test apply removed")
            } else {
                p.edit().putString("tempPkg", fg).apply()
                message = tr("テスト適用: ", "Test apply: ") + fg
            }
            push(c)
        }

        fun shizukuReady(): Boolean = try {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) { false }

        /** Returns false when Android refused to start the service from the background.
         *  While already running, plain startService delivers to the live
         *  foreground service; startForegroundService from a background
         *  broadcast (Intent API / Tasker) is refused on Android 12+. */
        fun send(c: Context, action: String): Boolean {
            val i = Intent(c, WatchService::class.java).setAction(action)
            if (running) {
                try { c.startService(i); return true } catch (_: Throwable) {}
            }
            return try { c.startForegroundService(i); true } catch (_: Throwable) {
                try { c.startService(i); true } catch (_: Throwable) { false }
            }
        }

        /** Toggle overlay drag mode. Only while running, so this never
         *  resurrects the foreground notification on its own. */
        fun sendAdjust(c: Context, on: Boolean) {
            overlayAdjust = on
            if (!running) return
            try { c.startService(Intent(c, WatchService::class.java).setAction(ACTION_OVERLAY_ADJUST)) }
            catch (_: Throwable) {}
        }

        /** Push the current settings straight away if connected. */
        fun push(c: Context) {
            val s = service ?: return
            val cfg = Config.build(c)
            Thread { try { s.configure(cfg) } catch (_: Exception) {} }.start()
        }

    /** Semver-ish compare: 1.11.0-beta1 < 1.11.0 < 1.11.0+... and
     *  1.12.0-beta1 > 1.11.2. Suffix tokens compare numerically. */
    fun compareVersion(a: String, b: String): Int {
        fun core(v: String) = v.substringBefore('-').substringBefore('+')
            .split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        fun suffix(v: String) = v.substringAfter('-', "").substringBefore('+')
        val ca = core(a); val cb = core(b)
        for (i in 0 until maxOf(ca.size, cb.size)) {
            val x = ca.getOrElse(i) { 0 }; val y = cb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        val sa = suffix(a); val sb = suffix(b)
        if (sa == sb) return 0
        if (sa.isEmpty()) return 1 // release beats prerelease
        if (sb.isEmpty()) return -1
        fun tokens(v: String) = Regex("[0-9]+|[a-zA-Z]+").findAll(v).map { it.value }.toList()
        val ta = tokens(sa); val tb = tokens(sb)
        for (i in 0 until maxOf(ta.size, tb.size)) {
            val x = ta.getOrElse(i) { "" }; val y = tb.getOrElse(i) { "" }
            if (x == y) continue
            val xn = x.toIntOrNull(); val yn = y.toIntOrNull()
            return when {
                xn != null && yn != null -> xn.compareTo(yn)
                xn != null -> -1 // numeric tokens sort before alpha (semver)
                yn != null -> 1
                else -> x.compareTo(y)
            }
        }
        return 0
    }
    }

    private val handler = Handler(Looper.getMainLooper())
    private var lastNotifiedPid = 0
    private var lastMeasure: Boolean? = null
    private var lastFgHintClear = false
    private var overlayView: TextView? = null
    private var overlayLp: WindowManager.LayoutParams? = null
    private var pillView: TextView? = null
    private var lastTile = ""
    private var lastConflictPid = 0
    private var lastNotifiedMode = ""
    private var lastHotGuardPid = 0
    private var messageHoldUntil = 0L
    private var lastOverlayLand: Boolean? = null
    /** Game package the overlay is currently tied to (pid != 0). */
    private var overlayGamePkg = ""
    /** Game we just hid the overlay for because another app came to the
     *  front. FiService may still report pid != 0 for a second or two
     *  (dumpsys cadence), and that stale status must not re-show the
     *  bar over the launcher. Cleared when the game returns or ends. */
    private var overlaySuppressedPkg = ""

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val s = IFiService.Stub.asInterface(binder)
            service = s
            lastMeasure = null
            val pm = getSystemService(android.os.PowerManager::class.java)
            val km = getSystemService(android.app.KeyguardManager::class.java)
            val lockedOrOff = pm?.isInteractive != true || km?.isKeyguardLocked == true
            Thread {
                try { s.configure(Config.build(this@WatchService)) } catch (_: Exception) {}
                if (lockedOrOff) try { s.setScreenOff(true) } catch (_: Exception) {}
                // Keep-alive exemptions can be reset by the system, so
                // re-apply them on every (re)connect and keep the
                // read-back for diagnostics.
                try {
                    val out = s.shell(Config.keepAliveCmd(packageName))
                    Config.prefs(this@WatchService).edit()
                        .putString("keepAliveResult", out.trim().take(600)).apply()
                } catch (_: Exception) {}
            }.start()
            message = tr("稼働中", "Running")
            getSystemService(NotificationManager::class.java).cancel(6)
            updateTile(); FiWidget.refresh(this@WatchService)
        }
        override fun onServiceDisconnected(name: ComponentName?) {
            service = null
            running = false
            status = null
            message = if (rootMode(this@WatchService))
                tr("root接続が切れた。再接続待ち", "Root connection lost. Waiting to reconnect")
            else tr("Shizuku切断。再接続待ち", "Shizuku disconnected. Waiting to reconnect")
            notifyDisconnected()
            updateTile(); FiWidget.refresh(this@WatchService)
        }
    }

    override fun onBind(i: Intent?): IBinder? = null

    private val binderListener = Shizuku.OnBinderReceivedListener {
        if (rootMode(this)) return@OnBinderReceivedListener
        if (Config.prefs(this).getBoolean("desiredRunning", false) && service == null) start()
    }
    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        // Root mode does not use Shizuku: its death must not drop a healthy
        // RootService connection (tick would then re-bind the same conn).
        if (rootMode(this)) return@OnBinderDeadListener
        service = null; running = false; status = null
        if (Config.prefs(this).getBoolean("desiredRunning", false) &&
            !Config.prefs(this).getBoolean("manualStop", false)) notifyDisconnected()
        updateTile(); FiWidget.refresh(this@WatchService)
    }

    /** Shizuku died (reboot / wireless debugging drop): tell the user and
     *  offer a button that opens Shizuku. Reconnect is automatic once the
     *  binder comes back (binderListener / tick). */
    private fun notifyDisconnected() {
        if (rootMode(this)) return
        try {
            val launch = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            val n = Notification.Builder(this, "fi").also { channel() }
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(tr("Shizukuが切断された", "Shizuku disconnected"))
                .setContentText(tr("Shizukuを起動し直すと自動で再開する",
                    "Restart Shizuku and it resumes automatically"))
                .apply {
                    if (launch != null) addAction(Notification.Action.Builder(null,
                        tr("Shizukuを開く", "Open Shizuku"),
                        PendingIntent.getActivity(this@WatchService, 32, launch,
                            PendingIntent.FLAG_IMMUTABLE)).build())
                }
                .setAutoCancel(true).build()
            getSystemService(NotificationManager::class.java).notify(6, n)
        } catch (_: Exception) {}
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            // Resume on USER_PRESENT, not SCREEN_ON: with SCREEN_ON the game
            // is still the foreground app behind the lock screen, so
            // interpolation would restart before unlocking.
            val off = i?.action == Intent.ACTION_SCREEN_OFF
            Thread { try { service?.setScreenOff(off) } catch (_: Exception) {} }.start()
            if (off) { removeOverlay(); pillHide.run() }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        Config.applyLang(this)
        // The FPS bar is a game overlay: default to selected apps only
        // so it disappears when the game closes. One-time migration for
        // installs that stored the old default; the toggle in Display
        // settings can still turn it back off.
        val p0 = Config.prefs(this)
        if (!p0.getBoolean("overlayOnlySelectedV2", false)) {
            p0.edit().putBoolean("overlayOnlySelected", true)
                .putBoolean("overlayOnlySelectedV2", true).apply()
        }
        try { Shizuku.addBinderReceivedListener(binderListener) } catch (_: Throwable) {}
        try { Shizuku.addBinderDeadListener(binderDeadListener) } catch (_: Throwable) {}
        try {
            registerReceiver(screenReceiver, android.content.IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT)
            })
        } catch (_: Throwable) {}
        handler.post(poll)
        checkUpdate()
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        startForeground(2, buildNotification(tr("OriginOS-MEMC 待機中", "OriginOS-MEMC idle"), null))
        val p = Config.prefs(this)
        when (i?.action) {
            ACTION_START -> { p.edit().putBoolean("manualStop", false).apply(); start() }
            // Same condition as BootReceiver / Watchdog (auto-start OR it was
            // running), or the watchdog restart is thrown away when only
            // desiredRunning is set. Boot, unlock and quickboot can all
            // arrive: do nothing when already running / connected.
            ACTION_BOOT -> when {
                running || service != null -> Unit
                Watchdog.wanted(this) -> start()
                else -> stopIdle()
            }
            ACTION_STOP -> stop()
            ACTION_PUSH -> push(this)
            ACTION_RESET -> reset()
            // One-session actions only make sense while connected; do not
            // leave the resident notification behind when they arrive idle
            // (e.g. from the Intent API).
            ACTION_PAUSE_ONCE, ACTION_CYCLE, ACTION_TOGGLE_SR, ACTION_TOGGLE_HZ, ACTION_REMEASURE -> {
                val s = service
                if (s == null) stopIdle() else Thread {
                    try {
                        when (i.action) {
                            ACTION_PAUSE_ONCE -> s.pauseOnce()
                            ACTION_CYCLE -> s.cycleMode()
                            ACTION_TOGGLE_SR -> s.toggleSrOnce()
                            ACTION_TOGGLE_HZ -> s.toggleHzOnce()
                            else -> s.remeasureAuto()
                        }
                    } catch (_: Exception) {}
                }.start()
            }
            ACTION_OVERLAY_ADJUST -> { applyOverlayFlags(); updateOverlay(status) }
            ACTION_PROFILE -> {
                Config.switchProfile(this, i.getIntExtra("profile", -1)); push(this)
                if (!running) stopIdle()
            }
            ACTION_TEST_FG -> { testForeground(this); if (!running) stopIdle() }
            // Sticky restart with no action: only stay if we were meant to run.
            else -> if (!running && !(p.getBoolean("desiredRunning", false) &&
                    !p.getBoolean("manualStop", false))) stopIdle()
        }
        return START_STICKY
    }

    /** Started but not allowed to run (boot without auto-start etc.):
     *  do not leave the resident notification and polling behind. */
    private fun stopIdle() {
        if (running) return
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        handler.removeCallbacksAndMessages(null)
        try { Shizuku.removeBinderReceivedListener(binderListener) } catch (_: Throwable) {}
        try { Shizuku.removeBinderDeadListener(binderDeadListener) } catch (_: Throwable) {}
        try { unregisterReceiver(screenReceiver) } catch (_: Throwable) {}
        removeOverlay()
        pillHide.run()
        super.onDestroy()
    }

    private fun start() {
        Watchdog.schedule(this)
        if (rootMode(this)) { startRoot(); return }
        if (!Shizuku.pingBinder()) { message = tr("Shizukuが起動していない", "Shizuku is not running"); return }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            message = tr("Shizukuの許可が必要", "Shizuku permission needed"); return
        }
        if (running && service != null) return
        try { Shizuku.bindUserService(args(packageName), conn) } catch (e: Throwable) {
            message = tr("接続に失敗: ", "Connect failed: ") + e.message; return
        }
        running = true
        Config.prefs(this).edit().putBoolean("running", true).putBoolean("desiredRunning", true).apply()
        message = tr("接続中…", "Connecting…")
        updateTile()
    }

    /** Root mode: FiService in a root process via libsu RootService.
     *  No Shizuku needed, so it comes back after a reboot on its own. */
    private fun startRoot() {
        if (running && service != null) return
        running = true
        Config.prefs(this).edit().putBoolean("running", true).putBoolean("desiredRunning", true).apply()
        message = tr("接続中…", "Connecting…")
        updateTile()
        Thread {
            val ok = try { Shell.getShell().isRoot } catch (_: Throwable) { false }
            handler.post {
                if (!ok) {
                    running = false
                    // libsu caches the main shell: a non-root one would make
                    // every later Start fail until the app process restarts,
                    // even after su is granted in Magisk/KernelSU.
                    try { Shell.getCachedShell()?.close() } catch (_: Throwable) {}
                    // Clear desiredRunning too, or tick() retries startRoot()
                    // every 2s forever when su is denied.
                    Config.prefs(this@WatchService).edit()
                        .putBoolean("running", false).putBoolean("desiredRunning", false).apply()
                    message = tr("rootが使えない（suが許可されていない）", "Root unavailable (su not granted)")
                    updateTile(); FiWidget.refresh(this@WatchService)
                    return@post
                }
                try {
                    RootService.bind(Intent(this, RootFiService::class.java), conn)
                } catch (e: Throwable) {
                    running = false
                    Config.prefs(this@WatchService).edit()
                        .putBoolean("running", false).putBoolean("desiredRunning", false).apply()
                    message = tr("接続に失敗: ", "Connect failed: ") + e.message
                    updateTile()
                }
            }
        }.start()
    }

    private fun stop() {
        Watchdog.cancel(this)
        val s = service
        service = null
        running = false
        status = null
        Config.prefs(this).edit().putBoolean("running", false)
            .putBoolean("desiredRunning", false).putBoolean("manualStop", true).apply()
        message = tr("停止中", "Stopped")
        overlayAdjust = false
        overlayGamePkg = ""; overlaySuppressedPkg = ""
        removeOverlay()
        updateTile(); FiWidget.refresh(this@WatchService)
        // destroy() must finish (fiOff/restoreSnapshot/forceRelease) before
        // unbindUserService(remove=true) kills the UserService process,
        // otherwise interpolation / Hz lock can be left written on.
        Thread {
            try { s?.destroy() } catch (_: Exception) {}
            handler.post {
                // Started again while destroy() was finishing: the new run
                // owns the binding and the foreground notification now.
                if (running) return@post
                try { Shizuku.unbindUserService(args(packageName), conn, true) } catch (_: Exception) {}
                try { RootService.unbind(conn) } catch (_: Exception) {}
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }.start()
    }

    private fun reset() {
        // Reset also forgets Hz auto-avoid memory, otherwise an avoided
        // game could never get its Hz lock back.
        val p = Config.prefs(this)
        val ed = p.edit().putInt("manualHz", 0).remove("hzAvoidSeenAt")
        for (k in p.all.keys) if (k.startsWith("hzAvoid_")) ed.remove(k)
        ed.apply()
        val s = service
        Thread {
            try { s?.reset() } catch (_: Exception) {}
            // Keep the app list, but resend it after the reset.
            handler.postDelayed({ push(this) }, 1500)
        }.start()
        message = tr("全部解除した", "Everything reset")
    }

    /** A real activity came to the front (accessibility). If it is not
     *  the game the overlay belongs to, hide the bar right now instead
     *  of waiting for the next status poll / FiService dumpsys check. */
    private fun handleForeground(pkg: String) {
        if (overlayAdjust || pkg.isEmpty() || pkg == "com.android.systemui") return
        if (pkg == overlayGamePkg) {
            // Game is back: lift suppression and refresh status at once
            // so the bar reappears without waiting for the poll cadence.
            if (overlaySuppressedPkg.isNotEmpty()) {
                overlaySuppressedPkg = ""
                handler.removeCallbacks(poll)
                handler.post(poll)
            }
            return
        }
        if (overlayView == null || overlayGamePkg.isEmpty()) return
        if (!Config.prefs(this).getBoolean("overlayOnlySelected", true)) return
        overlaySuppressedPkg = overlayGamePkg
        removeOverlay()
        pillHide.run()
        // Sync with FiService promptly (it also releases interpolation).
        handler.removeCallbacks(poll)
        handler.post(poll)
    }

    // ---- polling ----
    private val poll = object : Runnable {
        override fun run() {
            tick()
            // While the bar is up, poll twice as often so a game exit
            // detected only via dumpsys (no accessibility) still clears
            // it within about a second of FiService noticing.
            handler.postDelayed(this, if (overlayView != null) 1000 else 2000)
        }
    }

    private fun tick() {
        // Accessibility foreground is already known here: if the game is
        // no longer in front, drop the bar before the status round-trip.
        if (AppSwitchService.instance != null)
            handleForeground(AppSwitchService.foreground)
        val p = Config.prefs(this)
        if (service == null && !running && p.getBoolean("desiredRunning", false) &&
            !p.getBoolean("manualStop", false) && (rootMode(this) || shizukuReady())) start()
        val s = service
        if (s == null) { status = null; updateOverlay(null); updateTile(); return }

        val overlayOn = p.getBoolean("overlay", false)
        val measure = diagVisible || (overlayOn && (p.getBoolean("showFps", true) ||
                p.getBoolean("showCpuTemp", true) || p.getBoolean("showGpuTemp", true)))
        val fg = AppSwitchService.foreground
        Thread {
            try {
                if (measure != lastMeasure) { s.setMeasure(measure); lastMeasure = measure }
                if (AppSwitchService.instance == null ||
                        p.getString("detectMode", "shizuku") == "shizuku") {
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
        val lf = o.optString("lastFg"); if (lf.isNotEmpty()) lastSeenFg = lf
        val pid = o.optInt("pid")
        overlayGamePkg = if (pid != 0) o.optString("game") else ""
        if (pid == 0) overlaySuppressedPkg = ""
        val src = o.optInt("src"); val dst = o.optInt("dst")
        val modeKey = "$pid|$src|$dst"
        if (pid != 0 && src > 0 && modeKey != lastNotifiedMode) {
            val first = pid != lastNotifiedPid
            lastNotifiedPid = pid
            lastNotifiedMode = modeKey
            val g = o.optString("game")
            val label = Config.load(this).firstOrNull { it.pkg == g }?.label ?: g
            notifyFi(label, src, dst)
            if (first) showPill("$src→$dst", tr("フレーム補間", "Frame interpolation"))
        }
        if (pid == 0) {
            if (lastNotifiedPid != 0 && Build.VERSION.SDK_INT >= 36) {
                // Interpolation stopped: drop the Live Update chip.
                try {
                    getSystemService(NotificationManager::class.java).cancel(1)
                } catch (_: Exception) {}
            }
            lastNotifiedPid = 0; lastNotifiedMode = ""
        }
        // Remember the auto-mode result per game for instant start next time.
        val mem = o.optString("autoMem")
        if (mem.isNotEmpty() && mem != p.getString("autoMemSeen", "")) {
            p.edit().putString("autoMemSeen", mem).apply()
            val parts = mem.split("|")
            if (parts.size == 3) {
                val all = try { JSONObject(p.getString("autoMem", "{}") ?: "{}") }
                    catch (_: Exception) { JSONObject() }
                all.put(parts[0], org.json.JSONArray().put(parts[1].toInt()).put(parts[2].toInt()))
                p.edit().putString("autoMem", all.toString()).apply()
            }
        }
        if (o.optString("pauseReason") == "hotGuard" && pid != 0 && pid != lastHotGuardPid) {
            lastHotGuardPid = pid
            val n = Notification.Builder(this, "fi").also { channel() }
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(tr("高温停止を繰り返したため再開しない", "Hot stops repeated; not resuming"))
                .setContentText(tr("冷えるまで待って、ゲームを開き直して",
                    "Let it cool down and reopen the game"))
                .setAutoCancel(true).build()
            getSystemService(NotificationManager::class.java).notify(7, n)
        }
        val last = o.optString("lastSession")
        if (last.isNotEmpty() && last != p.getString("lastSessionSeen", "")) {
            p.edit().putString("lastSessionSeen", last).apply()
            val arr = try { org.json.JSONArray(p.getString("sessions", "[]")) } catch (_: Exception) { org.json.JSONArray() }
            arr.put(JSONObject(last))
            while (arr.length() > 20) arr.remove(0)
            p.edit().putString("sessions", arr.toString()).apply()
        }
        if (o.optBoolean("conflict") && pid != 0 && pid != lastConflictPid) {
            lastConflictPid = pid
            val n = Notification.Builder(this, "fi").also { channel() }
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(tr("競合の可能性", "Possible conflict"))
                .setContentText(tr("補間設定が他のアプリ（SolCube/HiHz/GameCube）に上書きされている。止めてから再試行して",
                    "Interpolation settings are being overwritten by another app (SolCube/HiHz/GameCube). Stop it and retry"))
                .setAutoCancel(true).build()
            getSystemService(NotificationManager::class.java).notify(3, n)
        }
        // A held message (Hz auto-avoid) must not be overwritten by the
        // routine status messages on the next 2s poll.
        val hold = System.currentTimeMillis() < messageHoldUntil
        if (!hold && o.optBoolean("compatMaybe")) message = tr("非対応端末の可能性（rmsが見つからない）",
            "Possibly unsupported device (no rms found)")
        val battMsg = tr("電池条件で停止中", "Paused (battery condition)")
        if (!hold) {
            if (o.optString("pauseReason") == "battery") message = battMsg
            else if (o.optString("pauseReason") == "hotGuard")
                message = tr("高温停止（再開しない）", "Hot stop (no resume)")
            else if (message == battMsg) message = tr("稼働中", "Running")
        }
        // Apply each auto-avoid event once, keyed by its timestamp: if
        // the user clears the memory in the UI, the still-reported pkg
        // must not be written straight back on the next poll.
        val hzAv = o.optString("hzAvoided")
        val hzAvAt = o.optLong("hzAvoidedAt")
        if (hzAv.isNotEmpty() && hzAvAt != 0L && hzAvAt != p.getLong("hzAvoidSeenAt", 0)) {
            p.edit().putBoolean("hzAvoid_" + hzAv, true)
                .putLong("hzAvoidSeenAt", hzAvAt).apply()
            message = tr("Hz固定で出力が下がったため、このゲームではHz固定を外して覚えた", "Hz lock lowered output, so it is now avoided for this game")
            messageHoldUntil = System.currentTimeMillis() + 30000
            val n = Notification.Builder(this, "fi").also { channel() }
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(tr("Hz固定を自動回避", "Hz lock auto-avoided"))
                .setContentText(message)
                .setAutoCancel(true).build()
            getSystemService(NotificationManager::class.java).notify(9, n)
            push(this)
        }
        val cfgErr = o.optString("configError")
        if (cfgErr.isNotEmpty()) message = tr("設定エラー: ", "Config error: ") + cfgErr
        updateOverlay(o)
        updateTile(); FiWidget.refresh(this@WatchService)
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
        fun act(action: String, code: Int) = PendingIntent.getService(this, code,
            Intent(this, WatchService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = Notification.Builder(this, "fi").also { channel() }
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr("フレーム補間ON", "Frame interpolation on"))
            .setContentText("$label $src→${dst}fps")
        // Android 16+ Live Update: while interpolation is active the
        // notification stays as a promoted ongoing chip (status bar /
        // lock screen) showing the output fps; it is cancelled when
        // interpolation stops (onStatus pid==0). The API 36 methods
        // are called reflectively so compileSdk can stay at 35 with
        // the current AGP. Older Android keeps the one-shot notice.
        val live = Build.VERSION.SDK_INT >= 36
        if (live) {
            try {
                b.setOngoing(true)
                Notification.Builder::class.java
                    .getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
                    .invoke(b, true)
                Notification.Builder::class.java
                    .getMethod("setShortCriticalText", String::class.java)
                    .invoke(b, "${dst}fps")
                val styleCls = Class.forName("android.app.Notification\$ProgressStyle")
                val style = styleCls.getDeclaredConstructor().newInstance()
                try {
                    styleCls.getMethod("setProgress", Int::class.javaPrimitiveType)
                        .invoke(style, if (dst > 0) src * 100 / dst else 0)
                } catch (_: Exception) {}
                Notification.Builder::class.java
                    .getMethod("setStyle", Notification.Style::class.java)
                    .invoke(b, style)
            } catch (_: Exception) {}
        }
        val n = b
            .addAction(Notification.Action.Builder(null, tr("今回だけオフ", "Off this time"), act(ACTION_PAUSE_ONCE, 11)).build())
            .addAction(Notification.Action.Builder(null, tr("モード切替", "Switch mode"), act(ACTION_CYCLE, 12)).build())
            // Android shows at most 3 actions; the third is configurable.
            .addAction(if (Config.prefs(this).getString("notifThird", "sr") == "hz")
                Notification.Action.Builder(null, tr("今回だけHz固定切替", "Toggle Hz lock once"), act(ACTION_TOGGLE_HZ, 14)).build()
            else
                Notification.Action.Builder(null, tr("今回だけSR切替", "Toggle SR once"), act(ACTION_TOGGLE_SR, 13)).build())
            .setAutoCancel(!live)
            .build()
        getSystemService(NotificationManager::class.java).notify(1, n)
    }

    // ---- tile ----
    private fun tileText(): String {
        val o = status
        return when {
            !running -> ""
            o == null -> tr("接続中", "Connecting")
            o.optString("pauseReason") == "battery" -> tr("電池条件で停止中", "Paused (battery)")
            o.optString("pauseReason") == "hotGuard" -> tr("高温停止（再開しない）", "Hot stop (no resume)")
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
            // Only while interpolating: during auto measuring / no-interp
            // the global count is other layers, not an output rate.
            o.optInt("pid") != 0 && o.optInt("src") > 0 && o.optInt("fpsOut", -1) > fps ->
                "${fps}→${o.optInt("fpsOut")}fps"
            o.optInt("pid") != 0 && o.optInt("src") > 0 -> "${fps}→${o.optInt("dst")}fps"
            else -> "${fps}fps"
        }
        return head + buildString {
            if (p.getBoolean("showCpuTemp", true) && cpuT > 0) append(" CPU ").append(cpuT).append("℃")
            if (p.getBoolean("showGpuTemp", true) && gpuT > 0) append(" GPU ").append(gpuT).append("℃")
            if (p.getBoolean("showBattTemp", true)) append(" ").append(o.optInt("battery") / 10).append("℃")
            if (p.getBoolean("showHz", true)) append(" ").append(o.optInt("hz")).append("Hz")
        }
    }

    private fun updateOverlay(o: JSONObject?) {
        val p = Config.prefs(this)
        // Adjust mode shows the overlay even outside selected apps,
        // otherwise there is nothing to drag.
        val want = o != null && p.getBoolean("overlay", false) && Settings.canDrawOverlays(this) &&
                (overlayAdjust || !p.getBoolean("overlayOnlySelected", true) || o.optInt("pid") != 0) &&
                // Just hid it because another app came to the front; a
                // stale pid != 0 status must not bring it back.
                (overlayAdjust || overlaySuppressedPkg.isEmpty() ||
                        o.optString("game") != overlaySuppressedPkg ||
                        AppSwitchService.foreground == overlaySuppressedPkg)
        if (!want) { removeOverlay(); return }
        val wm = getSystemService(WindowManager::class.java)
        val text = overlayText(o!!)
        // Landscape/portrait keep separate overlay positions.
        val land = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val xKey = if (land) "overlayXLand" else "overlayX"
        val yKey = if (land) "overlayYLand" else "overlayY"
        val tv = overlayView ?: TextView(this).apply {
            setTextColor(Color.WHITE)
            setPadding(16, 8, 16, 8)
            maxLines = 1
        }.also { view ->
            val lp = WindowManager.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    (if (overlayAdjust) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE),
                PixelFormat.TRANSLUCENT
            ).apply { gravity = Gravity.TOP or Gravity.START
                x = p.getInt(xKey, 24); y = p.getInt(yKey, 120) }
            var downX = 0f; var downY = 0f; var startX = 0; var startY = 0
            view.setOnTouchListener { v, ev ->
                when (ev.action) {
                    android.view.MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; startX = lp.x; startY = lp.y; true }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        lp.x = startX + (ev.rawX - downX).toInt()
                        lp.y = startY + (ev.rawY - downY).toInt()
                        try { wm.updateViewLayout(v, lp) } catch (_: Exception) {}
                        true
                    }
                    android.view.MotionEvent.ACTION_UP -> {
                        val l = resources.configuration.orientation ==
                            android.content.res.Configuration.ORIENTATION_LANDSCAPE
                        Config.prefs(this).edit()
                            .putInt(if (l) "overlayXLand" else "overlayX", lp.x)
                            .putInt(if (l) "overlayYLand" else "overlayY", lp.y).apply(); true
                    }
                    else -> false
                }
            }
            view.text = text
            try { wm.addView(view, lp); overlayView = view; overlayLp = lp } catch (_: Exception) { return }
        }
        if (lastOverlayLand != land) {
            lastOverlayLand = land
            overlayLp?.let { lp ->
                lp.x = p.getInt(xKey, 24); lp.y = p.getInt(yKey, 120)
                try { wm.updateViewLayout(tv, lp) } catch (_: Exception) {}
            }
        }
        // Temperature color: white, yellow near throttle, red at the limit.
        // Watch the same temperature source the thermal stop uses
        // (hotSource), in tenths of a degree like the hot limit.
        val battT = o.optInt("battery")
        val cpuT10 = o.optInt("cpuTemp", -1) * 10
        val gpuT10 = o.optInt("gpuTemp", -1) * 10
        val watched = when (p.getString("hotSource", "battery")) {
            "cpu" -> if (cpuT10 > 0) cpuT10 else battT
            "gpu" -> if (gpuT10 > 0) gpuT10 else battT
            "max" -> maxOf(battT, cpuT10, gpuT10)
            else -> battT
        }
        val hot = p.getInt("hot", 450)
        tv.setTextColor(when {
            watched >= hot -> Color.RED
            watched >= hot - 30 -> Color.YELLOW
            else -> Color.WHITE
        })
        tv.textSize = p.getInt("overlaySize", 13).toFloat()
        val alpha = p.getInt("overlayAlpha", 40)
        // Slightly rounded corners instead of a sharp black rectangle.
        tv.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10f * resources.displayMetrics.density
            setColor(android.graphics.Color.argb(alpha * 255 / 100, 0, 0, 0))
        }
        if (tv.text != text) {
            tv.text = text
            try { wm.updateViewLayout(tv, tv.layoutParams) } catch (_: Exception) {}
        }
    }

    private fun removeOverlay() {
        overlayView?.let { try { getSystemService(WindowManager::class.java).removeView(it) } catch (_: Exception) {} }
        overlayView = null; overlayLp = null
    }

    /** Normally the overlay lets touches through to the game; it only
     *  accepts drags while position-adjust mode is on. */
    private fun applyOverlayFlags() {
        val v = overlayView ?: return
        val lp = overlayLp ?: return
        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            (if (overlayAdjust) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        try { getSystemService(WindowManager::class.java).updateViewLayout(v, lp) } catch (_: Exception) {}
    }

    // ---- update check ----
    private fun checkUpdate() {
        Thread {
            try {
                // /releases/latest excludes prereleases and every release here
                // is a prerelease, so it always 404s. Take the newest entry.
                val conn = java.net.URL("https://api.github.com/repos/kabukabu-a11y/OriginOS-MEMC/releases?per_page=1")
                    .openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 8000; conn.readTimeout = 8000
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                val body = conn.inputStream.bufferedReader().readText()
                val rel = org.json.JSONArray(body).optJSONObject(0) ?: return@Thread
                val tag = rel.optString("tag_name").removePrefix("v")
                val url = rel.optString("html_url",
                    "https://github.com/kabukabu-a11y/OriginOS-MEMC/releases")
                val cur = packageManager.getPackageInfo(packageName, 0).versionName ?: ""
                val newer = compareVersion(tag, cur) > 0
                if (newer && tag.isNotEmpty()) {
                    Config.prefs(this).edit().putString("updateAvailable", tag)
                        .putString("updateUrl", url).apply()
                    handler.post {
                        message = tr("新しいバージョン v$tag がある", "New version v$tag available")
                        val n = Notification.Builder(this, "fi").also { channel() }
                            .setSmallIcon(R.drawable.ic_notification)
                            .setContentTitle("OriginOS-MEMC v$tag")
                            .setContentText(tr("新しいバージョンが出ている", "A new version is available"))
                            .setContentIntent(PendingIntent.getActivity(this, 21,
                                Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)),
                                PendingIntent.FLAG_IMMUTABLE))
                            .setAutoCancel(true).build()
                        getSystemService(NotificationManager::class.java).notify(4, n)
                    }
                } else {
                    Config.prefs(this).edit().remove("updateAvailable").remove("updateUrl").apply()
                }
            } catch (_: Exception) {}
        }.start()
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
