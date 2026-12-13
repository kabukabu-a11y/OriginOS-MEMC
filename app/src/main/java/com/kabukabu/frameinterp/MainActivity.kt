package com.kabukabu.frameinterp

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.*
import com.kabukabu.frameinterp.Config.Entry
import rikka.shizuku.Shizuku

class MainActivity : Activity() {

    // src -1 = auto (picked from the measured FPS)
    private val modes = listOf(-1 to 0, 0 to 0, 30 to 60, 45 to 90, 48 to 144, 55 to 165, 60 to 120, 60 to 185)
    private var entries = mutableListOf<Entry>()
    private lateinit var listBox: LinearLayout
    private lateinit var statusView: TextView
    private lateinit var toggleBtn: Button
    private lateinit var diagView: TextView
    private var adjustBtn: Button? = null
    private val handler = Handler(Looper.getMainLooper())
    private val prefs get() = Config.prefs(this)

    private fun changed() { Config.save(this, entries); render(); WatchService.push(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        entries = Config.load(this)
        // Only touch the service when it is already running; auto-start is
        // handled at the end of onCreate. Otherwise merely opening the app
        // brings back the resident notification after a stop.
        if (WatchService.running) WatchService.send(this, "")
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 64, 48, 48)
        }
        root.addView(TextView(this).apply { text = "OriginOS-MEMC"; textSize = 26f })
        statusView = TextView(this).apply {
            text = tr("停止中", "Stopped"); setPadding(0, 16, 0, 16)
        }
        root.addView(statusView)
        toggleBtn = Button(this).apply {
            text = tr("開始", "Start")
            setOnClickListener { if (WatchService.running) stopService() else startService() }
        }
        root.addView(toggleBtn)
        root.addView(Button(this).apply { text = tr("アプリを追加", "Add app"); setOnClickListener { pickApp() } })
        root.addView(Button(this).apply {
            text = tr("プリセットを追加（原神/ブロスタ/クラロワ）", "Add presets (Genshin / Brawl Stars / Clash Royale)")
            setOnClickListener { addPresets() }
        })
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listBox)

        root.addView(check("hzLock", false,
            tr("補間中はリフレッシュレートも固定（vivo HiHz統合）", "Lock refresh rate during interpolation (vivo HiHz built in)")))
        root.addView(check("sr", false, tr("超解像（SR）もON（アプリ別設定が優先）", "Also turn on super resolution (per-app setting wins)")))
        root.addView(check("autoStart", false, tr("自動開始（起動時・アプリを開いた時）", "Start automatically (boot / app open)")))
        root.addView(CheckBox(this).apply {
            text = tr("FPSオーバーレイ表示", "FPS overlay")
            isChecked = prefs.getBoolean("overlay", false)
            setOnCheckedChangeListener { _, v ->
                prefs.edit().putBoolean("overlay", v).apply()
                if (v && !Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                }
            }
        })
        root.addView(check("overlayOnlySelected", false, tr("オーバーレイ: 選択したアプリでのみ表示", "Overlay: only in selected apps")))
        for ((key, label) in listOf(
            "showFps" to tr("オーバーレイ: FPS表示", "Overlay: FPS"),
            "showCpuTemp" to tr("オーバーレイ: CPU温度", "Overlay: CPU temp"),
            "showGpuTemp" to tr("オーバーレイ: GPU温度", "Overlay: GPU temp"),
            "showBattTemp" to tr("オーバーレイ: 電池温度", "Overlay: battery temp"),
            "showHz" to tr("オーバーレイ: リフレッシュレート", "Overlay: refresh rate")
        )) root.addView(check(key, true, label, push = false))
        root.addView(check("island", true, tr("ピル表示（補間の開始時に一瞬表示）", "Pill when interpolation starts"), push = false))

        // Thermal stop
        val hotLabel = TextView(this).apply { setPadding(0, 16, 0, 0) }
        fun hotText() { hotLabel.text = tr("高温停止: ", "Thermal stop: ") + "${prefs.getInt("hot", 450) / 10}℃ / " + hotSourceLabel(prefs.getString("hotSource", "battery")!!) }
        hotText()
        root.addView(hotLabel)
        root.addView(SeekBar(this).apply {
            max = 10
            progress = prefs.getInt("hot", 450) / 10 - 40
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, pr: Int, fromUser: Boolean) {
                    prefs.edit().putInt("hot", (40 + pr) * 10).apply(); hotText()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { WatchService.push(this@MainActivity) }
            })
        })
        root.addView(Button(this).apply {
            text = tr("高温停止に使う温度を選ぶ", "Choose which temperature to watch")
            setOnClickListener {
                val keys = listOf("battery", "cpu", "gpu", "max")
                AlertDialog.Builder(this@MainActivity)
                    .setItems(keys.map { hotSourceLabel(it) }.toTypedArray()) { _, i ->
                        prefs.edit().putString("hotSource", keys[i]).apply(); hotText(); WatchService.push(this@MainActivity)
                    }.show()
            }
        })

        // Manual Hz
        root.addView(TextView(this).apply { text = tr("手動Hz固定", "Manual Hz lock"); setPadding(0, 24, 0, 0) })
        val hzRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (hz in listOf(60, 90, 120, 144, 165)) {
            hzRow.addView(Button(this).apply {
                text = "$hz"
                setOnClickListener {
                    prefs.edit().putInt("manualHz", hz).apply()
                    WatchService.push(this@MainActivity)
                    statusView.text = tr("${hz}Hz固定を送信", "Sent ${hz}Hz lock")
                }
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        hzRow.addView(Button(this).apply {
            text = tr("解除", "Off")
            setOnClickListener {
                prefs.edit().putInt("manualHz", 0).apply()
                WatchService.push(this@MainActivity)
                statusView.text = tr("Hz固定を解除", "Hz lock released")
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(hzRow)

        root.addView(Button(this).apply {
            text = tr("元に戻す（Hz固定・補間・超解像を全部解除）", "Reset (release Hz lock, interpolation and SR)")
            setOnClickListener {
                WatchService.send(this@MainActivity, WatchService.ACTION_RESET)
                statusView.text = tr("解除した", "Reset done")
            }
        })

        // Background
        root.addView(TextView(this).apply {
            text = tr("自動起動を許可しておくと、再起動後やタスクキル後も復帰しやすくなる",
                "Allowing auto-start helps it come back after a reboot or task kill")
            setPadding(0, 16, 0, 0)
        })
        root.addView(Button(this).apply { text = tr("自動起動の設定を開く", "Open auto-start settings"); setOnClickListener { openAutostart() } })
        root.addView(Button(this).apply { text = tr("バックグラウンド自動動作をオン（Shizuku）", "Allow background run (Shizuku)"); setOnClickListener { enableBackground() } })
        root.addView(Button(this).apply {
            text = tr("前面アプリ検出をオン（ユーザー補助・Shizuku）", "Turn on app detection (accessibility, Shizuku)")
            setOnClickListener { enableAccessibility() }
        })

        // Battery conditions
        root.addView(check("chargingOnly", false, tr("充電中だけ補間する", "Interpolate only while charging")))
        val battLabel = TextView(this).apply { setPadding(0, 16, 0, 0) }
        fun battText() {
            val v = prefs.getInt("battStop", 0)
            battLabel.text = tr("電池残量で停止: ", "Stop at battery level: ") +
                (if (v == 0) tr("なし", "off") else "$v%")
        }
        battText(); root.addView(battLabel)
        root.addView(SeekBar(this).apply {
            max = 10; progress = prefs.getInt("battStop", 0) / 5
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, pr: Int, fromUser: Boolean) {
                    prefs.edit().putInt("battStop", pr * 5).apply(); battText()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { WatchService.push(this@MainActivity) }
            })
        })
        root.addView(check("sessionFps", false,
            tr("プレイ記録に平均FPSを記録（計測負荷あり）", "Record average FPS in play sessions (adds measurement load)")))
        root.addView(check("gradualThrottle", false,
            tr("高温時は段階的にモードを下げる（60→120→45→90→30→60）",
                "Lower the mode step by step when hot (60→120→45→90→30→60)")))
        root.addView(check("ecoRewrite", true,
            tr("ecosystemのswitchStateを3に書き換える（補間が戻される端末向け）",
                "Rewrite ecosystem switchState to 3 (for devices that reset interpolation)")))
        root.addView(check("rootMode", false,
            tr("rootモード（Shizukuなしでsuで動かす）", "Root mode (run via su, no Shizuku)"), push = false))
        // Usage profiles
        val profLabel = TextView(this).apply { setPadding(0, 16, 0, 0) }
        fun profText() {
            profLabel.text = tr("プロファイル: ", "Profile: ") + when (Config.profile(this)) {
                1 -> tr("自宅（高画質・上限120fps）", "Home (quality, cap 120fps)")
                2 -> tr("外出（省電力・上限90fps）", "Out (power saving, cap 90fps)")
                else -> tr("通常", "Normal")
            }
        }
        profText(); root.addView(profLabel)
        val profRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val profW = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        for ((idx, label) in listOf(0 to tr("通常", "Normal"), 1 to tr("自宅", "Home"), 2 to tr("外出", "Out"))) {
            profRow.addView(Button(this).apply {
                text = label
                setOnClickListener {
                    Config.switchProfile(this@MainActivity, idx); profText()
                    WatchService.push(this@MainActivity); recreate()
                }
            }, profW)
        }
        root.addView(profRow)
        root.addView(Button(this).apply {
            text = tr("前面アプリを一時的にテスト適用（60→120）", "Test-apply to foreground app (60→120)")
            setOnClickListener {
                WatchService.testForeground(this@MainActivity)
                statusView.text = WatchService.message
            }
        })
        root.addView(Button(this).apply {
            fun label() {
                text = tr("通知の3つ目のボタン: ", "3rd notification button: ") +
                    if (prefs.getString("notifThird", "sr") == "hz")
                        tr("今回だけHz固定切替", "Toggle Hz lock once")
                    else tr("今回だけSR切替", "Toggle SR once")
            }
            label()
            setOnClickListener {
                val next = if (prefs.getString("notifThird", "sr") == "hz") "sr" else "hz"
                prefs.edit().putString("notifThird", next).apply(); label()
            }
        })
        root.addView(Button(this).apply {
            fun label() {
                val v = prefs.getInt("hotGuard", 0)
                text = tr("高温停止ガード: ", "Hot-stop guard: ") +
                    if (v == 0) tr("なし", "off") else tr("${v}回で再開しない", "stop resuming after $v")
            }
            label()
            setOnClickListener {
                choose(listOf(0, 2, 3, 5),
                    { if (it == 0) tr("なし", "off") else tr("${it}回で再開しない", "stop resuming after $it") }) {
                    prefs.edit().putInt("hotGuard", it).apply(); label(); WatchService.push(this@MainActivity)
                }
            }
        })
        // Intent API token
        if ((prefs.getString("apiToken", "") ?: "").isEmpty())
            prefs.edit().putString("apiToken", newToken()).apply()
        val tokenLabel = TextView(this).apply { setPadding(0, 16, 0, 0) }
        fun tokenText() {
            tokenLabel.text = tr("Intent APIトークン: ", "Intent API token: ") + prefs.getString("apiToken", "")
        }
        tokenText(); root.addView(tokenLabel)
        val tokenRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        tokenRow.addView(Button(this).apply {
            text = tr("トークンをコピー", "Copy token")
            setOnClickListener { copy(prefs.getString("apiToken", "") ?: ""); toast(tr("クリップボードにコピーした", "Copied to clipboard")) }
        }, profW)
        tokenRow.addView(Button(this).apply {
            text = tr("トークンを再生成", "Regenerate token")
            setOnClickListener { prefs.edit().putString("apiToken", newToken()).apply(); tokenText() }
        }, profW)
        root.addView(tokenRow)
        // One-session controls, same as the notification actions.
        val onceRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val onceW = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        onceRow.addView(Button(this).apply {
            text = tr("自動モード再計測", "Re-measure auto")
            setOnClickListener { WatchService.send(this@MainActivity, WatchService.ACTION_REMEASURE) }
        }, onceW)
        onceRow.addView(Button(this).apply {
            text = tr("今回だけSR切替", "Toggle SR once")
            setOnClickListener { WatchService.send(this@MainActivity, WatchService.ACTION_TOGGLE_SR) }
        }, onceW)
        onceRow.addView(Button(this).apply {
            text = tr("今回だけHz固定切替", "Toggle Hz lock once")
            setOnClickListener { WatchService.send(this@MainActivity, WatchService.ACTION_TOGGLE_HZ) }
        }, onceW)
        root.addView(onceRow)
        root.addView(Button(this).apply {
            text = tr("プレイ記録をモード別に比較", "Compare play sessions by mode")
            setOnClickListener { sessionCompareDialog() }
        })
        val graphRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        graphRow.addView(Button(this).apply {
            text = tr("温度/FPS推移グラフ", "Temp/FPS graph")
            setOnClickListener { sessionGraphDialog() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        graphRow.addView(Button(this).apply {
            text = tr("プレイ記録CSVをコピー", "Copy sessions CSV")
            setOnClickListener { copy(sessionsCsv()); toast(tr("クリップボードにコピーした", "Copied to clipboard")) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(graphRow)
        // Overlay adjust: touches pass through to the game except while
        // position-adjust mode is on.
        root.addView(Button(this).apply {
            adjustBtn = this
            fun label() {
                text = if (WatchService.overlayAdjust)
                    tr("位置調整中（ドラッグで移動・もう一度押すと終了）", "Adjusting position (drag to move, tap again to finish)")
                else tr("オーバーレイ位置調整", "Adjust overlay position")
            }
            label()
            setOnClickListener {
                if (!WatchService.running) {
                    statusView.text = tr("先に開始してShizukuに接続してね", "Start first so Shizuku is connected")
                    return@setOnClickListener
                }
                val on = !WatchService.overlayAdjust
                if (on) prefs.edit().putBoolean("overlay", true).apply()
                WatchService.sendAdjust(this@MainActivity, on)
                label()
            }
        })
        val ovLabel = TextView(this)
        fun ovText() { ovLabel.text = tr("オーバーレイ文字サイズ: ", "Overlay text size: ") + prefs.getInt("overlaySize", 13) +
            " / " + tr("背景の濃さ: ", "Background opacity: ") + prefs.getInt("overlayAlpha", 40) + "%" }
        ovText(); root.addView(ovLabel)
        root.addView(SeekBar(this).apply {
            max = 12; progress = prefs.getInt("overlaySize", 13) - 10
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, pr: Int, fromUser: Boolean) {
                    prefs.edit().putInt("overlaySize", 10 + pr).apply(); ovText()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })
        root.addView(SeekBar(this).apply {
            max = 10; progress = prefs.getInt("overlayAlpha", 40) / 10
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, pr: Int, fromUser: Boolean) {
                    prefs.edit().putInt("overlayAlpha", pr * 10).apply(); ovText()
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        })

        // Sharing
        val shareRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        shareRow.addView(Button(this).apply {
            text = tr("設定を書き出し", "Export settings")
            setOnClickListener { copy(Config.export(this@MainActivity)); toast(tr("クリップボードにコピーした", "Copied to clipboard")) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        shareRow.addView(Button(this).apply {
            text = tr("設定を読み込み", "Import settings")
            setOnClickListener { importDialog() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(shareRow)
        root.addView(Button(this).apply {
            text = tr("診断情報をコピー（Issue用）", "Copy diagnostics (for issues)")
            setOnClickListener { copyDiagnostics() }
        })
        root.addView(Button(this).apply {
            text = tr("GitHubでIssueを報告", "Report an issue on GitHub")
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/kabukabu-a11y/OriginOS-MEMC/issues/new")))
            }
        })
        diagView = TextView(this).apply { setPadding(0, 24, 0, 0); textSize = 13f }
        root.addView(diagView)
        root.addView(TextView(this).apply {
            text = tr("フレーム補間とFPS/温度読み取りの仕組みは SolCube（HerrKaizer）由来です。",
                "Frame interpolation and FPS/temperature reading are based on SolCube by HerrKaizer.")
            setPadding(0, 24, 0, 0); textSize = 13f
        })
        root.addView(Button(this).apply {
            text = "SolCube (GitHub)"
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/HerrKaizer/SolCube"))) }
        })
        val upd = prefs.getString("updateAvailable", "") ?: ""
        if (upd.isNotEmpty()) root.addView(Button(this).apply {
            text = tr("新しいバージョン v$upd がある（GitHub）", "New version v$upd available (GitHub)")
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW,
                Uri.parse(prefs.getString("updateUrl", null)
                    ?: "https://github.com/kabukabu-a11y/OriginOS-MEMC/releases"))) }
        })

        setContentView(ScrollView(this).apply { addView(root) })
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
        render()
        if (prefs.getBoolean("autoStart", false) && !prefs.getBoolean("manualStop", false) && !WatchService.running) startService()
    }

    override fun onResume() {
        super.onResume()
        WatchService.diagVisible = true
        handler.post(refresh)
    }

    override fun onPause() {
        // Leaving the app ends adjust mode, so the overlay never keeps
        // swallowing game touches because it was left on.
        if (WatchService.overlayAdjust) {
            WatchService.sendAdjust(this, false)
            adjustBtn?.text = tr("オーバーレイ位置調整", "Adjust overlay position")
        }
        WatchService.diagVisible = false
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    private val refresh = object : Runnable {
        override fun run() {
            diagView.text = diagText()
            toggleBtn.text = if (WatchService.running) tr("停止", "Stop") else tr("開始", "Start")
            if (WatchService.message.isNotEmpty()) statusView.text = WatchService.message
            handler.postDelayed(this, 1000)
        }
    }

    private fun check(key: String, def: Boolean, label: String, push: Boolean = true) = CheckBox(this).apply {
        text = label
        isChecked = prefs.getBoolean(key, def)
        setOnCheckedChangeListener { _, v ->
            prefs.edit().putBoolean(key, v).apply()
            if (push) WatchService.push(this@MainActivity)
        }
    }

    private fun hotSourceLabel(k: String) = when (k) {
        "cpu" -> tr("CPU温度", "CPU temp")
        "gpu" -> tr("GPU温度", "GPU temp")
        "max" -> tr("一番高い温度", "Highest of all")
        else -> tr("電池温度", "Battery temp")
    }

    private fun diagText(): String {
        val sb = StringBuilder()
        val st0 = WatchService.status
        sb.append(tr("現在のHz: ", "Current Hz: ")).append(st0?.optInt("hz") ?: 0).append("\n")
        sb.append("Shizuku: ").append(if (Shizuku.pingBinder()) tr("起動中", "running") else tr("停止", "stopped")).append("\n")
        sb.append(tr("前面アプリ検出: ", "App detection: "))
            .append(if (AppSwitchService.instance != null) tr("ユーザー補助", "accessibility") else "dumpsys").append("\n")
        val o = WatchService.status
        if (o == null) {
            sb.append(tr("補間サービス: 未接続", "Interpolation service: not connected"))
            return sb.toString()
        }
        sb.append(tr("対象: ", "Target: ")).append(o.optString("game")).append(" pid=").append(o.optInt("pid"))
        if (o.optBoolean("autoPending")) sb.append(tr(" 自動: 計測中", " auto: measuring"))
        else sb.append(" ").append(o.optInt("src")).append("→").append(o.optInt("dst"))
        if (o.optBoolean("auto")) sb.append(tr("（自動）", " (auto)"))
        sb.append("\nfi=").append(o.optString("fi"))
        sb.append("\ngpu=").append(o.optString("gpu"))
        sb.append("\n").append(tr("電池温度: ", "Battery: ")).append(o.optInt("battery") / 10.0).append("℃")
        val cpuT = o.optInt("cpuTemp", -1); val gpuT = o.optInt("gpuTemp", -1)
        if (cpuT > 0) sb.append(" CPU: ").append(cpuT).append("℃")
        if (gpuT > 0) sb.append(" GPU: ").append(gpuT).append("℃")
        val fps = o.optInt("fps", -1)
        if (fps >= 0) sb.append("\nFPS: ").append(fps)
        val pr = o.optString("pauseReason")
        if (pr.isNotEmpty()) sb.append("\n").append(when (pr) {
            "battery" -> tr("電池条件で停止中", "Paused (battery condition)")
            "hot" -> tr("高温停止中", "Paused (hot)")
            "hotGuard" -> tr("高温停止（再開しない）", "Hot stop (no resume)")
            else -> pr
        })
        if (o.optBoolean("compatMaybe")) sb.append("\n").append(tr("非対応端末の可能性（rmsが見つからない）", "Possibly unsupported device (no rms found)"))
        if (!o.optBoolean("hasFiKey", true)) sb.append("\n").append(tr(
            "gamecube_frame_interpolationキーがまだない（GameCubeの補間を一度使うと作られる）",
            "No gamecube_frame_interpolation key yet (created after using GameCube interpolation once)"))
        val eco = o.optInt("ecoState", -999)
        if (eco > -999) sb.append("\n").append(tr("ecosystem switchState: ", "Ecosystem switchState: "))
            .append(eco).append(" (").append(o.optString("ecoNs")).append(")")
        val sv = o.optString("settingsVia")
        if (sv.isNotEmpty()) sb.append("\n").append(tr("設定読み取り: ", "Settings read via: ")).append(sv)
        val cc = o.optInt("conflictCount")
        if (cc > 0) sb.append("\n").append(tr("競合による上書き回数: ", "Conflict overwrites: ")).append(cc)
        val ce = o.optString("configError")
        if (ce.isNotEmpty()) sb.append("\n").append(tr("設定エラー: ", "Config error: ")).append(ce)
        if (o.optBoolean("throttled")) sb.append("\n").append(tr("高温のためモードを下げている", "Mode lowered due to heat"))
        sb.append("\n").append(tr("電池: ", "Battery: ")).append(o.optInt("battLevel")).append("%")
        if (o.optBoolean("charging")) sb.append(tr("（充電中）", " (charging)"))
        val sessions = try { org.json.JSONArray(prefs.getString("sessions", "[]")) } catch (_: Exception) { org.json.JSONArray() }
        if (sessions.length() > 0) {
            sb.append("\n\n").append(tr("プレイ記録（新しい順）", "Play sessions (newest first)"))
            for (i in sessions.length() - 1 downTo maxOf(0, sessions.length() - 5)) {
                val x = sessions.getJSONObject(i)
                sb.append("\n").append(x.optString("pkg")).append(" ").append(x.optInt("src")).append("→").append(x.optInt("dst"))
                    .append(" avg ").append(x.optInt("avgFps").let { if (it < 0) "-" else "$it" }).append("fps")
                    .append(" max ").append(x.optDouble("maxTemp")).append("℃")
                    .append(" ").append(x.optLong("fiSec")).append("s")
                    .append(tr(" 高温停止", " hot-stops ")).append(x.optInt("hotStops"))
            }
        }
        return sb.toString()
    }

    private fun copy(text: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("OriginOS-MEMC", text))
    }
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    /** Aggregate saved sessions per game+mode: count, average FPS,
     *  highest temperature, total interpolation time, hot stops. */
    private fun sessionCompareDialog() {
        val sessions = try { org.json.JSONArray(prefs.getString("sessions", "[]")) }
            catch (_: Exception) { org.json.JSONArray() }
        if (sessions.length() == 0) {
            toast(tr("プレイ記録がまだない", "No play sessions yet")); return
        }
        data class Agg(var count: Int = 0, var fpsSum: Long = 0, var fpsCount: Int = 0,
                       var maxTemp: Double = 0.0, var fiSec: Long = 0, var hotStops: Int = 0)
        val byKey = linkedMapOf<String, Agg>()
        for (i in 0 until sessions.length()) {
            val x = sessions.getJSONObject(i)
            val label = entries.firstOrNull { it.pkg == x.optString("pkg") }?.label ?: x.optString("pkg")
            val key = label + " " + x.optInt("src") + "→" + x.optInt("dst")
            val a = byKey.getOrPut(key) { Agg() }
            a.count++
            val fps = x.optInt("avgFps", -1)
            if (fps >= 0) { a.fpsSum += fps; a.fpsCount++ }
            a.maxTemp = maxOf(a.maxTemp, x.optDouble("maxTemp"))
            a.fiSec += x.optLong("fiSec")
            a.hotStops += x.optInt("hotStops")
        }
        val text = byKey.entries.joinToString("\n\n") { (key, a) ->
            key + "\n" +
                tr("回数: ", "Sessions: ") + a.count +
                " / " + tr("平均FPS: ", "Avg FPS: ") +
                (if (a.fpsCount > 0) (a.fpsSum / a.fpsCount).toString() else "-") +
                "\n" + tr("最高温度: ", "Max temp: ") + a.maxTemp + "℃" +
                " / " + tr("補間時間: ", "Interpolation time: ") + a.fiSec + "s" +
                " / " + tr("高温停止", "hot-stops") + " " + a.hotStops
        }
        val tv = TextView(this).apply { this.text = text; setPadding(48, 32, 48, 32); textSize = 15f }
        AlertDialog.Builder(this)
            .setTitle(tr("プレイ記録をモード別に比較", "Compare play sessions by mode"))
            .setView(ScrollView(this).apply { addView(tv) })
            .setPositiveButton("OK", null)
            .show()
    }

    private fun newToken(): String {
        val bytes = ByteArray(12)
        java.security.SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    /** Temperature/FPS series of the newest session that has one. */
    private fun sessionGraphDialog() {
        val sessions = try { org.json.JSONArray(prefs.getString("sessions", "[]")) }
            catch (_: Exception) { org.json.JSONArray() }
        var series: org.json.JSONArray? = null
        var title = ""
        for (i in sessions.length() - 1 downTo 0) {
            val x = sessions.getJSONObject(i)
            val ser = x.optJSONArray("series")
            if (ser != null && ser.length() >= 2) {
                series = ser
                title = (entries.firstOrNull { it.pkg == x.optString("pkg") }?.label
                    ?: x.optString("pkg")) + " " + x.optInt("src") + "→" + x.optInt("dst")
                break
            }
        }
        val ser = series
        if (ser == null) { toast(tr("推移データがまだない（30秒ごとに記録）", "No series data yet (recorded every 30s)")); return }
        val pts = (0 until ser.length()).map {
            val a = ser.getJSONArray(it)
            Triple(a.optLong(0), a.optInt(1) / 10f, a.optInt(2))
        }
        val view = object : android.view.View(this) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                super.onDraw(canvas)
                val w = width.toFloat(); val h = height.toFloat()
                val pad = 48f
                val maxSec = maxOf(pts.last().first, 1L).toFloat()
                val maxTemp = maxOf(pts.maxOf { it.second }, 50f)
                val maxFps = maxOf(pts.maxOf { it.third }, 60).toFloat()
                fun x(sec: Long) = pad + (w - pad * 2) * sec / maxSec
                val axis = android.graphics.Paint().apply { color = Color.GRAY; strokeWidth = 2f }
                canvas.drawLine(pad, h - pad, w - pad, h - pad, axis)
                canvas.drawLine(pad, pad, pad, h - pad, axis)
                val textPaint = android.graphics.Paint().apply { color = Color.GRAY; textSize = 30f }
                canvas.drawText(tr("温度(赤) / FPS(青)", "Temp (red) / FPS (blue)"), pad, 36f, textPaint)
                canvas.drawText("${pts.last().first}s", w - pad - 80f, h - 12f, textPaint)
                val tempPaint = android.graphics.Paint().apply {
                    color = Color.RED; strokeWidth = 4f; style = android.graphics.Paint.Style.STROKE }
                val fpsPaint = android.graphics.Paint().apply {
                    color = Color.BLUE; strokeWidth = 4f; style = android.graphics.Paint.Style.STROKE }
                val tempPath = android.graphics.Path(); val fpsPath = android.graphics.Path()
                pts.forEachIndexed { i, pt ->
                    val tx = x(pt.first)
                    val ty = h - pad - (h - pad * 2) * pt.second / maxTemp
                    if (i == 0) tempPath.moveTo(tx, ty) else tempPath.lineTo(tx, ty)
                    if (pt.third >= 0) {
                        val fy = h - pad - (h - pad * 2) * pt.third / maxFps
                        if (fpsPath.isEmpty) fpsPath.moveTo(tx, fy) else fpsPath.lineTo(tx, fy)
                    }
                }
                canvas.drawPath(tempPath, tempPaint)
                canvas.drawPath(fpsPath, fpsPaint)
            }
        }
        view.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 700)
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(view)
            .setPositiveButton("OK", null)
            .show()
    }

    private fun sessionsCsv(): String {
        val sessions = try { org.json.JSONArray(prefs.getString("sessions", "[]")) }
            catch (_: Exception) { org.json.JSONArray() }
        val sb = StringBuilder("pkg,src,dst,avgFps,maxTemp,fiSec,hotStops,sec,tempC,fps\n")
        for (i in 0 until sessions.length()) {
            val x = sessions.getJSONObject(i)
            val base = listOf(x.optString("pkg"), x.optInt("src"), x.optInt("dst"),
                x.optInt("avgFps"), x.optDouble("maxTemp"), x.optLong("fiSec"), x.optInt("hotStops"))
                .joinToString(",")
            val ser = x.optJSONArray("series")
            if (ser == null || ser.length() == 0) sb.append(base).append(",,,\n")
            else for (j in 0 until ser.length()) {
                val a = ser.getJSONArray(j)
                sb.append(base).append(",").append(a.optLong(0)).append(",")
                    .append(a.optInt(1) / 10.0).append(",").append(a.optInt(2)).append("\n")
            }
        }
        return sb.toString()
    }

    private fun copyDiagnostics() {
        val s = WatchService.service
        Thread {
            val os = try { s?.shell("getprop ro.vivo.os.build.display.id; getprop ro.vivo.product.version") } catch (_: Exception) { null }
            // HAL temperature lines help identify device-specific mType
            // numbers when CPU/GPU temps come back as -1 in issue reports.
            val hal = try {
                s?.shell("dumpsys thermalservice | grep -E 'Temperature\\{mValue' | head -12")
            } catch (_: Exception) { null }
            val ver = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "?" }
            val text = buildString {
                append("OriginOS-MEMC ").append(ver).append("\n")
                append("Device: ").append(Build.MANUFACTURER).append(" ").append(Build.MODEL).append(" (").append(Build.DEVICE).append(")\n")
                append("Android: ").append(Build.VERSION.RELEASE).append(" / SDK ").append(Build.VERSION.SDK_INT).append("\n")
                append("Build: ").append(Build.DISPLAY).append("\n")
                if (!os.isNullOrBlank()) append("OriginOS: ").append(os.replace("\n", " / ")).append("\n")
                append("hzLock=").append(prefs.getBoolean("hzLock", false))
                append(" sr=").append(prefs.getBoolean("sr", false))
                append(" hot=").append(prefs.getInt("hot", 450)).append("/").append(prefs.getString("hotSource", "battery")).append("\n")
                append("Apps: ").append(entries.joinToString { "${it.pkg} ${Config.modeLabel(it.src, it.dst)}" + if (it.hz > 0) " ${it.hz}Hz" else "" }).append("\n")
                append(diagText())
                if (!hal.isNullOrBlank()) append("\nThermal HAL:\n").append(hal)
            }
            handler.post { copy(text); toast(tr("診断情報をコピーした", "Diagnostics copied")) }
        }.start()
    }

    private fun importDialog() {
        val input = EditText(this).apply {
            hint = tr("書き出したJSONを貼り付け", "Paste exported JSON")
            val clip = getSystemService(ClipboardManager::class.java).primaryClip
            if (clip != null && clip.itemCount > 0) setText(clip.getItemAt(0).coerceToText(this@MainActivity))
        }
        AlertDialog.Builder(this)
            .setTitle(tr("設定を読み込み", "Import settings"))
            .setView(input)
            .setPositiveButton("OK") { _, _ ->
                if (Config.import(this, input.text.toString())) {
                    WatchService.push(this)
                    toast(tr("読み込んだ", "Imported"))
                    recreate() // reflect checkboxes immediately
                } else toast(tr("読み込めなかった", "Could not import"))
            }
            .setNegativeButton(tr("キャンセル", "Cancel"), null)
            .show()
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
            } catch (_: Exception) { continue } // installed apps only
            entries.add(Entry(pkg, label, src, dst)); added++
        }
        changed()
        statusView.text = if (added > 0) tr("プリセット${added}件追加", "Added $added presets") else tr("プリセットは追加済み", "Presets already added")
    }

    private fun enableBackground() {
        val s2 = WatchService.service
        if (s2 == null) { statusView.text = tr("先に開始してShizukuに接続してね", "Start first so Shizuku is connected"); return }
        Thread {
            val out = try { s2.shell(
                "appops set $packageName RUN_IN_BACKGROUND allow; " +
                "appops set $packageName RUN_ANY_IN_BACKGROUND allow; " +
                "dumpsys deviceidle whitelist +$packageName; " +
                "cmd appops set $packageName AUTO_START allow 2>/dev/null; " +
                "settings put global app_auto_start_$packageName 1 2>/dev/null; echo done"
            ) } catch (e: Exception) { "error: $e" }
            handler.post { statusView.text = tr("バックグラウンド自動動作: ", "Background run: ") + out }
        }.start()
    }

    private fun enableAccessibility() {
        val s2 = WatchService.service
        if (s2 == null) {
            // No Shizuku yet: let the user turn it on by hand.
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return
        }
        val me = "$packageName/${AppSwitchService::class.java.name}"
        Thread {
            val out = try {
                val cur = s2.shell("settings get secure enabled_accessibility_services").trim()
                val list = if (cur.isEmpty() || cur == "null") me
                    else if (cur.split(':').contains(me)) cur else "$cur:$me"
                val esc = list.replace(":", "\\:")
                s2.shell("content insert --uri content://settings/secure --bind name:s:enabled_accessibility_services --bind 'value:s:$esc'; " +
                        "content insert --uri content://settings/secure --bind name:s:accessibility_enabled --bind value:i:1; echo done")
            } catch (e: Exception) { "error: $e" }
            handler.post {
                statusView.text = tr("前面アプリ検出: ", "App detection: ") + out
                handler.postDelayed({
                    if (AppSwitchService.instance == null) startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                }, 1500)
            }
        }.start()
    }

    private fun render() {
        listBox.removeAllViews()
        for (e in entries) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 20, 0, 20)
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(top)
            val icon = ImageView(this)
            try { icon.setImageDrawable(packageManager.getApplicationIcon(e.pkg)) } catch (_: Exception) {}
            top.addView(icon, LinearLayout.LayoutParams(96, 96))
            val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 0, 0, 0) }
            texts.addView(TextView(this).apply { text = e.label; textSize = 17f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            val extra = buildList {
                if (e.hz > 0) add(tr("${e.hz}Hz固定", "${e.hz}Hz lock"))
                if (e.sr == 1) add(tr("超解像ON", "SR on")) else if (e.sr == 0) add(tr("超解像OFF", "SR off"))
                if (e.hot > 0) add(tr("${e.hot / 10}℃で停止", "stop at ${e.hot / 10}℃"))
                if (e.autoDelay > 0) add(tr("自動計測まで${e.autoDelay}秒待ち", "auto measure after ${e.autoDelay}s"))
                if (e.delay > 0) add(tr("起動後${e.delay}秒待ち", "start after ${e.delay}s"))
                if (e.battDst > 0) add(tr("電池少: ${e.battSrc}→${e.battDst}", "low battery: ${e.battSrc}→${e.battDst}"))
                if (e.chargeDst > 0) add(tr("充電中: ${e.chargeSrc}→${e.chargeDst}", "charging: ${e.chargeSrc}→${e.chargeDst}"))
            }
            texts.addView(TextView(this).apply {
                text = Config.modeLabel(e.src, e.dst) + extra.joinToString("") { " / $it" }
                setTextColor(Color.GRAY)
            })
            top.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            texts.setOnClickListener {
                packageManager.getLaunchIntentForPackage(e.pkg)?.let { startActivity(it) }
            }
            val btns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val bw = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            btns.addView(Button(this).apply { text = tr("モード", "Mode"); setOnClickListener { pickMode(e) } }, bw)
            btns.addView(Button(this).apply { text = tr("詳細", "More"); setOnClickListener { pickDetail(e) } }, bw)
            btns.addView(Button(this).apply {
                text = tr("削除", "Remove")
                setOnClickListener { entries.remove(e); changed() }
            }, bw)
            row.addView(btns)
            listBox.addView(row)
        }
        if (entries.isEmpty()) {
            listBox.addView(TextView(this).apply {
                text = tr("「アプリを追加」から対象を選んでね", "Add an app to get started")
                setPadding(0, 32, 0, 0)
            })
        }
    }

    private fun pickDetail(e: Entry) {
        val items = arrayOf(
            tr("Hz固定: ", "Hz lock: ") + (if (e.hz > 0) "${e.hz}" else tr("なし", "none")),
            tr("超解像: ", "Super resolution: ") + when (e.sr) { 1 -> "ON"; 0 -> "OFF"; else -> tr("全体設定に従う", "follow global") },
            tr("高温停止: ", "Thermal stop: ") + (if (e.hot > 0) "${e.hot / 10}℃" else tr("全体設定に従う", "follow global")),
            tr("自動モード計測開始まで: ", "Auto measure delay: ") +
                (if (e.autoDelay > 0) tr("${e.autoDelay}秒", "${e.autoDelay}s") else tr("なし", "none")),
            tr("起動後ディレイ（固定モード）: ", "Start delay (fixed mode): ") +
                (if (e.delay > 0) tr("${e.delay}秒", "${e.delay}s") else tr("なし", "none")),
            tr("電池残量少のとき: ", "On low battery: ") +
                (if (e.battDst > 0) "${e.battSrc}→${e.battDst}" else tr("停止（全体設定）", "stop (global)")),
            tr("充電中のモード: ", "Mode while charging: ") +
                (if (e.chargeDst > 0) "${e.chargeSrc}→${e.chargeDst}" else tr("通常モード", "normal mode"))
        )
        AlertDialog.Builder(this).setTitle(e.label).setItems(items) { _, i ->
            when (i) {
                0 -> choose(listOf(0, 60, 90, 120, 144, 165, 185), { if (it == 0) tr("なし", "none") else "$it Hz" }) { e.hz = it; changed() }
                1 -> choose(listOf(-1, 1, 0), { when (it) { 1 -> "ON"; 0 -> "OFF"; else -> tr("全体設定に従う", "follow global") } }) { e.sr = it; changed() }
                2 -> choose(listOf(0) + (40..50).map { it * 10 }, { if (it == 0) tr("全体設定に従う", "follow global") else "${it / 10}℃" }) { e.hot = it; changed() }
                3 -> choose(listOf(0, 5, 10, 15, 20, 30, 45, 60),
                    { if (it == 0) tr("なし", "none") else tr("${it}秒", "${it}s") }) { e.autoDelay = it; changed() }
                4 -> choose(listOf(0, 3, 5, 10, 15, 20, 30),
                    { if (it == 0) tr("なし", "none") else tr("${it}秒", "${it}s") }) { e.delay = it; changed() }
                5 -> choose(listOf(0 to 0, 45 to 90, 30 to 60),
                    { if (it.second == 0) tr("停止（全体設定）", "stop (global)") else "${it.first}→${it.second}" }) {
                    e.battSrc = it.first; e.battDst = it.second; changed() }
                6 -> choose(listOf(0 to 0, 60 to 120, 45 to 90, 30 to 60),
                    { if (it.second == 0) tr("通常モード", "normal mode") else "${it.first}→${it.second}" }) {
                    e.chargeSrc = it.first; e.chargeDst = it.second; changed() }
            }
        }.show()
    }

    private fun <T> choose(opts: List<T>, label: (T) -> String, done: (T) -> Unit) {
        AlertDialog.Builder(this).setItems(opts.map(label).toTypedArray()) { _, i -> done(opts[i]) }.show()
    }

    private fun openAutostart() {
        val screens = listOf(
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.safeguard.PurviewTabActivity")
        )
        for (screen in screens) {
            try { startActivity(Intent().setComponent(screen).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); return } catch (_: Throwable) {}
        }
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    }

    private fun pickMode(e: Entry) {
        val labels = modes.map {
            when (it.first) {
                -1 -> tr("自動（実際のFPSから選ぶ）", "Auto (pick from measured FPS)")
                0 -> tr("補間なし（Hz固定のみ）", "No interpolation (Hz lock only)")
                else -> "${it.first} → ${it.second} fps"
            }
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(e.label)
            .setItems(labels) { _, i -> e.src = modes[i].first; e.dst = modes[i].second; changed() }
            .show()
    }

    private fun pickApp() {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = packageManager.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
        val search = EditText(this).apply { hint = tr("検索", "Search") }
        val list = ListView(this)
        var filtered = apps
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, apps.map { it.second }.toMutableList())
        list.adapter = adapter
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(search)
            addView(list, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1200))
        }
        val dialog = AlertDialog.Builder(this).setTitle(tr("アプリを選択", "Choose an app")).setView(box).create()
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                val q = s?.toString()?.lowercase() ?: ""
                filtered = if (q.isEmpty()) apps else apps.filter { it.second.lowercase().contains(q) || it.first.lowercase().contains(q) }
                adapter.clear(); adapter.addAll(filtered.map { it.second }); adapter.notifyDataSetChanged()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        list.setOnItemClickListener { _, _, pos, _ ->
            val app = filtered[pos]
            if (entries.none { it.pkg == app.first }) {
                entries.add(Entry(app.first, app.second, 60, 120))
                changed()
            }
            dialog.dismiss()
        }
        dialog.show()
    }

    private fun startService() {
        if (WatchService.rootMode(this)) {
            WatchService.send(this, WatchService.ACTION_START)
            statusView.text = tr("接続中…", "Connecting…")
            return
        }
        if (!Shizuku.pingBinder()) {
            statusView.text = tr("Shizukuが起動してない。先にShizukuを起動してね", "Shizuku is not running. Start Shizuku first")
            return
        }
        if (Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(1)
            statusView.text = tr("Shizukuの許可を出したら、もう一度「開始」を押してね", "Grant Shizuku permission, then tap Start again")
            return
        }
        WatchService.send(this, WatchService.ACTION_START)
        statusView.text = tr("接続中…", "Connecting…")
    }

    private fun stopService() {
        WatchService.send(this, WatchService.ACTION_STOP)
        statusView.text = tr("停止中", "Stopped")
    }
}
