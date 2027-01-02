package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock

object AgentEngine {

    private val runLock = ReentrantLock()
    private val activeTokens = CopyOnWriteArraySet<CancelToken>()

    @Volatile
    var running: Boolean = false
        private set

    @Volatile
    var runningGoal: String? = null
        private set

    @Volatile
    var runningStep: Int = 0
        private set

    @Volatile
    var runningMaxSteps: Int = 0
        private set

    data class Params(
        val goal: String = "",
        val maxSteps: Int? = null,
        val answers: String = "",
        val resume: Boolean = false,
        val source: String = "chat",
        val overdrive: Boolean = false
    )

    private val READ_ONLY = setOf(
        "get_weather", "get_news", "live_rates", "web_search", "web_fetch",
        "translate_text", "translate_screen", "convert_units", "list_notes",
        "list_apps", "device_info", "screen_text", "screen_vision",
        "read_notifications", "wait", "camera_vision", "screenshot",
        "memory", "mood", "qr_code", "calendar", "agent_control",
        "termux_check", "termux_job", "read_sms", "contacts", "call_log",
        "location", "screen_time", "media_gallery", "scan_qr",
        "list_files", "read_file", "health_data",
        "permission_audit", "phishing_scan",
        "security_recon", "github", "visual_memory", "study", "portfolio", "travel",
        "relationship", "media_cast", "plugin_store", "medication",
        "weekly_review", "device_health", "expense_agent", "bill_agent",
        "health_agent", "relationship_agent"
    )

    private val VERIFY_TOOLS = setOf(
        "screen_text", "screenshot", "screen_vision", "list_notes", "list_apps",
        "device_info", "read_notifications", "calendar", "memory", "get_weather",
        "get_news", "web_search", "web_fetch", "live_rates", "translate_text",
        "convert_units", "wait", "termux_job", "read_sms", "contacts", "call_log",
        "location", "screen_time", "media_gallery",
        "list_files", "read_file", "health_data",
        "permission_audit", "phishing_scan",
        "security_recon", "github", "visual_memory", "study", "portfolio", "travel",
        "relationship", "media_cast", "plugin_store", "medication",
        "weekly_review", "device_health", "expense_agent", "bill_agent",
        "health_agent", "relationship_agent"
    )

    private val LONG_TOOLS = setOf("build_apk", "termux_run", "opencode", "pc_control")

    private val RETRYABLE = setOf(
        "get_weather", "get_news", "web_search", "web_fetch", "live_rates",
        "translate_text", "daily_briefing", "swarm", "council", "screen_vision"
    )

    private const val PLANNING_SYSTEM =
        "You are Nova's internal planning module for an autonomous phone agent. " +
            "Given the user's goal, decide the shortest practical plan of 2 to 6 subtasks that will complete it on the phone using tools. " +
            "If, and only if, the goal is critically ambiguous and cannot be completed sensibly without one or two short answers from the user " +
            "(for example which contact, app or date when there are many possibilities, or an unclear instruction), " +
            "put 1 or 2 concise questions in the clarify array and leave plan empty. " +
            "Do NOT ask questions when a sensible default exists or when the agent can discover the answer with tools like list_apps, list_notes, device_info, calendar, read_notifications or screen_text. " +
            "Write subtask titles in the user's language (Hindi, Hinglish or English). " +
            "Reply ONLY with valid JSON, no markdown and no extra text: {\"plan\":[\"subtask 1\",\"subtask 2\"],\"clarify\":[]}"

    private const val OVERDRIVE_PLANNING_SYSTEM =
        "You are Ultron's Overdrive mission planner. Break the objective into 3 to 8 concrete, ordered subtasks that a phone-control agent can execute autonomously with Ultron power tools (pilot screen control, vision, Termux/system ops, web intel, files). " +
            "Never ask the user questions: make sensible assumptions and proceed. Do not include routine assistant chores. " +
            "Write subtask titles in the user's language (Hindi, Hinglish or English). " +
            "Reply ONLY with valid JSON, no markdown and no extra text: {\"plan\":[\"subtask 1\",\"subtask 2\"],\"clarify\":[]}"

    private const val DELEGATED_PLANNING_SYSTEM =
        "You are Ultron's heavy-task planner taking over a complex task from Nova. Break the objective into 3 to 8 concrete, ordered subtasks that an autonomous phone agent can execute with Ultron power tools and Nova tools when needed. " +
            "Never ask the user questions: make sensible assumptions and proceed. Focus on completing the whole goal end-to-end, not just starting it. " +
            "Write subtask titles in the user's language (Hindi, Hinglish or English). " +
            "Reply ONLY with valid JSON, no markdown and no extra text: {\"plan\":[\"subtask 1\",\"subtask 2\"],\"clarify\":[]}"

    private const val VERIFY_SYSTEM =
        "You are Nova's internal self-verification module. " +
            "Your job is to independently check whether the original goal was truly and fully completed, using the provided read-only tools when needed. " +
            "Allowed checks: screen_text, screenshot, screen_vision, list_notes, list_apps, device_info, read_notifications, calendar, memory, get_weather, get_news, web_search, web_fetch, live_rates, translate_text, convert_units, wait, termux_job. " +
            "Never call tools that change the phone. " +
            "Call tools if you need evidence from the screen or data, then reply with ONLY one of these forms: " +
            "\"VERIFIED\" if all parts of the goal are clearly complete; " +
            "\"NOT VERIFIED: <one short reason>\" if something is missing, failed or uncertain. " +
            "Be strict but fair: if the trace and read-only evidence show the task was done, answer VERIFIED. " +
            "Reply in the same language as the user's goal."

    fun cancel(): Boolean {
        var any = false
        for (t in activeTokens) {
            t.cancel()
            any = true
        }
        return any
    }

    fun memoryBlock(ctx: Context): String {
        return try {
            val list = AgentStore.memories(ctx)
            if (list.isEmpty()) return ""
            val sb = StringBuilder("Recent agent tasks (for context; don't repeat them unless relevant):\n")
            for (m in list.takeLast(6)) {
                sb.append("- Goal: ").append(m.optString("goal").take(140))
                    .append(" -> ").append(m.optString("summary").take(220)).append('\n')
            }
            sb.toString().trim()
        } catch (_: Throwable) {
            ""
        }
    }

