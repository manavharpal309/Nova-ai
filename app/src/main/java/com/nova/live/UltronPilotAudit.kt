package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Persistent Ultron Pilot audit trail (last 200 actions) stored on-device.
 */
object UltronPilotAudit {
    private const val PREFS = "nova_ultron_pilot_audit"
    private const val KEY = "log"
    private const val MAX = 200

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    fun add(
        ctx: Context,
        action: String,
        detail: String,
        ok: Boolean,
        note: String = ""
    ) {
        try {
            val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val arr = try {
                JSONArray(prefs.getString(KEY, "[]") ?: "[]")
            } catch (_: Throwable) {
                JSONArray()
            }
            val item = JSONObject()
                .put("at", System.currentTimeMillis())
                .put("action", action.take(40))
                .put("detail", detail.replace(Regex("\\s+"), " ").trim().take(160))
                .put("ok", ok)
            if (note.isNotBlank()) item.put("note", note.take(120))
            val out = JSONArray()
            if (arr.length() >= MAX) {
                for (i in arr.length() - MAX + 1 until arr.length()) {
                    arr.optJSONObject(i)?.let { out.put(it) }
                }
            } else {
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.put(it) }
            }
            out.put(item)
            prefs.edit().putString(KEY, out.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    fun all(ctx: Context, limit: Int = 20): List<JSONObject> {
        val prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val arr = try {
            JSONArray(prefs.getString(KEY, "[]") ?: "[]")
        } catch (_: Throwable) {
            JSONArray()
        }
        val out = mutableListOf<JSONObject>()
        val from = (arr.length() - limit.coerceIn(1, MAX)).coerceAtLeast(0)
        for (i in arr.length() - 1 downTo from) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    fun format(ctx: Context, limit: Int = 15): String {
        val items = all(ctx, limit)
        if (items.isEmpty()) return "Audit log khaali hai."
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
        val sb = StringBuilder("Ultron Pilot audit (latest ${items.size}):\n")
        for (item in items) {
            val time = fmt.format(Date(item.optLong("at", 0L)))
            val status = if (item.optBoolean("ok", true)) "OK" else "FAIL"
            val action = item.optString("action")
            val detail = item.optString("detail")
            val note = item.optString("note")
            sb.append("- ").append(time).append(" [").append(status).append("] ").append(action)
            if (detail.isNotBlank()) sb.append(": ").append(detail)
            if (note.isNotBlank()) sb.append(" (").append(note).append(")")
            sb.append('\n')
        }
        return sb.toString().trim()
    }

    fun clear(ctx: Context): JSONObject {
        try {
            ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().remove(KEY).apply()
        } catch (_: Throwable) {
        }
        return ok("Audit log clear ho gaya.")
    }
}
