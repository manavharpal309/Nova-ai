package com.nova.live

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object ClipboardHistory {
    private const val MAX_ITEMS = 60
    private const val MAX_UNPINNED = 40
    private const val MAX_TEXT = 8000
    private val lock = Any()

    @Volatile
    private var lastCapture = 0L

    private fun now(): Long = System.currentTimeMillis()

    private fun load(ctx: Context): JSONArray {
        val raw = try {
            Prefs.get(ctx).getString(Prefs.KEY_CLIPBOARD_HISTORY, "[]") ?: "[]"
        } catch (_: Throwable) {
            "[]"
        }
        return try {
            JSONArray(raw)
        } catch (_: Throwable) {
            JSONArray()
        }
    }

    private fun save(ctx: Context, arr: JSONArray) {
        try {
            Prefs.get(ctx).edit().putString(Prefs.KEY_CLIPBOARD_HISTORY, arr.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    private fun trim(arr: JSONArray): JSONArray {
        val out = JSONArray()
        var unpinned = 0
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val pinned = item.optBoolean("pinned", false)
            if (!pinned) {
                if (unpinned >= MAX_UNPINNED) continue
                unpinned++
            }
            if (out.length() >= MAX_ITEMS) break
            out.put(item)
        }
        return out
    }

    fun record(ctx: Context, text: String, source: String = "clipboard"): Boolean {
        val clean = text.trim().take(MAX_TEXT)
        if (clean.isEmpty()) return false
        synchronized(lock) {
            val arr = load(ctx)
            val keep = JSONArray()
            var existing: JSONObject? = null
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (existing == null && item.optString("text") == clean) {
                    existing = item
                } else {
                    keep.put(item)
                }
            }
            val item = existing ?: JSONObject()
                .put("id", "c" + UUID.randomUUID().toString().take(6))
                .put("pinned", false)
                .put("createdAt", now())
            item.put("text", clean)
                .put("source", source.take(60))
                .put("time", now())
            val out = JSONArray()
            out.put(item)
            for (i in 0 until keep.length()) out.put(keep.get(i))
            save(ctx, trim(out))
        }
        return true
    }

    fun list(ctx: Context): List<JSONObject> {
        val arr = synchronized(lock) { load(ctx) }
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out.sortedWith(
            compareByDescending<JSONObject> { it.optBoolean("pinned", false) }
                .thenByDescending { it.optLong("time", 0L) }
        )
    }

    fun latest(ctx: Context): JSONObject? = list(ctx).firstOrNull()

    fun search(ctx: Context, query: String, limit: Int = 20): List<JSONObject> {
        val q = query.trim().lowercase(Locale.ROOT)
        val all = list(ctx)
        if (q.isEmpty()) return all.take(limit)
        return all.filter {
            it.optString("text").lowercase(Locale.ROOT).contains(q) ||
                it.optString("source").lowercase(Locale.ROOT).contains(q)
        }.take(limit)
    }

    fun setPinned(ctx: Context, id: String, pinned: Boolean): JSONObject? {
        synchronized(lock) {
            val arr = load(ctx)
            var found: JSONObject? = null
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("id") == id) {
                    item.put("pinned", pinned)
                    found = item
                    break
                }
            }
            if (found != null) save(ctx, arr)
            return found
        }
    }

    fun delete(ctx: Context, id: String): Boolean {
        synchronized(lock) {
            val arr = load(ctx)
            val out = JSONArray()
            var removed = false
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("id") == id) {
                    removed = true
                } else {
                    out.put(item)
                }
            }
            if (removed) save(ctx, out)
            return removed
        }
    }

    fun clear(ctx: Context, keepPinned: Boolean): Int {
        synchronized(lock) {
            val arr = load(ctx)
            val out = JSONArray()
            var removed = 0
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (keepPinned && item.optBoolean("pinned", false)) out.put(item) else removed++
            }
            save(ctx, out)
            return removed
        }
    }

    fun captureCurrent(ctx: Context, source: String = "clipboard"): Boolean {
        return try {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            val clip = cm.primaryClip ?: return false
            if (clip.itemCount <= 0) return false
            val text = clip.getItemAt(0).coerceToText(ctx)?.toString().orEmpty()
            if (text.isBlank()) return false
            val latestText = latest(ctx)?.optString("text")
            if (latestText == text.trim().take(MAX_TEXT)) return false
            record(ctx, text, source)
        } catch (_: Throwable) {
            false
        }
    }

    fun onAccessibilityEvent(ctx: Context, event: AccessibilityEvent?) {
        if (event == null) return
        if (event.packageName?.toString() == ctx.packageName) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            type != AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED &&
            type != AccessibilityEvent.TYPE_VIEW_CLICKED
        ) return
        val now = System.currentTimeMillis()
        if (now - lastCapture < 1800L) return
        lastCapture = now
        try {
            captureCurrent(ctx, "auto")
        } catch (_: Throwable) {
        }
    }
}

