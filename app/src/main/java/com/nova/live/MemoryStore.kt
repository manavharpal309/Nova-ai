package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object MemoryStore {

    private const val PREFS = "nova_memory"
    private const val KEY = "items"
    private const val DAY_MS = 86_400_000L

    val KINDS = MemoryCore.KINDS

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

    private fun entries(items: List<JSONObject>): List<MemoryCore.Entry> =
        items.map {
            MemoryCore.Entry(
                it.optString("text", ""),
                MemoryCore.kindOf(it.optString("kind", "fact")),
                it.optLong("at", 0L)
            )
        }

    private fun itemOf(e: MemoryCore.Entry): JSONObject =
        JSONObject()
            .put("text", e.text.take(MemoryCore.maxTextFor(e.kind)))
            .put("kind", MemoryCore.kindOf(e.kind))
            .put("at", e.at)

    fun run(
        ctx: Context,
        actionRaw: String,
        textRaw: String,
        kindRaw: String,
        queryRaw: String
    ): JSONObject = run(
        ctx,
        JSONObject()
            .put("action", actionRaw)
            .put("text", textRaw)
            .put("kind", kindRaw)
            .put("query", queryRaw)
    )

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase().ifEmpty { "list" }
        return when (action) {
            "add", "remember", "save" -> add(ctx, args.optString("text"), args.optString("kind"))
            "list", "get", "all" -> list(ctx)
            "recall", "search", "find", "query" ->
                recall(ctx, args.optString("query").ifBlank { args.optString("text") }, args.optInt("limit", 8))
            "forget", "delete", "remove" -> forget(ctx, args.optString("query").ifBlank { args.optString("text") })
            "clear", "wipe", "reset" -> {
                save(ctx, emptyList())
                ok("All memories cleared")
            }
            "summarize", "summary", "digest" -> summarize(ctx, args.optInt("days", 7))
            "export", "backup" -> export(ctx)
            "import", "restore" -> import(
                ctx,
                args.optString("data").ifBlank { args.optString("json") }.ifBlank { args.optString("text") }
            )
            else -> fail("action must be add, list, recall, summarize, forget, clear, export or import")
        }
    }

    private fun add(ctx: Context, textRaw: String, kindRaw: String): JSONObject {
        val raw = textRaw.trim()
        if (raw.isEmpty()) return fail("text is required to save a memory")
        if (!Prefs.memoryEnabled(ctx)) return fail("Memory off hai — Settings me 'Yaadein yaad rakho' on karo")
        val kind = MemoryCore.kindOf(kindRaw)
        val text = raw.take(MemoryCore.maxTextFor(kind))
        val items = all(ctx)
        val existing = entries(items)
        if (MemoryCore.isDuplicate(existing.map { it.text }, text)) {
            return ok("Already remembered: $text")
        }
        val now = System.currentTimeMillis()
        val merged = existing + MemoryCore.Entry(text, kind, now)
        val pruned = MemoryCore.prune(merged, now)
        save(ctx, pruned.map { itemOf(it) })
        return ok("Remembered ($kind): $text")
    }

    private fun list(ctx: Context): JSONObject {
        val items = all(ctx)
        if (items.isEmpty()) return ok("No memories saved yet.")
        val sb = StringBuilder("Memories (${items.size}):\n")
        for (item in items) {
            val kind = MemoryCore.kindOf(item.optString("kind", "fact"))
            val text = item.optString("text", "")
            if (text.isNotEmpty()) sb.append("- [").append(kind).append("] ").append(text).append('\n')
        }
        return ok(sb.toString().trim())
    }

    private fun recall(ctx: Context, queryRaw: String, limitRaw: Int): JSONObject {
        val query = queryRaw.trim()
        if (query.isEmpty()) return list(ctx)
        val items = all(ctx)
        if (items.isEmpty()) return ok("No memories saved yet.")
        val entries = entries(items)
        val now = System.currentTimeMillis()
        val limit = limitRaw.coerceIn(1, 20)
        val matched = entries.count { MemoryCore.score(query, it, now) > 0.0 }
        if (matched == 0) {
            val recent = entries.sortedByDescending { it.at }.take(5)
            val sb = StringBuilder("No memories matched \"$query\". Recent memories:\n")
            for (e in recent) sb.append("- [").append(MemoryCore.kindOf(e.kind)).append("] ").append(e.text).append('\n')
            return ok(sb.toString().trim())
        }
        val picked = MemoryCore.rank(entries, query, limit, now)
        val sb = StringBuilder("Relevant memories for \"$query\" (${picked.size}):\n")
        for (e in picked) {
            sb.append("- [").append(MemoryCore.kindOf(e.kind)).append("] ").append(e.text).append('\n')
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

    private fun summarize(ctx: Context, daysRaw: Int): JSONObject {
        if (!Prefs.memoryEnabled(ctx)) return fail("Memory off hai — Settings me 'Yaadein yaad rakho' on karo")
        val days = daysRaw.coerceIn(1, 90)
        val now = System.currentTimeMillis()
        val from = now - days * DAY_MS
        val allEntries = entries(all(ctx))
        val recent = allEntries
            .filter { it.text.isNotBlank() && (it.at == 0L || it.at >= from) }
            .sortedByDescending { it.at }
        if (recent.isEmpty()) {
            return fail("Last $days din me koi memory nahi hai summarize karne ke liye.")
        }
        val input = recent.take(40).joinToString("\n") { "- [${MemoryCore.kindOf(it.kind)}] ${it.text.trim()}" }
        val prompt = "You are Nova's memory assistant. Summarize these memories about the user from the last $days days " +
            "into a short durable summary (2-5 lines, same language as the memories, Hinglish is fine). " +
            "Keep names, dates, preferences, promises and key events; drop small talk.\n\n$input"
        val llm = try {
            if (LlmRouter.hasAnyProvider(ctx)) LlmRouter.generateText(ctx, prompt, 400).trim() else ""
        } catch (_: Throwable) {
            ""
        }
        if (llm.isNotEmpty()) {
            val text = llm.take(MemoryCore.MAX_SUMMARY_TEXT)
            val existing = entries(all(ctx))
            if (MemoryCore.isDuplicate(existing.map { it.text }, text)) {
                return ok("Summary already saved:\n$text")
            }
            val merged = existing + MemoryCore.Entry(text, "summary", now)
            val pruned = MemoryCore.prune(merged, now)
            save(ctx, pruned.map { itemOf(it) })
            return ok("Memory summary saved (last $days days):\n$text")
        }
        val digest = MemoryCore.digest(allEntries, from, now, 12)
        return ok("LLM provider set nahi hai — rule-based digest (last $days days):\n$digest")
    }

    private fun export(ctx: Context): JSONObject {
        val arr = JSONArray()
        all(ctx).forEach { arr.put(JSONObject(it.toString())) }
        val json = arr.toString(2)
        return ok(json).put("count", arr.length()).put("json", json)
    }

    private fun import(ctx: Context, dataRaw: String): JSONObject {
        val raw = dataRaw.trim()
        if (raw.isEmpty()) return fail("data is required: paste memory export JSON")
        val arr = try {
            if (raw.startsWith("[")) {
                JSONArray(raw)
            } else {
                val obj = JSONObject(raw)
                obj.optJSONArray("memories") ?: obj.optJSONArray("items")
            }
        } catch (_: Throwable) {
            null
        } ?: return fail("Invalid JSON — memory export ka JSON array ya {\"memories\":[...]} do")
        val incoming = mutableListOf<MemoryCore.Entry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val text = o.optString("text").trim()
            if (text.isEmpty()) continue
            incoming.add(
                MemoryCore.Entry(
                    text,
                    MemoryCore.kindOf(o.optString("kind", "fact")),
                    o.optLong("at", 0L)
                )
            )
        }
        if (incoming.isEmpty()) return fail("JSON me koi valid memory nahi mili (text field chahiye)")
        val (merged, added) = MemoryCore.merge(entries(all(ctx)), incoming)
        val now = System.currentTimeMillis()
        val pruned = MemoryCore.prune(merged, now)
        save(ctx, pruned.map { itemOf(it) })
        val skipped = incoming.size - added
        return ok("Imported $added memories ($skipped duplicate/skipped). Total: ${pruned.size}.")
            .put("added", added).put("skipped", skipped).put("total", pruned.size)
    }

    fun promptBlock(ctx: Context, query: String? = null): String {
        if (!Prefs.memoryEnabled(ctx)) {
            return "MEMORIES ABOUT THE USER: turned off by the user. Do not save new personal memories; if asked, tell them to turn on Yaadein in Settings."
        }
        val items = all(ctx)
        if (items.isEmpty()) {
            return "MEMORIES ABOUT THE USER: none saved yet. " +
                "Use the memory tool (action=add) to save important personal details the user shares."
        }
        val entries = entries(items)
        val now = System.currentTimeMillis()
        val q = query?.trim().orEmpty()
        val picked = MemoryCore.rank(entries, q, if (q.isEmpty()) 30 else 20, now)
        val sb = StringBuilder("THINGS YOU REMEMBER ABOUT THE USER ")
        if (q.isEmpty()) {
            sb.append("(use naturally when relevant, don't recite all at once):\n")
        } else {
            sb.append("(auto-recalled for this request; use naturally when relevant, don't recite all at once):\n")
        }
        for (e in picked) {
            if (e.text.isNotBlank()) {
                sb.append("- [").append(MemoryCore.kindOf(e.kind)).append("] ").append(e.text).append('\n')
            }
        }
        sb.append(
            "Use memory action=add for new personal details, action=recall with query to search memories, " +
                "action=summarize to save a period summary, action=export/import for JSON backup, " +
                "action=forget when asked."
        )
        return sb.toString().trim()
    }
}
