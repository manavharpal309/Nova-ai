package com.nova.live

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.max

object WebResearchTools {

    private const val UA =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36 Nova/2.50"
    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0 Safari/537.36"

    const val ACTION_PRICE_CHECK = "com.nova.live.action.PRICE_CHECK"
    const val ACTION_PAGE_CHECK = "com.nova.live.action.PAGE_CHECK"
    private const val REQ_PRICE = 9301
    private const val REQ_PAGE = 9302

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(50, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun now(): Long = System.currentTimeMillis()

    private fun fmtTime(ts: Long): String =
        if (ts <= 0L) "never"
        else SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(ts))

    fun command(ctx: Context, name: String, args: JSONObject): JSONObject {
        return try {
            when (name) {
                "deep_research" -> deepResearch(ctx, args)
                "price_tracker" -> priceTracker(ctx, args)
                "page_monitor" -> pageMonitor(ctx, args)
                "rss_digest" -> rssDigest(ctx, args)
                "summarize_link" -> summarizeLink(ctx, args)
                "doc_chat" -> docChat(ctx, args)
                else -> fail("Unknown research tool: $name")
            }
        } catch (t: Throwable) {
            fail("${t.javaClass.simpleName}: ${t.message ?: "failed"}")
        }
    }

    private fun getRaw(
        url: String,
        limit: Int = 700_000,
        headers: Map<String, String> = emptyMap()
    ): String {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept-Language", "en-IN,en;q=0.9,hi;q=0.8")
        for ((key, value) in headers) builder.header(key, value)
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            val body = readLimited(response.body, limit)
            return if (body.length > limit) body.substring(0, limit) else body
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

    private fun getBytes(url: String, limit: Int = 26 * 1024 * 1024): ByteArray {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("Accept-Language", "en-IN,en;q=0.9,hi;q=0.8")
        client.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            val body = response.body ?: throw IllegalStateException("Empty response body")
            if (body.contentLength() > limit) throw IllegalStateException("File too large")
            val bytes = body.bytes()
            if (bytes.size > limit) throw IllegalStateException("File too large")
            return bytes
        }
    }

    private fun normalizeUrl(raw: String): String? {
        var url = raw.trim()
        if (url.isEmpty()) return null
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            url = "https://$url"
        }
        val parsed = Uri.parse(url)
        val scheme = parsed.scheme?.lowercase(Locale.ROOT)
        if (scheme != "http" && scheme != "https") return null
        val host = parsed.host?.lowercase(Locale.ROOT).orEmpty()
        if (host.isEmpty() || isPrivateHost(host)) return null
        return url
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