object ClipboardAiTool {
    private const val MAX_TEXT = 8000

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun pretty(ts: Long): String =
        SimpleDateFormat("d MMM, h:mm a", Locale.US).format(Date(ts))

    private fun resolve(ctx: Context, args: JSONObject): JSONObject? {
        val all = ClipboardHistory.list(ctx)
        val id = args.optString("id").trim().removePrefix("#")
        if (id.isNotEmpty()) {
            return all.firstOrNull { it.optString("id") == id }
        }
        val index = args.optInt("index", 0)
        if (index > 0) return all.getOrNull(index - 1)
        return all.firstOrNull()
    }

    private fun describeItem(item: JSONObject, full: Boolean = false): String {
        val pinned = if (item.optBoolean("pinned", false)) " 📌" else ""
        val text = item.optString("text")
        val body = if (full) text else text.replace(Regex("\\s+"), " ").take(180)
        val source = item.optString("source", "clipboard")
        return "#${item.optString("id")}$pinned · ${pretty(item.optLong("time", 0L))} · $source\n$body"
    }

    private fun firstSentences(text: String, count: Int, maxChars: Int = 500): String {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return ""
        val parts = clean.split(Regex("(?<=[.!?।])\\s+")).filter { it.isNotBlank() }
        val joined = (if (parts.isEmpty()) listOf(clean) else parts).take(count).joinToString(" ")
        return if (joined.length <= maxChars) joined else joined.take(maxChars).trimEnd() + "…"
    }

    private fun heuristic(ctx: Context, text: String, mode: String, language: String, instruction: String): String {
        val clean = text.trim()
        return when (mode) {
            "translate" -> {
                val res = NovaExtras.translate(clean, language.ifBlank { "Hindi" })
                if (res.optBoolean("ok", false)) res.optString("result") else clean
            }
            "summarize" -> firstSentences(clean, 3)
            "bullets" -> {
                val parts = clean.split(Regex("(?<=[.!?।])\\s+|\\n+")).map { it.trim() }.filter { it.isNotEmpty() }.take(8)
                if (parts.isEmpty()) "• $clean" else parts.joinToString("\n") { "• ${it.take(220)}" }
            }
            "fix" -> clean
                .replace(Regex("[ \\t]+"), " ")
                .replace(Regex(" *\\n *"), "\n")
                .replace(Regex("\\n{3,}"), "\n\n")
                .trim()
                .let { s -> if (s.isEmpty()) s else s.replaceFirstChar { it.uppercase() } }
            "explain" -> "Simple matlab: " + firstSentences(clean, 2, 380)
            "reply" -> {
                val base = firstSentences(clean, 1, 120)
                "Thanks! " + (if (instruction.isNotBlank()) instruction.trim() else "Samajh gaya — $base")
            }
            else -> clean.replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{3,}"), "\n\n").trim()
        }
    }

    private fun ai(ctx: Context, text: String, modeRaw: String, language: String, instruction: String): String {
        val mode = modeRaw.trim().lowercase(Locale.ROOT).ifEmpty { "summarize" }
        val lang = language.trim().ifEmpty { "Hindi" }
        val task = when (mode) {
            "translate" -> "Translate the text into $lang. Reply with only the translation."
            "explain" -> "Explain this text in simple Hinglish so a normal user can understand it. Keep it short."
            "fix" -> "Fix spelling, grammar, punctuation and formatting of this text. Preserve meaning. Reply with only the corrected text."
            "rewrite" -> "Rewrite this text to be clear, natural and concise. Reply with only the rewritten text."
            "bullets" -> "Extract the key points from this text as short bullet points. Reply with only the bullets."
            "reply" -> "Draft a suitable short reply to this message. Reply with only the reply text."
            else -> "Summarize this text clearly in 2-4 short lines or bullets. Reply with only the summary."
        } + (if (instruction.isNotBlank()) "\nExtra instruction: ${instruction.trim()}" else "")
        if (LlmRouter.hasAnyProvider(ctx)) {
            try {
                val out = LlmRouter.generateText(ctx, "$task\n\nTEXT:\n$text", 900).trim()
                if (out.isNotEmpty()) return out
            } catch (_: Throwable) {
            }
        }
        return heuristic(ctx, text, mode, lang, instruction)
    }

