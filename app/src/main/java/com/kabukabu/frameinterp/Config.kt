package com.kabukabu.frameinterp

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

fun tr(ja: String, en: String): String {
    val lang = Config.langOverride ?: Locale.getDefault().language
    if (lang == "ja") return ja
    val idx = when (lang) {
        "zh" -> 0; "id", "in" -> 1; "hi" -> 2; "pt" -> 3; "es" -> 4; "ru" -> 5
        else -> return en
    }
    I18n.table[ja]?.getOrNull(idx)?.let { return it }
    // Template strings: numbers in the source become '#' in the table key.
    // A dotted version (v1.18.0) is one number, not three: with a single
    // optional fraction the key became "v#.#" and never matched "v#",
    // so version notices fell back to English in zh/id/hi/pt/es/ru.
    val nums = Regex("[0-9]+(?:\\.[0-9]+)*").findAll(ja).map { it.value }.toList()
    if (nums.isNotEmpty()) {
        val key = ja.replace(Regex("[0-9]+(?:\\.[0-9]+)*"), "#")
        I18n.table[key]?.getOrNull(idx)?.let { tpl ->
            var out = tpl
            for (n in nums) out = out.replaceFirst("#", n)
            return out
        }
    }
    return en
}

/** One place that builds what FiService gets, so the app and the tile send the same thing. */
object Config {
    /** In-app language choice ("ja"/"en"/"zh"/"id"/"hi"/"pt"/"es"/"ru"),
     *  null = follow the system language. Loaded from prefs at startup. */
    @Volatile var langOverride: String? = null
    fun applyLang(c: Context) {
        val v = prefs(c).getString("appLang", "system") ?: "system"
        langOverride = if (v == "system") null else v
    }

    /** Keep-alive shell commands (standard Android restrictions only;
     *  vivo's own auto-start / high-power switches have no shell API).
     *  Re-applied every time the app opens / the service connects, with a
     *  read-back so diagnostics show whether they stuck. */
    fun keepAliveCmd(pkg: String): String =
        "appops set $pkg RUN_IN_BACKGROUND allow; " +
        "appops set $pkg RUN_ANY_IN_BACKGROUND allow; " +
        "cmd appops set $pkg AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore; " +
        "dumpsys deviceidle whitelist +$pkg; " +
        "am set-standby-bucket $pkg active; " +
        "echo keep-alive:; " +
        "dumpsys deviceidle whitelist | grep -F $pkg; " +
        "cmd appops get $pkg RUN_ANY_IN_BACKGROUND; " +
        "am get-standby-bucket $pkg; echo done"

    // Background / task-kill tweaks (Settings tab). Command specs are
    // re-implemented from cameleonnbss/originos-toolkit
    // (MIT License, Copyright (c) 2026 cameleonnbss); no code copied.
    // Run through the existing Shizuku/root shell (IFiService.shell);
    // nothing here runs while that service is disconnected.
    const val BG_MAX_CACHED_ON =
        "device_config put activity_manager max_cached_processes 64"
    const val BG_MAX_CACHED_OFF =
        "device_config delete activity_manager max_cached_processes"
    const val BG_APP_STANDBY_ON = "settings put global app_standby_enabled 1"
    const val BG_APP_STANDBY_OFF = "settings put global app_standby_enabled 0"
    const val BG_KILL_ALL = "am kill-all"
    const val BG_FORCE_IDLE = "dumpsys deviceidle force-idle"

    /** Read-back for the two toggles, key=value per line so the UI can
     *  show the live values and verify an apply/revert actually stuck
     *  (the shell helper returns stdout only, errors are silent). */
    fun bgReadCmd(): String =
        "echo max_cached=\$(device_config get activity_manager max_cached_processes); " +
        "echo app_standby=\$(settings get global app_standby_enabled)"

    /** Value for [key] in bgReadCmd output, or null when the line is
     *  missing (shell failed). "null"/"" mean unset on the device. */
    fun parseBgValue(out: String, key: String): String? {
        for (line in out.lineSequence()) {
            val t = line.trim()
            if (t.startsWith("$key=")) return t.substring(key.length + 1).trim()
        }
        return null
    }

    fun bgMaxCachedOn(raw: String?): Boolean = raw?.trim() == "64"
    fun bgAppStandbyOn(raw: String?): Boolean = raw?.trim() == "1"

    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("fi", Context.MODE_PRIVATE)

