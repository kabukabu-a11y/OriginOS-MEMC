package com.kabukabu.frameinterp

import android.app.Activity
import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.os.IBinder
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import rikka.shizuku.Shizuku

class MainActivity : Activity() {

    data class Entry(val pkg: String, val label: String, var src: Int, var dst: Int, var hz: Int = 0)

    private val modes = listOf(0 to 0, 30 to 60, 45 to 90, 48 to 144, 55 to 165, 60 to 120, 60 to 185)
    private val entries = mutableListOf<Entry>()
    private var service: IFiService? = null
    private lateinit var listBox: LinearLayout
    private lateinit var statusView: TextView
    private lateinit var toggleBtn: Button
    private var running = false
    private var lastNotifiedPid = 0
    private var overlayText = "FI"
    private var selectedAppActive = false

    private fun notifyFi(label: String, src: Int, dst: Int) {
        val nm = getSystemService(android.app.NotificationManager::class.java)
        nm.createNotificationChannel(android.app.NotificationChannel("fi", "OriginOS-MEMC", android.app.NotificationManager.IMPORTANCE_LOW))
        val n = android.app.Notification.Builder(this, "fi")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("フレーム補間ON")
            .setContentText("$label $src→${dst}fps")
            .setAutoCancel(true)
            .build()
        nm.notify(1, n)
    }
    private lateinit var diagView: TextView
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    private fun pushConfigDelayed() {
        handler.postDelayed({ pushConfig() }, 1500)
    }

