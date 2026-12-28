package com.nova.live

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

object ShareInbox {
    private const val MAX_ITEMS = 30
    private const val MAX_FILES = 5
    private const val MAX_FILE_BYTES = 25L * 1024L * 1024L
    private const val MAX_TEXT = 8000

    data class Shared(val id: String, val label: String, val prompt: String)

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun inboxDir(ctx: Context): File {
        val dir = File(ctx.filesDir, "shared")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    private fun readItems(ctx: Context): MutableList<JSONObject> {
        val out = mutableListOf<JSONObject>()
        try {
            val raw = Prefs.get(ctx).getString(Prefs.KEY_SHARE_INBOX, "") ?: ""
            if (raw.isNotBlank()) {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun saveItems(ctx: Context, list: List<JSONObject>) {
        val arr = JSONArray()
        for (item in list) arr.put(item)
        Prefs.get(ctx).edit().putString(Prefs.KEY_SHARE_INBOX, arr.toString()).apply()
    }

    private fun deleteFilesOf(ctx: Context, item: JSONObject) {
        val files = item.optJSONArray("files") ?: return
        val dir = inboxDir(ctx).canonicalFile
        for (i in 0 until files.length()) {
            val path = files.optJSONObject(i)?.optString("path").orEmpty()
            if (path.isBlank()) continue
            try {
                val f = File(path).canonicalFile
                if (f.parentFile == dir) f.delete()
            } catch (_: Throwable) {
            }
        }
    }

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun sanitizeName(raw: String): String {
        val base = raw.substringAfterLast('/').substringAfterLast('\\')
            .replace(Regex("[\\\\/:*?\"<>|\\x00-\\x1F]"), "_")
            .replace(Regex("\\s+"), "_")
            .trim('.', '_', ' ')
        return base.ifEmpty { "shared_${System.currentTimeMillis()}" }.take(80)
    }

    private fun displayName(ctx: Context, uri: Uri): String {
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val n = c.getString(idx)
                        if (!n.isNullOrBlank()) return sanitizeName(n)
                    }
                }
            }
        } catch (_: Throwable) {
        }
        return sanitizeName(uri.lastPathSegment ?: "shared_file")
    }

