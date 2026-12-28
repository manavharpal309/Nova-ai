package com.nova.live

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.roundToLong

object NovaExtras {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private val LANG_CODES = mapOf(
        "hindi" to "hi", "english" to "en", "hinglish" to "hi",
        "tamil" to "ta", "telugu" to "te", "bengali" to "bn", "marathi" to "mr",
        "gujarati" to "gu", "kannada" to "kn", "malayalam" to "ml", "punjabi" to "pa",
        "urdu" to "ur", "odia" to "or", "assamese" to "as", "nepali" to "ne",
        "sinhala" to "si", "spanish" to "es", "french" to "fr", "german" to "de",
        "italian" to "it", "portuguese" to "pt", "russian" to "ru", "japanese" to "ja",
        "korean" to "ko", "chinese" to "zh-CN", "mandarin" to "zh-CN", "arabic" to "ar",
        "turkish" to "tr", "dutch" to "nl", "indonesian" to "id", "thai" to "th",
        "vietnamese" to "vi"
    )

    private fun langCode(target: String): String? {
        val t = target.trim().lowercase()
        if (t.isEmpty()) return "hi"
        if (Regex("^[a-z]{2}(-[a-z0-9]{2,4})?$").matches(t)) return t
        LANG_CODES[t]?.let { return it }
        val first = t.split(" ", "-", "_").firstOrNull() ?: t
        return LANG_CODES[first]
    }

