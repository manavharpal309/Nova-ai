package com.nova.live

import android.content.Context
import org.json.JSONObject

object HabitStore {

    private const val PREFS = "nova_habits"
    private const val KEY = "data_v1"

    data class Habit(val id: String, val name: String, val createdAt: Long)

    data class Data(
        val habits: MutableList<Habit>,
        val logs: MutableMap<String, MutableSet<String>>,
        val water: MutableMap<String, Int>
    )

    @Synchronized
    fun load(ctx: Context): Data {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        val data = Data(mutableListOf(), mutableMapOf(), mutableMapOf())
        if (raw.isBlank()) return data
        try {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("habits") ?: org.json.JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").trim()
                val name = o.optString("name").trim()
                if (id.isNotEmpty() && name.isNotEmpty()) {
                    data.habits.add(Habit(id, name, o.optLong("createdAt", 0L)))
                }
            }
            val logs = root.optJSONObject("logs")
            if (logs != null) {
                val keys = logs.keys()
                while (keys.hasNext()) {
                    val date = keys.next()
                    val ids = logs.optJSONArray(date) ?: continue
                    val set = mutableSetOf<String>()
                    for (i in 0 until ids.length()) {
                        val id = ids.optString(i).trim()
                        if (id.isNotEmpty()) set.add(id)
                    }
                    if (set.isNotEmpty()) data.logs[date] = set
                }
            }
            val water = root.optJSONObject("water")
            if (water != null) {
                val keys = water.keys()
                while (keys.hasNext()) {
                    val date = keys.next()
                    val ml = water.optInt(date, 0)
                    if (ml > 0) data.water[date] = ml
                }
            }
        } catch (_: Throwable) {
        }
        return data
    }

    @Synchronized
    fun save(ctx: Context, data: Data) {
        try {
            val root = JSONObject()
            val arr = org.json.JSONArray()
            for (h in data.habits) {
                arr.put(JSONObject().put("id", h.id).put("name", h.name).put("createdAt", h.createdAt))
            }
            root.put("habits", arr)
            val logs = JSONObject()
            for ((date, ids) in data.logs) {
                if (ids.isEmpty()) continue
                val a = org.json.JSONArray()
                ids.forEach { a.put(it) }
                logs.put(date, a)
            }
            root.put("logs", logs)
            val water = JSONObject()
            for ((date, ml) in data.water) {
                if (ml > 0) water.put(date, ml)
            }
            root.put("water", water)
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY, root.toString())
                .apply()
        } catch (_: Throwable) {
        }
    }

    fun streak(logs: Map<String, Set<String>>, habitId: String, today: java.time.LocalDate): Int {
        var day = today
        val todayDone = logs[day.toString()]?.contains(habitId) == true
        if (!todayDone) day = day.minusDays(1)
        var streak = 0
        while (streak < 3650) {
            val done = logs[day.toString()]?.contains(habitId) == true
            if (!done) break
            streak++
            day = day.minusDays(1)
        }
        return streak
    }
}
