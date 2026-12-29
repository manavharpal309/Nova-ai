package com.nova.live

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

object ExpenseAgent {

    const val NOTIF_ID = 4330

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun normalizeTime(raw: String): String? {
        val parts = raw.trim().split(":")
        if (parts.size < 2) return null
        val h = parts[0].trim().toIntOrNull() ?: return null
        val m = parts[1].trim().toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    private fun pretty(ts: Long): String =
        SimpleDateFormat("EEE dd MMM, h:mm a", Locale.US).format(Date(ts))

    private fun clock(ts: Long): String =
        SimpleDateFormat("h:mm a", Locale.US).format(Date(ts))

    private fun items(ctx: Context): List<JSONObject> =
        AgentStore.schedules(ctx).filter { it.optString("kind") == "expense_agent" }

    fun configuredTime(ctx: Context): String =
        normalizeTime(Prefs.get(ctx).getString(Prefs.KEY_EXPENSE_AGENT_TIME, "21:30") ?: "21:30")
            ?: "21:30"

    fun weekdaysOnly(ctx: Context): Boolean =
        Prefs.get(ctx).getBoolean(Prefs.KEY_EXPENSE_AGENT_WEEKDAYS, false)

    fun isEnabled(ctx: Context): Boolean =
        items(ctx).any { it.optBoolean("enabled", true) }

    fun enable(ctx: Context, time: String, weekdays: Boolean): JSONObject {
        val t = normalizeTime(time) ?: return fail("time HH:MM (24-hour, e.g. 21:30) chahiye.")
        Prefs.get(ctx).edit()
            .putString(Prefs.KEY_EXPENSE_AGENT_TIME, t)
            .putBoolean(Prefs.KEY_EXPENSE_AGENT_WEEKDAYS, weekdays)
            .apply()
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "expense_agent" }
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "expense_agent" }
        val repeat = if (weekdays) "weekdays" else "daily"
        val now = System.currentTimeMillis()
        val nextAt = Proactive.nextTriggerMillis(t, repeat, now)
        val item = JSONObject()
            .put("id", "e" + UUID.randomUUID().toString().take(4))
            .put("kind", "expense_agent")
            .put("time", t)
            .put("repeat", repeat)
            .put("goal", "Expense Update")
            .put("enabled", true)
            .put("createdAt", now)
            .put("nextAt", nextAt)
            .put("lastRun", 0)
        list.add(item)
        AgentStore.saveSchedules(ctx, list)
        Proactive.scheduleAlarm(ctx, item)
        return ok(
            "Expense Agent ON: ${if (weekdays) "Mon-Fri" else "roz"} $t.\n" +
                "Next update: ${pretty(nextAt)}. Background me chalega aur notification me milega."
        )
    }

    fun disable(ctx: Context): JSONObject {
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "expense_agent" }
        if (old.isEmpty()) return ok("Expense Agent pehle se OFF hai.")
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "expense_agent" }
        AgentStore.saveSchedules(ctx, list)
        return ok("Expense Agent OFF ho gaya.")
    }

    fun status(ctx: Context): JSONObject {
        val all = items(ctx)
        val item = all.firstOrNull { it.optBoolean("enabled", true) } ?: all.firstOrNull()
        val t = configuredTime(ctx)
        if (item == null || !item.optBoolean("enabled", true)) {
            return ok(
                "Expense Agent OFF hai. On karne ke liye bolo: 'expense agent on karo raat 9:30 baje' " +
                    "ya Nova Settings > Advanced > Expense Agent se set karo. (saved time $t)"
            )
        }
        val nextAt = item.optLong("nextAt", 0)
        return ok(
            "Expense Agent ON · ${item.optString("repeat", "daily")} ${item.optString("time", t)}" +
                (if (nextAt > 0) "\nNext: ${pretty(nextAt)}" else "")
        )
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase().ifEmpty { "status" }
        return when (action) {
            "status", "show" -> status(ctx)
            "summary", "check", "report", "now" -> ok(compose(ctx))
            "on", "enable", "add", "set" -> {
                val time = args.optString("time").trim().ifEmpty { configuredTime(ctx) }
                val repeatArg = args.optString("repeat").trim().lowercase()
                val weekdays = when (repeatArg) {
                    "weekdays", "weekday", "mon-fri" -> true
                    "daily", "everyday", "every day" -> false
                    else -> weekdaysOnly(ctx)
                }
                enable(ctx, time, weekdays)
            }
            "off", "disable", "stop", "remove" -> disable(ctx)
            "test" -> {
                if (ExpenseAgentService.start(ctx)) {
                    ok("Expense Update bana raha hoon — notification check karo.")
                } else {
                    fail("Expense Agent service start nahi hui. Ek baar app kholkar dobara try karo.")
                }
            }
            else -> fail("Unknown expense_agent action: $action. Use status, on, off, test or summary.")
        }
    }

    private fun rawExpenses(ctx: Context): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        try {
            val arr = JSONArray(Prefs.expenseData(ctx))
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun parseExpenses(raw: List<JSONObject>): List<WeeklyReviewCore.Expense> =
        raw.map {
            WeeklyReviewCore.Expense(
                amount = it.optDouble("amount", 0.0),
                type = it.optString("type", "debit"),
                category = it.optString("category", "Other"),
                at = it.optLong("at", 0L)
            )
        }

    fun compose(ctx: Context): String {
        val now = System.currentTimeMillis()
        val day = ExpenseAgentCore.dayRange(now)
        val month = ExpenseAgentCore.monthRange(now)
        val raw = rawExpenses(ctx)
        val all = parseExpenses(raw)
        val daySummary = ExpenseAgentCore.summarize(all, day.first, day.second)
        val monthSummary = ExpenseAgentCore.summarize(all, month.first, month.second)
        val budget = Prefs.expenseBudget(ctx).toDouble()

        val sb = StringBuilder("EXPENSE UPDATE — ")
            .append(SimpleDateFormat("EEE, d MMM", Locale.US).format(Date(now)))
            .append("\n\nAAJ KA KHARCHA\n")
        if (daySummary.count == 0) {
            sb.append("Koi transaction nahi hua.\n")
        } else {
            sb.append(ExpenseAgentCore.money(daySummary.total)).append(" · ")
                .append(daySummary.count).append(" transaction(s)\n")
            if (daySummary.byCategory.isNotEmpty()) {
                sb.append("Top: ")
                sb.append(
                    daySummary.byCategory.take(3).joinToString(" · ") { (cat, amt) ->
                        cat + " " + ExpenseAgentCore.money(amt)
                    }
                ).append('\n')
            }
        }

        val todayTxns = raw.filter {
            it.optString("type", "debit").equals("debit", ignoreCase = true) &&
                it.optLong("at", 0L) in day.first..day.second &&
                it.optDouble("amount", 0.0) > 0.0
        }.sortedByDescending { it.optLong("at", 0L) }
        if (todayTxns.isNotEmpty()) {
            sb.append("\nAAJ KE TRANSACTIONS\n")
            for (t in todayTxns.take(4)) {
                val merchant = t.optString("merchant", "").trim()
                val category = t.optString("category", "other").trim().ifEmpty { "other" }
                sb.append("• ").append(clock(t.optLong("at", 0L))).append(" · ")
                    .append(ExpenseAgentCore.money(t.optDouble("amount", 0.0)))
                    .append(" · ").append(category)
                if (merchant.isNotEmpty()) sb.append(" · ").append(merchant.take(40))
                sb.append('\n')
            }
        }

        sb.append("\nIS MAHINE (ab tak)\n")
        if (monthSummary.count == 0) {
            sb.append("Koi transaction record nahi hua.\n")
        } else {
            sb.append(ExpenseAgentCore.money(monthSummary.total)).append(" · ")
                .append(monthSummary.count).append(" transaction(s)\n")
        }
        if (budget > 0.0) {
            val remaining = budget - monthSummary.total
            sb.append("Budget: ").append(ExpenseAgentCore.money(budget))
                .append(" · ").append(ExpenseAgentCore.budgetPercent(monthSummary.total, budget))
                .append("% use\n")
            if (remaining >= 0.0) {
                sb.append("Remaining: ").append(ExpenseAgentCore.money(remaining)).append('\n')
            } else {
                sb.append("Over budget by: ").append(ExpenseAgentCore.money(-remaining)).append('\n')
            }
        }

        val tips = ExpenseAgentCore.suggestions(
            dayTotal = daySummary.total,
            dayCount = daySummary.count,
            topCategory = daySummary.topCategory,
            monthTotal = monthSummary.total,
            budget = budget
        )
        sb.append("\nSUGGESTIONS\n")
        for (tip in tips) sb.append("• ").append(tip).append('\n')
        return sb.toString().trim()
    }

    fun deliver(ctx: Context): String {
        val text = compose(ctx)
        NovaNotify.notify(ctx, NOTIF_ID, "Expense Update", text.take(1800), false)
        try {
            HistoryStore.add(ctx, "Nova", "Expense Update:\n" + text.take(1700))
        } catch (_: Throwable) {
        }
        return text
    }
}

