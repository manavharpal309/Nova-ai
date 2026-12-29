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
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

object WeeklyReview {

    const val NOTIF_ID = 4320

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun pretty(ts: Long): String =
        SimpleDateFormat("EEE dd MMM, h:mm a", Locale.US).format(Date(ts))

    private fun shortDate(ts: Long): String =
        SimpleDateFormat("d MMM", Locale.US).format(Date(ts))

    private fun items(ctx: Context): List<JSONObject> =
        AgentStore.schedules(ctx).filter { it.optString("kind") == "weekly_review" }

    fun configuredTime(ctx: Context): String =
        WeeklyReviewCore.normalizeTime(
            Prefs.get(ctx).getString(Prefs.KEY_WEEKLY_TIME, "20:00") ?: "20:00"
        ) ?: "20:00"

    fun configuredDay(ctx: Context): String =
        WeeklyReviewCore.normalizeWeekday(
            Prefs.get(ctx).getString(Prefs.KEY_WEEKLY_DAY, "sun") ?: "sun"
        ) ?: "sun"

    fun isEnabled(ctx: Context): Boolean =
        items(ctx).any { it.optBoolean("enabled", true) }

    fun enable(ctx: Context, time: String, dayRaw: String): JSONObject {
        val t = WeeklyReviewCore.normalizeTime(time)
            ?: return fail("time HH:MM (24-hour, e.g. 20:00) chahiye.")
        val cleaned = dayRaw.substringAfter(":", dayRaw)
        val day = WeeklyReviewCore.normalizeWeekday(cleaned)
            ?: return fail("Day sun, mon, tue, wed, thu, fri ya sat hona chahiye.")
        Prefs.get(ctx).edit()
            .putString(Prefs.KEY_WEEKLY_TIME, t)
            .putString(Prefs.KEY_WEEKLY_DAY, day)
            .apply()
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "weekly_review" }
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "weekly_review" }
        val now = System.currentTimeMillis()
        val nextAt = WeeklyReviewCore.nextWeeklyMillis(t, day, now)
        val item = JSONObject()
            .put("id", "w" + UUID.randomUUID().toString().take(4))
            .put("kind", "weekly_review")
            .put("time", t)
            .put("day", day)
            .put("repeat", "weekly:$day")
            .put("goal", "Weekly Review")
            .put("enabled", true)
            .put("createdAt", now)
            .put("nextAt", nextAt)
            .put("lastRun", 0)
        list.add(item)
        AgentStore.saveSchedules(ctx, list)
        Proactive.scheduleAlarm(ctx, item)
        return ok(
            "Weekly Review ON: har ${WeeklyReviewCore.weekdayLabel(day)} $t.\n" +
                "Next review: ${pretty(nextAt)}. Background me chalega aur notification me milega."
        )
    }

    fun disable(ctx: Context): JSONObject {
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "weekly_review" }
        if (old.isEmpty()) return ok("Weekly Review pehle se OFF hai.")
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "weekly_review" }
        AgentStore.saveSchedules(ctx, list)
        return ok("Weekly Review OFF ho gaya.")
    }

    fun status(ctx: Context): JSONObject {
        val all = items(ctx)
        val item = all.firstOrNull { it.optBoolean("enabled", true) } ?: all.firstOrNull()
        val day = configuredDay(ctx)
        val t = configuredTime(ctx)
        if (item == null || !item.optBoolean("enabled", true)) {
            return ok(
                "Weekly Review OFF hai. On karne ke liye bolo: 'weekly review on karo Sunday 8 baje' " +
                    "ya Nova Settings > Advanced > Weekly Review Agent se set karo. " +
                    "(saved ${WeeklyReviewCore.weekdayLabel(day)} $t)"
            )
        }
        val nextAt = item.optLong("nextAt", 0)
        return ok(
            "Weekly Review ON · har ${WeeklyReviewCore.weekdayLabel(item.optString("day", day))} " +
                "${item.optString("time", t)}" +
                (if (nextAt > 0) "\nNext: ${pretty(nextAt)}" else "")
        )
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase().ifEmpty { "status" }
        return when (action) {
            "status", "show" -> status(ctx)
            "on", "enable", "add", "set" -> {
                val time = args.optString("time").trim().ifEmpty { configuredTime(ctx) }
                val day = args.optString("day").trim()
                    .ifEmpty { args.optString("repeat").trim() }
                    .ifEmpty { configuredDay(ctx) }
                enable(ctx, time, day)
            }
            "off", "disable", "stop", "remove" -> disable(ctx)
            "test", "now", "run" -> {
                if (WeeklyReviewService.start(ctx)) {
                    ok("Weekly Review bana raha hoon — notification check karo.")
                } else {
                    fail("Weekly Review service start nahi hui. Ek baar app kholkar dobara try karo.")
                }
            }
            else -> fail("Unknown weekly_review action: $action. Use status, on, off or test.")
        }
    }

    private fun parseExpenses(ctx: Context): List<WeeklyReviewCore.Expense> {
        val out = mutableListOf<WeeklyReviewCore.Expense>()
        try {
            val arr = JSONArray(Prefs.expenseData(ctx))
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    WeeklyReviewCore.Expense(
                        amount = o.optDouble("amount", 0.0),
                        type = o.optString("type", "debit"),
                        category = o.optString("category", "Other"),
                        at = o.optLong("at", 0L)
                    )
                )
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun money(value: Double): String =
        "Rs " + String.format(Locale.US, "%,.2f", value)

    fun compose(ctx: Context): String {
        val now = System.currentTimeMillis()
        val window = WeeklyReviewCore.weekWindow(now, 7)
        val sections = mutableListOf<String>()

        var expenseTotal = 0.0
        var topCategory = ""
        try {
            val summary = WeeklyReviewCore.summarizeExpenses(parseExpenses(ctx), window.start, window.end)
            expenseTotal = summary.total
            topCategory = summary.topCategory
            if (summary.count > 0) {
                val sb = StringBuilder("EXPENSES (7 din)\n")
                sb.append(money(summary.total)).append(" · ").append(summary.count).append(" transaction(s)")
                if (summary.byCategory.isNotEmpty()) {
                    sb.append("\nTop: ")
                    sb.append(
                        summary.byCategory.take(3).joinToString(" · ") { (cat, amt) ->
                            cat + " " + money(amt)
                        }
                    )
                }
                sections.add(sb.toString())
            } else {
                sections.add("EXPENSES (7 din)\nKoi transaction record nahi hua.")
            }
        } catch (_: Throwable) {
        }

        var habitPct = 0
        try {
            val data = HabitStore.load(ctx)
            if (data.habits.isNotEmpty()) {
                val today = LocalDate.now()
                var done = 0
                var waterSum = 0
                var waterDays = 0
                for (offset in 0L..6L) {
                    val date = today.minusDays(offset).toString()
                    val logged = data.logs[date] ?: emptySet()
                    done += data.habits.count { logged.contains(it.id) }
                    val w = data.water[date] ?: 0
                    if (w > 0) {
                        waterSum += w
                        waterDays++
                    }
                }
                val total = data.habits.size * 7
                habitPct = WeeklyReviewCore.habitPercent(done, total)
                val sb = StringBuilder("HABITS\n")
                sb.append(done).append('/').append(total).append(" complete (")
                    .append(habitPct).append("%)")
                if (waterDays > 0) {
                    sb.append(" · Paani avg ").append(waterSum / waterDays).append(" ml/din")
                }
                sections.add(sb.toString())
            }
        } catch (_: Throwable) {
        }

        var remindersPending = 0
        try {
            val weekEnd = now + 7L * 86_400_000L
            val upcoming = ReminderStore.all(ctx).filter { it.triggerAt in now..weekEnd }
            remindersPending = upcoming.size
            if (upcoming.isNotEmpty()) {
                val sb = StringBuilder("REMINDERS (agle 7 din)\n")
                sb.append(upcoming.size).append(" scheduled")
                for (r in upcoming.take(3)) {
                    sb.append("\n• ").append(pretty(r.triggerAt)).append(" — ")
                        .append(r.message.replace('\n', ' ').take(100))
                }
                sections.add(sb.toString())
            }
        } catch (_: Throwable) {
        }

        try {
            val res = CalendarTool.run(
                ctx,
                JSONObject().put("action", "upcoming").put("days", 7).put("limit", 6)
            )
            if (res.optBoolean("ok") && res.optString("result").isNotBlank()) {
                sections.add("CALENDAR (agle 7 din)\n" + res.optString("result").trim().take(600))
            }
        } catch (_: Throwable) {
        }

        try {
            if (ScreenTimeTool.hasAccess(ctx)) {
                val st = ScreenTimeTool.run(ctx, JSONObject().put("period", "week").put("limit", 3))
                if (st.optBoolean("ok") && st.optString("result").isNotBlank()) {
                    sections.add("SCREEN TIME (7 din)\n" + st.optString("result").trim().take(300))
                }
            }
        } catch (_: Throwable) {
        }

        var subscriptionsDue = 0
        try {
            val subs = SubscriptionStore.load(ctx)
            if (subs.isNotEmpty()) {
                var monthly = 0.0
                val dueSoon = mutableListOf<String>()
                for (item in subs) {
                    val amount = item.optDouble("amount", 0.0)
                    val cycle = item.optString("cycle", "monthly")
                    monthly += SubscriptionCore.monthlyEquivalent(amount, cycle)
                    val due = item.optLong("next_due", 0L)
                    if (due > 0L) {
                        val days = SubscriptionCore.daysUntil(due, now)
                        if (days in 0..7) {
                            dueSoon.add(
                                item.optString("name", "Subscription") +
                                    " (" + SubscriptionCore.dueLabel(days) + ")"
                            )
                        }
                    }
                }
                subscriptionsDue = dueSoon.size
                val sb = StringBuilder("SUBSCRIPTIONS\n")
                sb.append(subs.size).append(" active · ~").append(money(monthly)).append("/month")
                if (dueSoon.isNotEmpty()) {
                    sb.append("\nAgle 7 din due: ").append(dueSoon.take(4).joinToString(", "))
                }
                sections.add(sb.toString())
            }
        } catch (_: Throwable) {
        }

        var agentDone = 0
        var agentFailed = 0
        try {
            val memories = AgentStore.memories(ctx).filter {
                val t = it.optLong("time", 0L)
                t in window.start..window.end
            }
            agentDone = memories.count { it.optBoolean("ok", false) }
            agentFailed = memories.count { !it.optBoolean("ok", false) }
            if (memories.isNotEmpty()) {
                sections.add(
                    "AGENT TASKS (7 din)\n$agentDone complete · $agentFailed failed"
                )
            }
        } catch (_: Throwable) {
        }

        var storageLow = false
        var batteryLow = false
        try {
            val snap = DeviceHealth.snapshot(ctx)
            storageLow = DeviceHealthCore.storageLow(snap.storageFreeBytes, snap.storageTotalBytes)
            batteryLow = DeviceHealthCore.batteryLow(snap.batteryPct, snap.charging)
            val sb = StringBuilder("DEVICE\n")
            sb.append("Health ").append(DeviceHealthCore.score(snap)).append("/100 (")
                .append(DeviceHealthCore.verdict(DeviceHealthCore.score(snap))).append(") · Battery ")
                .append(snap.batteryPct).append('%')
                .append(if (snap.charging) " charging" else "")
                .append(" · Storage ").append(DeviceHealthCore.formatBytes(snap.storageFreeBytes))
                .append(" free")
            sections.add(sb.toString())
        } catch (_: Throwable) {
        }

        val tips = WeeklyReviewCore.suggestions(
            expenseTotal = expenseTotal,
            topCategory = topCategory,
            habitPct = habitPct,
            remindersPending = remindersPending,
            subscriptionsDue = subscriptionsDue,
            agentDone = agentDone,
            agentFailed = agentFailed,
            storageLow = storageLow,
            batteryLow = batteryLow
        )
        sections.add("AGLE HAFTE KE LIYE\n" + tips.joinToString("\n") { "• $it" })

        val range = shortDate(window.start) + " se " + shortDate(now)
        return ("Weekly Review — $range (7 din)\n\n" + sections.joinToString("\n\n")).trim()
    }

    fun deliver(ctx: Context): String {
        val text = compose(ctx)
        NovaNotify.notify(ctx, NOTIF_ID, "Weekly Review", text.take(1800), false)
        try {
            HistoryStore.add(ctx, "Nova", "Weekly Review:\n" + text.take(1700))
        } catch (_: Throwable) {
        }
        return text
    }
}

class WeeklyReviewService : Service() {

    companion object {
        private const val ACTION_RUN = "com.nova.live.action.WEEKLY_REVIEW_RUN"
        private const val ONGOING_ID = 4321
        private val executor = Executors.newSingleThreadExecutor()

        fun start(ctx: Context): Boolean {
            return try {
                val intent = Intent(ctx, WeeklyReviewService::class.java)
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
                "Weekly Review ban raha hai…",
                "Hafte ka summary aur agle hafte ka plan ikattha ho raha hai",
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
                    NovaNotify.build(appCtx, "Weekly Review ban raha hai…", "Thoda ruko", true)
                )
            } catch (_: Throwable) {
            }
        }
        executor.execute {
            try {
                WeeklyReview.deliver(appCtx)
            } catch (t: Throwable) {
                try {
                    NovaNotify.notify(
                        appCtx,
                        WeeklyReview.NOTIF_ID,
                        "Weekly Review",
                        "Review banane me problem aayi: ${t.message ?: t.javaClass.simpleName}",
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
