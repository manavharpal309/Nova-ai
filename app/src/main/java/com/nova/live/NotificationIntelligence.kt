package com.nova.live

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object NotificationIntelligence {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun ago(ts: Long): String {
        val diff = System.currentTimeMillis() - ts
        return when {
            diff in 0 until 60_000L -> "abhi"
            diff in 0 until 3_600_000L -> "${diff / 60_000L}m pehle"
            diff in 0 until 86_400_000L -> "${diff / 3_600_000L}h pehle"
            else -> SimpleDateFormat("d MMM, h:mm a", Locale.US).format(Date(ts))
        }
    }

    private fun line(e: NovaNotificationListenerService.Entry): String {
        val t = e.title.trim().replace('\n', ' ')
        val b = e.text.trim().replace('\n', ' ')
        val core = when {
            t.isNotEmpty() && b.isNotEmpty() && !b.equals(t, ignoreCase = true) -> "$t: $b"
            t.isNotEmpty() -> t
            else -> b
        }
        return "• ${e.app} — ${core.take(130)} (${ago(e.time)})"
    }

    private fun activeSummary(ctx: Context): String = NotificationTriage.summary(ctx)

    private fun digest(ctx: Context, hours: Int): String {
        val active = NovaNotificationListenerService.snapshot().filter { it.pkg != ctx.packageName }
        val history = NovaNotificationListenerService.history(ctx, hours, 120)
            .filter { it.pkg != ctx.packageName }
        val merged = (active + history)
            .sortedByDescending { it.time }
            .distinctBy { it.pkg + "|" + it.title + "|" + it.text }
            .take(80)
        if (merged.isEmpty()) {
            return "Last ${hours}h me koi notification nahi mili (active ya history)."
        }
        val urgent = merged.filter { NotificationTriage.categoryFor(it) == "urgent" }
        val important = merged.filter { NotificationTriage.categoryFor(it) == "important" }
        val promo = merged.filter { NotificationTriage.categoryFor(it) == "promo" }
        val other = merged.filter { NotificationTriage.categoryFor(it) == "other" }

        val sb = StringBuilder("Notification Intelligence — last ${hours}h")
        sb.append(" (${merged.size} notifications)\n")
        sb.append("Urgent ${urgent.size} · Important ${important.size} · Promo/Spam ${promo.size} · Other ${other.size}\n")
        val topApps = merged.groupBy { it.app }
            .map { it.key to it.value.size }
            .sortedByDescending { it.second }
            .take(5)
            .joinToString(", ") { "${it.first} (${it.second})" }
        sb.append("Top apps: $topApps")

        if (urgent.isNotEmpty()) {
            sb.append("\n\nURGENT / ACTION\n")
            for (e in urgent.take(5)) sb.append(line(e)).append('\n')
        }
        if (important.isNotEmpty()) {
            sb.append("\n\nIMPORTANT\n")
            for (e in important.take(8)) sb.append(line(e)).append('\n')
        }
        if (promo.isNotEmpty()) {
            val byApp = promo.groupBy { it.app }
                .map { it.key to it.value.size }
                .sortedByDescending { it.second }
                .joinToString(" · ") { "${it.first} x${it.second}" }
            sb.append("\n\nPROMO / SPAM (${promo.size})\n").append(byApp.take(200)).append('\n')
            sb.append("Saaf karne ke liye: 'notification triage clean'")
        }
        if (other.isNotEmpty()) {
            sb.append("\n\nOTHER (${other.size})\n")
            for (e in other.take(3)) sb.append(line(e)).append('\n')
        }
        return sb.toString().trim()
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        try {
            if (!NovaNotificationListenerService.isEnabled(ctx)) {
                return JSONObject()
                    .put("ok", false)
                    .put("needs_notification_access", true)
                    .put("error", "Notification access is off. Nova Settings > Notification access me Nova ko ON karo, phir try karo.")
            }
            val action = args.optString("action").trim().lowercase(Locale.US).ifEmpty { "digest" }
            return when (action) {
                "active", "current", "summary" -> ok(activeSummary(ctx))
                "digest", "intelligence", "report", "run" -> {
                    val hours = args.optInt("hours", 24).coerceIn(1, 168)
                    ok(digest(ctx, hours))
                }
                "status" -> {
                    val activeCount = NovaNotificationListenerService.snapshot().size
                    val hist = NovaNotificationListenerService.history(ctx, 24, 160).size
                    ok("Notification Intelligence ready · active=$activeCount · last 24h history=$hist")
                }
                else -> fail("Unknown notification_intelligence action: $action. Use digest or active.")
            }
        } catch (t: Throwable) {
            return fail("Notification intelligence failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