    private fun loadList(ctx: Context, key: String): MutableList<JSONObject> {
        val out = mutableListOf<JSONObject>()
        try {
            val raw = Prefs.get(ctx).getString(key, "") ?: ""
            if (raw.isNotBlank()) {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun saveList(ctx: Context, key: String, list: List<JSONObject>) {
        val arr = JSONArray()
        for (item in list) arr.put(item)
        Prefs.get(ctx).edit().putString(key, arr.toString()).apply()
    }

    private fun sha256(text: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { String.format(Locale.US, "%02x", it) }
    }

    private fun notifId(key: String): Int = ("watch:" + key).hashCode() and 0x7FFFFFFF

    private fun gemini(
        ctx: Context,
        system: String,
        prompt: String,
        maxTokens: Int = 1600
    ): String? {
        val key = Prefs.apiKey(ctx).trim()
        if (key.isEmpty()) return null
        return try {
            val contents = JSONArray().put(
                JSONObject()
                    .put("role", "user")
                    .put(
                        "parts",
                        JSONArray().put(JSONObject().put("text", prompt))
                    )
            )
            val out = GeminiApi.generate(
                key,
                contents,
                system,
                null,
                temperature = 0.3,
                maxTokens = maxTokens
            )
            GeminiApi.extractText(out.content).trim().takeIf { it.isNotEmpty() }
        } catch (_: Throwable) {
            null
        }
    }

    private fun stripCdata(s: String): String =
        s.replace("<![CDATA[", "").replace("]]>", "")

    private fun decodeEntities(input: String): String {
        var out = stripCdata(input)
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

    private fun stripHtml(html: String): String {
        var s = html
        s = Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL).replace(s, " ")
        s = Regex(
            "<(script|style|noscript|svg|template|iframe|canvas|nav|footer|aside|form)[^>]*>.*?</\\1>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        ).replace(s, " ")
        s = Regex(
            "<(br|/p|/div|/section|/article|/h[1-6]|/li|/tr|/blockquote|/pre|/td|/table)[^>]*>",
            RegexOption.IGNORE_CASE
        ).replace(s, "\n")
        s = Regex("<[^>]+>").replace(s, " ")
        s = decodeEntities(s).replace('\u00A0', ' ')
        s = s.lines().joinToString("\n") { it.replace(Regex("[ \\t\\x0B\\f\\r]+"), " ").trim() }
        return s.replace(Regex("\\n\\s*\\n+"), "\n\n").trim()
    }

    private fun htmlTitle(html: String): String {
        val m = Regex(
            "<title[^>]*>(.*?)</title>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        ).find(html) ?: return ""
        return decodeEntities(m.groupValues[1]).replace(Regex("\\s+"), " ").trim().take(160)
    }

    private fun xmlTag(block: String, name: String): String {
        val m = Regex(
            "<$name(?:\\s[^>]*)?>(.*?)</$name>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        ).find(block) ?: return ""
        val raw = decodeEntities(m.groupValues[1])
        return raw.replace(Regex("<[^>]+>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun extractiveSummary(text: String, maxPoints: Int): String {
        val clean = text.replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return ""
        val sentences = clean.split(Regex("(?<=[.!?।])\\s+"))
            .map { it.trim() }
            .filter { it.length >= 35 }
            .distinct()
        if (sentences.isEmpty()) return "• " + clean.take(700)
        val picked = mutableListOf<String>()
        for (s in sentences) {
            if (picked.size >= maxPoints) break
            if (picked.none { it.take(60).equals(s.take(60), ignoreCase = true) }) {
                picked.add(s)
            }
        }
        return picked.joinToString("\n") { "• " + it.take(420) }
    }

    // ---------------------------------------------------------------- search

    private data class Hit(val title: String, val url: String, val snippet: String)
    private data class Source(val title: String, val url: String, val text: String)

    private fun bingSearch(query: String, count: Int): List<Hit> {
        return try {
            val url = "https://www.bing.com/search?format=rss&count=${count.coerceIn(1, 10)}&q=" +
                URLEncoder.encode(query, "UTF-8")
            val xml = getRaw(url, 500_000)
            Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(xml)
                .mapNotNull { m ->
                    val block = m.groupValues[1]
                    val link = xmlTag(block, "link")
                    val title = xmlTag(block, "title")
                    val desc = xmlTag(block, "description")
                    if (link.isEmpty()) null else Hit(title.ifEmpty { link }, link, desc)
                }
                .take(count)
                .toList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun deepResearch(ctx: Context, args: JSONObject): JSONObject {
        val query = args.optString("query").trim()
        if (query.isEmpty()) return fail("query is required")
        val depth = args.optInt("depth", 2).coerceIn(1, 3)
        val focus = args.optString("focus").trim()
        val defaultSources = when (depth) {
            1 -> 3
            2 -> 5
            else -> 8
        }
        val maxSources = args.optInt("max_sources", defaultSources).coerceIn(1, 10)

        val queries = LinkedHashSet<String>()
        queries.add(query)
        if (depth >= 2) {
            queries.add("$query latest facts")
            queries.add("$query explained")
            queries.add("$query " + SimpleDateFormat("yyyy", Locale.US).format(Date()))
        }
        if (depth >= 3) {
            queries.add("$query pros cons")
            queries.add("$query analysis report")
            queries.add("$query site:wikipedia.org")
        }

        val candidates = LinkedHashMap<String, Hit>()
        for (q in queries) {
            for (hit in bingSearch(q, maxSources)) {
                candidates.putIfAbsent(hit.url, hit)
                if (candidates.size >= maxSources * 3) break
            }
            if (candidates.size >= maxSources * 3) break
        }
        if (candidates.isEmpty()) return fail("Web search se koi result nahi mila")

        val sources = mutableListOf<Source>()
        for (hit in candidates.values) {
            if (sources.size >= maxSources) break
            val res = WebFetchTool.fetch(hit.url, "", 2200)
            if (!res.optBoolean("ok")) continue
            val raw = res.optString("result")
            val body = raw.lineSequence()
                .dropWhile {
                    it.startsWith("Title:") || it.startsWith("URL:") ||
                        it.startsWith("Content length:") || it.isBlank()
                }
                .joinToString("\n").trim()
            if (body.isEmpty()) continue
            sources.add(Source(hit.title, hit.url, body.take(2200)))
        }
        if (sources.isEmpty()) return fail("Pages fetch nahi hue; web_fetch ya web_search try karo")

        val sourceList = sources.mapIndexed { i, s ->
            "[${i + 1}] ${s.title.ifBlank { s.url }}\n${s.url}"
        }.joinToString("\n")
        val compiled = sources.mapIndexed { i, s ->
            "[${i + 1}] ${s.title.ifBlank { s.url }}\nURL: ${s.url}\n${s.text}"
        }.joinToString("\n\n")

        val report = gemini(
            ctx,
            "You are Nova's deep research analyst. Use ONLY the provided sources. " +
                "Write a structured report in the user's language (Hinglish/English/Hindi matching the query) " +
                "with: Short answer (2-4 lines), Key findings (bullets with [source] numbers), Details, " +
                "Caveats/uncertainty, and Sources. Never invent facts or URLs.",
            "Research query: $query\nFocus: ${focus.ifBlank { "general" }}\nDepth: $depth\n\nSources:\n$compiled",
            2200
        )
        if (report != null) {
            val extraSources = if (sources.any { report.contains(it.url) }) "" else "\n\nSources:\n$sourceList"
            return ok("Deep Research: $query\n\n$report$extraSources")
        }
        return ok(
            "Deep Research: $query\n" +
                "(Gemini key set nahi hai, isliye source compilation diya gaya hai.)\n\n" +
                "Findings:\n$compiled\n\nSources:\n$sourceList"
        )
    }

    // ------------------------------------------------------------ price tracker

    private data class PriceInfo(
        val price: Double?,
        val display: String,
        val currency: String,
        val title: String
    )

    private fun parseNumber(s: String): Double? =
        Regex("[0-9]+(?:\\.[0-9]+)?").find(s.replace(",", ""))?.value?.toDoubleOrNull()

    private fun currencyIn(s: String, fallback: String = ""): String {
        val l = s.lowercase(Locale.ROOT)
        return when {
            l.contains("₹") || l.contains("inr") || l.contains("rs.") || l.contains("rs ") -> "INR"
            l.contains("$") || l.contains("usd") -> "USD"
            l.contains("€") || l.contains("eur") -> "EUR"
            l.contains("£") || l.contains("gbp") -> "GBP"
            l.contains("¥") || l.contains("jpy") -> "JPY"
            else -> fallback
        }
    }

    private fun detectCurrency(html: String): String {
        return when {
            html.contains("₹") || html.contains("INR", true) -> "INR"
            html.contains("$") || html.contains("USD", true) -> "USD"
            html.contains("€") || html.contains("EUR", true) -> "EUR"
            html.contains("£") || html.contains("GBP", true) -> "GBP"
            else -> "INR"
        }
    }

    private fun fmtPrice(value: Double, currency: String): String {
        val cur = currency.ifBlank { "INR" }.uppercase(Locale.ROOT)
        val sym = when (cur) {
            "INR" -> "₹"
            "USD" -> "$"
            "EUR" -> "€"
            "GBP" -> "£"
            "JPY" -> "¥"
            else -> "$cur "
        }
        val num = String.format(Locale.US, "%,.2f", value)
            .let { if (it.endsWith(".00")) it.dropLast(3) else it }
        return sym + num
    }

    private fun extractPrice(html: String, url: String): PriceInfo {
        val title = htmlTitle(html).ifBlank { Uri.parse(url).host.orEmpty() }
        var currency = ""
        Regex("\"priceCurrency\"\\s*:\\s*\"([A-Za-z]{3})\"")
            .find(html)?.let { currency = it.groupValues[1].uppercase(Locale.ROOT) }
        if (currency.isEmpty()) {
            Regex(
                "(?:itemprop|property)=[\"'](?:priceCurrency)[\"'][^>]*content=[\"']([A-Za-z]{3})[\"']",
                RegexOption.IGNORE_CASE
            ).find(html)?.let { currency = it.groupValues[1].uppercase(Locale.ROOT) }
        }
        var value: Double? = null
        Regex("\"(?:price|lowPrice|highPrice)\"\\s*:\\s*\"?([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\"?")
            .find(html)?.let { m ->
                val v = parseNumber(m.groupValues[1])
                if (v != null && v > 0.0) value = v
            }
        if (value == null) {
            val metaPatterns = listOf(
                Regex(
                    "(?:itemprop|property)=[\"'](?:price|og:price:amount|product:price:amount)[\"'][^>]*content=[\"']([^\"']+)[\"']",
                    RegexOption.IGNORE_CASE
                ),
                Regex(
                    "content=[\"']([^\"']+)[\"'][^>]*(?:itemprop|property)=[\"'](?:price|og:price:amount|product:price:amount)[\"']",
                    RegexOption.IGNORE_CASE
                )
            )
            for (pattern in metaPatterns) {
                val v = pattern.find(html)?.groupValues?.get(1)?.let { parseNumber(it) }
                if (v != null && v > 0.0) {
                    value = v
                    break
                }
            }
        }
        if (value == null) {
            val text = stripHtml(html).take(150_000)
            val patterns = listOf(
                Regex("(?:₹|rs\\.?|inr)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE),
                Regex("(?:\\$|usd)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE),
                Regex("(?:€|eur)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE),
                Regex("(?:£|gbp)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE),
                Regex("([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*(?:₹|rs\\.?|inr|\\$|usd|€|eur|£|gbp)", RegexOption.IGNORE_CASE)
            )
            for (pattern in patterns) {
                val m = pattern.find(text) ?: continue
                val v = parseNumber(m.groupValues[1])
                if (v != null && v > 0.0) {
                    value = v
                    if (currency.isEmpty()) currency = currencyIn(m.value, detectCurrency(html))
                    break
                }
            }
        }
        if (currency.isEmpty()) currency = detectCurrency(html)
        val finalValue = value
        return if (finalValue != null) {
            PriceInfo(finalValue, fmtPrice(finalValue, currency), currency, title)
        } else {
            PriceInfo(null, "", currency, title)
        }
    }

    private fun priceItemLine(item: JSONObject): String {
        val label = item.optString("label").ifBlank { item.optString("url") }
        val price = item.optString("priceText").ifBlank { "—" }
        val target = item.optDouble("target_price", Double.NaN)
        val targetText = if (!target.isNaN() && target > 0) " · target " + fmtPrice(target, item.optString("currency")) else ""
        val checked = fmtTime(item.optLong("lastChecked", 0))
        val err = item.optString("lastError").trim()
        val errText = if (err.isNotEmpty()) " · error: ${err.take(60)}" else ""
        return "• ${item.optString("id")} · $label — $price$targetText · checked $checked$errText\n  ${item.optString("url")}"
    }

    private fun priceCheckItem(ctx: Context, item: JSONObject, allowNotify: Boolean): String {
        val url = item.optString("url")
        val label = item.optString("label").ifBlank { url }
        val old = item.optDouble("price", Double.NaN)
        val oldCurrency = item.optString("currency")
        return try {
            val html = getRaw(url, 700_000)
            val info = extractPrice(html, url)
            val price = info.price
            if (price == null) {
                item.put("lastChecked", now()).put("lastError", "price not found")
                return "• $label: price not found (${info.title.take(60)})"
            }
            item.put("lastChecked", now())
                .put("lastError", "")
                .put("price", price)
                .put("priceText", info.display)
                .put("currency", info.currency)
            if (item.optString("label").isBlank()) item.put("label", info.title.take(80))

            val target = item.optDouble("target_price", Double.NaN)
            val hasTarget = !target.isNaN() && target > 0
            var notified = item.optBoolean("notifiedTarget", false)
            val targetHit = hasTarget && price <= target
            val drop = !old.isNaN() && old > 0 && price < old * 0.99
            if (allowNotify && (drop || (targetHit && !notified))) {
                val title = if (targetHit) "Price target hit: $label" else "Price drop: $label"
                val change = if (old.isNaN()) "" else fmtPrice(old, oldCurrency) + " → "
                val text = "$change${info.display}" +
                    (if (hasTarget) " · target ${fmtPrice(target, info.currency)}" else "") +
                    "\n$url"
                NovaNotify.notify(ctx, notifId("price:" + item.optString("id")), title, text)
            }
            if (targetHit) notified = true else if (hasTarget && price > target) notified = false
            item.put("notifiedTarget", notified)

            val hist = item.optJSONArray("history") ?: JSONArray()
            val newHist = JSONArray().put(JSONObject().put("t", now()).put("p", price))
            for (i in 0 until hist.length()) {
                if (newHist.length() >= 12) break
                newHist.put(hist.opt(i))
            }
            item.put("history", newHist)

            val changeText = when {
                old.isNaN() -> ""
                price < old -> " ↓ " + fmtPrice(old - price, info.currency)
                price > old -> " ↑ " + fmtPrice(price - old, info.currency)
                else -> " (no change)"
            }
            val targetText = if (hasTarget) " · target " + fmtPrice(target, info.currency) else ""
            val hitText = if (targetHit) " · TARGET HIT" else ""
            "• $label: ${info.display}$changeText$targetText$hitText"
        } catch (t: Throwable) {
            item.put("lastChecked", now()).put("lastError", t.message ?: "fetch failed")
            "• $label: check fail (${t.message ?: t.javaClass.simpleName})"
        }
    }

    private fun scheduleAlarm(ctx: Context, action: String, req: Int, at: Long) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(ctx, ResearchWatchReceiver::class.java).setAction(action)
        val pi = PendingIntent.getBroadcast(
            ctx,
            req,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val whenAt = max(at, now() + 1000L)
        try {
            val canExact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || am.canScheduleExactAlarms()
            if (canExact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenAt, pi)
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenAt, pi)
            }
        } catch (_: Throwable) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, whenAt, pi)
            } catch (_: Throwable) {
            }
        }
    }

    private fun cancelAlarm(ctx: Context, action: String, req: Int) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(ctx, ResearchWatchReceiver::class.java).setAction(action)
        val pi = PendingIntent.getBroadcast(
            ctx,
            req,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        try {
            am.cancel(pi)
        } catch (_: Throwable) {
        }
    }

    private fun schedulePriceAlarm(ctx: Context, list: List<JSONObject>) {
        val next = list.filter { it.optBoolean("enabled", true) }
            .map { it.optLong("nextAt", 0L) }
            .filter { it > 0L }
            .minOrNull()
        if (next == null) cancelAlarm(ctx, ACTION_PRICE_CHECK, REQ_PRICE)
        else scheduleAlarm(ctx, ACTION_PRICE_CHECK, REQ_PRICE, next)
    }

    private fun schedulePageAlarm(ctx: Context, list: List<JSONObject>) {
        val next = list.filter { it.optBoolean("enabled", true) }
            .map { it.optLong("nextAt", 0L) }
            .filter { it > 0L }
            .minOrNull()
        if (next == null) cancelAlarm(ctx, ACTION_PAGE_CHECK, REQ_PAGE)
        else scheduleAlarm(ctx, ACTION_PAGE_CHECK, REQ_PAGE, next)
    }

    private fun priceTracker(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "list" }
        val list = loadList(ctx, Prefs.KEY_PRICE_WATCHES)
        return when (action) {
            "add", "track", "watch" -> {
                val raw = args.optString("url").trim()
                if (raw.isEmpty()) return fail("url is required")
                val url = normalizeUrl(raw) ?: return fail("Valid public http/https product URL do")
                val id = args.optString("id").trim()
                val existingIdx = if (id.isNotEmpty()) list.indexOfFirst { it.optString("id") == id }
                else list.indexOfFirst { it.optString("url") == url }
                val existing = if (existingIdx >= 0) list[existingIdx] else null
                val info = try {
                    extractPrice(getRaw(url, 700_000), url)
                } catch (t: Throwable) {
                    return fail("Page fetch fail: ${t.message ?: t.javaClass.simpleName}")
                }
                val price = info.price ?: return fail("Is page par price nahi mila: ${info.title.take(80)}")
                val existingTarget = existing?.optDouble("target_price", Double.NaN)
                val target = if (args.has("target_price")) {
                    args.optDouble("target_price", Double.NaN).takeIf { !it.isNaN() && it > 0 }
                } else existingTarget?.takeIf { !it.isNaN() && it > 0 }
                val interval = args.optInt("interval_hours", existing?.optInt("interval_hours", 6) ?: 6).coerceIn(1, 168)
                val item = existing ?: JSONObject()
                    .put("id", "pr" + UUID.randomUUID().toString().take(8))
                    .put("createdAt", now())
                item.put("url", url)
                item.put("label", args.optString("label").trim().ifBlank {
                    existing?.optString("label").orEmpty().ifBlank { info.title.take(80) }
                })
                item.put("price", price)
                item.put("priceText", info.display)
                item.put("currency", info.currency)
                if (target != null) item.put("target_price", target) else item.put("target_price", JSONObject.NULL)
                item.put("interval_hours", interval)
                item.put("lastChecked", now())
                item.put("lastError", "")
                item.put("nextAt", now() + interval * 3600_000L)
                item.put("enabled", true)
                val hitNow = target != null && price <= target
                item.put("notifiedTarget", hitNow)
                val oldHist = item.optJSONArray("history") ?: JSONArray()
                val newHist = JSONArray().put(JSONObject().put("t", now()).put("p", price))
                for (i in 0 until oldHist.length()) {
                    if (newHist.length() >= 12) break
                    newHist.put(oldHist.opt(i))
                }
                item.put("history", newHist)
                if (existingIdx >= 0) list[existingIdx] = item else list.add(item)
                saveList(ctx, Prefs.KEY_PRICE_WATCHES, list)
                schedulePriceAlarm(ctx, list)
                val targetLine = if (target != null) " · target ${fmtPrice(target, info.currency)}" else ""
                ok(
                    "${if (existingIdx >= 0) "Updated" else "Tracking"} ${item.optString("label")} " +
                        "(${item.optString("id")}): ${info.display}$targetLine\n" +
                        "Background check every ${interval}h. Use action=check to refresh now."
                )
            }
            "list", "status" -> {
                if (list.isEmpty()) ok("Koi price tracker nahi hai. action=add url=... target_price=... se add karo.")
                else ok("Price trackers (${list.size}):\n" + list.joinToString("\n") { priceItemLine(it) })
            }
            "check", "run", "refresh" -> {
                val id = args.optString("id").trim()
                val targets = if (id.isNotEmpty()) list.filter { it.optString("id") == id } else list
                if (targets.isEmpty()) return fail(if (id.isNotEmpty()) "Price tracker id nahi mila: $id" else "Koi price tracker nahi hai")
                val lines = targets.map { priceCheckItem(ctx, it, allowNotify = false) }
                saveList(ctx, Prefs.KEY_PRICE_WATCHES, list)
                ok("Price check:\n" + lines.joinToString("\n"))
            }
            "target", "set_target", "set" -> {
                val id = args.optString("id").trim()
                val index = if (id.isNotEmpty()) list.indexOfFirst { it.optString("id") == id }
                else list.indexOfFirst { it.optString("url") == normalizeUrl(args.optString("url")) }
                if (index < 0) return fail("Price tracker nahi mila. id ya url do.")
                val target = args.optDouble("target_price", Double.NaN)
                if (target.isNaN() || target <= 0) return fail("target_price > 0 chahiye")
                val item = list[index]
                item.put("target_price", target).put("notifiedTarget", false)
                saveList(ctx, Prefs.KEY_PRICE_WATCHES, list)
                ok("${item.optString("label")}: target ${fmtPrice(target, item.optString("currency"))} set")
            }
            "remove", "delete" -> {
                val id = args.optString("id").trim()
                val url = normalizeUrl(args.optString("url"))
                val before = list.size
                list.removeAll { item ->
                    (id.isNotEmpty() && item.optString("id") == id) ||
                        (url != null && item.optString("url") == url)
                }
                if (list.size == before) return fail("Price tracker nahi mila. id ya url do.")
                saveList(ctx, Prefs.KEY_PRICE_WATCHES, list)
                schedulePriceAlarm(ctx, list)
                ok("Price tracker removed (${before - list.size}).")
            }
            "clear" -> {
                list.clear()
                saveList(ctx, Prefs.KEY_PRICE_WATCHES, list)
                cancelAlarm(ctx, ACTION_PRICE_CHECK, REQ_PRICE)
                ok("Sab price trackers clear ho gaye.")
            }
            else -> fail("Unknown price_tracker action: $action. Use add, list, check, target, remove or clear.")
        }
    }

    private fun runPriceDue(ctx: Context) {
        val list = loadList(ctx, Prefs.KEY_PRICE_WATCHES)
        if (list.isEmpty()) return
        val t = now()
        for (item in list) {
            if (!item.optBoolean("enabled", true)) continue
            if (item.optLong("nextAt", 0L) > t + 60_000L) continue
            priceCheckItem(ctx, item, allowNotify = true)
            val interval = item.optInt("interval_hours", 6).coerceIn(1, 168)
            item.put("nextAt", t + interval * 3600_000L)
        }
        saveList(ctx, Prefs.KEY_PRICE_WATCHES, list)
        schedulePriceAlarm(ctx, list)
    }

    // ------------------------------------------------------------- page monitor

    private fun fetchReadable(url: String, maxChars: Int): String {
        val res = WebFetchTool.fetch(url, "", maxChars)
        if (!res.optBoolean("ok")) throw IllegalStateException(res.optString("error"))
        return res.optString("result").trim()
    }

    private fun readableTitle(readable: String): String =
        readable.lineSequence().firstOrNull { it.startsWith("Title:") }
            ?.removePrefix("Title:")?.trim().orEmpty()

    private fun readableBody(readable: String): String {
        val lines = readable.lines()
        var i = 0
        while (i < lines.size && (
                lines[i].startsWith("Title:") || lines[i].startsWith("URL:") ||
                    lines[i].startsWith("Content length:")
                )
        ) i++
        while (i < lines.size && lines[i].isBlank()) i++
        return lines.drop(i).joinToString("\n").trim()
    }

    private fun pageMonitor(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "list" }
        val list = loadList(ctx, Prefs.KEY_PAGE_WATCHES)
        return when (action) {
            "add", "monitor", "watch" -> {
                val raw = args.optString("url").trim()
                if (raw.isEmpty()) return fail("url is required")
                val url = normalizeUrl(raw) ?: return fail("Valid public http/https page URL do")
                val keyword = args.optString("keyword").trim()
                val interval = args.optInt("interval_min", 60).coerceIn(15, 1440)
                val body = try {
                    fetchReadable(url, 8000)
                } catch (t: Throwable) {
                    return fail("Page fetch fail: ${t.message ?: t.javaClass.simpleName}")
                }
                val id = args.optString("id").trim()
                val idx = if (id.isNotEmpty()) list.indexOfFirst { it.optString("id") == id }
                else list.indexOfFirst { it.optString("url") == url }
                val item = if (idx >= 0) list[idx] else JSONObject()
                    .put("id", "pm" + UUID.randomUUID().toString().take(8))
                    .put("createdAt", now())
                val label = args.optString("label").trim().ifBlank {
                    if (idx >= 0) item.optString("label") else readableTitle(body).ifBlank { Uri.parse(url).host.orEmpty() }
                }
                val matched = keyword.isNotEmpty() && body.lowercase(Locale.ROOT).contains(keyword.lowercase(Locale.ROOT))
                item.put("url", url)
                item.put("label", label)
                item.put("keyword", keyword)
                item.put("interval_min", interval)
                item.put("hash", sha256(body))
                item.put("title", readableTitle(body))
                item.put("excerpt", readableBody(body).take(260))
                item.put("keywordMatched", matched)
                item.put("lastChecked", now())
                item.put("lastChanged", if (idx >= 0) item.optLong("lastChanged", 0L) else 0L)
                item.put("nextAt", now() + interval * 60_000L)
                item.put("enabled", true)
                item.put("lastError", "")
                if (idx >= 0) list[idx] = item else list.add(item)
                saveList(ctx, Prefs.KEY_PAGE_WATCHES, list)
                schedulePageAlarm(ctx, list)
                ok(
                    "Monitoring ${item.optString("label")} (${item.optString("id")}) every ${interval}m" +
                        (if (keyword.isNotEmpty()) " · keyword: $keyword" + if (matched) " (already present)" else "" else "") +
                        "\n${item.optString("url")}"
                )
            }
            "list", "status" -> {
                if (list.isEmpty()) return ok("Koi page monitor nahi hai. action=add url=... se add karo.")
                val sb = StringBuilder("Page monitors (${list.size}):\n")
                for (item in list) {
                    val kw = item.optString("keyword")
                    sb.append("• ${item.optString("id")} · ${item.optString("label")} — ")
                    sb.append(if (kw.isNotEmpty()) "keyword \"$kw\" · matched=${item.optBoolean("keywordMatched", false)}" else "change detection")
                    sb.append(" · every ${item.optInt("interval_min", 60)}m · checked ${fmtTime(item.optLong("lastChecked", 0L))}")
                    item.optString("lastError").takeIf { it.isNotBlank() }?.let { sb.append(" · error: ${it.take(60)}") }
                    sb.append("\n  ${item.optString("url")}\n")
                }
                ok(sb.toString().trim())
            }
            "check", "run", "refresh" -> {
                val id = args.optString("id").trim()
                val targets = if (id.isNotEmpty()) list.filter { it.optString("id") == id } else list
                if (targets.isEmpty()) return fail(if (id.isNotEmpty()) "Page monitor id nahi mila: $id" else "Koi page monitor nahi hai")
                val lines = targets.map { pageCheckItem(ctx, it, allowNotify = false) }
                saveList(ctx, Prefs.KEY_PAGE_WATCHES, list)
                ok("Page check:\n" + lines.joinToString("\n"))
            }
            "remove", "delete" -> {
                val id = args.optString("id").trim()
                val url = normalizeUrl(args.optString("url"))
                val before = list.size
                list.removeAll { item ->
                    (id.isNotEmpty() && item.optString("id") == id) ||
                        (url != null && item.optString("url") == url)
                }
                if (list.size == before) return fail("Page monitor nahi mila. id ya url do.")
                saveList(ctx, Prefs.KEY_PAGE_WATCHES, list)
                schedulePageAlarm(ctx, list)
                ok("Page monitor removed (${before - list.size}).")
            }
            "clear" -> {
                list.clear()
                saveList(ctx, Prefs.KEY_PAGE_WATCHES, list)
                cancelAlarm(ctx, ACTION_PAGE_CHECK, REQ_PAGE)
                ok("Sab page monitors clear ho gaye.")
            }
            else -> fail("Unknown page_monitor action: $action. Use add, list, check, remove or clear.")
        }
    }

    private fun pageCheckItem(ctx: Context, item: JSONObject, allowNotify: Boolean): String {
        val url = item.optString("url")
        val label = item.optString("label").ifBlank { url }
        val keyword = item.optString("keyword").trim()
        val oldHash = item.optString("hash")
        val prevMatched = item.optBoolean("keywordMatched", false)
        return try {
            val body = fetchReadable(url, 8000)
            val lower = body.lowercase(Locale.ROOT)
            val newHash = sha256(body)
            val changed = oldHash.isNotEmpty() && newHash != oldHash
            val status: String
            if (keyword.isNotEmpty()) {
                val matched = lower.contains(keyword.lowercase(Locale.ROOT))
                val hit = matched && !prevMatched
                if (hit && allowNotify) {
                    NovaNotify.notify(
                        ctx,
                        notifId("page:" + item.optString("id")),
                        "Page monitor: $label",
                        "Keyword \"$keyword\" mila\n$url"
                    )
                }
                item.put("keywordMatched", matched)
                status = when {
                    hit -> "KEYWORD FOUND ($keyword)"
                    matched -> "keyword still present"
                    changed -> "page changed (keyword not found)"
                    else -> "no change"
                }
            } else {
                if (changed && allowNotify) {
                    NovaNotify.notify(
                        ctx,
                        notifId("page:" + item.optString("id")),
                        "Page changed: $label",
                        "Content update mila\n$url"
                    )
                }
                status = when {
                    oldHash.isEmpty() -> "baseline set"
                    changed -> "CHANGED"
                    else -> "no change"
                }
            }
            if (changed || oldHash.isEmpty()) item.put("lastChanged", now())
            item.put("hash", newHash)
            item.put("title", readableTitle(body))
            item.put("excerpt", readableBody(body).take(260))
            item.put("lastChecked", now())
            item.put("lastError", "")
            "• $label: $status · $url"
        } catch (t: Throwable) {
            item.put("lastChecked", now()).put("lastError", t.message ?: "fetch failed")
            "• $label: check fail (${t.message ?: t.javaClass.simpleName})"
        }
    }

    private fun runPageDue(ctx: Context) {
        val list = loadList(ctx, Prefs.KEY_PAGE_WATCHES)
        if (list.isEmpty()) return
        val t = now()
        for (item in list) {
            if (!item.optBoolean("enabled", true)) continue
            if (item.optLong("nextAt", 0L) > t + 60_000L) continue
            pageCheckItem(ctx, item, allowNotify = true)
            val interval = item.optInt("interval_min", 60).coerceIn(15, 1440)
            item.put("nextAt", t + interval * 60_000L)
        }
        saveList(ctx, Prefs.KEY_PAGE_WATCHES, list)
        schedulePageAlarm(ctx, list)
    }

    // --------------------------------------------------------------- RSS digest

    private data class FeedItem(
        val title: String,
        val link: String,
        val source: String,
        val desc: String,
        val date: Long,
        val dateText: String
    )

    private val dateFormats = listOf(
        "EEE, dd MMM yyyy HH:mm:ss zzz",
        "EEE, dd MMM yyyy HH:mm:ss Z",
        "dd MMM yyyy HH:mm:ss Z",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss"
    )

    private fun parseDate(raw: String): Long {
        val s = raw.trim()
        if (s.isEmpty()) return 0L
        for (pattern in dateFormats) {
            try {
                val f = SimpleDateFormat(pattern, Locale.US)
                f.isLenient = true
                if (pattern.endsWith("'Z'")) f.timeZone = TimeZone.getTimeZone("UTC")
                val d = f.parse(s)
                if (d != null) return d.time
            } catch (_: Throwable) {
            }
        }
        return 0L
    }

    private fun rssDateText(ts: Long): String =
        if (ts <= 0L) "" else SimpleDateFormat("d MMM, HH:mm", Locale.getDefault()).format(Date(ts))

    private fun parseFeed(xml: String, defaultSource: String): List<FeedItem> {
        val out = mutableListOf<FeedItem>()
        val rssItems = Regex("<item[^>]*>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(xml).toList()
        if (rssItems.isNotEmpty()) {
            for (m in rssItems) {
                val block = m.groupValues[1]
                val title = xmlTag(block, "title")
                var link = xmlTag(block, "link")
                if (link.isEmpty()) {
                    link = Regex("<link[^>]*href=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                        .find(block)?.groupValues?.get(1).orEmpty()
                }
                val descRaw = xmlTag(block, "description").ifBlank { xmlTag(block, "content:encoded") }
                val desc = stripHtml(descRaw).replace(Regex("\\s+"), " ").trim().take(300)
                val pub = xmlTag(block, "pubDate").ifBlank { xmlTag(block, "dc:date") }
                val source = xmlTag(block, "source").ifBlank { defaultSource }
                if (title.isBlank() && link.isBlank()) continue
                out.add(FeedItem(title.ifBlank { link }, link, source, desc, parseDate(pub), pub.take(40)))
            }
            return out
        }
        val entries = Regex("<entry[^>]*>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL).findAll(xml).toList()
        for (m in entries) {
            val block = m.groupValues[1]
            val title = xmlTag(block, "title")
            val link = Regex("<link[^>]*href=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .find(block)?.groupValues?.get(1).orEmpty()
            val descRaw = xmlTag(block, "summary").ifBlank { xmlTag(block, "content") }
            val desc = stripHtml(descRaw).replace(Regex("\\s+"), " ").trim().take(300)
            val pub = xmlTag(block, "published").ifBlank { xmlTag(block, "updated") }
            if (title.isBlank() && link.isBlank()) continue
            out.add(FeedItem(title.ifBlank { link }, link, defaultSource, desc, parseDate(pub), pub.take(40)))
        }
        return out
    }

    private fun addFeeds(ctx: Context, raw: String, label: String): List<String> {
        val list = loadList(ctx, Prefs.KEY_RSS_FEEDS)
        val added = mutableListOf<String>()
        for (part in raw.split(Regex("[\\s,]+")).map { it.trim() }.filter { it.isNotEmpty() }) {
            val url = normalizeUrl(part) ?: continue
            if (list.any { it.optString("url") == url }) continue
            list.add(
                JSONObject()
                    .put("url", url)
                    .put("label", label.ifBlank { Uri.parse(url).host.orEmpty() })
                    .put("addedAt", now())
            )
            added.add(url)
        }
        saveList(ctx, Prefs.KEY_RSS_FEEDS, list)
        return added
    }

    private fun rssDigest(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "digest" }
        if (action == "add_feed" || action == "add" || action == "subscribe" || action == "add_feeds") {
            val raw = args.optString("url").trim().ifBlank { args.optString("feeds").trim() }
            if (raw.isEmpty()) return fail("url ya feeds (comma separated) required")
            val added = addFeeds(ctx, raw, args.optString("label").trim())
            if (added.isEmpty()) return fail("Koi valid naya feed URL nahi mila (ya already saved hai)")
            return ok("Feeds added (${added.size}):\n" + added.joinToString("\n") { "• $it" })
        }
        if (action == "list_feeds" || action == "feeds" || action == "list") {
            val feeds = loadList(ctx, Prefs.KEY_RSS_FEEDS)
            if (feeds.isEmpty()) return ok("Koi saved RSS feed nahi hai. action=add_feed url=... se add karo.")
            return ok("Saved feeds (${feeds.size}):\n" + feeds.joinToString("\n") {
                "• ${it.optString("label")} — ${it.optString("url")}"
            })
        }
        if (action == "remove_feed" || action == "remove" || action == "unsubscribe") {
            val raw = args.optString("url").trim().ifBlank { args.optString("label").trim() }
            if (raw.isEmpty()) return fail("url ya label required")
            val url = normalizeUrl(raw)
            val list = loadList(ctx, Prefs.KEY_RSS_FEEDS)
            val before = list.size
            list.removeAll { item ->
                (url != null && item.optString("url") == url) ||
                    item.optString("label").equals(raw, ignoreCase = true) ||
                    item.optString("url") == raw
            }
            if (list.size == before) return fail("RSS feed nahi mila: $raw")
            saveList(ctx, Prefs.KEY_RSS_FEEDS, list)
            return ok("RSS feed removed (${before - list.size}).")
        }

        val count = args.optInt("count", 8).coerceIn(1, 20)
        val hours = args.optInt("hours", 0).coerceIn(0, 24 * 30)
        val topic = args.optString("topic").trim()
        val temp = args.optString("feeds").trim().ifBlank { args.optString("url").trim() }
        val saved = loadList(ctx, Prefs.KEY_RSS_FEEDS)
        val feedList = mutableListOf<Pair<String, String>>()
        if (temp.isNotEmpty()) {
            for (part in temp.split(Regex("[\\s,]+")).map { it.trim() }.filter { it.isNotEmpty() }) {
                val url = normalizeUrl(part) ?: continue
                feedList.add(url to Uri.parse(url).host.orEmpty())
            }
            if (feedList.isEmpty()) return fail("Valid feed URL nahi mila")
        } else if (saved.isNotEmpty()) {
            for (item in saved) {
                val url = item.optString("url")
                if (url.isNotEmpty()) feedList.add(url to item.optString("label").ifBlank { Uri.parse(url).host.orEmpty() })
            }
        }
        if (feedList.isEmpty()) {
            val encoded = URLEncoder.encode(topic, "UTF-8")
            if (topic.isNotEmpty()) {
                feedList.add("https://news.google.com/rss/search?q=$encoded&hl=en-IN&gl=IN&ceid=IN:en" to "Google News ($topic)")
            } else {
                feedList.add("https://news.google.com/rss?hl=en-IN&gl=IN&ceid=IN:en" to "Google News India")
            }
        }

        val items = mutableListOf<FeedItem>()
        val errors = mutableListOf<String>()
        for ((url, label) in feedList) {
            try {
                val xml = getRaw(url, 700_000)
                val parsed = parseFeed(xml, label)
                if (parsed.isEmpty()) errors.add("$label: no items")
                else items.addAll(parsed)
            } catch (t: Throwable) {
                errors.add("$label: ${t.message ?: t.javaClass.simpleName}")
            }
        }
        if (items.isEmpty() && errors.isNotEmpty()) {
            val fallbackQueries = listOf(topic.ifBlank { "India top news" })
            for (q in fallbackQueries) {
                try {
                    val url = "https://www.bing.com/news/search?format=rss&q=" + URLEncoder.encode(q, "UTF-8")
                    val parsed = parseFeed(getRaw(url, 700_000), "Bing News")
                    if (parsed.isNotEmpty()) {
                        items.addAll(parsed)
                        errors.clear()
                        break
                    }
                } catch (_: Throwable) {
                }
            }
        }
        val cutoff = if (hours > 0) now() - hours * 3600_000L else 0L
        val selected = items
            .distinctBy { it.link.ifBlank { it.title }.lowercase(Locale.ROOT) }
            .filter { hours <= 0 || it.date == 0L || it.date >= cutoff }
            .sortedWith(compareByDescending<FeedItem> { it.date }.thenBy { it.title })
            .take(count)
        if (selected.isEmpty()) {
            return fail("Feed items nahi mile" + if (errors.isNotEmpty()) " (${errors.joinToString("; ").take(200)})" else "")
        }

        val sb = StringBuilder("News Digest")
        if (topic.isNotEmpty()) sb.append(" — ").append(topic)
        sb.append(" (").append(selected.size).append(" items)\n")
        if (errors.isNotEmpty()) sb.append("Some feeds failed: ").append(errors.joinToString("; ").take(200)).append("\n")
        if (args.optBoolean("ai", true) && Prefs.apiKey(ctx).isNotBlank()) {
            val headlines = selected.take(12).joinToString("\n") { "- ${it.title} (${it.source})" }
            val overview = gemini(
                ctx,
                "Summarize the main themes from these news headlines in 3-5 short bullets in the user's language (Hinglish/English). Don't invent details beyond the headlines.",
                "Topic: ${topic.ifBlank { "general news" }}\nHeadlines:\n$headlines",
                450
            )
            if (overview != null) sb.append("\nOverview:\n").append(overview).append("\n")
        }
        sb.append("\n")
        selected.forEachIndexed { i, item ->
            sb.append(i + 1).append(". ").append(item.title).append('\n')
            val meta = listOf(item.source, rssDateText(item.date)).filter { it.isNotBlank() }.joinToString(" · ")
            if (meta.isNotBlank()) sb.append("   ").append(meta).append('\n')
            if (item.link.isNotBlank()) sb.append("   ").append(item.link).append('\n')
            if (item.desc.isNotBlank()) sb.append("   ").append(item.desc.take(200)).append('\n')
            sb.append('\n')
        }
        return ok(sb.toString().trim())
    }

    // ------------------------------------------------------------ link summarizer

    private fun youtubeId(url: String): String? {
        val patterns = listOf(
            Regex("youtube\\.com/watch\\?[^#]*?v=([A-Za-z0-9_-]{11})"),
            Regex("youtu\\.be/([A-Za-z0-9_-]{11})"),
            Regex("youtube\\.com/shorts/([A-Za-z0-9_-]{11})"),
            Regex("youtube\\.com/live/([A-Za-z0-9_-]{11})"),
            Regex("youtube\\.com/embed/([A-Za-z0-9_-]{11})")
        )
        for (p in patterns) p.find(url)?.let { return it.groupValues[1] }
        return null
    }

    private fun fetchYouTubeTranscript(id: String, maxChars: Int): Pair<String, String>? {
        return try {
            val html = getRaw(
                "https://www.youtube.com/watch?v=$id&hl=en",
                1_500_000,
                mapOf(
                    "User-Agent" to DESKTOP_UA,
                    "Accept-Language" to "en-US,en;q=0.9"
                )
            )
            val title = Regex(
                "<title[^>]*>(.*?)</title>",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
            ).find(html)?.groupValues?.get(1)?.let { decodeEntities(it) }
                ?.removeSuffix(" - YouTube")?.trim().orEmpty()
            val tracksJson = Regex("\"captionTracks\"\\s*:\\s*(\\[.*?\\])", RegexOption.DOT_MATCHES_ALL)
                .find(html)?.groupValues?.get(1) ?: return null
            val tracks = JSONArray(tracksJson)
            if (tracks.length() == 0) return null
            var chosen: JSONObject? = null
            for (i in 0 until tracks.length()) {
                val track = tracks.optJSONObject(i) ?: continue
                val lang = track.optString("languageCode").lowercase(Locale.ROOT)
                if (chosen == null) chosen = track
                if (lang.startsWith("en") || lang.startsWith("hi")) {
                    chosen = track
                    if (lang.startsWith("en")) break
                }
            }
            val base = chosen?.optString("baseUrl").orEmpty()
            if (base.isEmpty()) return null
            val raw = getRaw(base + "&fmt=json3", 2_000_000)
            val sb = StringBuilder()
            try {
                val root = JSONObject(raw)
                val events = root.optJSONArray("events") ?: JSONArray()
                for (i in 0 until events.length()) {
                    val segs = events.optJSONObject(i)?.optJSONArray("segs") ?: continue
                    for (j in 0 until segs.length()) {
                        val piece = segs.optJSONObject(j)?.optString("utf8").orEmpty()
                        if (piece.isBlank()) continue
                        if (sb.isNotEmpty() && !sb.endsWith(" ") && !piece.startsWith(" ")) sb.append(' ')
                        sb.append(piece)
                    }
                }
            } catch (_: Throwable) {
                val texts = Regex("<text[^>]*>(.*?)</text>", RegexOption.DOT_MATCHES_ALL)
                    .findAll(raw).map { decodeEntities(it.groupValues[1]) }.toList()
                if (texts.isNotEmpty()) {
                    val text = texts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
                    if (text.isNotEmpty()) return title to text.take(maxChars)
                }
                return null
            }
            val text = sb.toString().replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty()) return null
            return title to text.take(maxChars)
        } catch (_: Throwable) {
            null
        }
    }

    private fun summarizeLink(ctx: Context, args: JSONObject): JSONObject {
        val raw = args.optString("url").trim()
        if (raw.isEmpty()) return fail("url is required")
        val url = normalizeUrl(raw) ?: return fail("Valid public http/https URL do")
        val maxChars = args.optInt("max_chars", 6000).coerceIn(1500, 12000)
        val ytId = youtubeId(url)
        var kind = "Article"
        var title = Uri.parse(url).host.orEmpty()
        var content: String
        var sourceNote: String
        if (ytId != null) {
            kind = "YouTube video"
            val transcript = fetchYouTubeTranscript(ytId, maxChars)
            if (transcript != null) {
                title = transcript.first.ifBlank { "YouTube video" }
                content = transcript.second
                sourceNote = "YouTube transcript"
            } else {
                val res = WebFetchTool.fetch(url, "", maxChars.coerceAtMost(4000))
                if (!res.optBoolean("ok")) return fail(res.optString("error"))
                val readable = res.optString("result")
                title = readableTitle(readable).ifBlank { title }
                content = readableBody(readable)
                sourceNote = "Transcript unavailable — page description use kiya"
            }
        } else {
            val res = WebFetchTool.fetch(url, "", maxChars.coerceAtMost(8000))
            if (!res.optBoolean("ok")) return fail(res.optString("error"))
            val readable = res.optString("result")
            title = readableTitle(readable).ifBlank { title }
            content = readableBody(readable)
            sourceNote = "Article text"
        }
        if (content.isBlank()) return fail("Link se readable content nahi mila")

        val style = args.optString("style").trim()
        val summary = gemini(
            ctx,
            "You are Nova's link summarizer. Summarize accurately in the user's language " +
                "(Hinglish if the request/content is Hinglish, else match the source language). " +
                "Return: Overview (2-3 lines), Key points (4-8 bullets), Takeaway (1-2 lines). " +
                "Use only the provided content; don't invent facts.",
            "Type: $kind\nTitle: $title\nURL: $url\nStyle: ${style.ifBlank { "concise" }}\nContent:\n$content",
            1000
        )
        if (summary != null) {
            return ok("$kind summary — $title\nURL: $url\nContent: $sourceNote\n\n$summary")
        }
        return ok(
            "$kind summary — $title\nURL: $url\nContent: $sourceNote\n" +
                "(Gemini key set nahi hai — extractive summary)\n\n" +
                extractiveSummary(content, 5)
        )
    }

    // --------------------------------------------------------------- doc chat

    private fun docDir(ctx: Context): File =
        File(ctx.filesDir, "doc_chat").apply { if (!exists()) mkdirs() }

    private fun docTextFile(ctx: Context): File = File(docDir(ctx), "current.txt")
    private fun docMetaFile(ctx: Context): File = File(docDir(ctx), "meta.json")

    private fun loadDocMeta(ctx: Context): JSONObject {
        return try {
            val file = docMetaFile(ctx)
            if (file.exists()) JSONObject(file.readText()) else JSONObject()
        } catch (_: Throwable) {
            JSONObject()
        }
    }

    private fun saveDocMeta(ctx: Context, meta: JSONObject) {
        try {
            docMetaFile(ctx).writeText(meta.toString())
        } catch (_: Throwable) {
        }
    }

    private fun localExcerpts(text: String, query: String, maxChars: Int): String {
        val clean = text.replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{3,}"), "\n\n").trim()
        if (clean.isEmpty()) return "(empty)"
        val words = Regex("[\\p{L}\\p{N}]+").findAll(query.lowercase(Locale.ROOT))
            .map { it.value }.filter { it.length >= 3 }.distinct().take(8).toList()
        if (words.isEmpty()) return clean.take(maxChars)
        val lower = clean.lowercase(Locale.ROOT)
        val ranges = mutableListOf<IntRange>()
        for (word in words) {
            var from = 0
            var hits = 0
            while (hits < 3) {
                val idx = lower.indexOf(word, from)
                if (idx < 0) break
                val start = (idx - 160).coerceAtLeast(0)
                val end = (idx + word.length + 240).coerceAtMost(clean.length - 1)
                val range = start..end
                if (ranges.none { it.first <= range.last && range.first <= it.last }) ranges.add(range)
                from = idx + word.length
                hits++
            }
        }
        if (ranges.isEmpty()) return "No direct match. Document starts:\n" + clean.take(maxChars)
        ranges.sortBy { it.first }
        val sb = StringBuilder()
        var used = 0
        for (range in ranges) {
            var piece = clean.substring(range.first, range.last + 1).trim()
            if (piece.isEmpty()) continue
            if (range.first > 0) piece = "…$piece"
            if (range.last < clean.length - 1) piece = "$piece…"
            if (used + piece.length > maxChars) {
                val remain = maxChars - used
                if (remain > 0) sb.append(piece.take(remain)).append("…")
                break
            }
            sb.append(piece).append("\n\n")
            used += piece.length + 2
        }
        return sb.toString().trim()
    }

    private fun docChat(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty {
            when {
                args.optString("question").isNotBlank() -> "ask"
                args.optString("path").isNotBlank() || args.optString("url").isNotBlank() -> "load"
                else -> "status"
            }
        }
        return when (action) {
            "load", "open" -> docLoad(ctx, args)
            "ask", "chat", "question" -> docAsk(ctx, args.optString("question").trim())
            "summary", "summarize" -> docSummary(ctx)
            "status" -> {
                val file = docTextFile(ctx)
                if (!file.exists() || file.length() == 0L) return fail("Koi document load nahi hai. action=load path=... karo.")
                val meta = loadDocMeta(ctx)
                val text = try { file.readText() } catch (_: Throwable) { "" }
                ok(
                    "Document: ${meta.optString("name").ifBlank { "Document" }} (${text.length} chars)\n" +
                        "Source: ${meta.optString("source")}\n" +
                        "Loaded: ${fmtTime(meta.optLong("updatedAt", 0L))}\n\n" +
                        text.take(400).trim() + "…"
                )
            }
            "close", "clear", "remove" -> {
                try {
                    docTextFile(ctx).delete()
                    docMetaFile(ctx).delete()
                } catch (_: Throwable) {
                }
                ok("Document chat closed.")
            }
            else -> fail("Unknown doc_chat action: $action. Use load, ask, summary, status or close.")
        }
    }

    private fun docLoad(ctx: Context, args: JSONObject): JSONObject {
        val rawPath = args.optString("path").trim()
        val rawUrl = args.optString("url").trim()
        if (rawPath.isEmpty() && rawUrl.isEmpty()) return fail("path ya url required")
        var temp: File? = null
        return try {
            val meta = JSONObject()
            val res: JSONObject
            if (rawUrl.isNotEmpty()) {
                val url = normalizeUrl(rawUrl) ?: return fail("Valid public URL do")
                meta.put("source", url)
                val cleanPath = url.substringBefore('?').lowercase(Locale.ROOT)
                if (cleanPath.endsWith(".pdf")) {
                    val bytes = getBytes(url)
                    val tmp = File(ctx.cacheDir, "nova_docchat_${now()}.pdf")
                    tmp.writeBytes(bytes)
                    temp = tmp
                    res = FileDocTool.readFile(
                        ctx,
                        JSONObject().put("path", tmp.absolutePath).put("max_chars", 15600)
                    )
                } else {
                    res = WebFetchTool.fetch(url, "", 8000)
                }
            } else {
                meta.put("source", rawPath)
                res = FileDocTool.readFile(
                    ctx,
                    JSONObject().put("path", rawPath).put("max_chars", 15600)
                )
            }
            if (!res.optBoolean("ok")) return res
            val text = res.optString("result").trim()
            if (text.isEmpty()) return fail("Document se readable text nahi mila")
            docDir(ctx).mkdirs()
            docTextFile(ctx).writeText(text)
            val name = if (rawPath.isNotEmpty()) {
                rawPath.substringAfterLast('/').ifBlank { "Document" }
            } else {
                val readable = res.optString("result")
                readableTitle(readable).ifBlank {
                    Uri.parse(rawUrl).host.orEmpty().ifBlank { "Document" }
                }
            }
            meta.put("name", name).put("chars", text.length).put("updatedAt", now())
            saveDocMeta(ctx, meta)
            val question = args.optString("question").trim()
            if (question.isNotEmpty()) return docAsk(ctx, question)
            ok("Document loaded: $name (${text.length} chars). Ab question poochho ya summary maango.")
        } catch (t: Throwable) {
            fail("Document load fail: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            temp?.let { try { it.delete() } catch (_: Throwable) {} }
        }
    }

    private fun docAsk(ctx: Context, question: String): JSONObject {
        if (question.isEmpty()) return fail("question is required")
        val file = docTextFile(ctx)
        if (!file.exists() || file.length() == 0L) {
            return fail("Pehle document load karo: doc_chat action=load path=/sdcard/... ya url=...")
        }
        val doc = try { file.readText() } catch (_: Throwable) { "" }
        if (doc.isBlank()) return fail("Loaded document empty hai")
        val meta = loadDocMeta(ctx)
        val name = meta.optString("name").ifBlank { "Document" }
        val answer = if (Prefs.apiKey(ctx).isNotBlank()) {
            val contextText = if (doc.length <= 12000) doc
            else doc.take(2500) + "\n…\n" + localExcerpts(doc.drop(2500), question, 9000)
            gemini(
                ctx,
                "You are Nova's document assistant. Answer ONLY using the provided document. " +
                    "Cite page/section numbers if present. If the answer is not in the document, " +
                    "say clearly that it's not there. Reply in the user's language.",
                "Document: $name\n---\n$contextText\n---\nQuestion: $question",
                1200
            )
        } else {
            null
        }
        if (answer != null) return ok("Document: $name\nQ: $question\n\n$answer")
        val excerpts = localExcerpts(doc, question, 1000)
        val prefix = if (Prefs.apiKey(ctx).isNotBlank()) {
            "AI answer fail hua. Local excerpts:"
        } else {
            "Gemini key set nahi hai — local keyword match:"
        }
        return ok("Document: $name\nQ: $question\n$prefix\n\n$excerpts")
    }

    private fun docSummary(ctx: Context): JSONObject {
        val file = docTextFile(ctx)
        if (!file.exists() || file.length() == 0L) {
            return fail("Koi document load nahi hai. action=load path=... karo.")
        }
        val doc = try { file.readText() } catch (_: Throwable) { "" }
        if (doc.isBlank()) return fail("Loaded document empty hai")
        val meta = loadDocMeta(ctx)
        val name = meta.optString("name").ifBlank { "Document" }
        val summary = if (Prefs.apiKey(ctx).isNotBlank()) {
            gemini(
                ctx,
                "Summarize this document accurately in the user's language. " +
                    "Return: short overview, key points (bullets), and conclusion. Use only the document.",
                "Document: $name\n---\n${doc.take(12000)}\n---",
                1000
            )
        } else {
            null
        }
        if (summary != null) return ok("Document summary — $name\n\n$summary")
        val note = if (Prefs.apiKey(ctx).isNotBlank()) {
            "(AI summary fail hua — extractive summary)\n\n"
        } else {
            "(Gemini key set nahi hai — extractive summary)\n\n"
        }
        return ok("Document summary — $name\n$note" + extractiveSummary(doc, 6))
    }

    // ---------------------------------------------------------------- alarms

    fun handleAlarm(ctx: Context, action: String?) {
        try {
            when (action) {
                ACTION_PRICE_CHECK -> runPriceDue(ctx)
                ACTION_PAGE_CHECK -> runPageDue(ctx)
            }
        } catch (_: Throwable) {
        }
    }

    fun onBoot(ctx: Context) {
        try {
            schedulePriceAlarm(ctx, loadList(ctx, Prefs.KEY_PRICE_WATCHES))
            schedulePageAlarm(ctx, loadList(ctx, Prefs.KEY_PAGE_WATCHES))
        } catch (_: Throwable) {
        }
    }
}

class ResearchWatchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val ctx = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                WebResearchTools.handleAlarm(ctx, intent?.action)
            } catch (_: Throwable) {
            } finally {
                try {
                    pending.finish()
                } catch (_: Throwable) {
                }
            }
        }.start()
    }
}