    private fun modes(primary: String, args: JSONObject): String {
        val known = setOf("summarize", "translate", "explain", "fix", "rewrite", "bullets", "reply")
        if (primary in known) return primary
        val mode = args.optString("mode").trim().lowercase(Locale.ROOT)
        return if (mode in known) mode else "summarize"
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "list" }
        val query = args.optString("query").trim()
        return try {
            when (action) {
                "list", "history", "show" -> {
                    val limit = args.optInt("limit", 15).coerceIn(1, 40)
                    val filtered = if (query.isNotEmpty()) ClipboardHistory.search(ctx, query, limit) else ClipboardHistory.list(ctx).take(limit)
                    if (filtered.isEmpty()) {
                        ok(if (query.isNotEmpty()) "Clipboard history me \"$query\" nahi mila." else "Clipboard history khali hai. Kuch copy karo ya clipboard tool se copy karao.")
                    } else {
                        val total = ClipboardHistory.list(ctx).size
                        ok("Clipboard history (${filtered.size} of $total):\n\n" + filtered.joinToString("\n\n") { describeItem(it) })
                    }
                }
                "search", "find" -> {
                    if (query.isEmpty()) return fail("query chahiye")
                    val list = ClipboardHistory.search(ctx, query, args.optInt("limit", 20).coerceIn(1, 40))
                    if (list.isEmpty()) ok("Clipboard history me \"$query\" nahi mila.") else
                        ok("Clipboard matches (${list.size}):\n\n" + list.joinToString("\n\n") { describeItem(it) })
                }
                "latest", "get", "last" -> {
                    val item = resolve(ctx, args) ?: return ok("Clipboard history khali hai.")
                    ok(describeItem(item, full = true))
                }
                "copy", "set", "write" -> {
                    val item = if (args.optString("text").isBlank()) resolve(ctx, args) else null
                    val text = args.optString("text").ifBlank { item?.optString("text").orEmpty() }
                    if (text.isBlank()) return fail("text ya history item id chahiye")
                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        ?: return fail("Clipboard service unavailable")
                    cm.setPrimaryClip(ClipData.newPlainText("Nova", text))
                    ClipboardHistory.record(ctx, text, "Nova copy")
                    ok("Clipboard par copy ho gaya (${text.length} chars).")
                }
                "pin", "unpin" -> {
                    val item = resolve(ctx, args) ?: return fail("History item nahi mila. Pehle list karo.")
                    val pinned = action == "pin"
                    val updated = ClipboardHistory.setPinned(ctx, item.optString("id"), pinned)
                        ?: return fail("History item update nahi hua")
                    ok("#${updated.optString("id")} ${if (pinned) "pin ho gaya" else "unpin ho gaya"}.")
                }
                "delete", "remove" -> {
                    val item = resolve(ctx, args) ?: return fail("History item nahi mila. Pehle list karo.")
                    if (ClipboardHistory.delete(ctx, item.optString("id"))) ok("#${item.optString("id")} delete ho gaya.") else fail("Delete nahi hua")
                }
                "clear" -> {
                    val keepPinned = args.optBoolean("keep_pinned", true)
                    val removed = ClipboardHistory.clear(ctx, keepPinned)
                    ok("$removed clipboard history items delete kiye" + if (keepPinned) " (pinned safe hain)." else ".")
                }
                "status" -> {
                    val all = ClipboardHistory.list(ctx)
                    val pinned = all.count { it.optBoolean("pinned", false) }
                    val latest = all.firstOrNull()?.optLong("time", 0L) ?: 0L
                    ok("Clipboard history: ${all.size} items ($pinned pinned)" +
                        (if (latest > 0) " · latest ${pretty(latest)}" else " · abhi khali hai"))
                }
                "ai", "analyze", "summarize", "summarise", "translate", "explain", "fix", "rewrite", "bullets", "reply" -> {
                    val mode = modes(action, args)
                    val item = if (args.optString("text").isBlank()) resolve(ctx, args) else null
                    val rawText = args.optString("text").ifBlank { item?.optString("text").orEmpty() }.take(MAX_TEXT)
                    if (rawText.isBlank()) return fail("Clipboard history khali hai — pehle text copy karo ya text do.")
                    val result = ai(
                        ctx,
                        rawText,
                        mode,
                        args.optString("language"),
                        args.optString("instruction")
                    )
                    val extra = if (mode == "translate") " (${args.optString("language").ifBlank { "Hindi" }})" else ""
                    ok("Clipboard AI · $mode$extra:\n\n$result")
                }
                "capture" -> {
                    val captured = ClipboardHistory.captureCurrent(ctx, "manual")
                    if (captured) ok("Current clipboard text history me save ho gaya.") else ok("Clipboard me naya readable text nahi mila.")
                }
                else -> fail("Unknown clipboard_ai action: $action. Use list, search, latest, copy, pin, unpin, delete, clear, status, capture or ai (summarize/translate/explain/fix/rewrite/bullets/reply).")
            }
        } catch (t: Throwable) {
            fail("Clipboard AI failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
