package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object NoteStore {

    private const val PREFS = "nova_notes"
    private const val KEY = "notes"
    private const val MAX_NOTES = 200
    private val lock = Any()

    data class Note(val id: Long, val text: String, val time: Long)

    fun add(context: Context, text: String): Note = synchronized(lock) {
        val notes = read(context).toMutableList()
        val now = System.currentTimeMillis()
        var id = now
        while (notes.any { it.id == id }) id++
        val note = Note(id, text.trim(), now)
        notes.add(0, note)
        while (notes.size > MAX_NOTES) notes.removeAt(notes.size - 1)
        write(context, notes)
        note
    }

    fun all(context: Context): List<Note> = synchronized(lock) { read(context) }

    fun search(context: Context, query: String): List<Note> {
        val q = query.trim()
        val notes = all(context)
        if (q.isEmpty()) return notes
        return notes.filter { it.text.contains(q, ignoreCase = true) }
    }

    fun deleteById(context: Context, id: Long): Boolean = synchronized(lock) {
        val notes = read(context).toMutableList()
        val removed = notes.removeAll { it.id == id }
        if (removed) write(context, notes)
        removed
    }

    private fun read(context: Context): List<Note> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<Note>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val text = o.optString("text").trim()
                if (text.isEmpty()) continue
                out.add(Note(o.optLong("id"), text, o.optLong("time")))
            }
            out.sortedByDescending { it.time }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun write(context: Context, notes: List<Note>) {
        val arr = JSONArray()
        for (note in notes.take(MAX_NOTES)) {
            arr.put(
                JSONObject()
                    .put("id", note.id)
                    .put("text", note.text)
                    .put("time", note.time)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, arr.toString())
            .apply()
    }
}
