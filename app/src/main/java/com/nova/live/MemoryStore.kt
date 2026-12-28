package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object MemoryStore {

    private const val PREFS = "nova_memory"
    private const val KEY = "items"
    private const val MAX_ITEMS = 60

    val KINDS = listOf("person", "preference", "routine", "event", "feeling", "promise", "fact")

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun all(ctx: Context): List<JSONObject> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]") ?: "[]"
        val arr = try {
            JSONArray(raw)
        } catch (_: Throwable) {
            JSONArray()
        }
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.let { out.add(it) }
        }
        return out
    }

    private fun save(ctx: Context, items: List<JSONObject>) {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, arr.toString())
            .apply()
    }

    fun run(
        ctx: Context,
        actionRaw: String,
        textRaw: String,
        kindRaw: String,
        queryRaw: String
    ): JSONObject {
        val action = actionRaw.trim().lowercase().ifEmpty { "list" }
        return when (action) {
            "add", "remember", "save" -> add(ctx, textRaw, kindRaw)
            "list", "get", "recall", "all" -> list(ctx)
            "forget", "delete", "remove" -> forget(ctx, queryRaw.ifBlank { textRaw })
            "clear", "wipe", "reset" -> {
                save(ctx, emptyList())
                ok("All memories cleared")
            }
            else -> fail("action must be add, list, forget or clear")
        }
    }

    private fun add(ctx: Context, textRaw: String, kindRaw: String): JSONObject {
        val text = textRaw.trim()
        if (text.isEmpty()) return fail("text is required to save a memory")
        if (!Prefs.memoryEnabled(ctx)) return fail("Memory off hai — Settings me 'Yaadein yaad rakho' on karo")
        val kind = kindRaw.trim().lowercase().let { if (it in KINDS) it else "fact" }
        val items = all(ctx).toMutableList()
        val lower = text.lowercase()
        if (items.any { it.optString("text").trim().lowercase() == lower }) {
            return ok("Already remembered: $text")
        }
        items.add(
            JSONObject()
                .put("text", text.take(300))
                .put("kind", kind)
                .put("at", System.currentTimeMillis())
        )
        val trimmed = if (items.size > MAX_ITEMS) items.takeLast(MAX_ITEMS) else items
        save(ctx, trimmed)
        return ok("Remembered ($kind): ${text.take(300)}")
    }

    private fun list(ctx: Context): JSONObject {
        val items = all(ctx)
        if (items.isEmpty()) return ok("No memories saved yet.")
        val sb = StringBuilder("Memories (${items.size}):\n")
        for (item in items) {
            val kind = item.optString("kind", "fact")
            val text = item.optString("text", "")
            if (text.isNotEmpty()) sb.append("- [").append(kind).append("] ").append(text).append('\n')
        }
        return ok(sb.toString().trim())
    }

    private fun forget(ctx: Context, queryRaw: String): JSONObject {
        val query = queryRaw.trim().lowercase()
        if (query.isEmpty()) return fail("query is required to forget a memory")
        val items = all(ctx)
        val kept = items.filter { item ->
            val text = item.optString("text", "").lowercase()
            val kind = item.optString("kind", "").lowercase()
            !(text.contains(query) || kind == query)
        }
        val removed = items.size - kept.size
        if (removed == 0) return fail("No matching memory found for \"$queryRaw\"")
        save(ctx, kept)
        return ok("Forgot $removed memory item(s) matching \"$queryRaw\"")
    }

    fun promptBlock(ctx: Context): String {
        if (!Prefs.memoryEnabled(ctx)) {
            return "MEMORIES ABOUT THE USER: turned off by the user. Do not save new personal memories; if asked, tell them to turn on Yaadein in Settings."
        }
        val items = all(ctx)
        if (items.isEmpty()) {
            return "MEMORIES ABOUT THE USER: none saved yet. " +
                "Use the memory tool (action=add) to save important personal details the user shares."
        }
        val sb = StringBuilder("THINGS YOU REMEMBER ABOUT THE USER ")
        sb.append("(use naturally when relevant, don't recite all at once):\n")
        for (item in items.takeLast(30)) {
            val kind = item.optString("kind", "fact")
            val text = item.optString("text", "")
            if (text.isNotEmpty()) sb.append("- [").append(kind).append("] ").append(text).append('\n')
        }
        sb.append("Use memory action=add for new personal details, action=list to recall, action=forget when asked.")
        return sb.toString().trim()
    }
}