    private fun getText(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android) Nova/1.95")
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            return body
        }
    }

    fun translate(text: String, targetLanguage: String): JSONObject {
        return try {
            val input = text.trim()
            if (input.isEmpty()) return fail("Text to translate is empty.")
            val code = langCode(targetLanguage)
                ?: return fail("Unsupported language: $targetLanguage. Supported: Hindi, English, Tamil, Telugu, Bengali, Marathi, Gujarati, Kannada, Malayalam, Punjabi, Urdu, Spanish, French, German, Japanese, Chinese and more.")
            val url = "https://translate.googleapis.com/translate_a/single" +
                "?client=gtx&sl=auto&tl=${Uri.encode(code)}&dt=t&q=${Uri.encode(input)}"
            val raw = getText(url)
            val root = JSONArray(raw)
            val segments = root.optJSONArray(0) ?: return fail("Translation failed: unexpected response")
            val out = StringBuilder()
            for (i in 0 until segments.length()) {
                val seg = segments.optJSONArray(i) ?: continue
                out.append(seg.optString(0))
            }
            val translated = out.toString().trim()
            if (translated.isEmpty()) return fail("Translation failed: empty result")
            val detected = root.optString(2).uppercase().ifBlank { "AUTO" }
            ok("[$detected -> ${code.uppercase()}] $translated")
        } catch (t: Throwable) {
            fail("Translate failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun unescapeXml(s: String): String = s
        .replace("<![CDATA[", "")
        .replace("]]>", "")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&#8217;", "'")
        .replace("&#8216;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")
        .replace(Regex("&#(\\d+);")) { m ->
            try {
                String(Character.toChars(m.groupValues[1].toInt()))
            } catch (_: Throwable) {
                ""
            }
        }
        .replace(Regex("<[^>]+>"), "")
        .trim()

    fun news(query: String, count: Int, language: String): JSONObject {
        return try {
            val n = if (count <= 0) 6 else count.coerceIn(1, 10)
            val hi = language.trim().lowercase().startsWith("hi") || language.contains("हिंद", true) ||
                language.trim().lowercase() == "hindi"
            val hl = if (hi) "hi-IN" else "en-IN"
            val ceid = if (hi) "IN:hi" else "IN:en"
            val q = query.trim()
            val url = if (q.isEmpty()) {
                "https://news.google.com/rss?hl=$hl&gl=IN&ceid=$ceid"
            } else {
                "https://news.google.com/rss/search?q=${Uri.encode(q)}&hl=$hl&gl=IN&ceid=$ceid"
            }
            val xml = getText(url)
            val items = Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(xml)
            val titles = LinkedHashSet<String>()
            for (item in items) {
                val block = item.groupValues[1]
                val title = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
                    .find(block)?.groupValues?.get(1)
                    ?: continue
                val clean = unescapeXml(title)
                if (clean.isNotEmpty()) titles.add(clean)
                if (titles.size >= n) break
            }
            if (titles.isEmpty()) return fail("No news headlines found" + (if (q.isNotEmpty()) " for: $q" else "") + ".")
            val sb = StringBuilder()
            if (q.isNotEmpty()) sb.append("Top news for \"$q\":\n") else sb.append("Top headlines:\n")
            var idx = 1
            for (t in titles) {
                sb.append(idx++).append(". ").append(t).append("\n")
            }
            ok(sb.toString().trim())
        } catch (t: Throwable) {
            fail("News failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private data class UnitDef(val category: String, val factor: Double)

    private val UNITS: Map<String, UnitDef> = buildMap {
        fun add(category: String, factor: Double, vararg names: String) {
            for (name in names) put(name, UnitDef(category, factor))
        }
        add("length", 0.001, "mm", "millimeter", "millimetre")
        add("length", 0.01, "cm", "centimeter", "centimetre")
        add("length", 1.0, "m", "meter", "metre")
        add("length", 1000.0, "km", "kilometer", "kilometre")
        add("length", 0.0254, "inch", "inches", "in")
        add("length", 0.3048, "ft", "foot", "feet")
        add("length", 0.9144, "yd", "yard", "yards")
        add("length", 1609.344, "mi", "mile", "miles")
        add("length", 1852.0, "nmi", "nauticalmile")
        add("weight", 1e-6, "mg", "milligram")
        add("weight", 0.001, "g", "gram")
        add("weight", 1.0, "kg", "kilogram", "kilo")
        add("weight", 1000.0, "t", "tonne", "ton")
        add("weight", 0.0283495, "oz", "ounce")
        add("weight", 0.453592, "lb", "lbs", "pound")
        add("weight", 6.35029, "stone")
        add("volume", 0.001, "ml", "milliliter", "millilitre")
        add("volume", 1.0, "l", "liter", "litre")
        add("volume", 3.78541, "gal", "gallon")
        add("speed", 1.0, "mps", "m/s")
        add("speed", 0.277778, "kmph", "kph", "kmh", "km/h")
        add("speed", 0.44704, "mph", "mi/h")
        add("speed", 0.514444, "knot", "knots", "kn")
        add("data", 1.0, "b", "byte", "bytes")
        add("data", 1024.0, "kb", "kilobyte")
        add("data", 1048576.0, "mb", "megabyte")
        add("data", 1073741824.0, "gb", "gigabyte")
        add("data", 1099511627776.0, "tb", "terabyte")
        add("time", 1.0, "s", "sec", "second")
        add("time", 60.0, "min", "minute", "mins")
        add("time", 3600.0, "h", "hr", "hour", "hours")
        add("time", 86400.0, "day", "days")
    }

    private fun normUnit(raw: String): String = raw.trim().lowercase()
        .replace("°", "")
        .replace(" ", "")
        .replace("degrees", "")
        .replace("degree", "")

    private fun isTemp(u: String): Boolean = u in setOf("c", "celsius", "f", "fahrenheit", "k", "kelvin")

    private fun tempToC(v: Double, u: String): Double = when (u) {
        "f", "fahrenheit" -> (v - 32.0) * 5.0 / 9.0
        "k", "kelvin" -> v - 273.15
        else -> v
    }

    private fun tempFromC(v: Double, u: String): Double = when (u) {
        "f", "fahrenheit" -> v * 9.0 / 5.0 + 32.0
        "k", "kelvin" -> v + 273.15
        else -> v
    }

    private fun fmt(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return value.toString()
        if (abs(value) >= 1e12) return String.format(Locale.US, "%.4e", value)
        val r = (value * 10000.0).roundToLong() / 10000.0
        return if (r == Math.floor(r)) r.toLong().toString() else r.toString()
    }

    fun convertUnits(value: Double, fromRaw: String, toRaw: String): JSONObject {
        return try {
            if (value.isNaN() || value.isInfinite()) return fail("Provide a numeric value to convert.")
            if (fromRaw.isBlank() || toRaw.isBlank()) return fail("Both 'from' and 'to' units are required.")
            val from = normUnit(fromRaw)
            val to = normUnit(toRaw)
            if (isTemp(from) || isTemp(to)) {
                if (!isTemp(from) || !isTemp(to)) {
                    return fail("Cannot convert temperature to non-temperature unit.")
                }
                val result = tempFromC(tempToC(value, from), to)
                return ok("${fmt(value)} $fromRaw = ${fmt(result)} $toRaw")
            }
            val f = UNITS[from] ?: return fail("Unknown unit: $fromRaw")
            val t = UNITS[to] ?: return fail("Unknown unit: $toRaw")
            if (f.category != t.category) {
                return fail("Cannot convert ${f.category} ($fromRaw) to ${t.category} ($toRaw).")
            }
            val result = value * f.factor / t.factor
            val cat = f.category.replaceFirstChar { it.uppercase() }
            ok("$cat: ${fmt(value)} $fromRaw = ${fmt(result)} $toRaw")
        } catch (e: Throwable) {
            fail("Convert failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    private fun batteryLine(context: Context): String? {
        return try {
            val bm = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            var charging = false
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            if (level in 0..100) {
                "Battery: $level%" + if (charging) " (charging)" else ""
            } else null
        } catch (_: Throwable) {
            null
        }
    }

    fun dailyBriefing(context: Context, city: String): JSONObject {
        return try {
            val cal = Calendar.getInstance()
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            val greet = when (hour) {
                in 4..11 -> "Good morning"
                in 12..16 -> "Good afternoon"
                in 17..20 -> "Good evening"
                else -> "Good night"
            }
            val date = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.US).format(cal.time)
            val time = SimpleDateFormat("h:mm a", Locale.US).format(cal.time)
            val sb = StringBuilder()
            sb.append("$greet, Boss! Aaj $date, ${time}.\n")

            val weather = WeatherTool.current(city.trim())
            if (weather.optBoolean("ok")) {
                sb.append("\nWEATHER\n").append(weather.optString("result")).append("\n")
            }

            batteryLine(context)?.let { sb.append("\n").append(it).append("\n") }

            val notes = NoteStore.all(context)
            if (notes.isNotEmpty()) {
                val latest = notes.first().text.replace('\n', ' ').take(90)
                sb.append("\nNOTES: ${notes.size} saved. Latest: $latest\n")
            }

            val headlines = news("", 5, "english")
            if (headlines.optBoolean("ok")) {
                sb.append("\nNEWS\n").append(headlines.optString("result")).append("\n")
            }
            ok(sb.toString().trim())
        } catch (t: Throwable) {
            fail("Briefing failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