    private fun mimeOf(ctx: Context, uri: Uri, fallback: String): String {
        val direct = try {
            ctx.contentResolver.getType(uri)
        } catch (_: Throwable) {
            null
        }
        if (!direct.isNullOrBlank()) return direct
        val ext = uri.lastPathSegment?.substringAfterLast('.', "")?.lowercase(Locale.ROOT).orEmpty()
        val guessed = if (ext.isNotEmpty()) MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) else null
        return guessed ?: fallback.ifBlank { "application/octet-stream" }
    }

    @Suppress("DEPRECATION")
    private fun streamUris(intent: Intent, multiple: Boolean): List<Uri> {
        val out = mutableListOf<Uri>()
        try {
            if (multiple) {
                val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }
                if (list != null) out.addAll(list.filterNotNull())
                if (out.isEmpty()) {
                    val single = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    } else {
                        intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                    }
                    if (single != null) out.add(single)
                }
            } else {
                val single = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                }
                if (single != null) out.add(single)
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun copySharedFile(ctx: Context, uri: Uri, index: Int, errors: MutableList<String>): JSONObject? {
        val name = displayName(ctx, uri)
        val mime = mimeOf(ctx, uri, "application/octet-stream")
        val dir = inboxDir(ctx)
        val target = File(dir, "${System.currentTimeMillis()}_${index}_$name")
        return try {
            val input = if (uri.scheme == "file") {
                FileInputStream(File(uri.path ?: return null))
            } else {
                ctx.contentResolver.openInputStream(uri) ?: run {
                    errors.add("$name open nahi hui")
                    return null
                }
            }
            var total = 0L
            input.use { ins ->
                FileOutputStream(target).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_FILE_BYTES) {
                            errors.add("$name 25 MB se badi hai, skip kiya")
                            throw IllegalStateException("too_large")
                        }
                        out.write(buf, 0, n)
                    }
                }
            }
            JSONObject()
                .put("name", name)
                .put("path", target.absolutePath)
                .put("mime", mime)
                .put("size", total)
        } catch (_: Throwable) {
            try {
                target.delete()
            } catch (_: Throwable) {
            }
            null
        }
    }

    private fun buildPrompt(item: JSONObject): String {
        val sb = StringBuilder("Shared via Android share sheet")
        if (item.optString("subject").isNotBlank()) {
            sb.append(" (subject: ").append(item.optString("subject")).append(")")
        }
        sb.append(":\n")
        val text = item.optString("text")
        if (text.isNotBlank()) {
            sb.append("Text: ").append(text.take(MAX_TEXT)).append("\n")
        }
        val files = item.optJSONArray("files")
        if (files != null && files.length() > 0) {
            sb.append("Files saved on this phone:\n")
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                sb.append("- ").append(f.optString("path"))
                    .append(" (").append(f.optString("mime", "file"))
                    .append(", ").append(f.optLong("size", 0) / 1024).append(" KB)\n")
            }
            sb.append("Use read_file or other phone tools to inspect these files if needed, then help with the shared content.")
        }
        if (item.has("errors")) {
            val errs = item.optJSONArray("errors")
            if (errs != null && errs.length() > 0) {
                val list = mutableListOf<String>()
                for (i in 0 until errs.length()) list.add(errs.optString(i))
                if (list.isNotEmpty()) sb.append("\nNote: ").append(list.joinToString("; "))
            }
        }
        return sb.toString().trim()
    }

    fun capture(ctx: Context, intent: Intent): Shared? {
        try {
            val action = intent.action
            if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return null
            val multiple = action == Intent.ACTION_SEND_MULTIPLE
            val text = (intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: "").trim()
            val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim()
            val type = intent.type.orEmpty().ifBlank { "text/plain" }
            val uris = streamUris(intent, multiple)
            if (text.isEmpty() && uris.isEmpty()) return null

            val errors = mutableListOf<String>()
            val filesArr = JSONArray()
            val chosen = uris.take(MAX_FILES)
            if (uris.size > MAX_FILES) errors.add("${uris.size - MAX_FILES} extra files skip ki (max $MAX_FILES)")
            for ((idx, uri) in chosen.withIndex()) {
                val f = copySharedFile(ctx, uri, idx, errors)
                if (f != null) filesArr.put(f)
            }
            if (uris.isNotEmpty() && filesArr.length() == 0 && text.isEmpty()) {
                if (errors.isNotEmpty()) errors.clear()
                errors.add("Shared file(s) copy nahi ho payi")
            }

            val now = System.currentTimeMillis()
            val id = "sh" + UUID.randomUUID().toString().take(6)
            val kind = if (filesArr.length() > 0) "file" else "text"
            val firstFile = if (filesArr.length() > 0) filesArr.optJSONObject(0)?.optString("name").orEmpty() else ""
            val label = when {
                filesArr.length() > 1 -> "$firstFile +${filesArr.length() - 1} files"
                filesArr.length() == 1 -> firstFile
                text.length > 60 -> text.take(60).replace(Regex("\\s+"), " ") + "…"
                else -> text.ifBlank { "Shared item" }
            }
            val item = JSONObject()
                .put("id", id)
                .put("time", now)
                .put("kind", kind)
                .put("mime", type)
                .put("name", label)
                .put("subject", subject.take(300))
                .put("text", text.take(MAX_TEXT))
                .put("files", filesArr)
            if (errors.isNotEmpty()) {
                val arr = JSONArray()
                for (e in errors) arr.put(e)
                item.put("errors", arr)
            }
            val list = readItems(ctx)
            list.add(0, item)
            while (list.size > MAX_ITEMS) {
                val removed = list.removeAt(list.size - 1)
                deleteFilesOf(ctx, removed)
            }
            saveItems(ctx, list)
            return Shared(id, label, buildPrompt(item))
        } catch (t: Throwable) {
            try {
                val item = JSONObject()
                    .put("id", "sh" + UUID.randomUUID().toString().take(6))
                    .put("time", System.currentTimeMillis())
                    .put("kind", "text")
                    .put("mime", "text/plain")
                    .put("name", "Shared item")
                    .put("text", "Share capture error: ${t.message ?: t.javaClass.simpleName}")
                    .put("files", JSONArray())
                val list = readItems(ctx)
                list.add(0, item)
                saveItems(ctx, list)
                return Shared(item.optString("id"), "Shared item", buildPrompt(item))
            } catch (_: Throwable) {
                return null
            }
        }
    }

    private fun itemSummary(item: JSONObject, withBody: Boolean): String {
        val sb = StringBuilder()
        sb.append("#").append(item.optString("id"))
            .append(" · ").append(SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()).format(Date(item.optLong("time", 0))))
            .append(" · ").append(item.optString("kind", "text"))
            .append(" · ").append(item.optString("name"))
        val files = item.optJSONArray("files")
        if (files != null) {
            for (i in 0 until files.length()) {
                val f = files.optJSONObject(i) ?: continue
                sb.append("\n  file: ").append(f.optString("path"))
                    .append(" (").append(f.optString("mime", "file"))
                    .append(", ").append(f.optLong("size", 0) / 1024).append(" KB)")
            }
        }
        val text = item.optString("text")
        if (text.isNotBlank()) {
            sb.append(if (withBody) "\n  text: " + text.take(2500) else "\n  text: " + text.take(140).replace(Regex("\\s+"), " "))
        }
        if (withBody && item.has("errors")) {
            val errs = item.optJSONArray("errors")
            if (errs != null && errs.length() > 0) {
                val list = mutableListOf<String>()
                for (i in 0 until errs.length()) list.add(errs.optString(i))
                sb.append("\n  errors: ").append(list.joinToString("; "))
            }
        }
        return sb.toString()
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val appCtx = ctx.applicationContext
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "latest" }
        return try {
            val items = readItems(appCtx)
            when (action) {
                "status" -> {
                    val dir = inboxDir(appCtx)
                    val bytes = items.sumOf { it.optLong("size", 0) } +
                        items.sumOf { item ->
                            val files = item.optJSONArray("files")
                            var sum = 0L
                            if (files != null) for (i in 0 until files.length()) sum += files.optJSONObject(i)?.optLong("size", 0) ?: 0L
                            sum
                        }
                    ok("Share inbox: ${items.size}/$MAX_ITEMS item(s), ${bytes / 1024} KB files. Shared files folder: ${dir.absolutePath}")
                }
                "latest", "last", "show", "get" -> {
                    val id = args.optString("id").trim().removePrefix("#")
                    val item = if (id.isNotEmpty()) items.firstOrNull { it.optString("id") == id } else items.firstOrNull()
                    if (item == null) fail(if (id.isNotEmpty()) "Share item #$id nahi mila" else "Share inbox khali hai. Android share sheet se koi text/file Nova ko share karo.")
                    else ok(itemSummary(item, true))
                }
                "list", "history" -> {
                    if (items.isEmpty()) {
                        ok("Share inbox khali hai.")
                    } else {
                        val count = args.optInt("count", 8).coerceIn(1, MAX_ITEMS)
                        val sb = StringBuilder("Share inbox (${items.size}):\n")
                        for (item in items.take(count)) sb.append(itemSummary(item, false)).append('\n')
                        ok(sb.toString().trim())
                    }
                }
                "search", "find" -> {
                    val q = args.optString("query").trim().lowercase(Locale.ROOT)
                    if (q.isEmpty()) return fail("query chahiye")
                    val matches = items.filter { item ->
                        val files = item.optJSONArray("files")
                        val names = mutableListOf<String>()
                        if (files != null) for (i in 0 until files.length()) files.optJSONObject(i)?.optString("name")?.let { names.add(it) }
                        (item.optString("name") + " " + item.optString("subject") + " " + item.optString("text") + " " + item.optString("mime") + " " + names.joinToString(" "))
                            .lowercase(Locale.ROOT).contains(q)
                    }
                    if (matches.isEmpty()) ok("Koi shared item '$q' se match nahi hua")
                    else {
                        val sb = StringBuilder("Shared matches (${matches.size}):\n")
                        for (item in matches.take(10)) sb.append(itemSummary(item, false)).append('\n')
                        ok(sb.toString().trim())
                    }
                }
                "remove", "delete" -> {
                    val id = args.optString("id").trim().removePrefix("#")
                    if (id.isEmpty()) return fail("id chahiye")
                    val idx = items.indexOfFirst { it.optString("id") == id }
                    if (idx < 0) return fail("Share item #$id nahi mila")
                    val item = items.removeAt(idx)
                    deleteFilesOf(appCtx, item)
                    saveItems(appCtx, items)
                    ok("Share item #$id hata diya")
                }
                "clear" -> {
                    for (item in items) deleteFilesOf(appCtx, item)
                    saveItems(appCtx, emptyList())
                    ok("${items.size} shared item(s) aur unki copied files hata di")
                }
                else -> fail("Unknown share_inbox action. Use latest, list, search, status, remove or clear.")
            }
        } catch (t: Throwable) {
            fail("Share inbox error: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