class ExpenseAgentService : Service() {

    companion object {
        private const val ACTION_RUN = "com.nova.live.action.EXPENSE_AGENT_RUN"
        private const val ONGOING_ID = 4331
        private val executor = Executors.newSingleThreadExecutor()

        fun start(ctx: Context): Boolean {
            return try {
                val intent = Intent(ctx, ExpenseAgentService::class.java)
                    .setAction(ACTION_RUN)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    ctx.startForegroundService(intent)
                } else {
                    ctx.startService(intent)
                }
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val appCtx = applicationContext
        try {
            val notif: Notification = NovaNotify.build(
                appCtx,
                "Expense Update ban raha hai…",
                "Aaj ka kharcha aur monthly budget summary ikattha ho raha hai",
                true
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(ONGOING_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(ONGOING_ID, notif)
            }
        } catch (_: Throwable) {
            try {
                startForeground(
                    ONGOING_ID,
                    NovaNotify.build(appCtx, "Expense Update ban raha hai…", "Thoda ruko", true)
                )
            } catch (_: Throwable) {
            }
        }
        executor.execute {
            try {
                ExpenseAgent.deliver(appCtx)
            } catch (t: Throwable) {
                try {
                    NovaNotify.notify(
                        appCtx,
                        ExpenseAgent.NOTIF_ID,
                        "Expense Update",
                        "Summary banane me problem aayi: ${t.message ?: t.javaClass.simpleName}",
                        false
                    )
                } catch (_: Throwable) {
                }
            }
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Throwable) {
            }
            stopSelf(startId)
        }
        return START_NOT_STICKY
    }
}