    private fun startPolling() {
        handler.post(object : Runnable {
            override fun run() {
                val sb = StringBuilder()
                sb.append("現在のHz: ").append(Rms.rate()).append("\n")
                sb.append("Shizuku: ").append(if (rikka.shizuku.Shizuku.pingBinder()) "起動中" else "停止").append("\n")
                val s2 = service
                if (s2 != null) {
                    try {
                        val o = org.json.JSONObject(s2.status())
                        sb.append("対象: ").append(o.optString("game")).append(" pid=").append(o.optInt("pid"))
                        sb.append(" ").append(o.optInt("src")).append("→").append(o.optInt("dst")).append("\n")
                        sb.append("fi=").append(o.optString("fi")).append("\n")
                        sb.append("gpu=").append(o.optString("gpu")).append("\n")
                        sb.append("電池温度: ").append(o.optInt("battery") / 10.0).append("℃")
                        val fps = o.optInt("fps", -1)
                        if (fps >= 0) {
                            sb.append("\nFPS: ").append(fps)
                            if (o.optInt("pid") != 0 && o.optInt("src") > 0)
                                sb.append(" → ").append(o.optInt("dst"))
                        }
                        val cpuT = o.optInt("cpuTemp", -1)
                        val gpuT = o.optInt("gpuTemp", -1)
                        if (cpuT > 0) sb.append("\nCPU: ").append(cpuT).append("℃")
                        if (gpuT > 0) sb.append(" GPU: ").append(gpuT).append("℃")
                        val prefs = getSharedPreferences("fi", MODE_PRIVATE)
                        val tempText = buildString {
                            if (prefs.getBoolean("showCpuTemp", true) && cpuT > 0)
                                append(" CPU ").append(cpuT).append("℃")
                            if (prefs.getBoolean("showGpuTemp", true) && gpuT > 0)
                                append(" GPU ").append(gpuT).append("℃")
                            if (prefs.getBoolean("showBattTemp", true))
                                append(" ").append(o.optInt("battery") / 10).append("℃")
                            if (prefs.getBoolean("showHz", true))
                                append(" ").append(Rms.rate().toInt()).append("Hz")
                        }
                        overlayText = (when {
                            !prefs.getBoolean("showFps", true) || fps < 0 -> "FI"
                            o.optInt("pid") != 0 && o.optInt("src") > 0 ->
                                "${fps}→${o.optInt("dst")}fps"
                            else -> "${fps}fps"
                        }) + tempText
                        if (o.optBoolean("paused")) sb.append("（高温停止中）")
                        val curPid = o.optInt("pid")
                        if (curPid != 0 && curPid != lastNotifiedPid) {
                            lastNotifiedPid = curPid
                            val g = o.optString("game")
                            val label = entries.firstOrNull { it.pkg == g }?.label ?: g
                            notifyFi(label, o.optInt("src"), o.optInt("dst"))
                            showIsland("${o.optInt("src")}→${o.optInt("dst")}", "フレーム補間")
                        }
                        if (curPid == 0) lastNotifiedPid = 0
                        selectedAppActive = curPid != 0
                    } catch (e: Exception) {
                        sb.append("サービス応答なし: ").append(e.message)
                    }
                } else {
                    sb.append("補間サービス: 未接続")
                    if (getSharedPreferences("fi", MODE_PRIVATE).getBoolean("autoStart", false) && !running) startService()
                }
                if (::diagView.isInitialized) diagView.text = sb.toString()
                updateOverlay()
                overlayView?.let { tv ->
                    if (tv.text != overlayText) {
                        tv.text = overlayText
                        try {
                            getSystemService(android.view.WindowManager::class.java)
                                .updateViewLayout(tv, tv.layoutParams)
                        } catch (_: Exception) {}
                    }
                }
                handler.postDelayed(this, 2000)
            }
        })
    }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            service = IFiService.Stub.asInterface(binder)
            pushConfig()
            statusView.text = "稼働中"
        }
        override fun onServiceDisconnected(name: ComponentName?) { service = null }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        load()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 48)
        }
        root.addView(TextView(this).apply { text = "OriginOS-MEMC"; textSize = 26f })
        statusView = TextView(this).apply { text = "停止中（Shizuku必須）"; setPadding(0, 16, 0, 16) }
        root.addView(statusView)
        try { startForegroundService(Intent(this, WatchService::class.java)) } catch (_: Exception) {}
        toggleBtn = Button(this).apply {
            text = "開始"
            setOnClickListener { if (running) stopService() else startService() }
        }
        root.addView(toggleBtn)
        root.addView(Button(this).apply {
            text = "アプリを追加"
            setOnClickListener { pickApp() }
        })
        root.addView(Button(this).apply {
            text = "プリセットを追加（原神/ブロスタ/クラロワ）"
            setOnClickListener { addPresets() }
        })
        val hzCheck = CheckBox(this).apply {
            text = "補間中はリフレッシュレートも固定（vivo HiHz統合）"
            isChecked = getSharedPreferences("fi", MODE_PRIVATE).getBoolean("hzLock", true)
            setOnCheckedChangeListener { _, v ->
                getSharedPreferences("fi", MODE_PRIVATE).edit().putBoolean("hzLock", v).apply()
                pushConfig()
            }
        }
        root.addView(hzCheck)
        val prefs0 = getSharedPreferences("fi", MODE_PRIVATE)
        root.addView(CheckBox(this).apply {
            text = "超解像（SR）もON"
            isChecked = prefs0.getBoolean("sr", false)
            setOnCheckedChangeListener { _, v -> prefs0.edit().putBoolean("sr", v).apply(); pushConfig() }
        })
        root.addView(CheckBox(this).apply {
            text = "アプリを開いたら自動開始"
            isChecked = prefs0.getBoolean("autoStart", false)
            setOnCheckedChangeListener { _, v -> prefs0.edit().putBoolean("autoStart", v).apply() }
        })
        root.addView(CheckBox(this).apply {
            text = "FPSオーバーレイ表示"
            isChecked = prefs0.getBoolean("overlay", false)
            setOnCheckedChangeListener { _, v ->
                prefs0.edit().putBoolean("overlay", v).apply()
                if (v && !android.provider.Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        android.net.Uri.parse("package:$packageName")))
                }
                updateOverlay()
            }
        })
        root.addView(CheckBox(this).apply {
            text = "オーバーレイ: 選択したアプリでのみ表示"
            isChecked = prefs0.getBoolean("overlayOnlySelected", false)
            setOnCheckedChangeListener { _, v ->
                prefs0.edit().putBoolean("overlayOnlySelected", v).apply(); updateOverlay()
            }
        })
        for ((key, label) in listOf(
            "showFps" to "オーバーレイ: FPS表示",
            "showCpuTemp" to "オーバーレイ: CPU温度",
            "showGpuTemp" to "オーバーレイ: GPU温度",
            "showBattTemp" to "オーバーレイ: 電池温度",
            "showHz" to "オーバーレイ: リフレッシュレート"
        )) {
            root.addView(CheckBox(this).apply {
                text = label
                isChecked = prefs0.getBoolean(key, true)
                setOnCheckedChangeListener { _, v -> prefs0.edit().putBoolean(key, v).apply() }
            })
        }
        root.addView(CheckBox(this).apply {
            text = "ピル表示（補間・Hz固定の開始時に一瞬表示）"
            isChecked = prefs0.getBoolean("island", true)
            setOnCheckedChangeListener { _, v -> prefs0.edit().putBoolean("island", v).apply() }
        })
        root.addView(TextView(this).apply {
            text = "自動起動を許可しておくと、再起動後やタスクキル後も復帰しやすくなる"
            setPadding(0, 16, 0, 0)
        })
        root.addView(Button(this).apply {
            text = "自動起動の設定を開く"
            setOnClickListener { openAutostart() }
        })
        root.addView(Button(this).apply {
            text = "バックグラウンド自動動作をオン（Shizuku）"
            setOnClickListener { enableBackground() }
        })
        val hotLabel = TextView(this).apply {
            text = "高温停止: ${prefs0.getInt("hot", 450) / 10}℃"
            setPadding(0, 16, 0, 0)
        }
        root.addView(hotLabel)
        root.addView(SeekBar(this).apply {
            max = 10
            progress = prefs0.getInt("hot", 450) / 10 - 40
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, pr: Int, fromUser: Boolean) {
                    val hot = (40 + pr) * 10
                    hotLabel.text = "高温停止: ${40 + pr}℃"
                    prefs0.edit().putInt("hot", hot).apply()
                    pushConfig()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        val hzRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (hz in listOf(60, 90, 120, 144, 165)) {
            hzRow.addView(Button(this).apply {
                text = "$hz"
                setOnClickListener {
                    getSharedPreferences("fi", MODE_PRIVATE).edit().putInt("manualHz", hz).apply()
                    pushConfig()
                    if (Rms.vote(hz)) { statusView.text = "${hz}Hz固定中"; showIsland("${hz}Hz", "Hz固定") }
                    else statusView.text = "rmsに接続できない"
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        hzRow.addView(Button(this).apply {
            text = "解除"
            setOnClickListener {
                getSharedPreferences("fi", MODE_PRIVATE).edit().putInt("manualHz", 0).apply()
                pushConfig(); Rms.release(); statusView.text = "Hz固定を解除"
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(TextView(this).apply { text = "手動Hz固定"; setPadding(0, 24, 0, 0) })
        root.addView(hzRow)
        root.addView(Button(this).apply {
            text = "元に戻す（Hz固定・補間を全部解除）"
            setOnClickListener {
                Rms.release()
                val s2 = service
                if (s2 != null) {
                    try { s2.configure("{\"games\":[]}") } catch (_: Exception) {}
                    pushConfigDelayed()
                }
                statusView.text = "解除した（現在のHz: ${Rms.rate()}）"
            }
        })
        root.addView(Button(this).apply {
            text = "GitHubでIssueを報告"
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://github.com/kabukabu-a11y/OriginOS-MEMC/issues/new")))
            }
        })
        diagView = TextView(this).apply { setPadding(0, 24, 0, 0); textSize = 13f }
        root.addView(diagView)
        startPolling()
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listBox)
        val pageScroll = ScrollView(this)
        pageScroll.addView(root)
        setContentView(pageScroll)
        if (android.os.Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
        render()
        if (getSharedPreferences("fi", MODE_PRIVATE).getBoolean("autoStart", false) && !running) startService()
    }

    private fun addPresets() {
        val presets = listOf(
            Triple("com.miHoYo.GenshinImpact", 45, 90),
            Triple("com.supercell.brawlstars", 60, 120),
            Triple("com.supercell.clashroyale", 60, 120)
        )
        var added = 0
        for ((pkg, src, dst) in presets) {
            if (entries.any { it.pkg == pkg }) continue
            val label = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (_: Exception) { pkg }
            entries.add(Entry(pkg, label, src, dst)); added++
        }
        save(); render(); pushConfig()
        statusView.text = if (added > 0) "プリセット${added}件追加" else "プリセットは追加済み"
    }

    private fun enableBackground() {
        val s2 = service
        if (s2 == null) { statusView.text = "先に開始してShizukuに接続してね"; return }
        Thread {
            val out = try { s2.shell(
                "appops set $packageName RUN_IN_BACKGROUND allow; " +
                "appops set $packageName RUN_ANY_IN_BACKGROUND allow; " +
                "dumpsys deviceidle whitelist +$packageName; " +
                "cmd appops set $packageName AUTO_START allow 2>/dev/null; " +
                "settings put global app_auto_start_$packageName 1 2>/dev/null; echo done"
            ) } catch (e: Exception) { "error: $e" }
            handler.post { statusView.text = "バックグラウンド自動動作: $out" }
        }.start()
    }

    private fun render() {
        listBox.removeAllViews()
        for (e in entries) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, 20, 0, 20)
            }
            val icon = ImageView(this)
            try { icon.setImageDrawable(packageManager.getApplicationIcon(e.pkg)) } catch (_: Exception) {}
            row.addView(icon, LinearLayout.LayoutParams(96, 96))
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 0, 0, 0) }
            texts.addView(TextView(this).apply { text = e.label; textSize = 17f })
            texts.addView(TextView(this).apply { text = (if (e.src == 0) "補間なし" else "${e.src} → ${e.dst} fps") + if (e.hz > 0) " / ${e.hz}Hz固定" else ""; setTextColor(Color.GRAY) })
            row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            texts.setOnClickListener {
                val li = packageManager.getLaunchIntentForPackage(e.pkg)
                if (li != null) startActivity(li)
            }
            row.addView(Button(this).apply {
                text = "Hz"
                setOnClickListener {
                    val opts = listOf(0, 60, 90, 120, 144, 165, 185)
                    e.hz = opts[(opts.indexOf(e.hz) + 1) % opts.size]
                    save(); render(); pushConfig()
                }
            })
            row.addView(Button(this).apply {
                text = "モード"
                setOnClickListener { pickMode(e) }
            })
            row.addView(Button(this).apply {
                text = "削除"
                setOnClickListener { entries.remove(e); save(); render(); pushConfig() }
            })
            listBox.addView(row)
        }
        if (entries.isEmpty()) {
            listBox.addView(TextView(this).apply {
                text = "「アプリを追加」から対象を選んでね"
                setPadding(0, 32, 0, 0)
            })
        }
    }

    private var overlayView: TextView? = null

    private fun updateOverlay() {
        val wm = getSystemService(android.view.WindowManager::class.java)
        val prefs = getSharedPreferences("fi", MODE_PRIVATE)
        val want = prefs.getBoolean("overlay", false) &&
            android.provider.Settings.canDrawOverlays(this) &&
            (!prefs.getBoolean("overlayOnlySelected", false) || selectedAppActive)
        if (!want) {
            overlayView?.let { try { wm.removeView(it) } catch (_: Exception) {} }
            overlayView = null
            return
        }
        if (overlayView != null) return
        val tv = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0x66000000)
            setPadding(16, 8, 16, 8)
            textSize = 13f
            maxLines = 1
            text = "FI"
        }
        val lp = android.view.WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = 24; y = 120 }
        try { wm.addView(tv, lp); overlayView = tv } catch (_: Exception) {}
    }


    private var pillView: TextView? = null
    private val pillHide = Runnable {
        pillView?.let {
            try { getSystemService(android.view.WindowManager::class.java).removeView(it) }
            catch (_: Exception) {}
        }
        pillView = null
    }

    // Stock island doesn't render for us on this device; use a SolCube-style pill.
    private fun showIsland(title: String, content: String) {
        if (!getSharedPreferences("fi", MODE_PRIVATE).getBoolean("island", true)) return
        if (!android.provider.Settings.canDrawOverlays(this)) return
        val wm = getSystemService(android.view.WindowManager::class.java)
        val tv = pillView ?: TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 14f
            setPadding(36, 16, 36, 16)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(0xE6000000.toInt())
                cornerRadius = 100f
            }
        }.also { pillView = it }
        tv.text = "$title  $content"
        val lp = android.view.WindowManager.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            android.graphics.PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = 24 }
        try {
            if (tv.parent == null) wm.addView(tv, lp) else wm.updateViewLayout(tv, lp)
        } catch (_: Exception) {}
        handler.removeCallbacks(pillHide)
        handler.postDelayed(pillHide, 1800)
    }

    private fun openAutostart() {
        val screens = listOf(
            ComponentName("com.vivo.permissionmanager",
                "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.iqoo.secure",
                "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            ComponentName("com.iqoo.secure",
                "com.iqoo.secure.safeguard.PurviewTabActivity")
        )
        for (screen in screens) {
            try {
                startActivity(Intent().setComponent(screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Throwable) {}
        }
        startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            android.net.Uri.fromParts("package", packageName, null)))
    }

    private fun pickMode(e: Entry) {
        val labels = modes.map { if (it.first == 0) "補間なし（Hz固定のみ）" else "${it.first} → ${it.second} fps" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(e.label)
            .setItems(labels) { _, i ->
                e.src = modes[i].first; e.dst = modes[i].second
                save(); render(); pushConfig()
            }.show()
    }

    private fun pickApp() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
        val labels = apps.map { it.second }.toTypedArray()
        val search = EditText(this).apply { hint = "検索" }
        val list = ListView(this)
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, labels.toMutableList())
        list.adapter = adapter
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(search)
            addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1200))
        }
        val dialog = AlertDialog.Builder(this).setTitle("アプリを選択").setView(box).create()
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) { adapter.filter.filter(s) }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        list.setOnItemClickListener { _, _, pos, _ ->
            val label = adapter.getItem(pos)
            val app = apps.first { it.second == label }
            if (entries.none { it.pkg == app.first }) {
                entries.add(Entry(app.first, app.second, 60, 120))
                save(); render(); pushConfig()
            }
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun startService() {
        if (!Shizuku.pingBinder()) {
            statusView.text = "Shizukuが起動してない。先にShizukuを起動してね"
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1)
            statusView.text = "Shizukuの許可を出したら、もう一度「開始」を押してね"
            return
        }
        val args = Shizuku.UserServiceArgs(
            ComponentName(packageName, FiService::class.java.name)
        ).daemon(false).processNameSuffix("fi").debuggable(false).version(2)
        Shizuku.bindUserService(args, conn)
        running = true
        toggleBtn.text = "停止"
        statusView.text = "接続中…"
    }

    private fun stopService() {
        try { service?.destroy() } catch (_: Exception) {}
        val args = Shizuku.UserServiceArgs(
            ComponentName(packageName, FiService::class.java.name)
        ).daemon(false).processNameSuffix("fi").debuggable(false).version(2)
        try { Shizuku.unbindUserService(args, conn, true) } catch (_: Exception) {}
        service = null
        running = false
        toggleBtn.text = "開始"
        statusView.text = "停止中"
    }

    private fun pushConfig() {
        val s = service ?: return
        val arr = JSONArray()
        for (e in entries) arr.put(JSONObject().put("pkg", e.pkg).put("src", e.src).put("dst", e.dst).put("hz", e.hz))
        try { s.configure(JSONObject().put("games", arr).put("hzLock", getSharedPreferences("fi", MODE_PRIVATE).getBoolean("hzLock", true)).put("sr", getSharedPreferences("fi", MODE_PRIVATE).getBoolean("sr", false)).put("hot", getSharedPreferences("fi", MODE_PRIVATE).getInt("hot", 450)).put("manualHz", getSharedPreferences("fi", MODE_PRIVATE).getInt("manualHz", 0)).toString()) } catch (_: Exception) {}
    }

    private fun save() {
        val arr = JSONArray()
        for (e in entries) arr.put(JSONObject().put("pkg", e.pkg).put("label", e.label).put("src", e.src).put("dst", e.dst).put("hz", e.hz))
        getSharedPreferences("fi", MODE_PRIVATE).edit().putString("entries", arr.toString()).apply()
    }

    private fun load() {
        val raw = getSharedPreferences("fi", MODE_PRIVATE).getString("entries", "[]") ?: "[]"
        val arr = JSONArray(raw)
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            entries.add(Entry(o.getString("pkg"), o.getString("label"), o.getInt("src"), o.getInt("dst"), o.optInt("hz", 0)))
        }
    }
}
