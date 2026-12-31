package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object HistoryStore {

    private const val PREFS = "nova_history"
    private const val KEY = "entries"
    private const val MAX_ENTRIES = 200
    private const val MAX_TEXT = 2000
    private val lock = Any()

    data class Entry(val time: Long, val who: String, val text: String, val persona: String = "")

    fun add(context: Context, who: String, text: String, persona: String = "") {
        val clean = text.trim().take(MAX_TEXT)
        if (clean.isEmpty()) return
        synchronized(lock) {
            val list = read(context).toMutableList()
            list.add(Entry(System.currentTimeMillis(), who, clean, persona.trim().lowercase()))
            while (list.size > MAX_ENTRIES) list.removeAt(0)
            write(context, list)
        }
    }

    fun all(context: Context): List<Entry> = synchronized(lock) { read(context) }

    private fun read(context: Context): List<Entry> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<Entry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val text = o.optString("text").trim()
                if (text.isEmpty()) continue
                out.add(
                    Entry(
                        o.optLong("time"),
                        o.optString("who", "Nova"),
                        text,
                        o.optString("persona", "")
                    )
                )
            }
            out.sortedBy { it.time }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun write(context: Context, entries: List<Entry>) {
        val arr = JSONArray()
        for (e in entries.takeLast(MAX_ENTRIES)) {
            arr.put(
                JSONObject()
                    .put("time", e.time)
                    .put("who", e.who)
                    .put("text", e.text)
                    .put("persona", e.persona)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, arr.toString())
            .apply()
    }
}
