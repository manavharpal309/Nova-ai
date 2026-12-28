package com.nova.live

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

object Briefing {

    const val NOTIF_ID = 4302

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

    private fun clock(ts: Long): String =
        SimpleDateFormat("h:mm a", Locale.US).format(Date(ts))

    private fun day(ts: Long): String =
        SimpleDateFormat("EEE dd MMM, h:mm a", Locale.US).format(Date(ts))

    fun configuredTime(ctx: Context): String =
        Prefs.get(ctx).getString(Prefs.KEY_BRIEFING_TIME, "07:00")?.takeIf { normalizeTime(it) != null } ?: "07:00"

    fun configuredCity(ctx: Context): String =
        Prefs.get(ctx).getString(Prefs.KEY_BRIEFING_CITY, "") ?: ""

    fun weekdaysOnly(ctx: Context): Boolean =
        Prefs.get(ctx).getBoolean(Prefs.KEY_BRIEFING_WEEKDAYS, false)

    fun includeNews(ctx: Context): Boolean =
        Prefs.get(ctx).getBoolean(Prefs.KEY_BRIEFING_NEWS, true)

    private fun briefingItems(ctx: Context): List<JSONObject> =
        AgentStore.schedules(ctx).filter { it.optString("kind") == "briefing" }

    fun isEnabled(ctx: Context): Boolean =
        briefingItems(ctx).any { it.optBoolean("enabled", true) }

