package com.nova.live

import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object WebFetchTool {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun fetch(urlRaw: String, query: String, maxChars: Int): JSONObject {
        return try {
            var url = urlRaw.trim()
            if (url.isEmpty()) return fail("url is required")
            if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
                url = "https://$url"
            }
            val parsed = Uri.parse(url)
            val scheme = parsed.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") {
                return fail("Only http and https URLs are supported")
            }
            val host = parsed.host?.lowercase().orEmpty()
            if (host.isEmpty()) return fail("Invalid URL: $urlRaw")
            if (isPrivateHost(host)) return fail("Local or private network URLs are not allowed")

            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
                        "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36 Nova/1.95"
                )
                .header(
                    "Accept",
                    "text/html,application/xhtml+xml,application/xml;q=0.9,text/plain;q=0.8,*/*;q=0.5"
                )
                .header("Accept-Language", "en-IN,en;q=0.9,hi;q=0.8")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return fail("Could not fetch page: HTTP ${response.code}")
                }
                val contentType = response.header("Content-Type").orEmpty()
                val body = readLimited(response.body, 400_000)
                if (body.isBlank()) return fail("Page returned empty content")

                val limit = if (maxChars <= 0) 4000 else maxChars.coerceIn(500, 8000)
                val sample = if (body.length > 600_000) body.substring(0, 600_000) else body
                val trimmed = sample.trimStart()
                val isHtml = contentType.contains("html", true) ||
                    trimmed.startsWith("<!doctype", true) ||
                    trimmed.startsWith("<html", true) ||
                    trimmed.startsWith("<head", true) ||
                    trimmed.startsWith("<body", true) ||
                    trimmed.startsWith("<div", true) ||
                    trimmed.startsWith("<article", true) ||
                    trimmed.startsWith("<p", true)

                val title: String
                val text: String
                if (isHtml) {
                    title = extractTitle(sample)
                    text = htmlToText(sample)
                } else {
                    title = ""
                    text = body.replace(Regex("[ \\t]+"), " ")
                        .replace(Regex("\\n{3,}"), "\n\n")
                        .trim()
                }
                if (text.isBlank()) return fail("Could not extract readable text from page")

                val q = query.trim()
                val sb = StringBuilder()
                val heading = title.ifBlank { host }
                sb.append("Title: ").append(heading).append("\n")
                sb.append("URL: ").append(url).append("\n")
                sb.append("Content length: ").append(text.length).append(" chars\n\n")
                if (q.isEmpty()) {
                    sb.append(text.take(limit))
                    if (text.length > limit) sb.append("\n…(truncated)")
                } else {
                    sb.append(snippets(text, q, limit))
                }
                ok(sb.toString())
            }
        } catch (t: Throwable) {
            fail("Web fetch failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun readLimited(body: okhttp3.ResponseBody?, limit: Int): String {
        if (body == null) return ""
        return body.byteStream().use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0
            while (total < limit) {
                val n = input.read(buf, 0, minOf(buf.size, limit - total))
                if (n <= 0) break
                out.write(buf, 0, n)
                total += n
            }
            out.toString("UTF-8")
        }
    }

    private fun isPrivateHost(host: String): Boolean {
        val h = host.trim('.')
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".localhost")) return true
        if (h == "0.0.0.0" || h == "::1" || h == "[::1]") return true
        val ipv4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$").matchEntire(h)
        if (ipv4 != null) {
            val a = ipv4.groupValues[1].toIntOrNull() ?: return true
            val b = ipv4.groupValues[2].toIntOrNull() ?: return true
            if (a == 10 || a == 127 || a == 0) return true
            if (a == 169 && b == 254) return true
            if (a == 192 && b == 168) return true
            if (a == 172 && b in 16..31) return true
        }
        return false
    }

    private fun extractTitle(html: String): String {
        val match = Regex(
            "<title[^>]*>(.*?)</title>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        ).find(html) ?: return ""
        return decodeEntities(match.groupValues[1])
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(160)
    }

    private fun htmlToText(html: String): String {
        var s = html
        s = Regex("<!--.*?-->", setOf(RegexOption.DOT_MATCHES_ALL)).replace(s, " ")
        s = Regex(
            "<(script|style|noscript|svg|template|iframe|canvas|nav|footer|aside|form)[^>]*>.*?</\\1>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        ).replace(s, " ")
        s = Regex(
            "<(br|/p|/div|/section|/article|/h[1-6]|/li|/tr|/blockquote|/pre|/td|/table)[^>]*>",
            RegexOption.IGNORE_CASE
        ).replace(s, "\n")
        s = Regex("<[^>]+>").replace(s, " ")
        s = decodeEntities(s)
        s = s.replace('\u00A0', ' ')
        s = s.lines().joinToString("\n") {
            it.replace(Regex("[ \\t\\x0B\\f\\r]+"), " ").trim()
        }
        s = s.replace(Regex("\\n\\s*\\n+"), "\n\n").trim()
        return s
    }

    private fun decodeEntities(input: String): String {
        var out = input
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&hellip;", "…")
            .replace("&rsquo;", "'")
            .replace("&lsquo;", "'")
            .replace("&ldquo;", "\"")
            .replace("&rdquo;", "\"")
            .replace("&copy;", "©")
            .replace("&reg;", "®")
            .replace("&trade;", "™")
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

    private fun snippets(text: String, query: String, limit: Int): String {
        val words = query.lowercase()
            .split(Regex("\\s+"))
            .map { it.trim { c -> !c.isLetterOrDigit() } }
            .filter { it.length >= 3 }
            .distinct()
            .take(8)
        if (words.isEmpty()) return text.take(limit)
        val lower = text.lowercase()
        val ranges = mutableListOf<IntRange>()
        for (w in words) {
            var from = 0
            var hits = 0
            while (hits < 2) {
                val idx = lower.indexOf(w, from)
                if (idx < 0) break
                val start = (idx - 160).coerceAtLeast(0)
                val end = (idx + w.length + 240).coerceAtMost(text.length - 1)
                val range = start..end
                if (ranges.none { it.first <= range.last && range.first <= it.last }) {
                    ranges.add(range)
                }
                from = idx + w.length
                hits++
            }
        }
        if (ranges.isEmpty()) {
            return "No direct match for \"$query\" found on the page. Page starts:\n" + text.take(limit)
        }
        ranges.sortBy { it.first }
        val merged = mutableListOf<IntRange>()
        for (r in ranges) {
            val last = merged.lastOrNull()
            if (last != null && r.first <= last.last + 1) {
                merged[merged.size - 1] = last.first..maxOf(last.last, r.last)
            } else {
                merged.add(r)
            }
        }
        val sb = StringBuilder()
        sb.append("Relevant excerpts for \"").append(query).append("\":\n")
        var used = 0
        for (r in merged) {
            var piece = text.substring(r.first, r.last + 1).trim()
            if (piece.isEmpty()) continue
            val prefix = if (r.first > 0) "…" else ""
            val suffix = if (r.last < text.length - 1) "…" else ""
            piece = prefix + piece + suffix
            if (used + piece.length > limit) {
                val remain = (limit - used).coerceAtLeast(0)
                if (remain > 0) sb.append(piece.take(remain)).append("…")
                break
            }
            sb.append(piece).append("\n\n")
            used += piece.length + 2
        }
        return sb.toString().trim()
    }
}
