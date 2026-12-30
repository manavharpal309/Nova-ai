package com.nova.live

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object UsageStats {
    private const val STORE = "nova_usage_stats"
    private const val KEY_DAYS = "days"
    private const val KEY_ALL = "all"
    private const val MAX_DAYS = 14

    private fun appCtx(context: Context?): Context? =
        context?.applicationContext ?: NovaApp.appContext

    private fun dayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    private fun parse(raw: String?): JSONObject = try {
        if (raw.isNullOrBlank()) JSONObject() else JSONObject(raw)
    } catch (_: Throwable) {
        JSONObject()
    }

    private fun bump(
        root: JSONObject,
        provider: String,
        ok: Boolean?,
        promptTokens: Int,
        completionTokens: Int,
        totalTokens: Int
    ) {
        val stats = root.optJSONObject(provider) ?: JSONObject()
        if (ok != null) {
            stats.put("calls", stats.optLong("calls", 0L) + 1L)
            if (ok) stats.put("ok", stats.optLong("ok", 0L) + 1L)
            else stats.put("fail", stats.optLong("fail", 0L) + 1L)
        }
        if (promptTokens > 0) {
            stats.put("promptTokens", stats.optLong("promptTokens", 0L) + promptTokens.toLong())
        }
        if (completionTokens > 0) {
            stats.put("completionTokens", stats.optLong("completionTokens", 0L) + completionTokens.toLong())
        }
        val total = if (totalTokens > 0) totalTokens else promptTokens + completionTokens
        if (total > 0) {
            stats.put("totalTokens", stats.optLong("totalTokens", 0L) + total.toLong())
        }
        root.put(provider, stats)
    }

    private fun prune(days: JSONObject) {
        val names = mutableListOf<String>()
        val keys = days.keys()
        while (keys.hasNext()) names.add(keys.next())
        if (names.size <= MAX_DAYS) return
        names.sort()
        for (name in names.dropLast(MAX_DAYS)) days.remove(name)
    }

    private fun update(
        context: Context?,
        provider: String,
        ok: Boolean?,
        promptTokens: Int,
        completionTokens: Int,
        totalTokens: Int
    ) {
        val ctx = appCtx(context) ?: return
        try {
            val prefs = ctx.getSharedPreferences(STORE, Context.MODE_PRIVATE)
            val all = parse(prefs.getString(KEY_ALL, null))
            val days = parse(prefs.getString(KEY_DAYS, null))
            val today = dayKey()
            bump(all, provider, ok, promptTokens, completionTokens, totalTokens)
            val day = days.optJSONObject(today) ?: JSONObject()
            bump(day, provider, ok, promptTokens, completionTokens, totalTokens)
            days.put(today, day)
            prune(days)
            prefs.edit()
                .putString(KEY_ALL, all.toString())
                .putString(KEY_DAYS, days.toString())
                .apply()
        } catch (_: Throwable) {
        }
    }

    fun record(
        context: Context?,
        provider: String,
        ok: Boolean,
        promptTokens: Int = 0,
        completionTokens: Int = 0,
        totalTokens: Int = 0
    ) {
        synchronized(this) {
            update(context, provider, ok, promptTokens, completionTokens, totalTokens)
        }
    }

    fun addTokens(
        context: Context?,
        provider: String,
        promptTokens: Int = 0,
        completionTokens: Int = 0,
        totalTokens: Int = 0
    ) {
        synchronized(this) {
            update(context, provider, null, promptTokens, completionTokens, totalTokens)
        }
    }

    fun reset(context: Context) {
        synchronized(this) {
            try {
                context.getSharedPreferences(STORE, Context.MODE_PRIVATE).edit().clear().apply()
            } catch (_: Throwable) {
            }
        }
    }

    fun todayTokens(context: Context?, provider: String): Long {
        val ctx = appCtx(context) ?: return 0L
        return try {
            val prefs = ctx.getSharedPreferences(STORE, Context.MODE_PRIVATE)
            val days = parse(prefs.getString(KEY_DAYS, null))
            val today = days.optJSONObject(dayKey()) ?: return 0L
            today.optJSONObject(provider)?.optLong("totalTokens", 0L) ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }

    fun todayPaidTokens(context: Context?): Long {
        val ctx = appCtx(context) ?: return 0L
        val orModel = try {
            Prefs.openrouterModel(ctx)
        } catch (_: Throwable) {
            ""
        }
        return LlmRouteCore.paidTokensToday(
            todayTokens(ctx, LlmRouteCore.DEEPSEEK),
            todayTokens(ctx, LlmRouteCore.OPENROUTER),
            orModel
        )
    }

    private fun tokenText(n: Long): String = when {
        n >= 1_000_000L -> String.format(Locale.US, "%.2fM", n / 1_000_000.0)
        n >= 1_000L -> String.format(Locale.US, "%.1fk", n / 1_000.0)
        else -> n.toString()
    }

    private fun formatSection(root: JSONObject): String {
        val providers = mutableListOf<String>()
        val keys = root.keys()
        while (keys.hasNext()) providers.add(keys.next())
        providers.sort()
        if (providers.isEmpty()) return "  • Koi API call record nahi hui."
        val lines = mutableListOf<String>()
        for (p in providers) {
            val s = root.optJSONObject(p) ?: continue
            val calls = s.optLong("calls", 0L)
            val ok = s.optLong("ok", 0L)
            val fail = s.optLong("fail", 0L)
            val total = s.optLong("totalTokens", 0L)
            val pin = s.optLong("promptTokens", 0L)
            val pout = s.optLong("completionTokens", 0L)
            val sb = StringBuilder()
            sb.append("  • ").append(p).append(": ")
            if (calls > 0) {
                sb.append(calls).append(" calls (").append(ok).append(" ok")
                if (fail > 0) sb.append(", ").append(fail).append(" fail")
                sb.append(")")
            } else {
                sb.append("tokens only")
            }
            if (total > 0) {
                sb.append(" · ").append(tokenText(total)).append(" tokens")
                if (pin > 0 || pout > 0) {
                    sb.append(" (").append(tokenText(pin)).append(" in / ")
                        .append(tokenText(pout)).append(" out)")
                }
            }
            lines.add(sb.toString())
        }
        return lines.joinToString("\n")
    }

    fun summary(context: Context): String {
        synchronized(this) {
            val ctx = appCtx(context) ?: return ""
            val prefs = ctx.getSharedPreferences(STORE, Context.MODE_PRIVATE)
            val all = parse(prefs.getString(KEY_ALL, null))
            val days = parse(prefs.getString(KEY_DAYS, null))
            val today = days.optJSONObject(dayKey()) ?: JSONObject()
            val providers = try {
                LlmRouter.providerSummary(ctx)
            } catch (_: Throwable) {
                "none"
            }
            return buildString {
                append("Providers: ").append(providers)
                append("\nAAJ\n").append(formatSection(today))
                append("\nTOTAL\n").append(formatSection(all))
                append("\nGUARD: ").append(
                    LlmRouteCore.guardSummary(
                        Prefs.llmFreeOnly(ctx),
                        todayPaidTokens(ctx),
                        Prefs.llmDailyTokenBudget(ctx).toLong()
                    )
                )
            }
        }
    }
}