    /** Global package name -> CN package name, for games whose CN name
     *  is in GameCube's frame-interpolation whitelist
     *  (FrameInterConfigList.xml, checked on iQOO Pad Ultra 2026-12-18)
     *  but whose global name is not. FiService writes the CN name in
     *  gpu_memc_frame_rate / ecosystem / ray-tracing keys; the UI uses
     *  the same table for the whitelist badges, so keep it here as the
     *  single source. Games whitelisted under both names (e.g. Genshin
     *  Impact) and under neither (e.g. Silver Palace) are not listed. */
    val pkgAliases: Map<String, String> = mapOf(
        "com.HoYoverse.Nap" to "com.miHoYo.Nap",                    // Zenless Zone Zero
        "com.HoYoverse.hkrpgoversea" to "com.miHoYo.hkrpg",         // Honkai: Star Rail
        "com.miHoYo.bh3global" to "com.miHoYo.bh3",                 // Honkai Impact 3rd (global)
        "com.miHoYo.bh3oversea" to "com.miHoYo.bh3",                // Honkai Impact 3rd (SEA)
        "com.miHoYo.bh3rdJP" to "com.miHoYo.bh3",                   // Honkai Impact 3rd (JP)
        "com.kurogame.wutheringwaves.global" to "com.kurogame.mingchao", // Wuthering Waves
        "com.kurogame.gplay.punishing.grayraven.en" to "com.kurogame.haru.hero", // Punishing: Gray Raven
        "com.netease.idv.googleplay" to "com.netease.dwrg",         // Identity V
        "com.tgc.sky.android" to "com.netease.sky",                 // Sky: Children of the Light
        "com.blizzard.diablo.immortal" to "com.netease.g67",        // Diablo Immortal
        "com.mojang.minecraftpe" to "com.netease.x19",              // Minecraft
        "com.activision.callofduty.shooter" to "com.tencent.tmgp.cod", // Call of Duty: Mobile
        "com.proximabeta.mf.uamo" to "com.tencent.mf.uam",          // Arena Breakout
        "com.netease.eggyparty" to "com.netease.party",             // Eggy Party
        "com.riotgames.league.wildrift" to "com.tencent.lolm",      // League of Legends: Wild Rift
        "com.supercell.clashroyale" to "com.tencent.tmgp.supercell.clashroyale", // Clash Royale
        "com.supercell.boombeach" to "com.tencent.tmgp.supercell.boombeach",     // Boom Beach
        "com.supercell.hayday" to "com.tencent.tmgp.supercell.hayday"            // Hay Day
    )

    data class Entry(val pkg: String, val label: String, var src: Int, var dst: Int,
                     var hz: Int = 0, var sr: Int = -1, var hot: Int = 0, var autoDelay: Int = 0,
                     var delay: Int = 0, var battSrc: Int = 0, var battDst: Int = 0,
                     var chargeSrc: Int = 0, var chargeDst: Int = 0)

