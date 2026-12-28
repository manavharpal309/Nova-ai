package com.nova.live

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CallScreeningTool {

    data class Assessment(val category: String, val score: Int, val reason: String)

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun digits(number: String): String = number.filter { it.isDigit() }

    private fun key(number: String): String {
        val d = digits(number)
        return if (d.length > 10) d.takeLast(10) else d
    }

    private fun loadDb(ctx: Context): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        try {
            val arr = JSONArray(Prefs.callSpamDb(ctx))
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun saveDb(ctx: Context, list: List<JSONObject>) {
        val arr = JSONArray()
        for (o in list.takeLast(300)) arr.put(o)
        Prefs.saveCallSpamDb(ctx, arr.toString())
    }

    fun isKnownContact(ctx: Context, number: String): Boolean {
        if (number.isBlank() || number == "Private number") return false
        return try {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            ctx.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup._ID),
                null,
                null,
                null
            )?.use { c -> c.moveToFirst() } ?: false
        } catch (_: Throwable) {
            false
        }
    }

    private fun recentCalls(ctx: Context, number: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        try {
            val arr = JSONArray(Prefs.callsLog(ctx))
            val k = key(number)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                if (k.isNotEmpty() && key(o.optString("number")) == k) out.add(o)
            }
        } catch (_: Throwable) {
        }
        return out
    }

    fun assess(ctx: Context, number: String, isKnown: Boolean): Assessment {
        if (isKnown) return Assessment("known", 0, "Contact me saved number hai")
        val raw = number.trim()
        if (raw.isEmpty() || raw.equals("Private number", ignoreCase = true)) {
            return Assessment("unknown", 20, "Private ya unknown number")
        }
        val d = digits(raw)
        if (d.isEmpty()) return Assessment("unknown", 20, "Number readable nahi hai")
        val k = key(raw)
        val hit = loadDb(ctx).firstOrNull { key(it.optString("number")) == k }
        if (hit != null) {
            val why = hit.optString("reason").trim()
            return Assessment("spam", 95, "Local spam list me report kiya hua" + if (why.isNotEmpty()) " ($why)" else "")
        }
        if (k.startsWith("140") || k.startsWith("160")) {
            return Assessment("spam", 85, "Telemarketing series (140/160 prefix)")
        }
        if (k.startsWith("1800") || k.startsWith("1860")) {
            return Assessment("unknown", 45, "Toll-free/customer-care series — verify karke uthao")
        }
        val now = System.currentTimeMillis()
        val recent24 = recentCalls(ctx, raw).filter { now - it.optLong("at", 0L) <= 86_400_000L }
        val answeredKnown = recent24.any { it.optString("verdict") == "known" || it.optString("verdict") == "ok" }
        if (recent24.size >= 3 && !answeredKnown) {
            return Assessment("spam", 70, "Last 24h me ${recent24.size} baar unknown number se call aayi")
        }
        if (d.length <= 6) {
            return Assessment("unknown", 35, "Short code / service number")
        }
        return Assessment("unknown", 10, "Contact me nahi hai aur spam list me nahi mila")
    }

    private fun report(ctx: Context, number: String, reason: String): JSONObject {
        if (digits(number).length < 3) return fail("Valid phone number do.")
        val k = key(number)
        val list = loadDb(ctx).filterNot { key(it.optString("number")) == k }.toMutableList()
        list.add(
            JSONObject()
                .put("number", number.trim().take(40))
                .put("reason", reason.trim().take(160))
                .put("at", System.currentTimeMillis())
        )
        saveDb(ctx, list)
        return ok("${number.trim()} spam list me add ho gaya. Ab screening me isko spam mark kiya jayega.")
    }

    private fun removeReport(ctx: Context, number: String): JSONObject {
        val k = key(number)
        val before = loadDb(ctx)
        val after = before.filterNot { key(it.optString("number")) == k }
        if (after.size == before.size) return fail("Yeh number spam list me nahi mila.")
        saveDb(ctx, after)
        return ok("${number.trim()} spam list se hata diya.")
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        return try {
            val action = args.optString("action").trim().lowercase(Locale.US).ifEmpty { "status" }
            when (action) {
                "check", "lookup", "number" -> {
                    val number = args.optString("number").trim()
                    if (number.isEmpty()) return fail("number chahiye.")
                    val known = isKnownContact(ctx, number)
                    val a = assess(ctx, number, known)
                    val reports = recentCalls(ctx, number)
                    val sb = StringBuilder()
                    sb.append("Number: ").append(number).append('\n')
                    sb.append("Verdict: ").append(
                        when (a.category) {
                            "spam" -> "SPAM"
                            "known" -> "KNOWN CONTACT"
                            else -> "UNKNOWN"
                        }
                    ).append(" (score ${a.score}/100)\n")
                    sb.append("Reason: ").append(a.reason).append('\n')
                    sb.append("Recent screened calls (log): ").append(reports.size)
                    if (reports.isNotEmpty()) {
                        val last = reports.maxByOrNull { it.optLong("at", 0L) }
                        val fmt = SimpleDateFormat("d MMM, h:mm a", Locale.US)
                        sb.append(" · last ").append(fmt.format(Date(last?.optLong("at", 0L) ?: 0L)))
                            .append(" (").append(last?.optString("verdict", "unknown")).append(')')
                    }
                    ok(sb.toString())
                }
                "log", "history" -> {
                    val count = args.optInt("count", 15).coerceIn(1, 50)
                    val arr = try {
                        JSONArray(Prefs.callsLog(ctx))
                    } catch (_: Throwable) {
                        JSONArray()
                    }
                    val list = mutableListOf<JSONObject>()
                    for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { list.add(it) }
                    if (list.isEmpty()) return ok("Abhi koi screened call log nahi hai.")
                    val fmt = SimpleDateFormat("d MMM, h:mm a", Locale.US)
                    val lines = list.reversed().take(count).map { e ->
                        val verdict = e.optString("verdict", "ok")
                        val reason = e.optString("reason", "").trim()
                        "• ${e.optString("number", "Unknown")} — $verdict · ${e.optString("action", "")}" +
                            (if (reason.isNotEmpty()) " · $reason" else "") +
                            " (${fmt.format(Date(e.optLong("at", 0L)))})"
                    }
                    ok("Screened calls (${list.size} total):\n" + lines.joinToString("\n"))
                }
                "report_spam", "report", "spam" -> {
                    val number = args.optString("number").trim()
                    if (number.isEmpty()) return fail("number chahiye.")
                    report(ctx, number, args.optString("reason").trim())
                }
                "remove_spam", "unreport" -> {
                    val number = args.optString("number").trim()
                    if (number.isEmpty()) return fail("number chahiye.")
                    removeReport(ctx, number)
                }
                "block_on", "block" -> {
                    Prefs.setCallBlockSpam(ctx, true)
                    ok("Spam call auto-reject ON. Sirf tab kaam karega jab Call Assistant + 'Spam calls flag karo' ON ho aur Call Screening role Nova ko mila ho.")
                }
                "block_off", "unblock" -> {
                    Prefs.setCallBlockSpam(ctx, false)
                    ok("Spam call auto-reject OFF. Calls ab block nahi honge, sirf screen aur log honge.")
                }
                "status" -> {
                    val dbSize = loadDb(ctx).size
                    val logSize = try {
                        JSONArray(Prefs.callsLog(ctx)).length()
                    } catch (_: Throwable) {
                        0
                    }
                    ok(
                        "Call Screening: assistant=${if (Prefs.callAssistantEnabled(ctx)) "on" else "off"} · " +
                            "spam-flag=${if (Prefs.callScreenSpam(ctx)) "on" else "off"} · " +
                            "unknown-screen=${if (Prefs.callScreenUnknown(ctx)) "on" else "off"} · " +
                            "auto-reject=${if (Prefs.callBlockSpam(ctx)) "on" else "off"}\n" +
                            "Local spam list: $dbSize number(s) · screened calls log: $logSize"
                    )
                }
                else -> fail("Unknown call_screening action: $action. Use check, log, report_spam, remove_spam, block_on, block_off or status.")
            }
        } catch (t: Throwable) {
            fail("Call screening tool failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
