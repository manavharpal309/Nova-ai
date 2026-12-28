package com.nova.live

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

object AbilityTools {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun webSearch(queryRaw: String, countRaw: Int): JSONObject {
        val query = queryRaw.trim()
        if (query.isEmpty()) return fail("query is required")
        val count = if (countRaw <= 0) 6 else countRaw.coerceIn(1, 10)
        return try {
            val encoded = URLEncoder.encode(query, "UTF-8")
            val url = "https://www.bing.com/search?format=rss&count=$count&q=$encoded"
            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36 Nova/1.98"
                )
                .header("Accept-Language", "en-IN,en;q=0.9,hi;q=0.8")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return fail("Search failed: HTTP ${response.code}")
                val xml = response.body?.string().orEmpty()
                val items = Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(xml)
                    .map { it.groupValues[1] }
                    .take(count)
                val sb = StringBuilder()
                var n = 0
                for (item in items) {
                    val title = tag(item, "title")
                    val link = tag(item, "link")
                    val desc = tag(item, "description")
                    if (title.isEmpty() && link.isEmpty()) continue
                    n++
                    sb.append(n).append(". ").append(title.ifBlank { link }).append('\n')
                    if (link.isNotEmpty()) sb.append(link).append('\n')
                    if (desc.isNotEmpty()) sb.append(desc).append('\n')
                    sb.append('\n')
                }
                if (sb.isEmpty()) return fail("No search results found for \"$query\"")
                ok("Search results for \"$query\":\n\n" + sb.toString().trim())
            }
        } catch (t: Throwable) {
            fail("Web search failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun tag(xml: String, name: String): String {
        val m = Regex("<$name>(.*?)</$name>", RegexOption.DOT_MATCHES_ALL).find(xml) ?: return ""
        val cleaned = m.groupValues[1]
            .replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return decodeEntities(cleaned)
    }

    private fun decodeEntities(input: String): String {
        var out = input
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace("&hellip;", "…")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
        out = Regex("&#x([0-9a-fA-F]+);").replace(out) { m ->
            try {
                String(Character.toChars(m.groupValues[1].toInt(16)))
            } catch (_: Throwable) {
                ""
            }
        }
        out = Regex("&#(\\d+);").replace(out) { m ->
            try {
                String(Character.toChars(m.groupValues[1].toInt()))
            } catch (_: Throwable) {
                ""
            }
        }
        return out.replace("&amp;", "&")
    }

    fun clipboard(context: Context, actionRaw: String, text: String): JSONObject {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return fail("Clipboard service unavailable")
        return when (actionRaw.trim().lowercase().ifEmpty { "get" }) {
            "set", "copy", "write" -> {
                if (text.isEmpty()) return fail("text is required to copy to clipboard")
                cm.setPrimaryClip(ClipData.newPlainText("Nova", text))
                try {
                    ClipboardHistory.record(context, text, "Nova copy")
                } catch (_: Throwable) {
                }
                ok("Copied to clipboard")
            }
            "get", "read", "paste" -> {
                val clip = cm.primaryClip
                val item = if (clip != null && clip.itemCount > 0) clip.getItemAt(0) else null
                val value = try {
                    item?.coerceToText(context)?.toString().orEmpty()
                } catch (_: Throwable) {
                    ""
                }
                if (value.isEmpty()) {
                    fail("Clipboard is empty or not readable")
                } else {
                    try {
                        ClipboardHistory.record(context, value, "clipboard read")
                    } catch (_: Throwable) {
                    }
                    ok(value)
                }
            }
            else -> fail("action must be get or set")
        }
    }

    fun shareText(context: Context, textRaw: String): JSONObject {
        val text = textRaw.trim()
        if (text.isEmpty()) return fail("text is required")
        return try {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
            }
            val chooser = Intent.createChooser(send, "Share with").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            ok("Share sheet opened")
        } catch (t: Throwable) {
            fail("Could not open share sheet: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun listApps(context: Context): JSONObject {
        return try {
            val pm = context.packageManager
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            @Suppress("DEPRECATION")
            val resolved = pm.queryIntentActivities(intent, 0)
            val names = resolved.mapNotNull { info ->
                try {
                    info.loadLabel(pm)?.toString()?.trim()
                } catch (_: Throwable) {
                    null
                }
            }.filter { !it.isNullOrEmpty() }.distinct().sortedBy { it.lowercase() }
            if (names.isEmpty()) return fail("No installed apps found")
            val shown = names.take(200)
            val suffix = if (names.size > shown.size) ", …" else ""
            ok("Installed apps (${names.size}): " + shown.joinToString(", ") + suffix)
        } catch (t: Throwable) {
            fail("Could not list apps: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun waitSeconds(secondsRaw: Int): JSONObject {
        val seconds = if (secondsRaw <= 0) 3 else secondsRaw.coerceIn(1, 30)
        try {
            Thread.sleep(seconds * 1000L)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return ok("Waited $seconds seconds")
    }
}