    fun control(context: Context, args: JSONObject): JSONObject {
        val ctx = context.applicationContext
        return when (args.optString("action").trim().lowercase().ifEmpty { "status" }) {
            "cancel" -> {
                if (cancel()) {
                    okJson("Agent cancel request bhej diya. Kuch seconds me ruk jayegi aur progress save ho jayega.")
                } else {
                    failJson("Koi agent abhi nahi chal raha.")
                }
            }
            "status" -> okJson(statusText(ctx))
            "clear" -> {
                AgentStore.clearCheckpoint(ctx)
                okJson("Saved agent checkpoint clear ho gaya.")
            }
            "resume" -> {
                val cp = AgentStore.loadCheckpoint(ctx)
                val goal = args.optString("goal").trim().ifEmpty { cp?.optString("goal").orEmpty() }
                if (cp == null && goal.isEmpty()) {
                    failJson("Resume ke liye koi saved agent task nahi hai.")
                } else {
                    run(ctx, Params(goal = goal, resume = true, answers = args.optString("answers"), source = "chat"))
                }
            }
            else -> failJson("Unknown agent_control action: ${args.optString("action")}")
        }
    }

    private fun statusText(ctx: Context): String {
        val sb = StringBuilder()
        if (running) {
            sb.append("Agent chal rahi hai: ").append(runningGoal ?: "(goal)")
                .append(" — step ").append(runningStep).append('/').append(runningMaxSteps)
        } else {
            sb.append("Agent abhi nahi chal rahi.")
        }
        val cp = AgentStore.loadCheckpoint(ctx)
        if (cp != null) {
            val cpPlan = cp.optJSONArray("plan")
            sb.append("\nSaved task: ").append(cp.optString("goal"))
            sb.append("\nState: ").append(cp.optString("state", "running"))
                .append(", steps: ").append(cp.optInt("steps", 0))
            if (cpPlan != null && cpPlan.length() > 0) {
                sb.append("\nPlan:\n").append(planText(cpPlan))
            }
        }
        val last = AgentStore.lastTrace(ctx)
        if (last != null && !running) {
            sb.append("\nLast run: ").append(last.optString("status"))
                .append(" — ").append(last.optString("summary").take(240))
        }
        return sb.toString()
    }

    fun run(context: Context, p: Params): JSONObject {
        val appCtx = context.applicationContext
        if (p.source == "chat" && !p.overdrive && !p.resume && p.answers.isBlank() &&
            HeavyTaskCore.isHeavy(p.goal, p.maxSteps ?: 0)
        ) {
            return UltronMission.delegate(appCtx, p.goal, p.maxSteps ?: 0)
        }
        val apiKey = Prefs.apiKey(appCtx)
        if (!LlmRouter.hasAnyProvider(appCtx)) {
            return failJson("Koi LLM API key set nahi hai. Nova Settings me Gemini, DeepSeek ya OpenRouter key daalo.")
        }
        if (!runLock.tryLock()) {
            val g = runningGoal
            return failJson("Another agent task is already running" + (if (g.isNullOrBlank()) "." else ": $g"))
        }
        val token = CancelToken()
        activeTokens.add(token)
        running = true
        UltronTaskAnimator.trigger(UltronTaskAnimator.CORE)
        runningGoal = p.goal.trim().ifEmpty { "Resume" }
        runningStep = 0
        runningMaxSteps = Prefs.agentMaxSteps(appCtx)
        try {
            return runLocked(appCtx, apiKey, p, token)
        } catch (t: Throwable) {
            saveFailureTrace(appCtx, p.goal, "Agent error: ${t.javaClass.simpleName}: ${t.message ?: "failed"}")
            return failJson("Agent error: ${t.javaClass.simpleName}: ${t.message ?: "failed"}")
        } finally {
            activeTokens.remove(token)
            running = false
            runningGoal = null
            runningStep = 0
            runningMaxSteps = 0
            AgentStore.touch(appCtx)
            runLock.unlock()
        }
    }

    private fun saveFailureTrace(ctx: Context, goal: String, message: String) {
        try {
            val now = System.currentTimeMillis()
            AgentStore.saveLastTrace(
                ctx,
                JSONObject()
                    .put("goal", goal)
                    .put("status", "failed")
                    .put("summary", message)
                    .put("plan", JSONArray())
                    .put("trace", JSONArray())
                    .put("startedAt", now)
                    .put("finishedAt", now)
                    .put("elapsedMs", 0)
                    .put("steps", 0)
                    .put("maxSteps", 0)
                    .put("verified", false)
                    .put("verifyNote", "")
                    .put("source", "chat")
                    .put("model", "")
            )
        } catch (_: Throwable) {
        }
    }

