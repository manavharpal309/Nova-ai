package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

object UltronMission {
    private const val PREFS = "nova_ultron_missions"
    private const val KEY_LIST = "missions"
    private const val KEY_ACTIVE = "active_id"
    private const val MAX_MISSIONS = 12
    private const val MAX_NOTES = 40
    private const val DEFAULT_STEPS = 80
    private const val DELEGATED_DEFAULT_STEPS = 120
    private const val MIN_STEPS = 10
    private const val MAX_STEPS = 120
    private const val MISSION_NOTIF_ID = 7411

    private val lock = Any()
    private val idSeq = AtomicInteger(0)

    @Volatile
    private var liveMissionId: String? = null

    private fun ok(message: String): JSONObject = JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject = JSONObject().put("ok", false).put("error", message)

    private fun sp(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun readAll(ctx: Context): MutableList<JSONObject> {
        val out = mutableListOf<JSONObject>()
        try {
            val raw = sp(ctx).getString(KEY_LIST, null) ?: return out
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                arr.optJSONObject(i)?.let { out.add(JSONObject(it.toString())) }
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun writeAll(ctx: Context, list: List<JSONObject>) {
        try {
            val trimmed = if (list.size > MAX_MISSIONS) list.takeLast(MAX_MISSIONS) else list
            val arr = JSONArray()
            for (m in trimmed) arr.put(m)
            sp(ctx).edit().putString(KEY_LIST, arr.toString()).apply()
        } catch (_: Throwable) {
        }
    }

    private fun normalizeSteps(raw: Int): Int =
        (if (raw <= 0) DEFAULT_STEPS else raw).coerceIn(MIN_STEPS, MAX_STEPS)

    private fun newId(now: Long): String =
        "M" + java.lang.Long.toString(now, 36) + "-" + idSeq.incrementAndGet()

    private fun pick(ctx: Context, list: List<JSONObject>, idArg: String): JSONObject? {
        if (idArg.isNotEmpty()) return list.firstOrNull { it.optString("id") == idArg }
        val active = sp(ctx).getString(KEY_ACTIVE, "").orEmpty()
        return list.firstOrNull { it.optString("id") == active } ?: list.lastOrNull()
    }

    private fun reconcile(list: MutableList<JSONObject>) {
        val live = liveMissionId
        for (m in list) {
            if (m.optString("status") == "running" && m.optString("id") != live && !AgentEngine.running) {
                m.put("status", "paused")
                m.put("updatedAt", System.currentTimeMillis())
                if (m.optString("summary").isBlank()) {
                    m.put("summary", "Interrupted (app restart) — resume karo.")
                }
            }
        }
    }

    fun command(context: Context, args: JSONObject): JSONObject {
        val ctx = context.applicationContext ?: context
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "status" }
        return try {
            when (action) {
                "start", "run", "launch" -> start(ctx, args)
                "status", "get" -> status(ctx, args)
                "list", "ls" -> list(ctx)
                "note", "log" -> note(ctx, args)
                "notes" -> notes(ctx, args)
                "pause", "stop", "cancel" -> pause(ctx, args, abort = false)
                "abort", "kill" -> pause(ctx, args, abort = true)
                "resume", "continue" -> resume(ctx, args)
                "clear" -> clear(ctx)
                else -> fail(
                    "Unknown mission action: $action (use start, status, list, note, notes, pause, abort, resume, clear)"
                )
            }
        } catch (t: Throwable) {
            fail("${t.javaClass.simpleName}: ${t.message ?: "mission error"}")
        }
    }

    private fun start(ctx: Context, args: JSONObject): JSONObject {
        if (!UltronSuite.isUltronMode(ctx)) {
            return fail("Ultron Overdrive sirf Ultron mode me chalta hai. Pehle 'Nova Ultron ko bulao' bolo.")
        }
        val goal = args.optString("goal").trim()
        if (goal.isEmpty()) return fail("mission start ke liye goal do.")
        if (AgentEngine.running) {
            return fail(
                "Ek agent/mission already chal raha hai: ${AgentEngine.runningGoal ?: "mission"}. Pehle use pause ya abort karo."
            )
        }
        if (!LlmRouter.hasAnyProvider(ctx)) {
            return fail("Koi LLM API key set nahi hai. Nova Settings me Gemini, DeepSeek ya OpenRouter key daalo.")
        }
        val maxSteps = normalizeSteps(args.optInt("max_steps", DEFAULT_STEPS))
        val now = System.currentTimeMillis()
        val id = newId(now)
        val mission = JSONObject()
            .put("id", id)
            .put("goal", goal.take(500))
            .put("status", "running")
            .put("maxSteps", maxSteps)
            .put("steps", 0)
            .put("createdAt", now)
            .put("updatedAt", now)
            .put("summary", "")
            .put("plan", JSONArray())
            .put("verified", false)
            .put("notes", JSONArray())
            .put("source", "ultron_mission")
        synchronized(lock) {
            val list = readAll(ctx)
            reconcile(list)
            list.add(mission)
            writeAll(ctx, list)
            sp(ctx).edit().putString(KEY_ACTIVE, id).apply()
        }
        launch(ctx, id, goal, maxSteps, resume = false)
        return ok(
            "Ultron Overdrive mission started: $id · max $maxSteps steps / 30 min · background me chal raha hai.\n" +
                "Goal: ${goal.take(200)}\n" +
                "Track: mission action=status id=$id · note: mission action=note text=... · pause: mission action=pause · abort: action=abort"
        )
    }

    fun delegate(context: Context, goal: String, maxSteps: Int = 0): JSONObject {
        val ctx = context.applicationContext ?: context
        val cleanGoal = goal.trim()
        if (cleanGoal.isEmpty()) return fail("Ultron ko heavy task dene ke liye goal do.")
        if (AgentEngine.running) {
            return fail(
                "Ek agent/mission already chal raha hai: ${AgentEngine.runningGoal ?: "mission"}. Pehle use pause ya abort karo."
            )
        }
        if (!LlmRouter.hasAnyProvider(ctx)) {
            return fail("Koi LLM API key set nahi hai. Nova Settings me Gemini, DeepSeek ya OpenRouter key daalo.")
        }
        val steps = normalizeSteps(if (maxSteps > 0) maxSteps else DELEGATED_DEFAULT_STEPS)
        val now = System.currentTimeMillis()
        val id = newId(now)
        val mission = JSONObject()
            .put("id", id)
            .put("goal", cleanGoal.take(500))
            .put("status", "running")
            .put("maxSteps", steps)
            .put("steps", 0)
            .put("createdAt", now)
            .put("updatedAt", now)
            .put("summary", "")
            .put("plan", JSONArray())
            .put("verified", false)
            .put("notes", JSONArray())
            .put("source", "ultron_delegated")
        synchronized(lock) {
            val list = readAll(ctx)
            reconcile(list)
            list.add(mission)
            writeAll(ctx, list)
            sp(ctx).edit().putString(KEY_ACTIVE, id).apply()
        }
        launch(ctx, id, cleanGoal, steps, resume = false, source = "ultron_delegated")
        return ok(
            "Heavy task Ultron Overdrive ko de diya: $id · max $steps steps / 30 min · background me chal raha hai.\n" +
                "Goal: ${cleanGoal.take(200)}\n" +
                "Result ka notification aayega. Track: ultron_task action=status id=$id"
        )
    }

    private fun launch(
        ctx: Context,
        id: String,
        goal: String,
        maxSteps: Int,
        resume: Boolean,
        source: String = "ultron_mission"
    ) {
        val appCtx = ctx.applicationContext ?: ctx
        liveMissionId = id
        val t = Thread({
            val res = try {
                AgentEngine.run(
                    appCtx,
                    AgentEngine.Params(
                        goal = goal,
                        maxSteps = maxSteps,
                        resume = resume,
                        source = source,
                        overdrive = true
                    )
                )
            } catch (t: Throwable) {
                JSONObject().put("ok", false).put("error", "${t.javaClass.simpleName}: ${t.message ?: "mission failed"}")
            }
            finish(appCtx, id, res)
        }, "ultron-mission-$id")
        t.isDaemon = true
        t.start()
    }

    private fun finish(ctx: Context, id: String, res: JSONObject) {
        var delegatedNotify: Pair<String, String>? = null
        synchronized(lock) {
            val list = readAll(ctx)
            val m = list.firstOrNull { it.optString("id") == id }
            if (m == null) {
                if (liveMissionId == id) liveMissionId = null
                return
            }
            if (m.optString("status") == "cancelled") {
                if (res.has("steps")) m.put("steps", res.optInt("steps", m.optInt("steps", 0)))
                if (m.optString("summary").isBlank()) m.put("summary", "Aborted by user")
                m.put("updatedAt", System.currentTimeMillis())
                writeAll(ctx, list)
                if (liveMissionId == id) liveMissionId = null
                return
            }
            val cancelled = res.optBoolean("cancelled", false)
            val paused = res.optBoolean("paused", false) || res.optBoolean("needs_clarification", false)
            val success = res.optBoolean("ok", false)
            val status = when {
                cancelled || paused -> "paused"
                success -> "done"
                else -> "failed"
            }
            val summary = (if (success) res.optString("result") else res.optString("error"))
                .ifBlank { if (success) "Completed" else "Mission failed" }
                .take(1500)
            m.put("status", status)
            m.put("summary", summary)
            if (res.has("steps")) m.put("steps", res.optInt("steps", m.optInt("steps", 0)))
            res.optJSONArray("plan")?.let { m.put("plan", it) }
            if (res.has("verified")) m.put("verified", res.optBoolean("verified", false))
            m.put("updatedAt", System.currentTimeMillis())
            writeAll(ctx, list)
            if (m.optString("source") == "ultron_delegated" && (status == "done" || status == "failed")) {
                val title = if (status == "done") "Ultron task complete" else "Ultron task failed"
                delegatedNotify = title to summary.ifBlank { title }
            }
        }
        if (liveMissionId == id) liveMissionId = null
        val note = delegatedNotify
        if (note != null) {
            try {
                HistoryStore.add(ctx, "Ultron", note.second.take(900), UltronCore.PERSONA_ID)
            } catch (_: Throwable) {
            }
            NovaNotify.notify(ctx, MISSION_NOTIF_ID, note.first, note.second.take(900), false)
        }
    }

    private fun format(m: JSONObject): String {
        val sb = StringBuilder()
        val id = m.optString("id")
        val status = m.optString("status", "unknown")
        sb.append("Mission ").append(id).append(" · ").append(status.uppercase(Locale.ROOT))
            .append(" · steps ").append(m.optInt("steps", 0)).append('/').append(m.optInt("maxSteps", DEFAULT_STEPS))
        if (status == "running" && liveMissionId == id) {
            sb.append(" (live: ").append(AgentEngine.runningStep).append('/').append(AgentEngine.runningMaxSteps).append(')')
        }
        if (m.optBoolean("verified", false)) sb.append(" · self-verified")
        sb.append("\nGoal: ").append(m.optString("goal"))
        val summary = m.optString("summary")
        if (summary.isNotBlank()) sb.append("\nSummary: ").append(summary.take(600))
        val plan = m.optJSONArray("plan")
        if (plan != null && plan.length() > 0) {
            sb.append("\nPlan:")
            for (i in 0 until plan.length()) {
                val o = plan.optJSONObject(i) ?: continue
                val mark = when (o.optString("status", "pending")) {
                    "done" -> "[x]"
                    "skipped" -> "[-]"
                    "failed" -> "[!]"
                    "in_progress" -> "[~]"
                    else -> "[ ]"
                }
                sb.append("\n").append(mark).append(' ').append(i + 1).append(". ").append(o.optString("title"))
            }
        }
        val notes = m.optJSONArray("notes")
        if (notes != null && notes.length() > 0) {
            sb.append("\nNotes:")
            for (i in 0 until notes.length()) {
                val n = notes.optJSONObject(i) ?: continue
                sb.append("\n- ").append(n.optString("text"))
            }
        }
        return sb.toString()
    }

    private fun status(ctx: Context, args: JSONObject): JSONObject {
        val id = args.optString("id").trim()
        val found = synchronized(lock) {
            val list = readAll(ctx)
            reconcile(list)
            val m = pick(ctx, list, id)
            writeAll(ctx, list)
            m?.let { JSONObject(it.toString()) }
        } ?: return fail(if (id.isNotEmpty()) "Mission '$id' nahi mila." else "Koi mission nahi hai. mission action=start goal=... se shuru karo.")
        return ok(format(found))
    }

    private fun list(ctx: Context): JSONObject {
        val lines = synchronized(lock) {
            val list = readAll(ctx)
            reconcile(list)
            writeAll(ctx, list)
            list.map { m ->
                "${m.optString("id")} · ${m.optString("status")} · steps ${m.optInt("steps", 0)}/${m.optInt("maxSteps", DEFAULT_STEPS)} · ${m.optString("goal").take(120)}"
            }
        }
        return ok(if (lines.isEmpty()) "Koi mission nahi hai." else "Ultron missions (${lines.size}):\n" + lines.joinToString("\n"))
    }

    private fun note(ctx: Context, args: JSONObject): JSONObject {
        val idArg = args.optString("id").trim()
        val text = args.optString("text").trim().ifEmpty { args.optString("note").trim() }
        if (text.isEmpty()) return fail("note ke liye text do.")
        synchronized(lock) {
            val list = readAll(ctx)
            reconcile(list)
            val m = pick(ctx, list, idArg) ?: return fail("Mission nahi mili.")
            val notes = m.optJSONArray("notes") ?: JSONArray()
            notes.put(JSONObject().put("text", text.take(500)).put("at", System.currentTimeMillis()))
            while (notes.length() > MAX_NOTES) notes.remove(0)
            m.put("notes", notes)
            m.put("updatedAt", System.currentTimeMillis())
            writeAll(ctx, list)
            return ok("Note saved in mission ${m.optString("id")} (${notes.length()} notes).")
        }
    }

    private fun notes(ctx: Context, args: JSONObject): JSONObject {
        val idArg = args.optString("id").trim()
        synchronized(lock) {
            val list = readAll(ctx)
            reconcile(list)
            val m = pick(ctx, list, idArg) ?: return fail("Mission nahi mili.")
            val notes = m.optJSONArray("notes")
            if (notes == null || notes.length() == 0) {
                return ok("Mission ${m.optString("id")} me koi note nahi hai.")
            }
            val sb = StringBuilder("Mission ${m.optString("id")} notes:")
            for (i in 0 until notes.length()) {
                val n = notes.optJSONObject(i) ?: continue
                sb.append("\n").append(i + 1).append(". ").append(n.optString("text"))
            }
            return ok(sb.toString())
        }
    }

    private fun pause(ctx: Context, args: JSONObject, abort: Boolean): JSONObject {
        val idArg = args.optString("id").trim()
        val id = synchronized(lock) {
            val list = readAll(ctx)
            reconcile(list)
            val m = pick(ctx, list, idArg) ?: return fail("Mission nahi mili.")
            if (m.optString("status") != "running") {
                return fail("Mission ${m.optString("id")} abhi running nahi hai (status: ${m.optString("status")}).")
            }
            m.put("status", if (abort) "cancelled" else "paused")
            m.put("updatedAt", System.currentTimeMillis())
            if (abort) m.put("summary", "Aborted by user")
            writeAll(ctx, list)
            m.optString("id")
        }
        if (AgentEngine.running) AgentEngine.cancel()
        return ok(
            if (abort) "Mission $id abort request bhej diya."
            else "Mission $id pause request bhej diya — checkpoint save hoga, resume kar sakte ho."
        )
    }

    private fun resume(ctx: Context, args: JSONObject): JSONObject {
        if (AgentEngine.running) {
            return fail("Ek agent/mission already chal raha hai: ${AgentEngine.runningGoal ?: "mission"}. Pehle use pause/abort karo.")
        }
        if (!LlmRouter.hasAnyProvider(ctx)) {
            return fail("Koi LLM API key set nahi hai. Nova Settings me key daalo.")
        }
        val idArg = args.optString("id").trim()
        val ultronMode = UltronSuite.isUltronMode(ctx)
        val m = synchronized(lock) {
            val list = readAll(ctx)
            reconcile(list)
            val target = if (idArg.isNotEmpty()) {
                list.firstOrNull { it.optString("id") == idArg }
            } else {
                list.lastOrNull {
                    val s = it.optString("status")
                    s == "paused" || s == "failed"
                }
            }
            if (target == null) {
                writeAll(ctx, list)
                null
            } else if (!ultronMode && target.optString("source") != "ultron_delegated") {
                writeAll(ctx, list)
                return fail("Ultron Overdrive sirf Ultron mode me chalta hai. Pehle 'Nova Ultron ko bulao' bolo.")
            } else {
                target.put("status", "running").put("updatedAt", System.currentTimeMillis())
                writeAll(ctx, list)
                sp(ctx).edit().putString(KEY_ACTIVE, target.optString("id")).apply()
                JSONObject(target.toString())
            }
        } ?: return fail("Resume ke liye koi paused/failed mission nahi mili.")
        val id = m.optString("id")
        val goal = m.optString("goal")
        val maxSteps = normalizeSteps(m.optInt("maxSteps", DEFAULT_STEPS))
        val source = m.optString("source").ifEmpty { "ultron_mission" }
        val cp = AgentStore.loadCheckpoint(ctx)
        val canResume = cp != null && cp.optString("goal") == goal
        if (!canResume) AgentStore.clearCheckpoint(ctx)
        launch(ctx, id, goal, maxSteps, resume = canResume, source = source)
        return ok("Mission $id resume ho rahi hai (Overdrive, ${if (canResume) "checkpoint se" else "fresh"}). Track: mission action=status id=$id")
    }

    private fun clear(ctx: Context): JSONObject {
        synchronized(lock) {
            val list = readAll(ctx)
            reconcile(list)
            val keep = list.filter { it.optString("status") == "running" }
            val removed = list.size - keep.size
            writeAll(ctx, keep)
            return ok("$removed finished mission(s) clear ho gayi.")
        }
    }

    fun activeLiveId(): String? = liveMissionId

    fun recent(ctx: Context, limit: Int = 8): List<JSONObject> {
        return synchronized(lock) {
            val list = readAll(ctx)
            reconcile(list)
            writeAll(ctx, list)
            list.sortedByDescending { maxOf(it.optLong("updatedAt"), it.optLong("createdAt")) }
                .take(limit.coerceAtLeast(1))
                .map { JSONObject(it.toString()) }
        }
    }

    fun pauseActive(ctx: Context, reason: String = "panic"): Boolean {
        val appCtx = ctx.applicationContext ?: ctx
        val paused = synchronized(lock) {
            val list = readAll(appCtx)
            reconcile(list)
            val m = list.firstOrNull { it.optString("status") == "running" }
            if (m != null) {
                m.put("status", "paused")
                m.put("updatedAt", System.currentTimeMillis())
                val old = m.optString("summary")
                m.put("summary", (if (old.isBlank()) "" else "$old\n") + "Paused ($reason)")
                writeAll(appCtx, list)
                true
            } else {
                writeAll(appCtx, list)
                false
            }
        }
        if (paused && AgentEngine.running) AgentEngine.cancel()
        return paused
    }
}
