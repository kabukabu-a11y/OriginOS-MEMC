package com.kabukabu.frameinterp

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

fun tr(ja: String, en: String) = if (Locale.getDefault().language == "ja") ja else en

/** One place that builds what FiService gets, so the app and the tile send the same thing. */
object Config {
    fun prefs(c: Context): SharedPreferences = c.getSharedPreferences("fi", Context.MODE_PRIVATE)

    data class Entry(val pkg: String, val label: String, var src: Int, var dst: Int,
                     var hz: Int = 0, var sr: Int = -1, var hot: Int = 0)

    fun load(c: Context): MutableList<Entry> {
        val list = mutableListOf<Entry>()
        val arr = try { JSONArray(prefs(c).getString("entries", "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(Entry(o.getString("pkg"), o.optString("label", o.getString("pkg")),
                o.getInt("src"), o.getInt("dst"), o.optInt("hz", 0), o.optInt("sr", -1), o.optInt("hot", 0)))
        }
        return list
    }

    fun save(c: Context, list: List<Entry>) {
        val arr = JSONArray()
        for (e in list) arr.put(JSONObject().put("pkg", e.pkg).put("label", e.label).put("src", e.src)
            .put("dst", e.dst).put("hz", e.hz).put("sr", e.sr).put("hot", e.hot))
        prefs(c).edit().putString("entries", arr.toString()).apply()
    }

    fun build(c: Context): String {
        val p = prefs(c)
        val arr = JSONArray()
        for (e in load(c)) arr.put(JSONObject().put("pkg", e.pkg).put("src", e.src).put("dst", e.dst)
            .put("hz", e.hz).put("sr", e.sr).put("hot", e.hot))
        return JSONObject().put("games", arr)
            .put("hzLock", p.getBoolean("hzLock", false))
            .put("sr", p.getBoolean("sr", false))
            .put("hot", p.getInt("hot", 450))
            .put("hotSource", p.getString("hotSource", "battery"))
            .put("manualHz", p.getInt("manualHz", 0))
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
        val ed = prefs(c).edit()
        for (k in s.keys()) {
            val o = s.getJSONObject(k)
            when (o.getString("t")) {
                "b" -> ed.putBoolean(k, o.getBoolean("v"))
                "i" -> ed.putInt(k, o.getInt("v"))
                "s" -> ed.putString(k, o.getString("v"))
            }
        }
        ed.apply(); true
    } catch (_: Exception) { false }

    fun modeLabel(src: Int, dst: Int) = when {
        src < 0 -> tr("自動", "Auto")
        src == 0 -> tr("補間なし", "No interpolation")
        else -> "$src → $dst fps"
    }
}
