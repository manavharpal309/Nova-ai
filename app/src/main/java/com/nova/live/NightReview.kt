package com.nova.live

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

object NightReview {

    const val NOTIF_ID = 4305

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
        AgentStore.schedules(ctx).filter { it.optString("kind") == "night_review" }

    fun configuredTime(ctx: Context): String =
        Prefs.get(ctx).getString(Prefs.KEY_NIGHT_TIME, "22:00")
            ?.takeIf { normalizeTime(it) != null } ?: "22:00"

    fun weekdaysOnly(ctx: Context): Boolean =
        Prefs.get(ctx).getBoolean(Prefs.KEY_NIGHT_WEEKDAYS, false)

    fun isEnabled(ctx: Context): Boolean =
        items(ctx).any { it.optBoolean("enabled", true) }

    fun enable(ctx: Context, time: String, weekdays: Boolean): JSONObject {
        val t = normalizeTime(time) ?: return fail("time HH:MM (24-hour, e.g. 22:00) chahiye.")
        Prefs.get(ctx).edit()
            .putString(Prefs.KEY_NIGHT_TIME, t)
            .putBoolean(Prefs.KEY_NIGHT_WEEKDAYS, weekdays)
            .apply()
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "night_review" }
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "night_review" }
        val repeat = if (weekdays) "weekdays" else "daily"
        val now = System.currentTimeMillis()
        val nextAt = Proactive.nextTriggerMillis(t, repeat, now)
        val item = JSONObject()
            .put("id", "n" + UUID.randomUUID().toString().take(4))
            .put("kind", "night_review")
            .put("time", t)
            .put("repeat", repeat)
            .put("goal", "Night Review")
            .put("enabled", true)
            .put("createdAt", now)
            .put("nextAt", nextAt)
            .put("lastRun", 0)
        list.add(item)
        AgentStore.saveSchedules(ctx, list)
        Proactive.scheduleAlarm(ctx, item)
        return ok(
            "Night Review ON: ${if (weekdays) "Mon-Fri" else "roz"} $t.\n" +
                "Next review: ${pretty(nextAt)}. Background me chalega aur notification me milega."
        )
    }

    fun disable(ctx: Context): JSONObject {
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "night_review" }
        if (old.isEmpty()) return ok("Night Review pehle se OFF hai.")
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "night_review" }
        AgentStore.saveSchedules(ctx, list)
        return ok("Night Review OFF ho gaya.")
    }

    fun status(ctx: Context): JSONObject {
        val all = items(ctx)
        val item = all.firstOrNull { it.optBoolean("enabled", true) } ?: all.firstOrNull()
        val t = configuredTime(ctx)
        if (item == null || !item.optBoolean("enabled", true)) {
            return ok(
                "Night Review OFF hai. On karne ke liye bolo: 'night review on karo 10 baje' " +
                    "ya Nova Settings > Advanced > Night Review Agent se set karo. (saved time $t)"
            )
        }
        val nextAt = item.optLong("nextAt", 0)
        return ok(
            "Night Review ON · ${item.optString("repeat", "daily")} ${item.optString("time", t)}" +
                (if (nextAt > 0) "\nNext: ${pretty(nextAt)}" else "")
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
                enable(ctx, time, weekdays)
            }
            "off", "disable", "stop", "remove" -> disable(ctx)
            "test", "now", "run" -> {
                if (NightReviewService.start(ctx, test = true)) {
                    ok("Night Review bana raha hoon — notification check karo.")
                } else {
                    fail("Night Review service start nahi hui. Ek baar app kholkar dobara try karo.")
                }
            }
            else -> fail("Unknown night_review action: $action. Use status, on, off or test.")
        }
    }

    private fun expenseTotalToday(ctx: Context, dayStart: Long, dayEnd: Long): Pair<Double, Int> {
        var sum = 0.0
        var count = 0
        try {
            val arr = JSONArray(Prefs.expenseData(ctx))
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val at = o.optLong("at", 0L)
                if (at !in dayStart until dayEnd) continue
                if (o.optString("type", "debit") != "debit") continue
                val amount = o.optDouble("amount", 0.0)
                if (amount > 0) {
                    sum += amount
                    count++
                }
            }
        } catch (_: Throwable) {
        }
        return sum to count
    }

    private fun batteryText(ctx: Context): String? {
        return try {
            val bm = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
            val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
            if (level !in 0..100) return null
            var charging = false
            try {
                val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
                charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
            } catch (_: Throwable) {
            }
            "$level%" + if (charging) " (charging)" else ""
        } catch (_: Throwable) {
            null
        }
    }

    fun compose(ctx: Context): String {
        val cal = Calendar.getInstance()
        val date = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.US).format(cal.time)
        val time = SimpleDateFormat("h:mm a", Locale.US).format(cal.time)
        val sb = StringBuilder("Good night, Boss! Aaj $date, $time ka night review.")

        val startCal = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val todayStart = startCal.timeInMillis
        val tomorrowStart = todayStart + 86_400_000L
        val dayAfter = tomorrowStart + 86_400_000L

        var pendingHabits: List<String> = emptyList()
        try {
            val data = HabitStore.load(ctx)
            if (data.habits.isNotEmpty()) {
                val today = java.time.LocalDate.now().toString()
                val done = data.habits.count { data.logs[today]?.contains(it.id) == true }
                val water = data.water[today] ?: 0
                pendingHabits = data.habits
                    .filter { data.logs[today]?.contains(it.id) != true }
                    .map { it.name }
                sb.append("\n\nHABITS\n").append("$done/${data.habits.size} complete")
                if (water > 0) sb.append(" · Paani $water ml")
                if (pendingHabits.isNotEmpty()) {
                    sb.append(" · Baaki: ").append(pendingHabits.take(4).joinToString(", ").take(140))
                }
                sb.append('\n')
            }
        } catch (_: Throwable) {
        }

        var tomorrowReminderCount = 0
        try {
            val reminders = ReminderStore.all(ctx)
            val todayRem = reminders
                .filter { it.triggerAt in todayStart until tomorrowStart }
                .take(6)
            val tomorrowRem = reminders
                .filter { it.triggerAt in tomorrowStart until dayAfter }
                .take(8)
            tomorrowReminderCount = tomorrowRem.size
            if (todayRem.isNotEmpty()) {
                sb.append("\nAAJ KE PENDING REMINDERS\n")
                for (r in todayRem) {
                    sb.append("• ").append(clock(r.triggerAt)).append(" — ")
                        .append(r.message.replace('\n', ' ').take(120)).append('\n')
                }
            }
            if (tomorrowRem.isNotEmpty()) {
                sb.append("\nKAL KE REMINDERS\n")
                for (r in tomorrowRem) {
                    sb.append("• ").append(clock(r.triggerAt)).append(" — ")
                        .append(r.message.replace('\n', ' ').take(120)).append('\n')
                }
            }
        } catch (_: Throwable) {
        }

        try {
            val result = CalendarTool.run(ctx, JSONObject().put("action", "upcoming").put("days", 2).put("limit", 8))
            if (result.optBoolean("ok") && result.optString("result").isNotBlank()) {
                sb.append("\n\nCALENDAR (AAJ + KAL)\n").append(result.optString("result").trim().take(700))
            }
        } catch (_: Throwable) {
        }

        try {
            val (spent, count) = expenseTotalToday(ctx, todayStart, tomorrowStart)
            if (count > 0) {
                sb.append("\n\nEXPENSES (AAJ)\n")
                    .append("Rs ").append(String.format(Locale.US, "%,.2f", spent))
                    .append(" · ").append(count).append(" transaction(s)\n")
            }
        } catch (_: Throwable) {
        }

        try {
            if (ScreenTimeTool.hasAccess(ctx)) {
                val st = ScreenTimeTool.run(ctx, JSONObject().put("period", "today").put("limit", 3))
                if (st.optBoolean("ok") && st.optString("result").isNotBlank()) {
                    sb.append("\n\nSCREEN TIME (AAJ)\n").append(st.optString("result").trim().take(260)).append('\n')
                }
            }
        } catch (_: Throwable) {
        }

        try {
            batteryText(ctx)?.let { sb.append("\nBATTERY\n").append(it).append('\n') }
        } catch (_: Throwable) {
        }

        try {
            val weather = WeatherTool.current(Briefing.configuredCity(ctx))
            if (weather.optBoolean("ok")) {
                val res = weather.optString("result")
                val tomorrow = res.substringAfter("Tomorrow:", "").trim().trimEnd('.').trim()
                if (tomorrow.isNotEmpty()) {
                    sb.append("\n\nKAL KA MAUSAM\n").append(tomorrow.take(300))
                }
            }
        } catch (_: Throwable) {
        }

        val plan = when {
            pendingHabits.isNotEmpty() ->
                "Kal ke liye: pending habits — ${pendingHabits.take(3).joinToString(", ")}."
            tomorrowReminderCount > 0 ->
                "Kal ke liye: $tomorrowReminderCount reminder(s) hain — time par dekh lena."
            else ->
                "Kal ke liye: aaj ka din acha raha, kal aur behtar hoga."
        }
        sb.append("\n\nKAL KE LIYE\n").append(plan)
        return sb.toString().trim()
    }

    fun deliver(ctx: Context): String {
        val text = compose(ctx)
        NovaNotify.notify(ctx, NOTIF_ID, "Night Review", text.take(1800), false)
        try {
            HistoryStore.add(ctx, "Nova", "Night Review:\n" + text.take(1700))
        } catch (_: Throwable) {
        }
        return text
    }
}

class NightReviewService : Service() {

    companion object {
        private const val ACTION_RUN = "com.nova.live.action.NIGHT_REVIEW_RUN"
        private const val ONGOING_ID = 4306
        private val executor = Executors.newSingleThreadExecutor()

        fun start(ctx: Context, test: Boolean = false): Boolean {
            return try {
                val intent = Intent(ctx, NightReviewService::class.java)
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
                "Night Review ban raha hai…",
                "Aaj ka summary aur kal ka plan ikattha ho raha hai",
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
                    NovaNotify.build(appCtx, "Night Review ban raha hai…", "Thoda ruko", true)
                )
            } catch (_: Throwable) {
            }
        }
        executor.execute {
            try {
                NightReview.deliver(appCtx)
            } catch (t: Throwable) {
                try {
                    NovaNotify.notify(
                        appCtx,
                        NightReview.NOTIF_ID,
                        "Night Review",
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
