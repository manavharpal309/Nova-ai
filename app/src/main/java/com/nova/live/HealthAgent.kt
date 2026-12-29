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

object HealthAgent {

    const val NOTIF_ID = 4350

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
        AgentStore.schedules(ctx).filter { it.optString("kind") == "health_agent" }

    fun configuredTime(ctx: Context): String =
        normalizeTime(Prefs.get(ctx).getString(Prefs.KEY_HEALTH_AGENT_TIME, "20:00") ?: "20:00")
            ?: "20:00"

    fun weekdaysOnly(ctx: Context): Boolean =
        Prefs.get(ctx).getBoolean(Prefs.KEY_HEALTH_AGENT_WEEKDAYS, false)

    fun isEnabled(ctx: Context): Boolean =
        items(ctx).any { it.optBoolean("enabled", true) }

    fun enable(ctx: Context, time: String, weekdays: Boolean): JSONObject {
        val t = normalizeTime(time) ?: return fail("time HH:MM (24-hour, e.g. 20:00) chahiye.")
        Prefs.get(ctx).edit()
            .putString(Prefs.KEY_HEALTH_AGENT_TIME, t)
            .putBoolean(Prefs.KEY_HEALTH_AGENT_WEEKDAYS, weekdays)
            .apply()
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "health_agent" }
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "health_agent" }
        val repeat = if (weekdays) "weekdays" else "daily"
        val now = System.currentTimeMillis()
        val nextAt = Proactive.nextTriggerMillis(t, repeat, now)
        val item = JSONObject()
            .put("id", "h" + UUID.randomUUID().toString().take(4))
            .put("kind", "health_agent")
            .put("time", t)
            .put("repeat", repeat)
            .put("goal", "Health Update")
            .put("enabled", true)
            .put("createdAt", now)
            .put("nextAt", nextAt)
            .put("lastRun", 0)
        list.add(item)
        AgentStore.saveSchedules(ctx, list)
        Proactive.scheduleAlarm(ctx, item)
        return ok(
            "Health Agent ON: ${if (weekdays) "Mon-Fri" else "roz"} $t.\n" +
                "Dawai, paani, habits aur Health Connect ka update + 7-din ka trend notification me milega.\n" +
                "Next update: ${pretty(nextAt)}."
        )
    }

    fun disable(ctx: Context): JSONObject {
        val list = AgentStore.schedules(ctx)
        val old = list.filter { it.optString("kind") == "health_agent" }
        if (old.isEmpty()) return ok("Health Agent pehle se OFF hai.")
        for (item in old) {
            val id = item.optString("id")
            if (id.isNotEmpty()) Proactive.cancelScheduleAlarm(ctx, id)
        }
        list.removeAll { it.optString("kind") == "health_agent" }
        AgentStore.saveSchedules(ctx, list)
        return ok("Health Agent OFF ho gaya.")
    }

    fun status(ctx: Context): JSONObject {
        val all = items(ctx)
        val item = all.firstOrNull { it.optBoolean("enabled", true) } ?: all.firstOrNull()
        val t = configuredTime(ctx)
        if (item == null || !item.optBoolean("enabled", true)) {
            return ok(
                "Health Agent OFF hai. On karne ke liye bolo: 'health agent on karo raat 8 baje' " +
                    "ya Nova Settings > Advanced > Health Agent se set karo. (saved time $t)"
            )
        }
        val nextAt = item.optLong("nextAt", 0)
        return ok(
            "Health Agent ON · ${item.optString("repeat", "daily")} ${item.optString("time", t)}" +
                (if (nextAt > 0) "\nNext: ${pretty(nextAt)}" else "")
        )
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase().ifEmpty { "status" }
        return when (action) {
            "status", "show" -> status(ctx)
            "summary", "check", "report", "now" -> ok(compose(ctx))
            "weekly", "week" -> ok(composeWeekly(ctx))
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
                if (HealthAgentService.start(ctx)) {
                    ok("Health Update bana raha hoon — notification check karo.")
                } else {
                    fail("Health Agent service start nahi hui. Ek baar app kholkar dobara try karo.")
                }
            }
            else -> fail("Unknown health_agent action: $action. Use status, on, off, test, summary or weekly.")
        }
    }

    private fun medToday(ctx: Context): JSONObject = try {
        MedicationTool.run(ctx, JSONObject().put("action", "today"))
    } catch (_: Throwable) {
        JSONObject()
    }

    private fun medAdherence(ctx: Context): JSONObject = try {
        MedicationTool.run(ctx, JSONObject().put("action", "adherence").put("days", 7))
    } catch (_: Throwable) {
        JSONObject()
    }

    private fun hcReady(ctx: Context): Boolean = try {
        HealthTool.isAvailable(ctx) && HealthTool.hasPermissions(ctx)
    } catch (_: Throwable) {
        false
    }

    private fun hcRun(ctx: Context, action: String, days: Int = 0): String? {
        return try {
            val args = JSONObject().put("action", action)
            if (days > 0) args.put("days", days)
            val res = HealthTool.run(ctx, args)
            if (res.optBoolean("ok")) res.optString("result").trim().ifEmpty { null } else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadHabits(ctx: Context): HabitStore.Data = try {
        HabitStore.load(ctx)
    } catch (_: Throwable) {
        HabitStore.Data(mutableListOf(), mutableMapOf(), mutableMapOf())
    }

    fun compose(ctx: Context): String {
        val now = System.currentTimeMillis()
        val todayDate = LocalDate.now()
        val sb = StringBuilder("HEALTH UPDATE — ")
            .append(SimpleDateFormat("EEE, d MMM", Locale.US).format(Date(now)))
            .append("\n\nAAJ KA HEALTH\n")

        val meds = medToday(ctx)
        val doses = meds.optJSONArray("doses") ?: JSONArray()
        val statuses = (0 until doses.length()).mapNotNull { doses.optJSONObject(it)?.optString("status") }
        val medStats = HealthAgentCore.medStats(statuses)
        if (doses.length() == 0) {
            sb.append("Dawai: koi medicine add nahi hai.\n")
        } else {
            sb.append("Dawai: ").append(medStats.taken).append('/').append(medStats.total).append(" doses taken")
            if (medStats.pending > 0) sb.append(" · ").append(medStats.pending).append(" pending")
            if (medStats.skipped > 0) sb.append(" · ").append(medStats.skipped).append(" skipped")
            sb.append('\n')
            val pendingNames = (0 until doses.length()).mapNotNull { i ->
                val o = doses.optJSONObject(i) ?: return@mapNotNull null
                if (o.optString("status") == "pending") {
                    o.optString("name") + " " + MedicationCore.displayTime(o.optString("time"))
                } else {
                    null
                }
            }
            if (pendingNames.isNotEmpty()) {
                sb.append("Pending: ").append(pendingNames.take(3).joinToString(", ")).append('\n')
            }
        }

        val habitData = loadHabits(ctx)
        val todayIso = todayDate.toString()
        val waterGoal = Prefs.waterGoal(ctx)
        val waterMl = habitData.water[todayIso] ?: 0
        sb.append("Paani: ").append(waterMl).append('/').append(waterGoal).append(" ml (")
            .append(HealthAgentCore.waterPercent(waterMl, waterGoal)).append("%)\n")

        val habitIds = habitData.habits.map { it.id }
        val doneIds = habitData.logs[todayIso] ?: emptySet()
        val habitsDone = habitIds.count { it in doneIds }
        if (habitIds.isEmpty()) {
            sb.append("Habits: koi habit add nahi hai.\n")
        } else {
            sb.append("Habits: ").append(habitsDone).append('/').append(habitIds.size).append(" done\n")
        }

        val hcConnected = hcReady(ctx)
        val hcText = if (hcConnected) hcRun(ctx, "summary") else null
        val hc = hcText?.let { HealthAgentCore.parseHealthSummary(it) }
        if (!hcConnected) {
            sb.append("Health Connect: connected nahi hai (optional — steps/sleep/workout ke liye Nova Settings > Permissions & Kaam > Health Connect se allow karo).\n")
        } else {
            val bits = mutableListOf<String>()
            if (hc?.steps != null) bits.add(HealthAgentCore.formatInt(hc.steps) + " steps")
            if (hc?.sleepMinutes != null) bits.add("Sleep " + HealthAgentCore.formatDuration(hc.sleepMinutes))
            if (hc?.workoutsWeek != null) bits.add("Workouts (7d) " + hc.workoutsWeek)
            sb.append("Health Connect: ").append(if (bits.isEmpty()) "aaj koi data nahi mila" else bits.joinToString(" · ")).append('\n')
        }

        sb.append("\nIS HAFTE KA TREND (7 din)\n")
        val dates = HealthAgentCore.lastDates(todayDate, 7)
        val adherence = medAdherence(ctx)
        val medLogged = adherence.optInt("total", 0)
        val medPct = adherence.optDouble("percent", 0.0)
        if (medLogged == 0) {
            sb.append("Dawai: is hafte koi dose log nahi hua.\n")
        } else {
            sb.append("Dawai: ").append(String.format(Locale.US, "%.1f", medPct))
                .append("% adherence (").append(adherence.optInt("taken", 0)).append(" taken, ")
                .append(adherence.optInt("skipped", 0)).append(" skipped, ")
                .append(medLogged).append(" logged)\n")
        }

        val (waterAvg, waterDays) = HealthAgentCore.waterAverage(habitData.water, dates)
        if (waterDays == 0) {
            sb.append("Paani: is hafte koi data nahi.\n")
        } else {
            sb.append("Paani avg: ").append(waterAvg).append(" ml/din (").append(waterDays).append(" din data)\n")
        }

        val (hDone, hTotal) = HealthAgentCore.habitTotals(habitData.logs, habitIds, dates)
        if (hTotal == 0) {
            sb.append("Habits: is hafte koi habit nahi.\n")
        } else {
            sb.append("Habits: ").append(hDone).append('/').append(hTotal).append(" (")
                .append(HealthAgentCore.habitPercent(hDone, hTotal)).append("%)\n")
        }

        val stepsText = if (hcConnected) hcRun(ctx, "steps", 7) else null
        val stepsAvg = stepsText?.let { HealthAgentCore.stepsAverage(it) }
        if (stepsAvg != null) {
            sb.append("Steps avg: ").append(HealthAgentCore.formatInt(stepsAvg)).append("/din\n")
        }

        val tips = HealthAgentCore.suggestions(
            medPending = medStats.pending,
            medAdherencePct = medPct,
            medLogged = medLogged,
            waterMl = waterMl,
            waterGoalMl = waterGoal,
            habitsDone = habitsDone,
            habitsTotal = habitIds.size,
            steps = hc?.steps,
            sleepMinutes = hc?.sleepMinutes,
            workoutsWeek = hc?.workoutsWeek
        )
        sb.append("\nSUGGESTIONS\n")
        for (tip in tips) sb.append("• ").append(tip).append('\n')
        return sb.toString().trim()
    }

    fun composeWeekly(ctx: Context): String {
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        val dates = HealthAgentCore.lastDates(today, 7)
        val sb = StringBuilder("HEALTH REPORT (7 din) — ")
            .append(SimpleDateFormat("d MMM", Locale.US).format(Date(now - 6L * 86_400_000L)))
            .append(" se ")
            .append(SimpleDateFormat("d MMM", Locale.US).format(Date(now)))
            .append("\n\n")

        val adherence = medAdherence(ctx)
        val medLogged = adherence.optInt("total", 0)
        sb.append("DAWAI (7 din)\n")
        if (medLogged == 0) {
            sb.append("Koi dose log nahi hua.\n")
        } else {
            sb.append(adherence.optInt("taken", 0)).append(" taken · ")
                .append(adherence.optInt("skipped", 0)).append(" skipped · ")
                .append(String.format(Locale.US, "%.1f", adherence.optDouble("percent", 0.0)))
                .append("% adherence\n")
        }

        val habitData = loadHabits(ctx)
        val waterGoal = Prefs.waterGoal(ctx)
        val (waterAvg, waterDays) = HealthAgentCore.waterAverage(habitData.water, dates)
        sb.append("\nPAANI & HABITS\n")
        if (waterDays == 0) {
            sb.append("Paani: koi data nahi.\n")
        } else {
            sb.append("Paani avg: ").append(waterAvg).append(" ml/din (").append(waterDays)
                .append("/7 din data) · goal ").append(waterGoal).append(" ml\n")
        }
        val habitIds = habitData.habits.map { it.id }
        val (hDone, hTotal) = HealthAgentCore.habitTotals(habitData.logs, habitIds, dates)
        if (hTotal == 0) {
            sb.append("Habits: koi habit add nahi hai.\n")
        } else {
            sb.append("Habits: ").append(hDone).append('/').append(hTotal).append(" complete (")
                .append(HealthAgentCore.habitPercent(hDone, hTotal)).append("%)\n")
        }

        sb.append("\nHEALTH CONNECT (7 din)\n")
        val hcConnected = hcReady(ctx)
        if (!hcConnected) {
            sb.append("Connect nahi hai (optional) — steps/sleep/workouts ke liye Nova Settings > Permissions & Kaam > Health Connect se allow karo.\n")
        } else {
            val hcSections = mutableListOf<String>()
            hcRun(ctx, "steps", 7)?.let { hcSections.add("Steps:\n" + it.take(320)) }
            hcRun(ctx, "sleep", 7)?.let { hcSections.add("Sleep:\n" + it.take(320)) }
            hcRun(ctx, "workouts", 7)?.let { hcSections.add("Workouts:\n" + it.take(320)) }
            if (hcSections.isEmpty()) sb.append("Koi data nahi mila.\n")
            else sb.append(hcSections.joinToString("\n\n")).append('\n')
        }

        val meds = medToday(ctx)
        val doses = meds.optJSONArray("doses") ?: JSONArray()
        val statuses = (0 until doses.length()).mapNotNull { doses.optJSONObject(it)?.optString("status") }
        val medStats = HealthAgentCore.medStats(statuses)
        val todayIso = today.toString()
        val waterToday = habitData.water[todayIso] ?: 0
        val doneToday = habitData.logs[todayIso] ?: emptySet()
        val habitsDoneToday = habitIds.count { it in doneToday }
        val hc = if (hcConnected) hcRun(ctx, "summary")?.let { HealthAgentCore.parseHealthSummary(it) } else null
        val tips = HealthAgentCore.suggestions(
            medPending = medStats.pending,
            medAdherencePct = adherence.optDouble("percent", 0.0),
            medLogged = medLogged,
            waterMl = waterToday,
            waterGoalMl = waterGoal,
            habitsDone = habitsDoneToday,
            habitsTotal = habitIds.size,
            steps = hc?.steps,
            sleepMinutes = hc?.sleepMinutes,
            workoutsWeek = hc?.workoutsWeek
        )
        sb.append("\nSUGGESTIONS\n")
        for (tip in tips) sb.append("• ").append(tip).append('\n')
        return sb.toString().trim()
    }

    fun deliver(ctx: Context): String {
        val text = compose(ctx)
        NovaNotify.notify(ctx, NOTIF_ID, "Health Update", text.take(1800), false)
        try {
            HistoryStore.add(ctx, "Nova", "Health Update:\n" + text.take(1700))
        } catch (_: Throwable) {
        }
        return text
    }
}

class HealthAgentService : Service() {

    companion object {
        private const val ACTION_RUN = "com.nova.live.action.HEALTH_AGENT_RUN"
        private const val ONGOING_ID = 4351
        private val executor = Executors.newSingleThreadExecutor()

        fun start(ctx: Context): Boolean {
            return try {
                val intent = Intent(ctx, HealthAgentService::class.java)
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
                "Health Update ban raha hai…",
                "Dawai, paani, habits aur Health Connect summary ikattha ho raha hai",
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
                    NovaNotify.build(appCtx, "Health Update ban raha hai…", "Thoda ruko", true)
                )
            } catch (_: Throwable) {
            }
        }
        executor.execute {
            try {
                HealthAgent.deliver(appCtx)
            } catch (t: Throwable) {
                try {
                    NovaNotify.notify(
                        appCtx,
                        HealthAgent.NOTIF_ID,
                        "Health Update",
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
