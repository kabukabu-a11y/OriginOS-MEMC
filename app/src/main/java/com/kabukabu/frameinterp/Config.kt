package com.kabukabu.frameinterp

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

fun tr(ja: String, en: String): String {
    val lang = Locale.getDefault().language
    if (lang == "ja") return ja
    val idx = when (lang) {
        "zh" -> 0; "id", "in" -> 1; "hi" -> 2; "pt" -> 3; "es" -> 4; "ru" -> 5
        else -> return en
    }
    I18n.table[ja]?.getOrNull(idx)?.let { return it }
    // Template strings: numbers in the source become '#' in the table key.
    val nums = Regex("[0-9]+(?:\\.[0-9]+)?").findAll(ja).map { it.value }.toList()
    if (nums.isNotEmpty()) {
        val key = ja.replace(Regex("[0-9]+(?:\\.[0-9]+)?"), "#")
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
    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("fi", Context.MODE_PRIVATE)

    data class Entry(val pkg: String, val label: String, var src: Int, var dst: Int,
                     var hz: Int = 0, var sr: Int = -1, var hot: Int = 0, var autoDelay: Int = 0)

    fun load(c: Context): MutableList<Entry> {
        val list = mutableListOf<Entry>()
        val arr = try { JSONArray(prefs(c).getString("entries", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(Entry(o.getString("pkg"), o.optString("label", o.getString("pkg")),
                o.getInt("src"), o.getInt("dst"), o.optInt("hz", 0), o.optInt("sr", -1), o.optInt("hot", 0),
                o.optInt("autoDelay", 0)))
        }
        return list
    }

    fun save(c: Context, list: List<Entry>) {
        val arr = JSONArray()
        for (e in list) arr.put(JSONObject().put("pkg", e.pkg).put("label", e.label).put("src", e.src)
            .put("dst", e.dst).put("hz", e.hz).put("sr", e.sr).put("hot", e.hot).put("autoDelay", e.autoDelay))
        prefs(c).edit().putString("entries", arr.toString()).apply()
    }

    fun build(c: Context): String {
        val p = prefs(c)
        val arr = JSONArray()
        for (e in load(c)) arr.put(JSONObject().put("pkg", e.pkg).put("src", e.src).put("dst", e.dst)
            .put("hz", e.hz).put("sr", e.sr).put("hot", e.hot).put("autoDelay", e.autoDelay))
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
            .toString()
    }

    /** All settings and per-app modes as JSON, for sharing. */
    fun export(c: Context): String {
        val o = JSONObject().put("app", "OriginOS-MEMC").put("version", 1)
        val s = JSONObject()
        for ((k, v) in prefs(c).all) {
            if (k == "running") continue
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
        val keepSessions = p.getString("sessions", null)
        val keepSessionSeen = p.getString("lastSessionSeen", null)
        val ed = p.edit().clear()
        for (k in s.keys()) {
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
        if (keepSessions != null) ed.putString("sessions", keepSessions)
        if (keepSessionSeen != null) ed.putString("lastSessionSeen", keepSessionSeen)
        ed.apply(); true
    } catch (_: Exception) { false }

    fun modeLabel(src: Int, dst: Int) = when {
        src < 0 -> tr("自動", "Auto")
        src == 0 -> tr("補間なし", "No interpolation")
        else -> "$src → $dst fps"
    }
}
