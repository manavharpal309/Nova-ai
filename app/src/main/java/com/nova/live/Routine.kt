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

object Routine {

    const val NOTIF_ID = 4303
    private const val STEP_NOTIF_ID = 4330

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

    private fun routineItems(ctx: Context): MutableList<JSONObject> =
        AgentStore.schedules(ctx).filter { it.optString("kind") == "routine" }.toMutableList()

    private fun parseLine(line: String): List<String> {
        val trimmed = line.trim()
        if (trimmed.contains('|')) return trimmed.split('|').map { it.trim() }
        val sp = trimmed.indexOf(' ')
        return if (sp > 0) {
            listOf(trimmed.substring(0, sp).trim(), trimmed.substring(sp + 1).trim())
        } else {
            listOf(trimmed)
        }
    }

    private fun stepLabel(line: String): String {
        val parts = parseLine(line)
        val action = parts.firstOrNull().orEmpty().lowercase()
        val arg = parts.getOrNull(1).orEmpty()
        return if (arg.isNotBlank() && action != "notify") {
            action + " " + arg.take(32)
        } else {
            action
        }
    }

    private fun stepsSummary(steps: List<String>): String =
        steps.joinToString("\n") { "• $it" }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase().ifEmpty { "list" }
        val list = AgentStore.schedules(ctx)
        return when (action) {
            "add", "create", "set" -> {
                val name = args.optString("name").trim().ifEmpty { "Routine" }.take(60)
                val time = normalizeTime(args.optString("time"))
                    ?: return fail("time HH:MM (24-hour, e.g. 07:00) chahiye.")
                val repeatRaw = args.optString("repeat").trim().lowercase().ifEmpty { "daily" }
                val repeat = when (repeatRaw) {
                    "once", "one", "single" -> "once"
                    "weekday", "weekdays", "mon-fri" -> "weekdays"
                    else -> "daily"
                }
                val rawSteps = args.optString("steps").trim().replace("\\n", "\n")
                if (rawSteps.isEmpty()) return fail("steps chahiye — har line me ek step, format action|value.")
                val steps = rawSteps.split('\n')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .take(15)
                if (steps.isEmpty()) return fail("steps khali hain.")
                if (list.count { it.optString("kind") == "routine" } >= 20) {
                    return fail("Max 20 routines — pehle koi remove karo.")
                }
                val id = "r" + UUID.randomUUID().toString().take(6)
                val now = System.currentTimeMillis()
                val nextAt = Proactive.nextTriggerMillis(time, repeat, now)
                val arr = JSONArray()
                for (s in steps) arr.put(s.take(300))
                val item = JSONObject()
                    .put("id", id)
                    .put("kind", "routine")
                    .put("name", name)
                    .put("time", time)
                    .put("repeat", repeat)
                    .put("steps", arr)
                    .put("goal", "Routine: $name")
                    .put("enabled", true)
                    .put("createdAt", now)
                    .put("nextAt", nextAt)
                    .put("lastRun", 0)
                list.add(item)
                AgentStore.saveSchedules(ctx, list)
                Proactive.scheduleAlarm(ctx, item)
                ok(
                    "Routine #$id \"$name\" set: ${if (repeat == "weekdays") "Mon-Fri" else repeat} $time, ${steps.size} steps.\n" +
                        "Next run: ${pretty(nextAt)}\n" +
                        stepsSummary(steps).take(700) +
                        "\nBackground me chalegi aur result notification me milega."
                )
            }
            "list" -> {
                val routines = list.filter { it.optString("kind") == "routine" }
                if (routines.isEmpty()) {
                    ok("Koi routine nahi hai. Bolo: 'Subah ready routine banao 7 baje: dnd off, brightness 60, briefing, notify Good morning'.")
                } else {
                    val sb = StringBuilder("Routines (${routines.size}):\n")
                    for (item in routines) {
                        val steps = item.optJSONArray("steps")?.length() ?: 0
                        sb.append("- #").append(item.optString("id"))
                            .append(" \"").append(item.optString("name")).append("\"")
                            .append(" · ").append(item.optString("time"))
                            .append(" · ").append(item.optString("repeat", "daily"))
                            .append(" · ").append(if (item.optBoolean("enabled", true)) "ON" else "OFF")
                            .append(" · ").append(steps).append(" steps\n")
                        val next = item.optLong("nextAt", 0)
                        if (next > 0 && item.optBoolean("enabled", true)) {
                            sb.append("  next: ").append(pretty(next)).append('\n')
                        }
                    }
                    ok(sb.toString().trim())
                }
            }
            "remove", "delete" -> {
                val id = args.optString("id").trim().removePrefix("#")
                val idx = list.indexOfFirst { it.optString("id") == id && it.optString("kind") == "routine" }
                if (idx < 0) return fail("Routine #$id nahi mila. Pehle list karo.")
                Proactive.cancelScheduleAlarm(ctx, id)
                list.removeAt(idx)
                AgentStore.saveSchedules(ctx, list)
                ok("Routine #$id hata di.")
            }
            "enable", "disable" -> {
                val id = args.optString("id").trim().removePrefix("#")
                val idx = list.indexOfFirst { it.optString("id") == id && it.optString("kind") == "routine" }
                if (idx < 0) return fail("Routine #$id nahi mila.")
                val enable = action == "enable"
                val item = list[idx]
                item.put("enabled", enable)
                if (enable) {
                    val next = Proactive.nextTriggerMillis(
                        item.optString("time"),
                        item.optString("repeat", "daily"),
                        System.currentTimeMillis()
                    )
                    item.put("nextAt", next)
                    Proactive.scheduleAlarm(ctx, item)
                } else {
                    Proactive.cancelScheduleAlarm(ctx, id)
                    item.put("nextAt", 0)
                }
                list[idx] = item
                AgentStore.saveSchedules(ctx, list)
                ok("Routine #$id ${if (enable) "ON" else "OFF"} ho gayi.")
            }
            "run", "test" -> {
                val id = args.optString("id").trim().removePrefix("#")
                val item = list.firstOrNull { it.optString("id") == id && it.optString("kind") == "routine" }
                    ?: return fail("Routine #$id nahi mila. Pehle list karo.")
                if (RoutineService.start(ctx, id)) {
                    ok("Routine \"${item.optString("name")}\" chal rahi hai — steps ka result notification me aayega.")
                } else {
                    fail("Routine service start nahi hui. Ek baar app kholkar dobara try karo.")
                }
            }
            else -> fail("Unknown routine action: $action. Use add, list, remove, enable, disable or run.")
        }
    }

    private fun tool(ctx: Context, name: String, args: JSONObject): JSONObject =
        try {
            ToolRunner.execute(ctx, name, args)
        } catch (t: Throwable) {
            fail("${t.javaClass.simpleName}: ${t.message ?: "failed"}")
        }

    private fun executeStep(ctx: Context, line: String): String {
        val parts = parseLine(line)
        val action = parts.firstOrNull().orEmpty().lowercase()
        if (action.isEmpty()) return "fail: empty step"
        val result: JSONObject = when (action) {
            "dnd", "dnd_on", "dnd_off" -> {
                val raw = parts.getOrNull(1).orEmpty().lowercase()
                val on = action == "dnd_on" || raw == "on" || raw == "true" || raw == "1"
                tool(ctx, "device_action", JSONObject().put("action", if (on) "dnd_on" else "dnd_off"))
            }
            "silent", "mute" -> tool(ctx, "volume_exact", JSONObject().put("ringer", "silent"))
            "vibrate" -> tool(ctx, "volume_exact", JSONObject().put("ringer", "vibrate"))
            "normal", "ring" -> tool(ctx, "volume_exact", JSONObject().put("ringer", "normal"))
            "volume" -> {
                val percent = parts.getOrNull(1)?.toDoubleOrNull()
                    ?: return "fail: volume ke liye 0-100 chahiye (volume|40)"
                val stream = parts.getOrNull(2)?.lowercase()?.ifBlank { null } ?: "media"
                tool(
                    ctx,
                    "volume_exact",
                    JSONObject().put("percent", percent.coerceIn(0.0, 100.0)).put("stream", stream)
                )
            }
            "brightness" -> {
                val percent = parts.getOrNull(1)?.toDoubleOrNull()
                    ?: return "fail: brightness ke liye 0-100 chahiye (brightness|40)"
                tool(ctx, "set_brightness", JSONObject().put("percent", percent.coerceIn(0.0, 100.0)))
            }
            "open_app" -> {
                val app = parts.getOrNull(1).orEmpty()
                if (app.isEmpty()) return "fail: app name chahiye (open_app|YouTube)"
                tool(ctx, "open_app", JSONObject().put("app_name", app))
            }
            "play_media", "play" -> {
                val query = parts.getOrNull(1).orEmpty()
                if (query.isEmpty()) return "fail: song/query chahiye (play_media|lofi songs)"
                tool(ctx, "play_media", JSONObject().put("query", query).put("app", "auto"))
            }
            "note", "save_note" -> {
                val text = parts.drop(1).joinToString("|").trim()
                if (text.isEmpty()) return "fail: note text chahiye (note|text)"
                tool(ctx, "save_note", JSONObject().put("text", text))
            }
            "notify", "notification" -> {
                val rest = parts.drop(1)
                val title: String
                val msg: String
                if (rest.size >= 2) {
                    title = rest[0].ifBlank { "Nova" }
                    msg = rest.drop(1).joinToString("|").trim()
                } else {
                    title = "Nova"
                    msg = rest.getOrNull(0).orEmpty().trim()
                }
                if (msg.isEmpty()) return "fail: notify message chahiye (notify|Title|Message)"
                NovaNotify.notify(ctx, STEP_NOTIF_ID, title.take(80), msg.take(900), false)
                JSONObject().put("ok", true).put("result", "notification bheja: $title")
            }
            "briefing", "daily_briefing" -> {
                val text = Briefing.deliver(ctx)
                JSONObject().put("ok", true).put("result", "briefing bhej diya (${text.length} chars)")
            }
            "agent", "agent_task" -> {
                val goal = parts.drop(1).joinToString("|").trim()
                if (goal.isEmpty()) return "fail: agent goal chahiye (agent|aaj ki news summary do)"
                try {
                    AgentEngine.run(ctx, AgentEngine.Params(goal = goal, source = "routine"))
                } catch (t: Throwable) {
                    fail("${t.javaClass.simpleName}: ${t.message ?: "failed"}")
                }
            }
            "reminder", "remind" -> {
                val rawWhen = parts.getOrNull(1).orEmpty()
                var whenArg = rawWhen
                var restMsg = parts.getOrNull(2).orEmpty()
                if (restMsg.isEmpty()) {
                    val cut = rawWhen.indexOf(' ')
                    if (cut > 0) {
                        whenArg = rawWhen.substring(0, cut).trim()
                        restMsg = rawWhen.substring(cut + 1).trim()
                    }
                }
                val message = restMsg.ifBlank { "Reminder" }.take(200)
                val now = System.currentTimeMillis()
                val at: Long? = when {
                    whenArg.contains(':') -> {
                        val t = normalizeTime(whenArg)
                        if (t == null) null else Proactive.nextTriggerMillis(t, "once", now)
                    }
                    whenArg.endsWith("m", true) || whenArg.endsWith("min", true) -> {
                        val mins = whenArg.dropLast(if (whenArg.endsWith("min", true)) 3 else 1).trim().toDoubleOrNull()
                        if (mins == null || mins <= 0) null else now + (mins * 60_000.0).toLong()
                    }
                    else -> {
                        val mins = whenArg.toDoubleOrNull()
                        if (mins == null || mins <= 0) null else now + (mins * 60_000.0).toLong()
                    }
                }
                if (at == null) return "fail: reminder time HH:MM ya minutes chahiye (reminder|09:30|Medicine lo)"
                val item = ReminderStore.add(ctx, message, at)
                if (ReminderStore.schedule(ctx, item)) {
                    JSONObject().put("ok", true).put("result", "reminder set: ${pretty(at)} — $message")
                } else {
                    ReminderStore.remove(ctx, item.id)
                    fail("reminder schedule nahi hua")
                }
            }
            else -> return "fail: unknown step '$action'"
        }
        return if (result.optBoolean("ok")) {
            "ok: " + result.optString("result").ifBlank { "done" }.replace('\n', ' ').take(180)
        } else {
            "fail: " + result.optString("error").ifBlank { "failed" }.replace('\n', ' ').take(180)
        }
    }

    fun runRoutine(ctx: Context, id: String): String {
        val appCtx = ctx.applicationContext
        val item = AgentStore.schedules(appCtx).firstOrNull {
            it.optString("id") == id && it.optString("kind") == "routine"
        } ?: return "Routine #$id nahi mila."
        val name = item.optString("name").ifBlank { "Routine" }
        val arr = item.optJSONArray("steps") ?: JSONArray()
        val steps = (0 until arr.length()).mapNotNull { i ->
            arr.optString(i).trim().takeIf { it.isNotEmpty() }
        }
        if (steps.isEmpty()) {
            val msg = "Routine \"$name\" me koi step nahi hai."
            NovaNotify.notify(appCtx, NOTIF_ID, "Routine: $name", msg, false)
            return msg
        }
        val sb = StringBuilder()
        var failed = 0
        for ((index, step) in steps.withIndex()) {
            val out = try {
                executeStep(appCtx, step)
            } catch (t: Throwable) {
                "fail: ${t.javaClass.simpleName}: ${t.message ?: "failed"}"
            }
            if (out.startsWith("fail", true)) failed++
            sb.append(index + 1).append(". ").append(stepLabel(step)).append(" — ").append(out).append('\n')
            if (index < steps.lastIndex) {
                try {
                    Thread.sleep(350)
                } catch (_: InterruptedException) {
                }
            }
        }
        val header = if (failed == 0) {
            "Routine complete (${steps.size} steps)."
        } else {
            "Routine complete — $failed step(s) fail hue."
        }
        val body = header + "\n" + sb.toString().trim()
        try {
            NovaNotify.notify(appCtx, NOTIF_ID, "Routine: $name", body.take(1500), false)
        } catch (_: Throwable) {
        }
        try {
            HistoryStore.add(appCtx, "Nova", "Routine \"$name\":\n" + body.take(1700))
        } catch (_: Throwable) {
        }
        return body
    }
}

