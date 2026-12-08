package com.focusguard.app

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object QuotaManager {
    private const val PREFS_NAME = "FocusGuardPrefs"

    fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun getQuotasMap(context: Context): MutableMap<String, Int> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString("app_quotas_mins_json", "{}") ?: "{}"
        val map = mutableMapOf<String, Int>()
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optInt(k, 0)
                if (v > 0) map[k] = v
            }
        } catch (_: Exception) {
        }
        return map
    }

    fun setQuotaMinutes(context: Context, pkg: String, minutes: Int) {
        val map = getQuotasMap(context)
        if (minutes <= 0) map.remove(pkg) else map[pkg] = minutes
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("app_quotas_mins_json", obj.toString())
            .apply()
    }

    fun getQuotaMinutes(context: Context, pkg: String): Int = getQuotasMap(context)[pkg] ?: 0

    fun getTodayUsedMsMap(context: Context): MutableMap<String, Long> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedDay = prefs.getString("usage_day_key", "") ?: ""
        val today = todayKey()
        if (savedDay != today) {
            prefs.edit()
                .putString("usage_day_key", today)
                .putString("daily_usage_ms_json", "{}")
                .apply()
            return mutableMapOf()
        }
        val raw = prefs.getString("daily_usage_ms_json", "{}") ?: "{}"
        val map = mutableMapOf<String, Long>()
        try {
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.optLong(k, 0L)
            }
        } catch (_: Exception) {
        }
        return map
    }

    fun addUsedMs(context: Context, pkg: String, deltaMs: Long) {
        if (pkg.isBlank() || deltaMs <= 0L) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val today = todayKey()
        val map = getTodayUsedMsMap(context)
        map[pkg] = (map[pkg] ?: 0L) + deltaMs
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit()
            .putString("usage_day_key", today)
            .putString("daily_usage_ms_json", obj.toString())
            .apply()
    }

    fun getTodayUsedMinutes(context: Context, pkg: String): Long =
        (getTodayUsedMsMap(context)[pkg] ?: 0L) / 60_000L

    fun isQuotaExceeded(context: Context, pkg: String): Boolean {
        val quotaMins = getQuotaMinutes(context, pkg)
        if (quotaMins <= 0) return false
        val usedMs = getTodayUsedMsMap(context)[pkg] ?: 0L
        return usedMs >= quotaMins * 60_000L
    }
}
