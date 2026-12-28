package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object AgentStore {
    private const val PREFS = "nova_agent_store"
    private const val KEY_CHECKPOINT = "checkpoint"
    private const val KEY_LAST_TRACE = "last_trace"
    private const val KEY_MEMORIES = "memories"
    private const val KEY_SCHEDULES = "schedules"
    private const val KEY_TRIGGERS = "triggers"
    private const val KEY_REVISION = "revision"
    private const val MAX_MEMORIES = 8

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun revision(ctx: Context): Int = try {
        sp(ctx).getInt(KEY_REVISION, 0)
    } catch (_: Throwable) {
        0
    }

    fun touch(ctx: Context) {
        bump(ctx)
    }

    private fun bump(ctx: Context) {
        try {
            val p = sp(ctx)
            p.edit().putInt(KEY_REVISION, p.getInt(KEY_REVISION, 0) + 1).apply()
        } catch (_: Throwable) {
        }
    }

    fun saveCheckpoint(ctx: Context, obj: JSONObject) {
        try {
            sp(ctx).edit().putString(KEY_CHECKPOINT, obj.toString()).apply()
            bump(ctx)
        } catch (_: Throwable) {
        }
    }

    fun loadCheckpoint(ctx: Context): JSONObject? = try {
        sp(ctx).getString(KEY_CHECKPOINT, null)?.let { JSONObject(it) }
    } catch (_: Throwable) {
        null
    }

    fun clearCheckpoint(ctx: Context) {
        try {
            sp(ctx).edit().remove(KEY_CHECKPOINT).apply()
            bump(ctx)
        } catch (_: Throwable) {
        }
    }

    fun saveLastTrace(ctx: Context, obj: JSONObject) {
        try {
            sp(ctx).edit().putString(KEY_LAST_TRACE, obj.toString()).apply()
            bump(ctx)
        } catch (_: Throwable) {
        }
    }

    fun lastTrace(ctx: Context): JSONObject? = try {
        sp(ctx).getString(KEY_LAST_TRACE, null)?.let { JSONObject(it) }
    } catch (_: Throwable) {
        null
    }

    fun memories(ctx: Context): List<JSONObject> = try {
        val raw = sp(ctx).getString(KEY_MEMORIES, null) ?: return emptyList()
        val arr = JSONArray(raw)
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        out
    } catch (_: Throwable) {
        emptyList()
    }

    fun addMemory(ctx: Context, goal: String, summary: String, ok: Boolean, verified: Boolean?) {
        try {
            val list = memories(ctx).toMutableList()
            list.add(
                JSONObject()
                    .put("time", System.currentTimeMillis())
                    .put("goal", goal.trim().take(300))
                    .put("summary", summary.trim().replace(Regex("\\s+"), " ").take(500))
                    .put("ok", ok)
                    .put("verified", verified ?: false)
            )
            while (list.size > MAX_MEMORIES) list.removeAt(0)
            val arr = JSONArray()
            for (item in list) arr.put(item)
            sp(ctx).edit().putString(KEY_MEMORIES, arr.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    fun schedules(ctx: Context): MutableList<JSONObject> = readArray(ctx, KEY_SCHEDULES)

    fun saveSchedules(ctx: Context, list: List<JSONObject>) {
        writeArray(ctx, KEY_SCHEDULES, list)
    }

    fun triggers(ctx: Context): MutableList<JSONObject> = readArray(ctx, KEY_TRIGGERS)

    fun saveTriggers(ctx: Context, list: List<JSONObject>) {
        writeArray(ctx, KEY_TRIGGERS, list)
    }

    private fun readArray(ctx: Context, key: String): MutableList<JSONObject> {
        val out = mutableListOf<JSONObject>()
        try {
            val raw = sp(ctx).getString(key, null) ?: return out
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun writeArray(ctx: Context, key: String, list: List<JSONObject>) {
        try {
            val arr = JSONArray()
            for (item in list) arr.put(item)
            sp(ctx).edit().putString(key, arr.toString()).apply()
            bump(ctx)
        } catch (_: Throwable) {
        }
    }
}
