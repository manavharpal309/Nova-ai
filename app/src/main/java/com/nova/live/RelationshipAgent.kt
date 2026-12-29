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
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

object RelationshipAgent {

    const val NOTIF_ID = 4360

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
        AgentStore.schedules(ctx).filter { it.optString("kind") == "relationship_agent" }

    fun configuredTime(ctx: Context): String =
        normalizeTime(Prefs.get(ctx).getString(Prefs.KEY_RELATIONSHIP_AGENT_TIME, "10:00") ?: "10:00")
            ?: "10:00"

    fun weekdaysOnly(ctx: Context): Boolean =
        Prefs.get(ctx).getBoolean(Prefs.KEY_RELATIONSHIP_AGENT_WEEKDAYS, false)

    fun configuredDays(ctx: Context): Int =
        Prefs.get(ctx).getInt(Prefs.KEY_RELATIONSHIP_AGENT_DAYS, 7).coerceIn(1, 60)

    fun configuredStaleDays(ctx: Context): Int =
        Prefs.get(ctx).getInt(Prefs.KEY_RELATIONSHIP_AGENT_STALE_DAYS, 30).coerceIn(1, 365)

    fun isEnabled(ctx: Context): Boolean =
        items(ctx).any { it.optBoolean("enabled", true) }

    fun enable(ctx: Context, time: String, weekdays: Boolean, days: Int, staleDays: Int): JSONObject {
        val t = normalizeTime(time) ?: return fail("time HH:MM (24-hour, e.g. 10:00) chahiye.")
        val window = days.coerceIn(1, 60)
        val stale = staleDays.coerceIn(1, 365)
        Prefs.get(ctx).edit()
            .putString(Prefs.KEY_RELATIONSHIP_AGENT_TIME, t)
            .putBoolean(Prefs.KEY_RELATIONSHIP_AGENT_WEEKDAYS, weekdays)
            .putInt(Prefs.KEY_RELATIONSHIP_AGENT_DAYS, window)
            .putInt(Prefs.KEY_RELATIONSHIP_AGENT_STALE_DAYS, stale)
            .apply()
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "relationship_agent" }
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "relationship_agent" }
        val repeat = if (weekdays) "weekdays" else "daily"
        val now = System.currentTimeMillis()
        val nextAt = Proactive.nextTriggerMillis(t, repeat, now)
        val item = JSONObject()
            .put("id", "rel" + UUID.randomUUID().toString().take(4))
            .put("kind", "relationship_agent")
            .put("time", t)
            .put("repeat", repeat)
            .put("days", window)
            .put("stale_days", stale)
            .put("goal", "Relationship Follow-up")
            .put("enabled", true)
            .put("createdAt", now)
            .put("nextAt", nextAt)
            .put("lastRun", 0)
        list.add(item)
        AgentStore.saveSchedules(ctx, list)
        Proactive.scheduleAlarm(ctx, item)
        return ok(
            "Relationship Follow-up Agent ON: ${if (weekdays) "Mon-Fri" else "roz"} $t, " +
                "$window din tak ke due + $stale+ din se quiet log.\n" +
                "Next update: ${pretty(nextAt)}. Background me chalega aur notification me milega."
        )
    }

    fun disable(ctx: Context): JSONObject {
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "relationship_agent" }
        if (old.isEmpty()) return ok("Relationship Follow-up Agent pehle se OFF hai.")
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "relationship_agent" }
        AgentStore.saveSchedules(ctx, list)
        return ok("Relationship Follow-up Agent OFF ho gaya.")
    }

    fun status(ctx: Context): JSONObject {
        val all = items(ctx)
        val item = all.firstOrNull { it.optBoolean("enabled", true) } ?: all.firstOrNull()
        val t = configuredTime(ctx)
        val days = configuredDays(ctx)
        val stale = configuredStaleDays(ctx)
        if (item == null || !item.optBoolean("enabled", true)) {
            return ok(
                "Relationship Follow-up Agent OFF hai. On karne ke liye bolo: 'relationship agent on karo subah 10 baje' " +
                    "ya Nova Settings > Advanced > Relationship Follow-up Agent se set karo. " +
                    "(saved $t, $days din, stale $stale din)"
            )
        }
        val nextAt = item.optLong("nextAt", 0)
        return ok(
            "Relationship Follow-up Agent ON · ${item.optString("repeat", "daily")} ${item.optString("time", t)}" +
                " · due window ${item.optInt("days", days)} din" +
                " · stale ${item.optInt("stale_days", stale)} din" +
                (if (nextAt > 0) "\nNext: ${pretty(nextAt)}" else "")
        )
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase().ifEmpty { "status" }
        return when (action) {
            "status", "show" -> status(ctx)
            "summary", "due", "check", "report", "now" -> ok(compose(ctx))
            "on", "enable", "add", "set" -> {
                val time = args.optString("time").trim().ifEmpty { configuredTime(ctx) }
                val repeatArg = args.optString("repeat").trim().lowercase()
                val weekdays = when (repeatArg) {
                    "weekdays", "weekday", "mon-fri" -> true
                    "daily", "everyday", "every day" -> false
                    else -> weekdaysOnly(ctx)
                }
                val days = if (args.has("days")) args.optInt("days", configuredDays(ctx)) else configuredDays(ctx)
                val stale = if (args.has("stale_days") || args.has("stale")) {
                    args.optInt("stale_days", args.optInt("stale", configuredStaleDays(ctx)))
                } else {
                    configuredStaleDays(ctx)
                }
                enable(ctx, time, weekdays, days, stale)
            }
            "off", "disable", "stop", "remove" -> disable(ctx)
            "test" -> {
                if (RelationshipAgentService.start(ctx)) {
                    ok("Relationship Follow-up bana raha hoon — notification check karo.")
                } else {
                    fail("Relationship Agent service start nahi hui. Ek baar app kholkar dobara try karo.")
                }
            }
            else -> fail("Unknown relationship_agent action: $action. Use status, on, off, test or summary.")
        }
    }

    fun compose(ctx: Context): String {
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        val days = configuredDays(ctx)
        val staleDays = configuredStaleDays(ctx)
        val people = try {
            RelationshipTool.all(ctx)
        } catch (_: Throwable) {
            emptyList()
        }
        val sb = StringBuilder("RELATIONSHIP FOLLOW-UP — ")
            .append(SimpleDateFormat("EEE, d MMM", Locale.US).format(Date(now)))
            .append("\n\n")

        if (people.isEmpty()) {
            sb.append("CRM me abhi koi person add nahi hai.\n")
            sb.append("Bolo: 'relationship action=add name=Rahul relation=Dost birthday=15 Aug' — " +
                "phir follow-up agent birthdays, promises aur baat-cheet ke reminders dega.")
            return sb.toString()
        }

        val due = RelationshipCore.dueItems(people, days, today)
        val overdueCount = due.count { it.daysAway < 0 }
        val promiseStats = RelationshipAgentCore.promiseStats(people, today)
        sb.append("DUE & UPCOMING (agle $days din)\n")
        if (due.isEmpty()) {
            sb.append("Koi follow-up ya promise due nahi hai.\n")
        } else {
            for (item in due.take(8)) {
                val label = if (item.kind == "promise") "Promise" else "Follow-up"
                sb.append("• ").append(item.personName).append(" — ").append(label).append(": ")
                    .append(item.text.take(90)).append(" · ")
                    .append(RelationshipAgentCore.dueLabel(item.daysAway)).append(" (")
                    .append(RelationshipCore.formatDate(item.dueDate)).append(")\n")
            }
            if (due.size > 8) sb.append("... aur ").append(due.size - 8).append(" due items\n")
        }
        if (promiseStats.open > 0) {
            sb.append("Open promises: ").append(promiseStats.open)
            if (promiseStats.overdue > 0) sb.append(" · ").append(promiseStats.overdue).append(" overdue")
            sb.append('\n')
        }

        val birthdays = RelationshipCore.upcomingBirthdays(people, 30, today)
        sb.append("\nBIRTHDAYS (agle 30 din)\n")
        if (birthdays.isEmpty()) {
            sb.append("Koi birthday aane wala nahi hai.\n")
        } else {
            for (b in birthdays.take(6)) {
                sb.append("• ").append(b.text).append(" — ")
                    .append(RelationshipAgentCore.dueLabel(b.daysAway)).append(" (")
                    .append(RelationshipCore.formatDate(b.dueDate)).append(")\n")
            }
            if (birthdays.size > 6) sb.append("... aur ").append(birthdays.size - 6).append(" birthdays\n")
        }

        val stale = RelationshipAgentCore.staleContacts(people, staleDays, now)
        sb.append("\nBAAT NAHI KI ($staleDays+ din)\n")
        if (stale.isEmpty()) {
            sb.append("Sab logon se recent contact hai.\n")
        } else {
            for (s in stale.take(6)) {
                sb.append("• ").append(s.name)
                if (s.relation.isNotBlank()) sb.append(" (").append(s.relation).append(')')
                sb.append(" — ").append(s.daysSince).append(" din se ")
                sb.append(if (s.neverContacted) "contact record nahi" else "baat nahi hui")
                sb.append('\n')
            }
            if (stale.size > 6) sb.append("... aur ").append(stale.size - 6).append(" log\n")
        }

        val gifts = RelationshipAgentCore.birthdayGiftIdeas(people, 30, today)
        sb.append("\nGIFT IDEAS (birthday ke liye)\n")
        if (gifts.isEmpty()) {
            sb.append("Koi saved gift idea nahi (relationship action=gift_add person=<naam> idea=<gift> se add karo).\n")
        } else {
            for (g in gifts.take(4)) {
                sb.append("• ").append(g.personName).append(" — ").append(g.idea)
                if (g.occasion.isNotBlank()) sb.append(" (").append(g.occasion).append(')')
                sb.append(" · birthday ").append(RelationshipAgentCore.dueLabel(g.daysToBirthday)).append('\n')
            }
        }

        val birthdaysToday = birthdays.count { it.daysAway == 0L }
        val birthdaysSoon = birthdays.count { it.daysAway in 1..7 }
        val tips = RelationshipAgentCore.suggestions(
            overdue = overdueCount,
            birthdaysToday = birthdaysToday,
            birthdaysSoon = birthdaysSoon,
            stale = stale.size,
            staleDays = staleDays,
            openPromises = promiseStats.open,
            giftIdeas = gifts.size
        )
        sb.append("\nSUGGESTIONS\n")
        for (tip in tips) sb.append("• ").append(tip).append('\n')
        return sb.toString().trim()
    }

    fun deliver(ctx: Context): String {
        val text = compose(ctx)
        NovaNotify.notify(ctx, NOTIF_ID, "Relationship Follow-up", text.take(1800), false)
        try {
            HistoryStore.add(ctx, "Nova", "Relationship Follow-up:\n" + text.take(1700))
        } catch (_: Throwable) {
        }
        return text
    }
}

class RelationshipAgentService : Service() {

    companion object {
        private const val ACTION_RUN = "com.nova.live.action.RELATIONSHIP_AGENT_RUN"
        private const val ONGOING_ID = 4361
        private val executor = Executors.newSingleThreadExecutor()

        fun start(ctx: Context): Boolean {
            return try {
                val intent = Intent(ctx, RelationshipAgentService::class.java)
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
                "Relationship Follow-up ban raha hai…",
                "Follow-ups, birthdays aur baat-cheet ke reminders ikattha ho rahe hain",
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
                    NovaNotify.build(appCtx, "Relationship Follow-up ban raha hai…", "Thoda ruko", true)
                )
            } catch (_: Throwable) {
            }
        }
        executor.execute {
            try {
                RelationshipAgent.deliver(appCtx)
            } catch (t: Throwable) {
                try {
                    NovaNotify.notify(
                        appCtx,
                        RelationshipAgent.NOTIF_ID,
                        "Relationship Follow-up",
                        "Reminder banane me problem aayi: ${t.message ?: t.javaClass.simpleName}",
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