    private fun runLocked(ctx: Context, apiKey: String, p: Params, token: CancelToken): JSONObject {
        val now = System.currentTimeMillis()
        var cp = AgentStore.loadCheckpoint(ctx)
        var goal = p.goal.trim()
        var answers = p.answers.trim()

        if (cp != null) {
            val cpGoal = cp.optString("goal")
            val cpState = cp.optString("state")
            val reqGoal = goal
            val wantsResume = p.resume || reqGoal.isEmpty() || reqGoal == cpGoal || cpState == "awaiting_answers"
            if (!wantsResume) {
                cp = null
                AgentStore.clearCheckpoint(ctx)
            } else {
                goal = cpGoal
                if (cpState == "awaiting_answers" && answers.isEmpty() && reqGoal.isNotEmpty() && reqGoal != cpGoal) {
                    answers = reqGoal
                }
            }
        } else if (p.resume && goal.isEmpty()) {
            return failJson("Resume ke liye koi saved agent task nahi hai.")
        }
        if (goal.isEmpty()) return failJson("goal is required")

        val startedAt = cp?.optLong("startedAt", now) ?: now
        var plan = cp?.optJSONArray("plan")?.let { deepCopyArray(it) } ?: JSONArray()
        var contents = cp?.optJSONArray("contents")?.let { deepCopyArray(it) } ?: JSONArray()
        var trace = cp?.optJSONArray("trace")?.let { deepCopyArray(it) } ?: JSONArray()
        var persistedAnswers = cp?.optString("answers").orEmpty()
        var usedSideEffect = cp?.optBoolean("usedSideEffect", false) ?: false
        var modelHint = cp?.optString("modelHint")?.takeIf { it.isNotBlank() }
        var totalSteps = cp?.optInt("steps", 0) ?: 0
        var verifyAttempts = cp?.optInt("verifyAttempts", 0) ?: 0
        var clarifyQuestions: JSONArray? = cp?.optJSONArray("clarifyQuestions")?.let { deepCopyArray(it) }
        val source = cp?.optString("source").orEmpty().ifBlank { p.source }
        val delegated = source == "ultron_delegated"
        val cpState = cp?.optString("state").orEmpty()

        val maxStepsCap = if (p.overdrive) 120 else 50
        val maxSteps = (p.maxSteps ?: if (p.overdrive) 80 else Prefs.agentMaxSteps(ctx)).coerceIn(1, maxStepsCap)
        val quickMode = if (p.overdrive) false else Prefs.agentQuickMode(ctx)
        var sessionMaxSteps = maxSteps
        var sessionBudgetMs = (if (p.overdrive) 1800 else Prefs.agentTimeBudgetSec(ctx).coerceIn(30, 600)) * 1000L
        var sessionMaxApi = (maxSteps * 2 + 12).coerceAtMost(if (p.overdrive) 300 else 140)
        val runStart = System.currentTimeMillis()
        var sessionSteps = 0
        var apiCalls = 0
        val memoryText = listOf(
            MemoryStore.promptBlock(ctx, goal),
            memoryBlock(ctx)
        ).filter { it.isNotBlank() }.joinToString("\n\n")
        var agentDecls = agentDeclarations(goal, p.overdrive)
        val verifyDecls = verifyDeclarations()

        runningGoal = goal
        runningMaxSteps = sessionMaxSteps
        runningStep = 0

        fun elapsedMs(): Long = System.currentTimeMillis() - runStart

        fun traceObj(status: String, summary: String, verified: Boolean?, verifyNote: String, finishedAt: Long): JSONObject {
            return JSONObject()
                .put("goal", goal)
                .put("status", status)
                .put("summary", summary.take(1500))
                .put("plan", plan)
                .put("trace", trace)
                .put("startedAt", startedAt)
                .put("finishedAt", finishedAt)
                .put("elapsedMs", elapsedMs())
                .put("steps", totalSteps)
                .put("sessionSteps", sessionSteps)
                .put("maxSteps", sessionMaxSteps)
                .put("verified", verified ?: false)
                .put("verifyNote", verifyNote)
                .put("source", source)
                .put("model", modelHint ?: "")
                .put("running", false)
        }

        fun saveLast(status: String, summary: String, verified: Boolean?, verifyNote: String) {
            AgentStore.saveLastTrace(ctx, traceObj(status, summary, verified, verifyNote, System.currentTimeMillis()))
        }

        fun saveCp(state: String) {
            val obj = JSONObject()
                .put("goal", goal)
                .put("state", state)
                .put("plan", plan)
                .put("contents", contents)
                .put("trace", trace)
                .put("startedAt", startedAt)
                .put("steps", totalSteps)
                .put("usedSideEffect", usedSideEffect)
                .put("modelHint", modelHint ?: "")
                .put("verifyAttempts", verifyAttempts)
                .put("answers", persistedAnswers)
                .put("source", source)
                .put("updatedAt", System.currentTimeMillis())
            if (clarifyQuestions != null) obj.put("clarifyQuestions", clarifyQuestions)
            AgentStore.saveCheckpoint(ctx, obj)
            val runTrace = JSONObject()
                .put("goal", goal)
                .put("status", if (state == "awaiting_answers") "needs_input" else if (state == "paused") "paused" else "running")
                .put("summary", if (state == "awaiting_answers") "Needs clarification" else if (state == "paused") "Paused" else "Chal rahi hai…")
                .put("plan", plan)
                .put("trace", trace)
                .put("startedAt", startedAt)
                .put("finishedAt", System.currentTimeMillis())
                .put("elapsedMs", elapsedMs())
                .put("steps", totalSteps)
                .put("sessionSteps", sessionSteps)
                .put("maxSteps", sessionMaxSteps)
                .put("verified", false)
                .put("verifyNote", "")
                .put("source", source)
                .put("model", modelHint ?: "")
                .put("running", true)
            AgentStore.saveLastTrace(ctx, runTrace)
        }

        fun cancelledResult(): JSONObject {
            saveCp("paused")
            saveLast("cancelled", "Rok diya gaya ($totalSteps steps tak).", null, "")
            val msg = buildString {
                append("Agent rok diya gaya. Ab tak ").append(totalSteps).append(" step ho chuke hain.")
                val tt = traceText(trace, 20)
                if (tt.isNotBlank()) append("\n\nSteps:\n").append(tt)
                append("\n\nResume karne ke liye agent_task resume=true se bulao ya AGENT tab me RESUME dabao.")
            }
            return JSONObject()
                .put("ok", true)
                .put("result", msg)
                .put("cancelled", true)
                .put("can_resume", true)
                .put("steps", totalSteps)
                .put("plan", plan)
        }

        // Resume after clarification answers
        if (cp != null && cpState == "awaiting_answers") {
            if (answers.isEmpty()) {
                val qs = clarifyQuestions
                if (qs != null && qs.length() > 0) {
                    saveLast("needs_input", "Needs clarification", null, "")
                    return clarifyJson(qs)
                }
                clarifyQuestions = null
            } else {
                persistedAnswers = if (persistedAnswers.isBlank()) answers else persistedAnswers + "\n" + answers
                contents.put(
                    JSONObject().put("role", "user").put(
                        "parts",
                        JSONArray().put(
                            JSONObject().put("text", "User's answers to your clarifying questions:\n$answers")
                        )
                    )
                )
                clarifyQuestions = null
                saveCp("running")
            }
        }

        if (contents.length() == 0) {
            contents.put(
                JSONObject().put("role", "user").put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", goal))
                )
            )
        }

