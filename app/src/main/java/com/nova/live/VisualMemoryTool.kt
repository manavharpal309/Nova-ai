package com.nova.live

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object VisualMemoryTool {

    private const val STORE_NAME = "visual_memory_v1"
    private val main = Handler(Looper.getMainLooper())

    private fun ok(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", true).put("result", message).apply(extra)

    private fun fail(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", false).put("error", message).apply(extra)

    private fun fmt(ms: Long): String =
        DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.US)
            .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))

    private fun load(ctx: Context): Pair<List<VisualMemoryCore.Entry>?, String?> {
        val raw = SecureStore.get(ctx, STORE_NAME)
        if (raw == null) {
            if (SecureStore.has(ctx, STORE_NAME)) {
                return null to "Visual memory decrypt nahi hui (keystore key badal gayi hogi). Reset karna ho to visual_memory action=clear confirm=true bolo."
            }
            return emptyList<VisualMemoryCore.Entry>() to null
        }
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<VisualMemoryCore.Entry>()
            for (i in 0 until arr.length()) out.add(entryFromJson(arr.getJSONObject(i)))
            out to null
        } catch (t: Throwable) {
            null to "Visual memory data corrupt lag raha hai: ${t.message ?: t.javaClass.simpleName}. Clear karna ho to visual_memory action=clear confirm=true bolo."
        }
    }

    private fun entryFromJson(o: JSONObject): VisualMemoryCore.Entry {
        val tags = mutableListOf<String>()
        o.optJSONArray("tags")?.let { arr ->
            for (i in 0 until arr.length()) tags.add(arr.optString(i))
        }
        return VisualMemoryCore.Entry(
            id = o.optString("id"),
            source = VisualMemoryCore.normalizeSource(o.optString("source")),
            summary = o.optString("summary"),
            details = o.optString("details"),
            tags = tags,
            imagePath = o.optString("image_path"),
            createdAt = o.optLong("created_at", 0L)
        )
    }

    private fun entryToJson(e: VisualMemoryCore.Entry, withDetails: Boolean = true): JSONObject {
        val tags = JSONArray()
        e.tags.forEach { tags.put(it) }
        val o = JSONObject()
            .put("id", e.id)
            .put("source", e.source)
            .put("summary", e.summary)
            .put("tags", tags)
            .put("image_path", e.imagePath)
            .put("created_at", e.createdAt)
            .put("created", fmt(e.createdAt))
        if (withDetails) o.put("details", e.details)
        return o
    }

    private fun save(ctx: Context, entries: List<VisualMemoryCore.Entry>): Boolean {
        val arr = JSONArray()
        for (e in entries) arr.put(entryToJson(e))
        return SecureStore.put(ctx, STORE_NAME, arr.toString())
    }

    private fun provided(args: JSONObject, vararg names: String): String {
        for (n in names) {
            val v = args.optString(n).trim()
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private fun descriptionArg(args: JSONObject): String =
        provided(args, "description", "text", "summary", "content", "title")

    private fun tagsArg(args: JSONObject): String = args.optString("tags").trim()

    private fun formatList(total: Int, shown: List<VisualMemoryCore.Entry>, header: String): JSONObject {
        val lines = mutableListOf(header)
        for ((i, e) in shown.withIndex()) {
            val parts = mutableListOf("[${fmt(e.createdAt)}] (${e.source}) ${VisualMemoryCore.oneLine(e)}")
            if (e.tags.isNotEmpty()) parts.add("#" + e.tags.joinToString(" #"))
            if (e.imagePath.isNotEmpty()) parts.add("image")
            parts.add("id ${e.id}")
            lines.add("${i + 1}. " + parts.joinToString(" · "))
        }
        if (total > shown.size) {
            lines.add("... aur ${total - shown.size} memories hain. Search karo ya list limit badhao.")
        }
        val arr = JSONArray()
        shown.forEach { arr.put(entryToJson(it, withDetails = false)) }
        return ok(lines.joinToString("\n")) {
            put("count", total)
            put("shown", shown.size)
            put("entries", arr)
        }
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "list" }
        return try {
            when (action) {
                "remember", "add", "save", "note" -> remember(ctx, args)
                "screen", "capture", "screenshot", "remember_screen" -> screen(ctx, args)
                "list", "all", "entries" -> list(ctx, args)
                "search", "find" -> search(ctx, args)
                "get", "show", "view" -> get(ctx, args)
                "latest", "recent" -> latest(ctx, args)
                "delete", "remove", "forget", "del" -> delete(ctx, args)
                "clear", "wipe", "reset" -> clear(ctx, args)
                "status", "info" -> status(ctx)
                else -> fail("Unknown visual_memory action: $action. Use remember, screen, list, search, get, latest, delete, clear or status.")
            }
        } catch (t: Throwable) {
            fail("Visual memory failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun remember(ctx: Context, args: JSONObject): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Visual memory load nahi hui.")
        val draft = VisualMemoryCore.Draft(
            description = descriptionArg(args),
            details = provided(args, "details", "notes", "detail"),
            source = args.optString("source").trim().ifEmpty { "manual" },
            tags = VisualMemoryCore.normalizeTags(tagsArg(args)),
            imagePath = provided(args, "image_path", "path", "image")
        )
        val res = VisualMemoryCore.add(entries, draft, System.currentTimeMillis())
        if (!res.ok || res.entry == null) return fail(res.error)
        if (!save(ctx, res.entries)) {
            return fail("Visual memory encrypt karke save nahi hui. Android Keystore issue ho sakta hai; dobara try karo.")
        }
        val e = res.entry
        return ok(
            "Visual memory save ho gayi (id ${e.id}, source ${e.source}). \"${VisualMemoryCore.oneLine(e)}\"" +
                if (e.imagePath.isNotEmpty()) "\nImage: ${e.imagePath}" else ""
        ) {
            put("id", e.id)
            put("entry", entryToJson(e))
        }
    }

    private fun screen(ctx: Context, args: JSONObject): JSONObject {
        val appCtx = ctx.applicationContext
        val svc = NovaAccessibilityService.instance
        if (!NovaAccessibilityService.isEnabled(appCtx) || svc == null) {
            return fail("Accessibility service off hai. Nova Settings > Accessibility me Nova ON karo, phir screen capture ho payega.") {
                put("needs_accessibility", true)
            }
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return fail("Screen capture ke liye Android 11 ya newer chahiye.")
        }
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Visual memory load nahi hui.")
        val note = descriptionArg(args)
        val rawTags = listOf(tagsArg(args), "screen").filter { it.isNotBlank() }.joinToString(",")

        val latch = CountDownLatch(1)
        var captured: Bitmap? = null
        var captureError: String? = null
        main.post {
            try {
                svc.captureScreen { bitmap, e ->
                    captured = bitmap
                    captureError = e
                    latch.countDown()
                }
            } catch (t: Throwable) {
                captureError = t.message ?: t.javaClass.simpleName
                latch.countDown()
            }
        }
        val done = try {
            latch.await(20, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            false
        }
        if (!done) {
            reject(captured)
            return fail("Screen capture timeout ho gaya (20 seconds). Accessibility service check karke dobara try karo.")
        }
        val bitmap = captured
        if (bitmap == null) return fail(captureError ?: "Screen capture fail ho gaya.")
        val now = System.currentTimeMillis()
        var savedPath: String? = null
        try {
            savedPath = savePng(appCtx, bitmap, "memory_" + stamp() + ".png")
            var screenText = ""
            try {
                screenText = svc.screenText()
            } catch (_: Throwable) {
            }
            var aiText = ""
            var aiError = ""
            if (LlmRouter.geminiKeys(appCtx).isNotEmpty()) {
                try {
                    val prompt = buildString {
                        append("You are looking at the user's phone screen. Describe the key content on this screen in 2-4 concise sentences so it can be remembered and searched later. Include important names, numbers, dates and app context. Reply in the user's language (Hindi, Hinglish or English).")
                        if (note.isNotEmpty()) append(" The user wants to remember: \"$note\". Focus on that.")
                    }
                    aiText = ScreenVision.callGemini(Prefs.apiKey(appCtx), prompt, bitmap).trim()
                } catch (t: Throwable) {
                    aiError = t.message ?: t.javaClass.simpleName
                }
            } else {
                aiError = "Gemini API key set nahi hai"
            }
            val summary = aiText.ifBlank { screenText }.ifBlank { note }.ifBlank { "Screenshot of current screen" }
            val detailsParts = mutableListOf<String>()
            if (note.isNotEmpty()) detailsParts.add("User note: $note")
            if (screenText.isNotEmpty()) detailsParts.add("On-screen text:\n$screenText")
            if (aiError.isNotEmpty()) detailsParts.add("AI analysis: $aiError")
            val draft = VisualMemoryCore.Draft(
                description = summary,
                details = detailsParts.joinToString("\n\n"),
                source = "screen",
                tags = VisualMemoryCore.normalizeTags(rawTags),
                imagePath = savedPath.orEmpty()
            )
            val res = VisualMemoryCore.add(entries, draft, now)
            if (!res.ok || res.entry == null) return fail(res.error)
            if (!save(ctx, res.entries)) {
                return fail("Visual memory encrypt karke save nahi hui; dobara try karo.")
            }
            val e = res.entry
            val sb = StringBuilder()
            sb.append("Screen visual memory me save ho gayi (id ${e.id}).")
            if (savedPath != null) sb.append("\nImage: $savedPath")
            else sb.append("\nImage save nahi hua (storage unavailable), sirf text save hua.")
            sb.append("\nSummary: ${VisualMemoryCore.oneLine(e)}")
            if (aiText.isEmpty()) sb.append("\nAI analysis nahi hua ($aiError); on-device screen text use kiya.")
            return ok(sb.toString()) {
                put("id", e.id)
                put("ai_used", aiText.isNotEmpty())
                put("image_path", savedPath ?: "")
                put("entry", entryToJson(e))
            }
        } finally {
            reject(bitmap)
        }
    }

    private fun reject(bitmap: Bitmap?) {
        try {
            bitmap?.recycle()
        } catch (_: Throwable) {
        }
    }

    private fun list(ctx: Context, args: JSONObject): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Visual memory load nahi hui.")
        if (entries.isEmpty()) {
            return ok("Visual memory khali hai. 'visual_memory action=remember description=...' se ya action=screen se screen yaad rakho.") {
                put("count", 0)
                put("shown", 0)
                put("entries", JSONArray())
            }
        }
        val limit = args.optInt("limit", 20).coerceIn(1, 100)
        val shown = VisualMemoryCore.sorted(entries).take(limit)
        return formatList(entries.size, shown, "Visual memories (${entries.size} total, ${shown.size} shown):")
    }

    private fun search(ctx: Context, args: JSONObject): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Visual memory load nahi hui.")
        val query = args.optString("query").trim().ifEmpty { descriptionArg(args) }
        if (query.isEmpty()) return fail("Search ke liye query do (jaise Jupiter, wifi password, receipt).")
        val matches = VisualMemoryCore.search(entries, query)
        if (matches.isEmpty()) {
            return ok("Visual memory me '$query' se kuch nahi mila.") {
                put("count", 0)
                put("shown", 0)
                put("entries", JSONArray())
            }
        }
        val limit = args.optInt("limit", 20).coerceIn(1, 100)
        val shown = matches.take(limit)
        return formatList(matches.size, shown, "Visual memory search '$query' (${matches.size} matches):")
    }

    private fun get(ctx: Context, args: JSONObject): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Visual memory load nahi hui.")
        val id = args.optString("id").trim()
        if (id.isEmpty()) return fail("Memory id do (visual_memory action=list se id dekho).")
        val e = entries.firstOrNull { it.id.equals(id, ignoreCase = true) }
            ?: return fail("Visual memory '$id' nahi mili. 'visual_memory action=list' se ids dekho.")
        val sb = StringBuilder()
        sb.append("Summary: ${e.summary}\n")
        if (e.details.isNotEmpty()) sb.append("Details:\n${e.details}\n")
        sb.append("Source: ${e.source}\n")
        if (e.tags.isNotEmpty()) sb.append("Tags: ${e.tags.joinToString(", ")}\n")
        if (e.imagePath.isNotEmpty()) sb.append("Image: ${e.imagePath}\n")
        sb.append("ID: ${e.id}\nCreated: ${fmt(e.createdAt)}")
        return ok(sb.toString()) {
            put("entry", entryToJson(e))
        }
    }

    private fun latest(ctx: Context, args: JSONObject): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Visual memory load nahi hui.")
        if (entries.isEmpty()) {
            return ok("Visual memory khali hai.") {
                put("count", 0)
                put("shown", 0)
                put("entries", JSONArray())
            }
        }
        val limit = args.optInt("limit", 5).coerceIn(1, 50)
        val shown = VisualMemoryCore.latest(entries, limit)
        return formatList(entries.size, shown, "Latest visual memories (${shown.size} shown):")
    }

    private fun delete(ctx: Context, args: JSONObject): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Visual memory load nahi hui.")
        val id = args.optString("id").trim()
        val res = VisualMemoryCore.delete(entries, id)
        if (!res.ok || res.entry == null) return fail(res.error)
        if (!save(ctx, res.entries)) return fail("Visual memory se delete encrypt karke save nahi hua; dobara try karo.")
        val e = res.entry
        return ok("Visual memory delete ho gayi: \"${VisualMemoryCore.oneLine(e)}\" (id ${e.id}).") {
            put("deleted_id", e.id)
            put("count", res.entries.size)
        }
    }

    private fun clear(ctx: Context, args: JSONObject): JSONObject {
        if (!args.optBoolean("confirm", false)) {
            return fail("Saari visual memories delete karne ke liye confirm=true bhejo. Ye wapas nahi aa sakenge.")
        }
        val (entries, loadErr) = load(ctx)
        val count = entries?.size ?: -1
        if (!save(ctx, emptyList())) return fail("Visual memory clear nahi hui (encrypt/save failed); dobara try karo.")
        val msg = when {
            count > 0 -> "Visual memory clear ho gayi ($count memories delete). Saved screenshots Pictures/Nova me rahenge."
            count == 0 -> "Visual memory pehle se khali thi."
            else -> "Visual memory reset ho gayi (purana data decrypt nahi ho raha tha: ${loadErr ?: "unknown error"})."
        }
        return ok(msg) {
            put("deleted", maxOf(count, 0))
            put("count", 0)
        }
    }

    private fun status(ctx: Context): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Visual memory load nahi hui.")
        val lines = mutableListOf<String>()
        lines.add("Visual memory: ${entries.size} / ${VisualMemoryCore.MAX_ENTRIES} entries saved")
        lines.add("Storage: encrypted (Android Keystore AES-256-GCM, SecureStore)")
        lines.add("Sources: screen, camera, manual, share, other")
        lines.add(
            "Screen capture: " + if (NovaAccessibilityService.isEnabled(ctx)) "accessibility ON"
            else "accessibility OFF (Settings > Accessibility me Nova ON karo)"
        )
        lines.add(
            "AI screen analysis: " + if (LlmRouter.geminiKeys(ctx).isNotEmpty()) "Gemini key ready"
            else "Gemini key set nahi hai (screen text on-device se aayega)"
        )
        lines.add("Actions: remember, screen, list, search, get, latest, delete, clear, status")
        return ok(lines.joinToString("\n")) {
            put("count", entries.size)
            put("max", VisualMemoryCore.MAX_ENTRIES)
            put("encrypted", true)
            put("accessibility", NovaAccessibilityService.isEnabled(ctx))
        }
    }

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    private fun savePng(ctx: Context, bitmap: Bitmap, name: String): String? {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        val bytes = out.toByteArray()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Nova")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = try {
                resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            } catch (_: Throwable) {
                null
            }
            if (uri != null) {
                try {
                    resolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: throw IllegalStateException("File write nahi hui")
                    val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                    return "Pictures/Nova/$name"
                } catch (_: Throwable) {
                    try {
                        resolver.delete(uri, null, null)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        val base = ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: ctx.filesDir
        val dir = File(base, "Nova")
        if (!dir.exists() && !dir.mkdirs()) return null
        val file = File(dir, name)
        return try {
            FileOutputStream(file).use { it.write(bytes) }
            file.absolutePath
        } catch (_: Throwable) {
            null
        }
    }
}