    fun enable(
        ctx: Context,
        time: String,
        weekdays: Boolean,
        city: String,
        news: Boolean
    ): JSONObject {
        val t = normalizeTime(time) ?: return fail("time HH:MM (24-hour, e.g. 07:00) chahiye.")
        Prefs.get(ctx).edit()
            .putString(Prefs.KEY_BRIEFING_TIME, t)
            .putString(Prefs.KEY_BRIEFING_CITY, city.trim())
            .putBoolean(Prefs.KEY_BRIEFING_WEEKDAYS, weekdays)
            .putBoolean(Prefs.KEY_BRIEFING_NEWS, news)
            .apply()
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "briefing" }
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "briefing" }
        val repeat = if (weekdays) "weekdays" else "daily"
        val now = System.currentTimeMillis()
        val nextAt = Proactive.nextTriggerMillis(t, repeat, now)
        val item = JSONObject()
            .put("id", "b" + UUID.randomUUID().toString().take(4))
            .put("kind", "briefing")
            .put("time", t)
            .put("repeat", repeat)
            .put("goal", "Morning Briefing")
            .put("enabled", true)
            .put("createdAt", now)
            .put("nextAt", nextAt)
            .put("lastRun", 0)
        list.add(item)
        AgentStore.saveSchedules(ctx, list)
        Proactive.scheduleAlarm(ctx, item)
        return ok(
            "Morning Briefing ON: ${if (weekdays) "Mon-Fri" else "roz"} $t · city=${city.trim().ifEmpty { "auto" }} · news=${if (news) "on" else "off"}.\n" +
                "Next briefing: ${day(nextAt)}. Background me chalega aur notification me milega."
        )
    }

    fun disable(ctx: Context): JSONObject {
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "briefing" }
        if (old.isEmpty()) return ok("Morning Briefing pehle se OFF hai.")
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "briefing" }
        AgentStore.saveSchedules(ctx, list)
        return ok("Morning Briefing OFF ho gaya.")
    }

    fun status(ctx: Context): JSONObject {
        val items = briefingItems(ctx)
        val item = items.firstOrNull { it.optBoolean("enabled", true) } ?: items.firstOrNull()
        val t = configuredTime(ctx)
        val city = configuredCity(ctx).ifEmpty { "auto" }
        val news = if (includeNews(ctx)) "on" else "off"
        if (item == null || !item.optBoolean("enabled", true)) {
            return ok(
                "Morning Briefing OFF hai. On karne ke liye bolo: 'morning briefing on karo 7 baje' " +
                    "ya Nova Settings > Advanced > Morning Briefing Agent se set karo. (saved time $t, city $city, news $news)"
            )
        }
        val nextAt = item.optLong("nextAt", 0)
        return ok(
            "Morning Briefing ON · ${item.optString("repeat", "daily")} ${item.optString("time", t)} · city=$city · news=$news" +
                (if (nextAt > 0) "\nNext: ${day(nextAt)}" else "")
        )
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase().ifEmpty { "status" }
        return when (action) {
            "status", "show" -> status(ctx)
            "on", "enable", "add", "set" -> {
                val time = args.optString("time").trim().ifEmpty { configuredTime(ctx) }
                val repeatArg = args.optString("repeat").trim().lowercase()
                val weekdays = when (repeatArg) {
                    "weekdays", "weekday", "mon-fri" -> true
                    "daily", "everyday", "every day" -> false
                    else -> weekdaysOnly(ctx)
                }
                val city = if (args.has("city")) args.optString("city").trim() else configuredCity(ctx)
                val news = if (args.has("news")) args.optBoolean("news", true) else includeNews(ctx)
                enable(ctx, time, weekdays, city, news)
            }
            "off", "disable", "stop", "remove" -> disable(ctx)
            "test", "now", "run" -> {
                if (BriefingService.start(ctx, test = true)) {
                    ok("Morning Briefing bhej raha hoon — notification check karo.")
                } else {
                    fail("Briefing service start nahi hui. Ek baar app kholkar dobara try karo.")
                }
            }
            else -> fail("Unknown morning_briefing action: $action. Use status, on, off or test.")
        }
    }

    fun compose(ctx: Context, city: String, includeNews: Boolean): String {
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
        val sb = StringBuilder("$greet, Boss! Aaj $date, $time.")

        try {
            val weather = WeatherTool.current(city.trim())
            if (weather.optBoolean("ok")) {
                sb.append("\n\nWEATHER\n").append(weather.optString("result").trim())
            }
        } catch (_: Throwable) {
        }

        try {
            val result = CalendarTool.run(ctx, JSONObject().put("action", "today"))
            if (result.optBoolean("ok") && result.optString("result").isNotBlank()) {
                sb.append("\n\nCALENDAR\n").append(result.optString("result").trim())
            }
        } catch (_: Throwable) {
        }

        try {
            val start = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            val end = start + 86_400_000L
            val todayReminders = ReminderStore.all(ctx)
                .filter { it.triggerAt in start until end }
                .take(8)
            if (todayReminders.isNotEmpty()) {
                sb.append("\n\nREMINDERS\n")
                for (r in todayReminders) {
                    sb.append("• ").append(clock(r.triggerAt)).append(" — ")
                        .append(r.message.replace('\n', ' ').take(120)).append('\n')
                }
            }
        } catch (_: Throwable) {
        }

        try {
            val data = HabitStore.load(ctx)
            if (data.habits.isNotEmpty()) {
                val today = java.time.LocalDate.now().toString()
                val done = data.habits.count { data.logs[today]?.contains(it.id) == true }
                val water = data.water[today] ?: 0
                sb.append("\n\nHABITS\n").append("$done/${data.habits.size} complete")
                if (water > 0) sb.append(" · Paani $water ml")
                val pending = data.habits
                    .filter { data.logs[today]?.contains(it.id) != true }
                    .map { it.name }
                    .take(4)
                if (pending.isNotEmpty()) sb.append(" · Baaki: ").append(pending.joinToString(", ").take(140))
                sb.append('\n')
            }
        } catch (_: Throwable) {
        }

        try {
            val level = (ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager)
                ?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            if (level in 0..100) {
                sb.append("\nBATTERY\n").append(level).append('%').append('\n')
            }
        } catch (_: Throwable) {
        }

        if (includeNews) {
            try {
                val news = NovaExtras.news("", 5, "english")
                if (news.optBoolean("ok")) {
                    sb.append("\n\nNEWS\n").append(news.optString("result").trim())
                }
            } catch (_: Throwable) {
            }
        }
        return sb.toString().trim()
    }

    fun deliver(ctx: Context): String {
        val text = compose(ctx, configuredCity(ctx), includeNews(ctx))
        NovaNotify.notify(ctx, NOTIF_ID, "Morning Briefing", text.take(1800), false)
        try {
            HistoryStore.add(ctx, "Nova", "Morning Briefing:\n" + text.take(1700))
        } catch (_: Throwable) {
        }
        return text
    }
}

class BriefingService : Service() {

    companion object {
        private const val ACTION_RUN = "com.nova.live.action.BRIEFING_RUN"
        private const val EXTRA_TEST = "test"
        private const val ONGOING_ID = 4300
        private val executor = Executors.newSingleThreadExecutor()

        fun start(ctx: Context, test: Boolean = false): Boolean {
            return try {
                val intent = Intent(ctx, BriefingService::class.java)
                    .setAction(ACTION_RUN)
                    .putExtra(EXTRA_TEST, test)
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
                "Morning Briefing ban rahi hai…",
                "Mausam, calendar, reminders, habits aur news ikattha ho rahe hain",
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
                    NovaNotify.build(appCtx, "Morning Briefing ban rahi hai…", "Thoda ruko", true)
                )
            } catch (_: Throwable) {
            }
        }
        executor.execute {
            try {
                Briefing.deliver(appCtx)
            } catch (t: Throwable) {
                try {
                    NovaNotify.notify(
                        appCtx,
                        Briefing.NOTIF_ID,
                        "Morning Briefing",
                        "Briefing banane me problem aayi: ${t.message ?: t.javaClass.simpleName}",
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