class RoutineService : Service() {

    companion object {
        private const val ACTION_RUN = "com.nova.live.action.ROUTINE_RUN"
        private const val EXTRA_ID = "id"
        private const val ONGOING_ID = 4304
        private val executor = Executors.newSingleThreadExecutor()

        fun start(ctx: Context, id: String): Boolean {
            if (id.isBlank()) return false
            return try {
                val intent = Intent(ctx, RoutineService::class.java)
                    .setAction(ACTION_RUN)
                    .putExtra(EXTRA_ID, id)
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
        val id = intent?.getStringExtra(EXTRA_ID)?.trim().orEmpty()
        if (id.isEmpty()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        val appCtx = applicationContext
        try {
            val notif: Notification = NovaNotify.build(
                appCtx,
                "Routine chal rahi hai…",
                "Steps ek ke baad ek chal rahe hain",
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
                    NovaNotify.build(appCtx, "Routine chal rahi hai…", "Thoda ruko", true)
                )
            } catch (_: Throwable) {
            }
        }
        executor.execute {
            try {
                Routine.runRoutine(appCtx, id)
            } catch (t: Throwable) {
                try {
                    NovaNotify.notify(
                        appCtx,
                        Routine.NOTIF_ID,
                        "Routine problem",
                        "Routine chalane me problem aayi: ${t.message ?: t.javaClass.simpleName}",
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