    fun load(c: Context): MutableList<Entry> {
        val list = mutableListOf<Entry>()
        val arr = try { JSONArray(prefs(c).getString("entries", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(Entry(o.getString("pkg"), o.optString("label", o.getString("pkg")),
                o.getInt("src"), o.getInt("dst"), o.optInt("hz", 0), o.optInt("sr", -1), o.optInt("hot", 0),
                o.optInt("autoDelay", 0), o.optInt("delay", 0), o.optInt("battSrc", 0), o.optInt("battDst", 0),
                o.optInt("chargeSrc", 0), o.optInt("chargeDst", 0)))
        }
        return list
    }

    fun save(c: Context, list: List<Entry>) {
        val arr = JSONArray()
        for (e in list) arr.put(JSONObject().put("pkg", e.pkg).put("label", e.label).put("src", e.src)
            .put("dst", e.dst).put("hz", e.hz).put("sr", e.sr).put("hot", e.hot).put("autoDelay", e.autoDelay)
            .put("delay", e.delay).put("battSrc", e.battSrc).put("battDst", e.battDst)
            .put("chargeSrc", e.chargeSrc).put("chargeDst", e.chargeDst))
        prefs(c).edit().putString("entries", arr.toString()).apply()
    }

    // Usage profiles: 0 = normal, 1 = home/charging, 2 = out/power-saving.
    // Switching saves the current global settings into the old slot and
    // loads the target slot (defaults on first use). dstCap caps the
    // interpolation output while the profile is active.
    private val profileKeys = listOf("hzLock", "sr", "hot", "battStop", "chargingOnly",
        "gradualThrottle", "manualHz")
    fun profile(c: Context): Int = prefs(c).getInt("profile", 0)
    fun profileCap(c: Context): Int = when (profile(c)) { 1 -> 120; 2 -> 90; else -> 0 }
    fun switchProfile(c: Context, target: Int) {
        val p = prefs(c)
        val cur = profile(c)
        val t = if (target < 0) (cur + 1) % 3 else target.coerceIn(0, 2)
        if (t == cur) return
        val ed = p.edit()
        // save current globals into the old slot
        val save = JSONObject()
        for (k in profileKeys) when (val v = p.all[k]) {
            is Boolean -> save.put(k, v); is Int -> save.put(k, v)
        }
        ed.putString("profileSlot$cur", save.toString())
        val slot = p.getString("profileSlot$t", null)
        if (slot != null) {
            val o = try { JSONObject(slot) } catch (_: Exception) { JSONObject() }
            for (k in profileKeys) if (o.has(k)) {
                val v = o.get(k)
                if (v is Boolean) ed.putBoolean(k, v) else if (v is Int) ed.putInt(k, v)
            }
        } else when (t) {
            1 -> { // home: full quality
                ed.putBoolean("hzLock", true).putBoolean("sr", true).putInt("hot", 480)
                    .putInt("battStop", 0).putBoolean("chargingOnly", false)
            }
            2 -> { // out: power saving
                ed.putBoolean("hzLock", false).putBoolean("sr", false).putInt("hot", 420)
                    .putInt("battStop", 20).putBoolean("chargingOnly", false)
            }
        }
        ed.putInt("profile", t).apply()
    }

    fun build(c: Context): String {
        val p = prefs(c)
        val cap = profileCap(c)
        val autoMem = try { JSONObject(p.getString("autoMem", "{}") ?: "{}") }
            catch (_: Exception) { JSONObject() }
        val arr = JSONArray()
        val all = load(c).toMutableList()
        // Temporary test entry (foreground app added on the fly).
        val tempPkg = p.getString("tempPkg", "") ?: ""
        if (tempPkg.isNotEmpty() && all.none { it.pkg == tempPkg })
            all.add(Entry(tempPkg, tempPkg, 60, 120))
        for (e in all) {
            var src = e.src; var dst = e.dst
            if (cap > 0 && dst > cap) {
                // Highest real pair within the cap whose input does not rise.
                val pairs = listOf(30 to 60, 45 to 90, 48 to 144, 55 to 165, 60 to 120)
                    .filter { it.second <= cap && it.first <= src }
                val best = pairs.maxByOrNull { it.second }
                if (best != null) { src = best.first; dst = best.second }
            }
            val mem = autoMem.optJSONArray(e.pkg)
            arr.put(JSONObject().put("pkg", e.pkg).put("src", src).put("dst", dst)
                .put("hz", e.hz).put("sr", e.sr).put("hot", e.hot).put("autoDelay", e.autoDelay)
                .put("delay", e.delay).put("battSrc", e.battSrc).put("battDst", e.battDst)
                .put("chargeSrc", e.chargeSrc).put("chargeDst", e.chargeDst)
                .put("autoSrc", mem?.optInt(0) ?: 0).put("autoDst", mem?.optInt(1) ?: 0)
                .put("hzAvoid", p.getBoolean("hzAvoid_" + e.pkg, false)))
        }
        return JSONObject().put("games", arr)
            .put("hzLock", p.getBoolean("hzLock", false))
            .put("sr", p.getBoolean("sr", false))
            .put("hot", p.getInt("hot", 450))
            .put("hotSource", p.getString("hotSource", "battery"))
            .put("manualHz", p.getInt("manualHz", 0))
            .put("battStop", p.getInt("battStop", 0))
            .put("chargingOnly", p.getBoolean("chargingOnly", false))
            .put("sessionFps", p.getBoolean("sessionFps", false))
            .put("gradualThrottle", p.getBoolean("gradualThrottle", false))
            .put("dstCap", cap)
            .put("hotGuard", p.getInt("hotGuard", 0))
            .put("ecoRewrite", p.getBoolean("ecoRewrite", true))
            .put("hzAutoDetect", p.getBoolean("hzAutoDetect", true))
            .put("panelHz", panelHz(c))
            .put("picassoCheck", p.getBoolean("picassoCheck", true))
            .put("rtForce", p.getBoolean("rtForce", false))
            .put("detectMode", p.getString("detectMode", "shizuku"))
            .toString()
    }

    /** All settings and per-app modes as JSON, for sharing. */
    fun export(c: Context): String {
        val o = JSONObject().put("app", "OriginOS-MEMC").put("version", 1)
        val s = JSONObject()
        for ((k, v) in prefs(c).all) {
            if (k == "running" || k == "apiToken" || k == "rootMode") continue
            when (v) {
                is Boolean -> s.put(k, JSONObject().put("t", "b").put("v", v))
                is Int -> s.put(k, JSONObject().put("t", "i").put("v", v))
                is String -> s.put(k, JSONObject().put("t", "s").put("v", v))
            }
        }
        return o.put("settings", s).toString(2)
    }

    fun import(c: Context, text: String): Boolean = try {
        val s = JSONObject(text).getJSONObject("settings")
        val p = prefs(c)
        // Clear first so keys from before the import do not linger, but keep
        // the live run state: an old export must not resurrect the service.
        val keepRunning = p.getBoolean("running", false)
        val keepDesired = p.getBoolean("desiredRunning", false)
        val keepManualStop = p.getBoolean("manualStop", false)
        // Play history is local data, not a setting: keep it across imports.
        val keepToken = p.getString("apiToken", null)
        val keepAutoMem = p.getString("autoMem", null)
        val keepSessions = p.getString("sessions", null)
        val keepSessionSeen = p.getString("lastSessionSeen", null)
        // Execution backend is a local trust decision: a shared settings
        // JSON must not flip the app into root mode (or plant an API token
        // when none exists yet). Keep the local value across imports.
        val keepRootMode = p.getBoolean("rootMode", false)
        val ed = p.edit().clear()
        for (k in s.keys()) {
            if (k == "apiToken" || k == "rootMode") continue
            val o = s.getJSONObject(k)
            when (o.getString("t")) {
                "b" -> ed.putBoolean(k, o.getBoolean("v"))
                "i" -> ed.putInt(k, o.getInt("v"))
                "s" -> ed.putString(k, o.getString("v"))
            }
        }
        ed.putBoolean("running", keepRunning)
            .putBoolean("desiredRunning", keepDesired)
            .putBoolean("manualStop", keepManualStop)
        if (keepToken != null) ed.putString("apiToken", keepToken)
        if (keepAutoMem != null) ed.putString("autoMem", keepAutoMem)
        if (keepSessions != null) ed.putString("sessions", keepSessions)
        if (keepSessionSeen != null) ed.putString("lastSessionSeen", keepSessionSeen)
        ed.putBoolean("rootMode", keepRootMode)
        ed.apply(); true
    } catch (_: Exception) { false }

    /** Panel maximum refresh rate from the display modes (vivo HiHz style
     *  auto-detection). 0 when it cannot be read. */
    fun panelHz(c: Context): Int = try {
        val dm = c.getSystemService(android.hardware.display.DisplayManager::class.java)
        val d = dm?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        val modes = d?.supportedModes
        if (modes.isNullOrEmpty()) 0
        else Math.round(modes.maxOf { it.refreshRate })
    } catch (_: Exception) { 0 }

    fun panelModes(c: Context): List<Int> = try {
        val dm = c.getSystemService(android.hardware.display.DisplayManager::class.java)
        val d = dm?.getDisplay(android.view.Display.DEFAULT_DISPLAY)
        d?.supportedModes?.map { Math.round(it.refreshRate) }?.distinct()?.sorted() ?: emptyList()
    } catch (_: Exception) { emptyList() }

    fun modeLabel(src: Int, dst: Int) = when {
        src < 0 -> tr("自動", "Auto")
        src == 0 -> tr("補間なし", "No interpolation")
        else -> "$src → $dst fps"
    }
}