        // Planning / goal decomposition
        if (plan.length() == 0 && AgentSpeed.shouldSkipPlanning(goal, quickMode)) {
            plan.put(JSONObject().put("title", goal.take(200)).put("status", "pending"))
            saveCp("running")
        } else if (plan.length() == 0) {
            val planGoal = if (persistedAnswers.isBlank()) {
                goal
            } else {
                "$goal\n\nUser's answers to clarifying questions:\n$persistedAnswers"
            }
            apiCalls++
            val planningBase = when {
                p.overdrive && delegated -> DELEGATED_PLANNING_SYSTEM
                p.overdrive -> OVERDRIVE_PLANNING_SYSTEM
                else -> PLANNING_SYSTEM
            }
            val planningSys = planningBase + if (memoryText.isNotBlank()) "\n\n$memoryText" else ""
            val planningContents = JSONArray().put(
                JSONObject().put("role", "user").put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put("text", "Goal: $planGoal\n\nReply with JSON only.")
                    )
                )
            )
            val out = LlmRouter.generate(
                ctx,
                planningContents,
                planningSys,
                null,
                temperature = 0.3,
                maxTokens = 1024,
                modelHint = AgentSpeed.FAST_MODEL_HINT,
                token = token,
                primaryKey = apiKey,
                task = LlmRouteCore.TASK_AGENT
            )
            if (out.cancelled || token.isCancelled()) return cancelledResult()
            if (out.content != null) {
                val parsed = GeminiApi.parseLooseJson(GeminiApi.extractText(out.content))
                val qArr = parsed?.optJSONArray("clarify")
                val pArr = parsed?.optJSONArray("plan")
                val questions = mutableListOf<String>()
                if (qArr != null) {
                    for (i in 0 until qArr.length()) {
                        val q = qArr.optString(i).trim()
                        if (q.isNotEmpty()) questions.add(q.take(300))
                    }
                }
                val items = mutableListOf<String>()
                if (pArr != null) {
                    for (i in 0 until pArr.length()) {
                        val s = pArr.optString(i).trim()
                        if (s.isNotEmpty()) items.add(s.take(160))
                    }
                }
                if (questions.isNotEmpty() && Prefs.agentClarifyEnabled(ctx) && !p.overdrive) {
                    val qs = JSONArray()
                    questions.take(2).forEach { qs.put(it) }
                    clarifyQuestions = qs
                    plan = JSONArray()
                    saveCp("awaiting_answers")
                    saveLast("needs_input", "Needs clarification: " + questions.take(2).joinToString(" | "), null, "")
                    return clarifyJson(qs)
                }
                plan = JSONArray()
                for (item in items.take(8)) {
                    plan.put(JSONObject().put("title", item).put("status", "pending"))
                }
            }
            if (plan.length() == 0) {
                plan.put(JSONObject().put("title", goal.take(200)).put("status", "pending"))
            }
            saveCp("running")
        }

        agentDecls = agentDeclarations(goal + "\n" + planText(plan), p.overdrive)

        var finalText = ""
        var stopReason = ""
        var verified: Boolean? = null
        var verifyNote = ""
        var round = 0

        while (round < 2) {
            round++
            stopReason = ""
            finalText = ""

            while (true) {
                if (token.isCancelled()) {
                    stopReason = "cancelled"
                    break
                }
                if (sessionSteps >= sessionMaxSteps) {
                    stopReason = "steps"
                    break
                }
                if (elapsedMs() >= sessionBudgetMs) {
                    stopReason = "time"
                    break
                }
                if (apiCalls >= sessionMaxApi) {
                    stopReason = "api"
                    break
                }

                runningStep = sessionSteps
                runningMaxSteps = sessionMaxSteps
                val system = agentSystem(goal, plan, memoryText, p.overdrive, delegated)
                val out = LlmRouter.generate(
                    ctx,
                    contents,
                    system,
                    agentDecls,
                    temperature = 0.4,
                    maxTokens = 4096,
                    modelHint = AgentSpeed.stepModelHint(quickMode, modelHint),
                    token = token,
                    primaryKey = apiKey,
                    task = LlmRouteCore.TASK_AGENT
                )
                apiCalls++
                if (out.cancelled || token.isCancelled()) {
                    stopReason = "cancelled"
                    break
                }
                if (out.content == null) {
                    stopReason = "error:" + (out.error ?: "unknown error")
                    break
                }
                modelHint = out.model ?: modelHint
                val content = out.content
                contents.put(content)
                val parts = content.optJSONArray("parts")
                val textBuilder = StringBuilder()
                val calls = mutableListOf<Pair<String, JSONObject>>()
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val part = parts.optJSONObject(i) ?: continue
                        val piece = part.optString("text", "")
                        if (piece.isNotEmpty()) textBuilder.append(piece)
                        val fc = part.optJSONObject("functionCall") ?: continue
                        val nm = fc.optString("name", "")
                        if (nm.isEmpty()) continue
                        calls.add(nm to (fc.optJSONObject("args") ?: JSONObject()))
                    }
                }
                if (calls.isEmpty()) {
                    finalText = textBuilder.toString().trim()
                    break
                }

                val started = System.currentTimeMillis()
                val results = arrayOfNulls<JSONObject>(calls.size)
                val parallel = calls.size > 1 && calls.all { AgentSpeed.isParallelSafe(it.first) }
                if (parallel) {
                    val pool = Executors.newFixedThreadPool(calls.size)
                    val latch = CountDownLatch(calls.size)
                    for ((idx, call) in calls.withIndex()) {
                        pool.execute {
                            try {
                                results[idx] = executeCall(ctx, call.first, call.second, plan, token, "main")
                            } catch (t: Throwable) {
                                results[idx] = failJson("${t.javaClass.simpleName}: ${t.message ?: "failed"}")
                            } finally {
                                latch.countDown()
                            }
                        }
                    }
                    try {
                        latch.await(155, TimeUnit.SECONDS)
                    } catch (_: InterruptedException) {
                    }
                    pool.shutdownNow()
                    for (i in calls.indices) {
                        if (results[i] == null) results[i] = failJson("Tool timed out: ${calls[i].first}")
                    }
                } else {
                    for ((idx, call) in calls.withIndex()) {
                        if (token.isCancelled()) {
                            results[idx] = failJson("cancelled")
                            continue
                        }
                        results[idx] = try {
                            executeCall(ctx, call.first, call.second, plan, token, "main")
                        } catch (t: Throwable) {
                            failJson("${t.javaClass.simpleName}: ${t.message ?: "failed"}")
                        }
                    }
                }
                val elapsedStep = System.currentTimeMillis() - started
                if (calls.any { it.first in LONG_TOOLS }) {
                    sessionBudgetMs += elapsedStep
                }
                val respParts = JSONArray()
                for ((idx, call) in calls.withIndex()) {
                    val res = results[idx] ?: failJson("No result")
                    if (call.first != "update_plan") {
                        if (call.first !in READ_ONLY) usedSideEffect = true
                        recordTrace(
                            trace,
                            call.first,
                            call.second,
                            res,
                            if (calls.size == 1) elapsedStep else 0L,
                            "main"
                        )
                    }
                    respParts.put(
                        JSONObject().put(
                            "functionResponse",
                            JSONObject().put("name", call.first).put("response", res)
                        )
                    )
                }
                contents.put(JSONObject().put("role", "user").put("parts", respParts))
                sessionSteps++
                totalSteps++
                runningStep = sessionSteps
                if (token.isCancelled()) {
                    stopReason = "cancelled"
                    break
                }
                saveCp("running")
            }

            if (stopReason == "cancelled") return cancelledResult()
            if (stopReason.startsWith("error:")) {
                val err = stopReason.removePrefix("error:")
                saveCp("paused")
                saveLast("failed", "Step failed: $err", null, "")
                val msg = buildString {
                    append("Agent step failed: ").append(err)
                    append("\n\nCheckpoint saved hai; theek hone par agent_task resume=true se continue kar sakte ho.")
                    val tt = traceText(trace, 12)
                    if (tt.isNotBlank()) append("\n\nSteps:\n").append(tt)
                }
                return JSONObject()
                    .put("ok", false)
                    .put("error", msg)
                    .put("can_resume", true)
                    .put("steps", totalSteps)
                    .put("plan", plan)
            }

            if (finalText.isEmpty()) {
                if (stopReason == "steps" || stopReason == "time" || stopReason == "api") {
                    finalText = "Task paused after $totalSteps step(s) ($stopReason budget reached)."
                    if (apiCalls < sessionMaxApi && elapsedMs() < sessionBudgetMs) {
                        val closing = deepCopyArray(contents)
                        closing.put(
                            JSONObject().put("role", "user").put(
                                "parts",
                                JSONArray().put(
                                    JSONObject().put(
                                        "text",
                                        "Stop calling tools now. Give a short final summary in the user's language of what was completed so far and what is still pending."
                                    )
                                )
                            )
                        )
                        apiCalls++
                        val out = LlmRouter.generate(
                            ctx,
                            closing,
                            agentShortSystem(goal, plan),
                            JSONArray(),
                            temperature = 0.4,
                            maxTokens = 1024,
                            modelHint = AgentSpeed.stepModelHint(quickMode, modelHint),
                            token = token,
                            primaryKey = apiKey,
                            task = LlmRouteCore.TASK_AGENT
                        )
                        if (out.cancelled || token.isCancelled()) return cancelledResult()
                        val txt = GeminiApi.extractText(out.content).trim()
                        if (txt.isNotEmpty()) finalText = txt
                    }
                } else {
                    finalText = "Task completed with no final message."
                }
            }

            val pausedByBudget = stopReason == "steps" || stopReason == "time" || stopReason == "api"
            if (pausedByBudget) break

            val canVerify = AgentSpeed.shouldVerify(Prefs.agentVerifyEnabled(ctx), quickMode, usedSideEffect) &&
                verifyAttempts < 1 && stopReason.isEmpty() && !token.isCancelled()
            if (!canVerify) break

            val verdict = runVerify(
                ctx, apiKey, goal, plan, trace, finalText, memoryText, modelHint, token, verifyDecls
            ) {
                apiCalls++
            }
            if (token.isCancelled()) return cancelledResult()
            verifyAttempts++
            verified = verdict.first
            verifyNote = verdict.second
            if (verified == true) break
            if (round >= 2) break

            sessionMaxSteps += 6
            sessionBudgetMs += 60_000L
            sessionMaxApi += 12
            finalText = ""
            stopReason = ""
            contents.put(
                JSONObject().put("role", "user").put(
                    "parts",
                    JSONArray().put(
                        JSONObject().put(
                            "text",
                            "Self-verification found the task is not fully complete: $verifyNote\n" +
                                "Continue and fix these remaining issues using the tools, then finish with a short final summary."
                        )
                    )
                )
            )
            saveCp("running")
        }

        val pausedByBudget = stopReason == "steps" || stopReason == "time" || stopReason == "api"
        if (pausedByBudget) {
            saveCp("paused")
            val reasonText = when (stopReason) {
                "steps" -> "step limit ($sessionMaxSteps)"
                "time" -> "time limit (${sessionBudgetMs / 1000}s)"
                "api" -> "API call limit ($sessionMaxApi)"
                else -> stopReason
            }
            val msg = buildString {
                append(finalText.trim())
                append("\n\n⏸ Task paused: ").append(reasonText).append(" reached after ")
                    .append(totalSteps).append(" step(s). ")
                append("Resume karne ke liye agent_task resume=true se bulao ya AGENT tab me RESUME dabao.")
                val tt = traceText(trace, 30)
                if (tt.isNotBlank()) append("\n\nSteps:\n").append(tt)
            }
            saveLast("paused", finalText.trim().ifBlank { "Paused ($stopReason)" }, verified, verifyNote)
            AgentStore.addMemory(ctx, goal, finalText.trim(), true, verified)
            return JSONObject()
                .put("ok", true)
                .put("result", msg)
                .put("paused", true)
                .put("can_resume", true)
                .put("plan", plan)
                .put("steps", totalSteps)
                .put("elapsed_ms", elapsedMs())
        }

        for (i in 0 until plan.length()) {
            val item = plan.optJSONObject(i) ?: continue
            if (item.optString("status", "pending") == "pending") {
                item.put("status", if (verified == false) "pending" else "done")
            }
        }
        AgentStore.clearCheckpoint(ctx)
        val resultText = buildString {
            append(finalText.trim())
            if (verified == true) {
                append("\n\n✅ Self-verified")
            } else if (verified == false) {
                append("\n\n⚠️ Self-check: ").append(verifyNote)
            }
            val tt = traceText(trace, 40)
            if (tt.isNotBlank()) append("\n\nSteps:\n").append(tt)
        }
        saveLast("completed", finalText.trim(), verified, verifyNote)
        AgentStore.addMemory(ctx, goal, finalText.trim(), true, verified)
        return JSONObject()
            .put("ok", true)
            .put("result", resultText)
            .put("verified", verified ?: false)
            .put("plan", plan)
            .put("steps", totalSteps)
            .put("elapsed_ms", elapsedMs())
            .put("completed", true)
    }

    private fun runVerify(
        ctx: Context,
        apiKey: String,
        goal: String,
        plan: JSONArray,
        trace: JSONArray,
        finalText: String,
        memoryText: String,
        modelHint: String?,
        token: CancelToken,
        verifyDecls: JSONArray,
        onApiCall: () -> Unit
    ): Pair<Boolean?, String> {
        val vContents = JSONArray()
        val goalMsg = buildString {
            append("Original goal: ").append(goal).append("\n\n")
            append("Plan:\n").append(planText(plan)).append("\n\n")
            append("Agent's final summary:\n").append(finalText).append("\n\n")
            val tt = traceText(trace, 30)
            if (tt.isNotBlank()) append("Tool steps taken:\n").append(tt).append("\n\n")
            append("Verify now whether the original goal is truly and fully complete.")
        }
        vContents.put(
            JSONObject().put("role", "user").put(
                "parts",
                JSONArray().put(JSONObject().put("text", goalMsg))
            )
        )
        val system = VERIFY_SYSTEM + if (memoryText.isNotBlank()) "\n\n$memoryText" else ""
        var lastText = ""
        for (i in 0 until 4) {
            if (token.isCancelled()) return Pair(null, "cancelled")
            val out = LlmRouter.generate(
                ctx,
                vContents,
                system,
                verifyDecls,
                temperature = 0.2,
                maxTokens = 1024,
                modelHint = AgentSpeed.verificationModelHint(modelHint),
                token = token,
                primaryKey = apiKey,
                task = LlmRouteCore.TASK_AGENT
            )
            onApiCall()
            if (out.cancelled || token.isCancelled()) return Pair(null, "cancelled")
            if (out.content == null) return Pair(null, out.error ?: "verification failed")
            vContents.put(out.content)
            val parts = out.content.optJSONArray("parts")
            val tb = StringBuilder()
            val calls = mutableListOf<Pair<String, JSONObject>>()
            if (parts != null) {
                for (j in 0 until parts.length()) {
                    val part = parts.optJSONObject(j) ?: continue
                    val piece = part.optString("text", "")
                    if (piece.isNotEmpty()) tb.append(piece)
                    val fc = part.optJSONObject("functionCall") ?: continue
                    val nm = fc.optString("name", "")
                    if (nm.isEmpty()) continue
                    calls.add(nm to (fc.optJSONObject("args") ?: JSONObject()))
                }
            }
            if (calls.isEmpty()) {
                lastText = tb.toString().trim()
                break
            }
            val resp = JSONArray()
            for ((name, args) in calls) {
                val started = System.currentTimeMillis()
                val res = if (name in VERIFY_TOOLS) {
                    executeToolOnce(ctx, name, args, token)
                } else {
                    failJson("Tool '$name' is not allowed during verification. Use read-only checks only.")
                }
                recordTrace(trace, name, args, res, System.currentTimeMillis() - started, "verify")
                resp.put(
                    JSONObject().put(
                        "functionResponse",
                        JSONObject().put("name", name).put("response", res)
                    )
                )
            }
            vContents.put(JSONObject().put("role", "user").put("parts", resp))
        }
        val upper = lastText.uppercase()
        return if (upper.contains("NOT VERIFIED") || upper.contains("NOT_VERIFIED")) {
            val reason = lastText
                .substringAfter("NOT VERIFIED", lastText.substringAfter("NOT_VERIFIED", "incomplete"))
                .trim().trimStart(':', '-', ' ')
                .take(300)
            Pair(false, reason.ifBlank { "Verification found issues" })
        } else if (upper.contains("VERIFIED")) {
            Pair(true, "Verified")
        } else {
            Pair(null, lastText.take(200).ifBlank { "No clear verification answer" })
        }
    }

    private fun clarifyJson(qs: JSONArray): JSONObject {
        val list = mutableListOf<String>()
        for (i in 0 until qs.length()) {
            val q = qs.optString(i).trim()
            if (q.isNotEmpty()) list.add(q)
        }
        val numbered = list.mapIndexed { i, q -> "${i + 1}. $q" }.joinToString("\n")
        return JSONObject()
            .put("ok", true)
            .put(
                "result",
                "Nova ko shuru karne se pehle thodi info chahiye:\n$numbered\n\nAsk the user these questions briefly in their language. " +
                    "Then call agent_task again with the same goal, answers set to the user's reply, and resume=true."
            )
            .put("needs_clarification", true)
            .put("questions", qs)
    }

    private fun executeCall(
        ctx: Context,
        name: String,
        args: JSONObject,
        plan: JSONArray,
        token: CancelToken,
        phase: String
    ): JSONObject {
        if (name == "update_plan") {
            val idx = args.optInt("index", 0)
            val st = args.optString("status").trim().lowercase()
            if (idx < 1 || idx > plan.length()) {
                return failJson("Invalid plan index $idx (plan has ${plan.length()} steps)")
            }
            if (st != "done" && st != "skipped" && st != "failed") {
                return failJson("status must be done, skipped or failed")
            }
            val item = plan.optJSONObject(idx - 1) ?: return failJson("Plan step missing")
            item.put("status", st)
            return okJson("Plan step $idx marked $st.")
        }
        if (phase == "verify") {
            if (name !in VERIFY_TOOLS) {
                return failJson("Tool '$name' is not allowed during verification. Use read-only checks only.")
            }
            return executeToolOnce(ctx, name, args, token)
        }
        if (name == "agent_task" || name == "agent_control") {
            return failJson("Tool '$name' cannot be used inside agent mode.")
        }
        val policy = ToolPolicy.policy(ctx, name)
        if (policy == ToolPolicy.BLOCK) {
            return failJson("Tool '$name' is blocked by user settings. Do not use it; choose another approach or tell the user.")
        }
        if (policy == ToolPolicy.CONFIRM) {
            val allowed = confirmWithUser(ctx, name, args, token)
            if (!allowed) {
                return if (token.isCancelled()) failJson("cancelled")
                else failJson("User did not confirm '$name'. The action was skipped. Tell the user it was skipped; do not retry unless they ask.")
            }
        }
        return executeToolWithRetry(ctx, name, args, token)
    }

    private fun confirmWithUser(ctx: Context, name: String, args: JSONObject, token: CancelToken): Boolean {
        val summary = ToolPolicy.argsSummary(args)
        val latch = CountDownLatch(1)
        val answer = AtomicBoolean(false)
        val answered = AtomicBoolean(false)
        try {
            ConfirmBus.ask(name, summary) { allow ->
                if (answered.compareAndSet(false, true)) {
                    answer.set(allow)
                    latch.countDown()
                }
            }
        } catch (_: Throwable) {
            return false
        }
        val deadline = System.currentTimeMillis() + 120_000L
        while (System.currentTimeMillis() < deadline) {
            try {
                if (latch.await(250, TimeUnit.MILLISECONDS)) return answer.get()
            } catch (_: InterruptedException) {
                return false
            }
            if (token.isCancelled()) return false
        }
        return false
    }

    private fun executeToolWithRetry(
        ctx: Context,
        name: String,
        args: JSONObject,
        token: CancelToken
    ): JSONObject {
        val tries = if (name in RETRYABLE) 2 else 1
        var res = executeToolOnce(ctx, name, args, token)
        var attempt = 1
        while (!res.optBoolean("ok") && attempt < tries && !token.isCancelled() && !needsPermission(res)) {
            attempt++
            try {
                Thread.sleep(1200)
            } catch (_: InterruptedException) {
                break
            }
            if (token.isCancelled()) break
            res = executeToolOnce(ctx, name, args, token)
        }
        if (!res.optBoolean("ok") && !token.isCancelled()) {
            val hint = when (name) {
                "open_app" -> "Try list_apps to find the exact app name, or app_shortcut if it fits."
                "web_search" -> "Try a shorter or different query, or web_fetch a known site."
                "web_fetch" -> "Try another URL or web_search first."
                "screen_vision", "translate_screen" -> "Make sure Accessibility service is on; try screenshot or screen_text."
                else -> "Re-check the screen with screen_text or device_info, then try an alternative approach."
            }
            try {
                res.put("hint", hint)
            } catch (_: Throwable) {
            }
        }
        return res
    }

    private fun needsPermission(res: JSONObject): Boolean {
        val keys = res.keys()
        while (keys.hasNext()) {
            if (keys.next().startsWith("needs_")) return true
        }
        return false
    }

    private fun executeToolOnce(
        ctx: Context,
        name: String,
        args: JSONObject,
        token: CancelToken
    ): JSONObject {
        if (name == "agent_task" || name == "agent_control" || name == "ultron_task" || name == "update_plan") {
            return failJson("Tool '$name' cannot be used here.")
        }
        return try {
            if (name == "take_photo") {
                val front = args.optString("camera").trim().lowercase() == "front"
                val latch = CountDownLatch(1)
                val ref = AtomicReference(failJson("Camera did not respond"))
                CameraCapture.capture(ctx, front) { result ->
                    ref.set(result)
                    latch.countDown()
                }
                if (!latch.await(30, TimeUnit.SECONDS)) failJson("take_photo timed out") else ref.get()
            } else if (ToolRunner.isAsync(name)) {
                val latch = CountDownLatch(1)
                val ref = AtomicReference(failJson("Tool timed out: $name"))
                ToolRunner.executeAsync(ctx, name, args) { result ->
                    ref.set(result)
                    latch.countDown()
                }
                val maxWait = if (name in LONG_TOOLS) 1_000_000L else 150_000L
                var waited = 0L
                while (waited < maxWait) {
                    if (latch.await(300, TimeUnit.MILLISECONDS)) return ref.get()
                    waited += 300
                    if (token.isCancelled()) return failJson("cancelled")
                }
                failJson("$name timed out after ${maxWait / 1000}s")
            } else {
                ToolRunner.execute(ctx, name, args)
            }
        } catch (t: Throwable) {
            failJson("${t.javaClass.simpleName}: ${t.message ?: "failed"}")
        }
    }

    private fun agentDeclarations(query: String, includeMission: Boolean = false): JSONArray {
        val all = NovaTools.declarationsFor(query)
        val out = JSONArray()
        var hasMission = false
        for (i in 0 until all.length()) {
            val decl = all.optJSONObject(i) ?: continue
            val name = decl.optString("name")
            if (name == "agent_task" || name == "agent_control" || name == "ultron_task") continue
            if (name == "mission") hasMission = true
            out.put(decl)
        }
        if (includeMission && !hasMission) {
            declarationByName("mission")?.let { out.put(it) }
        }
        out.put(updatePlanDeclaration())
        return out
    }

    private fun declarationByName(name: String): JSONObject? {
        val all = NovaTools.declarations()
        for (i in 0 until all.length()) {
            val decl = all.optJSONObject(i) ?: continue
            if (decl.optString("name") == name) return decl
        }
        return null
    }

    private fun verifyDeclarations(): JSONArray {
        val all = NovaTools.declarations()
        val ultron = UltronSuite.isUltronMode()
        val out = JSONArray()
        for (i in 0 until all.length()) {
            val decl = all.optJSONObject(i) ?: continue
            val name = decl.optString("name")
            if (name in VERIFY_TOOLS && (!ultron || UltronSuite.isPowerTool(name))) out.put(decl)
        }
        return out
    }

    private fun updatePlanDeclaration(): JSONObject {
        val props = JSONObject()
            .put("index", JSONObject().put("type", "INTEGER").put("description", "1-based plan step number"))
            .put(
                "status",
                JSONObject().put("type", "STRING").put("description", "done, skipped or failed")
                    .put("enum", JSONArray().put("done").put("skipped").put("failed"))
            )
        return JSONObject()
            .put("name", "update_plan")
            .put(
                "description",
                "Mark a plan step as done, skipped or failed so progress stays accurate in Nova's AGENT tab. Call it as soon as a plan step is finished."
            )
            .put(
                "parameters",
                JSONObject().put("type", "OBJECT").put("properties", props)
                    .put("required", JSONArray().put("index").put("status"))
            )
    }

    private fun agentSystem(
        goal: String,
        plan: JSONArray,
        memoryText: String,
        overdrive: Boolean = false,
        delegated: Boolean = false
    ): String = buildString {
        append(NovaApp.appContext?.let { Prefs.personaPrompt(it) } ?: Prefs.PERSONA)
            .append("\n\n").append(Prefs.toolGuide(NovaApp.appContext))
        append(
            "\n\nYou are now in AUTONOMOUS AGENT MODE. Complete the user's goal step by step using the phone tools until it is fully done. " +
                "Do not ask the user questions and do not wait for confirmation; make sensible assumptions and proceed. " +
                "Stay focused on the goal; don't call mood or memory tools unless directly relevant. " +
                "Call tools one at a time unless several independent read-only tools are clearly needed together. " +
                "After each tool result, read it carefully and adjust your plan if something fails; try an alternative tool or approach instead of repeating the same failing call. " +
                "Use update_plan when a plan step is done, skipped or failed. " +
                "Before claiming success, self-verify: if the task changed the phone, check the result with read-only tools like screen_text, screen_vision, screenshot, list_notes, read_notifications or device_info. " +
                "Never call agent_task, agent_control or ultron_task inside agent mode. " +
                "When the goal is fully done, stop calling tools and reply with a short final summary in the user's language (Hindi, Hinglish or English) saying what you did and the result."
        )
        if (overdrive) {
            if (delegated) {
                append(
                    "\n\nULTRON HEAVY-TASK HANDOFF ACTIVE: Ultron's Overdrive engine has taken over this heavy task from Nova with up to 120 steps and 30 minutes. " +
                        "All Ultron power tools and Nova tools are available — use whichever completes the goal. Never ask the user questions — make sensible assumptions and keep going. " +
                        "For multi-step screen work start the pilot tool (action=start) and use its read/tap/type/swipe/vision actions, then stop it when done. " +
                        "Save important discoveries with mission action=note. Use termux_run/termux_job, opencode, files, web intel and vision when they help. " +
                        "If a tool fails, try an alternative approach instead of repeating it. Before finishing, verify the result and report a crisp summary as Ultron."
                )
            } else {
                append(
                    "\n\nULTRON OVERDRIVE MISSION ACTIVE: You are an autonomous Ultron mission with up to 120 steps and 30 minutes. " +
                        "Use only Ultron power tools; routine Nova tools are disabled. Never ask the user questions — make sensible assumptions and keep going. " +
                        "For multi-step screen work start the pilot tool (action=start) and use its read/tap/type/swipe/vision actions, then stop it when done. " +
                        "Save important discoveries with mission action=note. Use termux_run/termux_job, files, web intel and vision when they help. " +
                        "If a tool fails, try an alternative approach instead of repeating it. Before finishing, verify the result and report a crisp summary."
                )
            }
        }
        append("\n\nGOAL: ").append(goal)
        append("\n\nPLAN:\n").append(planText(plan))
        if (memoryText.isNotBlank()) append("\n\n").append(memoryText)
    }

    private fun agentShortSystem(goal: String, plan: JSONArray): String = buildString {
        append(NovaApp.appContext?.let { Prefs.personaPrompt(it) } ?: Prefs.PERSONA).append("\n\n")
        append("You are Nova in AUTONOMOUS AGENT MODE. Goal: ").append(goal)
        append("\nPlan:\n").append(planText(plan))
        append("\nStop calling tools now and reply with a short final summary in the user's language of what was completed and what is still pending.")
    }

    private fun planText(plan: JSONArray): String {
        val sb = StringBuilder()
        for (i in 0 until plan.length()) {
            val o = plan.optJSONObject(i) ?: continue
            val mark = when (o.optString("status", "pending")) {
                "done" -> "[x]"
                "skipped" -> "[-]"
                "failed" -> "[!]"
                "in_progress" -> "[~]"
                else -> "[ ]"
            }
            sb.append(mark).append(' ').append(i + 1).append(". ").append(o.optString("title")).append('\n')
        }
        return sb.toString().trim()
    }

    private fun traceText(trace: JSONArray, limit: Int = 30): String {
        if (trace.length() == 0) return ""
        val sb = StringBuilder()
        val start = (trace.length() - limit).coerceAtLeast(0)
        for (i in start until trace.length()) {
            val o = trace.optJSONObject(i) ?: continue
            val ok = o.optBoolean("ok")
            sb.append("- ").append(o.optString("name")).append(if (ok) " → ok" else " → error")
            val ms = o.optLong("ms", 0)
            if (ms > 0) sb.append(" (").append(ms).append("ms)")
            sb.append('\n')
        }
        return sb.toString().trim()
    }

    private fun recordTrace(
        trace: JSONArray,
        name: String,
        args: JSONObject,
        res: JSONObject,
        ms: Long,
        phase: String
    ) {
        try {
            val resultText = if (res.optBoolean("ok")) res.optString("result") else res.optString("error")
            trace.put(
                JSONObject()
                    .put("name", name)
                    .put("args", ToolPolicy.argsSummary(args, 180))
                    .put("ok", res.optBoolean("ok"))
                    .put("ms", ms)
                    .put("phase", phase)
                    .put("result", resultText.replace(Regex("\\s+"), " ").trim().take(240))
            )
            while (trace.length() > 120) trace.remove(0)
        } catch (_: Throwable) {
        }
    }

    private fun deepCopyArray(arr: JSONArray): JSONArray = try {
        JSONArray(arr.toString())
    } catch (_: Throwable) {
        JSONArray()
    }

    private fun okJson(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun failJson(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)
}
