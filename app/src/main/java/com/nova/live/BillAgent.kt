package com.nova.live

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

object BillAgent {

    const val NOTIF_ID = 4340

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

    private fun items(ctx: Context): List<JSONObject> =
        AgentStore.schedules(ctx).filter { it.optString("kind") == "bill_agent" }

    fun configuredTime(ctx: Context): String =
        normalizeTime(Prefs.get(ctx).getString(Prefs.KEY_BILL_AGENT_TIME, "09:00") ?: "09:00")
            ?: "09:00"

    fun weekdaysOnly(ctx: Context): Boolean =
        Prefs.get(ctx).getBoolean(Prefs.KEY_BILL_AGENT_WEEKDAYS, false)

    fun configuredDays(ctx: Context): Int =
        Prefs.get(ctx).getInt(Prefs.KEY_BILL_AGENT_DAYS, 7).coerceIn(1, 30)

    fun isEnabled(ctx: Context): Boolean =
        items(ctx).any { it.optBoolean("enabled", true) }

    fun enable(ctx: Context, time: String, weekdays: Boolean, days: Int): JSONObject {
        val t = normalizeTime(time) ?: return fail("time HH:MM (24-hour, e.g. 09:00) chahiye.")
        val window = days.coerceIn(1, 30)
        Prefs.get(ctx).edit()
            .putString(Prefs.KEY_BILL_AGENT_TIME, t)
            .putBoolean(Prefs.KEY_BILL_AGENT_WEEKDAYS, weekdays)
            .putInt(Prefs.KEY_BILL_AGENT_DAYS, window)
            .apply()
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "bill_agent" }
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "bill_agent" }
        val repeat = if (weekdays) "weekdays" else "daily"
        val now = System.currentTimeMillis()
        val nextAt = Proactive.nextTriggerMillis(t, repeat, now)
        val item = JSONObject()
            .put("id", "b" + UUID.randomUUID().toString().take(4))
            .put("kind", "bill_agent")
            .put("time", t)
            .put("repeat", repeat)
            .put("days", window)
            .put("goal", "Bill & Subscription Update")
            .put("enabled", true)
            .put("createdAt", now)
            .put("nextAt", nextAt)
            .put("lastRun", 0)
        list.add(item)
        AgentStore.saveSchedules(ctx, list)
        Proactive.scheduleAlarm(ctx, item)
        return ok(
            "Bill & Subscription Agent ON: ${if (weekdays) "Mon-Fri" else "roz"} $t, $window din pehle tak ke due bills.\n" +
                "Next update: ${pretty(nextAt)}. Background me chalega aur notification me milega."
        )
    }

    fun disable(ctx: Context): JSONObject {
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "bill_agent" }
        if (old.isEmpty()) return ok("Bill & Subscription Agent pehle se OFF hai.")
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "bill_agent" }
        AgentStore.saveSchedules(ctx, list)
        return ok("Bill & Subscription Agent OFF ho gaya.")
    }

    fun status(ctx: Context): JSONObject {
        val all = items(ctx)
        val item = all.firstOrNull { it.optBoolean("enabled", true) } ?: all.firstOrNull()
        val t = configuredTime(ctx)
        val days = configuredDays(ctx)
        if (item == null || !item.optBoolean("enabled", true)) {
            return ok(
                "Bill & Subscription Agent OFF hai. On karne ke liye bolo: 'bill agent on karo subah 9 baje' " +
                    "ya Nova Settings > Advanced > Bill & Subscription Agent se set karo. (saved $t, $days din)")
        }
        val nextAt = item.optLong("nextAt", 0)
        return ok(
            "Bill & Subscription Agent ON · ${item.optString("repeat", "daily")} ${item.optString("time", t)}" +
                " · due window ${item.optInt("days", days)} din" +
                (if (nextAt > 0) "\nNext: ${pretty(nextAt)}" else "")
        )
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase().ifEmpty { "status" }
        return when (action) {
            "status", "show" -> status(ctx)
            "summary", "check", "report", "due", "now" -> ok(compose(ctx))
            "on", "enable", "add", "set" -> {
                val time = args.optString("time").trim().ifEmpty { configuredTime(ctx) }
                val repeatArg = args.optString("repeat").trim().lowercase()
                val weekdays = when (repeatArg) {
                    "weekdays", "weekday", "mon-fri" -> true
                    "daily", "everyday", "every day" -> false
                    else -> weekdaysOnly(ctx)
                }
                val rawDays = args.optString("days").trim()
                val days = rawDays.toIntOrNull() ?: configuredDays(ctx)
                enable(ctx, time, weekdays, days)
            }
            "off", "disable", "stop", "remove" -> disable(ctx)
            "test" -> {
                if (BillAgentService.start(ctx)) {
                    ok("Bill & Subscription Update bana raha hoon — notification check karo.")
                } else {
                    fail("Bill Agent service start nahi hui. Ek baar app kholkar dobara try karo.")
                }
            }
            else -> fail("Unknown bill_agent action: $action. Use status, on, off, test or summary.")
        }
    }

    fun compose(ctx: Context): String {
        val now = System.currentTimeMillis()
        val days = configuredDays(ctx)
        val subs = SubscriptionStore.load(ctx)
        val bills = subs.map {
            BillAgentCore.Bill(
                name = it.optString("name", "Subscription"),
                amount = it.optDouble("amount", 0.0),
                cycle = it.optString("cycle", "monthly"),
                dueAt = it.optLong("next_due", 0L)
            )
        }
        val summary = BillAgentCore.summarize(bills, now, days)

        val sb = StringBuilder("BILL & SUBSCRIPTION UPDATE — ")
            .append(SimpleDateFormat("EEE, d MMM", Locale.US).format(Date(now)))

        if (summary.overdue.isNotEmpty()) {
            sb.append("\n\nOVERDUE\n")
            for (b in summary.overdue.take(6)) {
                sb.append("• ").append(b.name).append(" — ")
                    .append(ExpenseAgentCore.money(b.amount)).append(" · ")
                    .append(SubscriptionCore.dueLabel(b.daysUntil)).append('\n')
            }
        }
        if (summary.dueSoon.isNotEmpty()) {
            sb.append("\n\nDUE IN NEXT ").append(days).append(" DAYS\n")
            for (b in summary.dueSoon.take(8)) {
                sb.append("• ").append(b.name).append(" — ")
                    .append(ExpenseAgentCore.money(b.amount)).append(" · ")
                    .append(SubscriptionCore.dueLabel(b.daysUntil))
                    .append(" (").append(SubscriptionCore.formatDate(b.dueAt)).append(")\n")
            }
        }
        if (summary.overdue.isEmpty() && summary.dueSoon.isEmpty()) {
            sb.append("\n\nDUE IN NEXT ").append(days).append(" DAYS\nKoi bill due nahi hai.\n")
        }
        if (summary.overdue.isNotEmpty() || summary.dueSoon.isNotEmpty()) {
            sb.append("\nTOTAL DUE\n").append(ExpenseAgentCore.money(summary.totalDue)).append('\n')
        }
        if (summary.activeCount > 0) {
            sb.append("\nSUBSCRIPTIONS\n").append(summary.activeCount).append(" active · ~")
                .append(ExpenseAgentCore.money(summary.monthlyTotal)).append("/month\n")
        }

        val tips = BillAgentCore.suggestions(summary, days)
        sb.append("\nSUGGESTIONS\n")
        for (tip in tips) sb.append("• ").append(tip).append('\n')
        return sb.toString().trim()
    }

    fun deliver(ctx: Context): String {
        val text = compose(ctx)
        NovaNotify.notify(ctx, NOTIF_ID, "Bill & Subscription Update", text.take(1800), false)
        try {
            HistoryStore.add(ctx, "Nova", "Bill & Subscription Update:\n" + text.take(1700))
        } catch (_: Throwable) {
        }
        return text
    }
}

class BillAgentService : Service() {

    companion object {
        private const val ACTION_RUN = "com.nova.live.action.BILL_AGENT_RUN"
        private const val ONGOING_ID = 4341
        private val executor = Executors.newSingleThreadExecutor()

        fun start(ctx: Context): Boolean {
            return try {
                val intent = Intent(ctx, BillAgentService::class.java)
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
                "Bill & Subscription Update ban raha hai…",
                "Due aur overdue bills check ho rahe hain",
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
                    NovaNotify.build(appCtx, "Bill & Subscription Update ban raha hai…", "Thoda ruko", true)
                )
            } catch (_: Throwable) {
            }
        }
        executor.execute {
            try {
                BillAgent.deliver(appCtx)
            } catch (t: Throwable) {
                try {
                    NovaNotify.notify(
                        appCtx,
                        BillAgent.NOTIF_ID,
                        "Bill & Subscription Update",
                        "Update banane me problem aayi: ${t.message ?: t.javaClass.simpleName}",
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
