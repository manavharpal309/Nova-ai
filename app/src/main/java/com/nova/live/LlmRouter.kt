package com.nova.live

import android.content.Context
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

object LlmRouter {

    private val JSON = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .callTimeout(110, TimeUnit.SECONDS)
            .build()
    }

    private val geminiStart = AtomicInteger(0)
    private const val COOLDOWN_MS = 60_000L
    private val cooldowns = ConcurrentHashMap<String, Long>()

    private fun appCtx(context: Context?): Context? =
        context?.applicationContext ?: NovaApp.appContext

    fun hasAnyProvider(context: Context?): Boolean {
        val ctx = appCtx(context) ?: return false
        if (geminiKeys(ctx).isNotEmpty()) return true
        if (Prefs.deepseekEnabled(ctx) && Prefs.deepseekKey(ctx).isNotBlank()) return true
        if (Prefs.openrouterEnabled(ctx) && Prefs.openrouterKey(ctx).isNotBlank() && Prefs.openrouterModel(ctx).isNotBlank()) return true
        return false
    }

    fun providerSummary(context: Context?): String {
        val ctx = appCtx(context) ?: return "none"
        val out = mutableListOf<String>()
        if (geminiKeys(ctx).isNotEmpty()) out.add("Gemini")
        if (Prefs.deepseekEnabled(ctx) && Prefs.deepseekKey(ctx).isNotBlank()) out.add("DeepSeek")
        if (Prefs.openrouterEnabled(ctx) && Prefs.openrouterKey(ctx).isNotBlank() && Prefs.openrouterModel(ctx).isNotBlank()) out.add("OpenRouter")
        return out.joinToString(", ").ifEmpty { "none" }
    }

    fun geminiKeys(ctx: Context, primaryOverride: String? = null): List<String> {
        val keys = mutableListOf<String>()
        val primary = primaryOverride?.trim().orEmpty().ifEmpty { Prefs.apiKey(ctx).trim() }
        if (primary.isNotEmpty()) keys.add(primary)
        keys.addAll(Prefs.extraGeminiKeys(ctx))
        return keys.distinct()
    }

    fun generate(
        context: Context?,
        contents: JSONArray,
        system: String,
        declarations: JSONArray?,
        temperature: Double = 0.4,
        maxTokens: Int = 4096,
        modelHint: String? = null,
        token: CancelToken? = null,
        primaryKey: String? = null,
        task: String = LlmRouteCore.TASK_TEXT
    ): GeminiApi.Outcome {
        val ctx = appCtx(context)
            ?: return GeminiApi.Outcome(null, "App context unavailable", null)
        val errors = mutableListOf<String>()
        if (token?.isCancelled() == true) return GeminiApi.Outcome(null, "cancelled", null, true)

        val keys = geminiKeys(ctx, primaryKey)
        val dsKey = if (Prefs.deepseekEnabled(ctx)) Prefs.deepseekKey(ctx).trim() else ""
        val orKey = if (Prefs.openrouterEnabled(ctx)) Prefs.openrouterKey(ctx).trim() else ""
        val orModel = Prefs.openrouterModel(ctx).trim()
        val orReady = orKey.isNotEmpty() && orModel.isNotEmpty()

        val freeOnly = Prefs.llmFreeOnly(ctx)
        val paidToday = UsageStats.todayPaidTokens(ctx)
        val budgetReached = LlmRouteCore.budgetExhausted(paidToday, Prefs.llmDailyTokenBudget(ctx).toLong())
        val decision = LlmRouteCore.route(
            task = task,
            providers = LlmRouteCore.Providers(
                gemini = keys.isNotEmpty(),
                deepseek = dsKey.isNotEmpty(),
                openrouter = orReady,
                openRouterModel = orModel
            ),
            freeOnly = freeOnly,
            paidBudgetExhausted = budgetReached
        )
        if (decision.order.isEmpty()) {
            val msg = when {
                decision.skipped.isNotEmpty() ->
                    "No LLM provider available — " + decision.skipped.joinToString("; ")
                else -> "No LLM provider configured. Add a Gemini, DeepSeek or OpenRouter key in Nova Settings."
            }
            return GeminiApi.Outcome(null, msg, null)
        }

        val hasOtherProvider = decision.order.any { it != LlmRouteCore.GEMINI }
        for (provider in decision.order) {
            if (token?.isCancelled() == true) return GeminiApi.Outcome(null, "cancelled", null, true)
            when (provider) {
                LlmRouteCore.GEMINI -> {
                    val start = ((geminiStart.get() % keys.size) + keys.size) % keys.size
                    val rotated = (0 until keys.size).map { keys[(start + it) % keys.size] }
                    val ordered = rotated.sortedBy { if (isCooling("gemini:${it.hashCode()}")) 1 else 0 }
                    val nonCooling = ordered.filterNot { isCooling("gemini:${it.hashCode()}") }
                    val tryKeys = if (nonCooling.isEmpty() && hasOtherProvider) emptyList() else ordered
                    for (key in tryKeys) {
                        if (token?.isCancelled() == true) return GeminiApi.Outcome(null, "cancelled", null, true)
                        val hint = modelHint?.takeIf { it.startsWith("gemini", ignoreCase = true) }
                        val out = GeminiApi.generate(key, contents, system, declarations, temperature, maxTokens, hint, token)
                        val realIdx = keys.indexOf(key)
                        if (out.content != null) {
                            if (realIdx >= 0) geminiStart.set(realIdx)
                            clearCooling("gemini:${key.hashCode()}")
                            return out
                        }
                        if (out.cancelled || token?.isCancelled() == true) {
                            return GeminiApi.Outcome(null, "cancelled", null, true)
                        }
                        val err = out.error ?: "unknown error"
                        errors.add("Gemini: $err")
                        val coolId = "gemini:${key.hashCode()}"
                        if (isQuotaLike(err)) markCooling(coolId)
                        if (realIdx >= 0 && keys.size > 1) geminiStart.set((realIdx + 1) % keys.size)
                    }
                }
                LlmRouteCore.DEEPSEEK -> {
                    val out = openAiGenerate(
                        provider = LlmRouteCore.DEEPSEEK,
                        baseUrl = "https://api.deepseek.com/v1",
                        apiKey = dsKey,
                        model = "deepseek-chat",
                        contents = contents,
                        system = system,
                        declarations = declarations,
                        temperature = temperature,
                        maxTokens = maxTokens,
                        token = token
                    )
                    if (out.content != null) return out
                    if (out.cancelled || token?.isCancelled() == true) {
                        return GeminiApi.Outcome(null, "cancelled", null, true)
                    }
                    errors.add("DeepSeek: ${out.error ?: "failed"}")
                }
                LlmRouteCore.OPENROUTER -> {
                    val out = openAiGenerate(
                        provider = LlmRouteCore.OPENROUTER,
                        baseUrl = "https://openrouter.ai/api/v1",
                        apiKey = orKey,
                        model = orModel,
                        contents = contents,
                        system = system,
                        declarations = declarations,
                        temperature = temperature,
                        maxTokens = maxTokens,
                        token = token
                    )
                    if (out.content != null) return out
                    if (out.cancelled || token?.isCancelled() == true) {
                        return GeminiApi.Outcome(null, "cancelled", null, true)
                    }
                    errors.add("OpenRouter: ${out.error ?: "failed"}")
                }
            }
        }

        if (decision.skipped.isNotEmpty()) {
            errors.add("Skipped: " + decision.skipped.joinToString("; "))
        }
        val combined = errors.joinToString(" | ")
            .ifEmpty { "No LLM provider configured. Add a Gemini, DeepSeek or OpenRouter key in Nova Settings." }
        return GeminiApi.Outcome(null, combined, null)
    }

    fun generateText(
        context: Context?,
        prompt: String,
        maxTokens: Int = 2048,
        task: String = LlmRouteCore.TASK_TEXT
    ): String {
        val ctx = appCtx(context) ?: throw IllegalStateException("App context unavailable")
        val contents = JSONArray().put(
            JSONObject().put("role", "user").put(
                "parts",
                JSONArray().put(JSONObject().put("text", prompt))
            )
        )
        val out = generate(
            ctx,
            contents,
            system = "",
            declarations = null,
            temperature = 0.3,
            maxTokens = maxTokens,
            task = task
        )
        val text = GeminiApi.extractText(out.content).trim()
        if (text.isNotEmpty()) return text
        throw IllegalStateException(out.error ?: "empty response")
    }

    private fun openAiGenerate(
        provider: String,
        baseUrl: String,
        apiKey: String,
        model: String,
        contents: JSONArray,
        system: String,
        declarations: JSONArray?,
        temperature: Double,
        maxTokens: Int,
        token: CancelToken?
    ): GeminiApi.Outcome {
        var call: Call? = null
        return try {
            val payload = JSONObject()
                .put("model", model)
                .put("messages", toOpenAiMessages(contents, system))
                .put("temperature", temperature)
                .put("max_tokens", maxTokens)
            if (declarations != null && declarations.length() > 0) {
                payload.put("tools", toOpenAiTools(declarations))
            }
            val url = baseUrl.trimEnd('/') + "/chat/completions"
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $apiKey")
                .header("Content-Type", "application/json")
                .post(payload.toString().toRequestBody(JSON))
                .build()
            if (token?.isCancelled() == true) return GeminiApi.Outcome(null, "cancelled", null, true)
            val newCall = client.newCall(request)
            call = newCall
            token?.activeCall = newCall
            newCall.execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    UsageStats.record(NovaApp.appContext, provider, false)
                    val message = try {
                        val json = JSONObject(raw)
                        json.optJSONObject("error")?.optString("message")?.ifBlank { null }
                            ?: json.optString("error").ifBlank { null }
                    } catch (_: Throwable) {
                        null
                    }
                    return GeminiApi.Outcome(null, message ?: "HTTP ${response.code}", null)
                }
                val json = JSONObject(raw)
                val usage = json.optJSONObject("usage")
                val promptTokens = usage?.optInt("prompt_tokens", 0) ?: 0
                val completionTokens = usage?.optInt("completion_tokens", 0) ?: 0
                val totalTokens = usage?.optInt("total_tokens", 0) ?: (promptTokens + completionTokens)
                val choice = json.optJSONArray("choices")?.optJSONObject(0)
                val msg = choice?.optJSONObject("message")
                if (msg == null) {
                    UsageStats.record(NovaApp.appContext, provider, false, promptTokens, completionTokens, totalTokens)
                    val err = json.optJSONObject("error")?.optString("message")
                    return GeminiApi.Outcome(null, err?.ifBlank { null } ?: "empty response", null)
                }
                val parts = JSONArray()
                if (!msg.isNull("content")) {
                    val text = msg.optString("content", "").trim()
                    if (text.isNotEmpty()) parts.put(JSONObject().put("text", text))
                }
                val toolCalls = msg.optJSONArray("tool_calls")
                if (toolCalls != null) {
                    for (i in 0 until toolCalls.length()) {
                        val tc = toolCalls.optJSONObject(i) ?: continue
                        val fn = tc.optJSONObject("function") ?: continue
                        val name = fn.optString("name", "").trim()
                        if (name.isEmpty()) continue
                        val args = try {
                            JSONObject(fn.optString("arguments", "{}").ifBlank { "{}" })
                        } catch (_: Throwable) {
                            JSONObject()
                        }
                        parts.put(
                            JSONObject().put(
                                "functionCall",
                                JSONObject().put("name", name).put("args", args)
                            )
                        )
                    }
                }
                if (parts.length() == 0) {
                    UsageStats.record(NovaApp.appContext, provider, false, promptTokens, completionTokens, totalTokens)
                    val finish = choice?.optString("finish_reason").orEmpty()
                    return GeminiApi.Outcome(
                        null,
                        "empty response" + if (finish.isNotEmpty()) " ($finish)" else "",
                        null
                    )
                }
                val content = JSONObject().put("role", "model").put("parts", parts)
                UsageStats.record(NovaApp.appContext, provider, true, promptTokens, completionTokens, totalTokens)
                GeminiApi.Outcome(content, null, model)
            }
        } catch (t: Throwable) {
            if (token?.isCancelled() == true) GeminiApi.Outcome(null, "cancelled", null, true)
            else {
                UsageStats.record(NovaApp.appContext, provider, false)
                GeminiApi.Outcome(null, t.message ?: t.javaClass.simpleName, null)
            }
        } finally {
            if (token?.activeCall === call) token?.activeCall = null
        }
    }

    private fun toOpenAiMessages(contents: JSONArray, system: String): JSONArray {
        val messages = JSONArray()
        if (system.isNotBlank()) {
            messages.put(JSONObject().put("role", "system").put("content", system))
        }
        var idCounter = 0
        val pendingIds = mutableMapOf<String, ArrayDeque<String>>()
        for (i in 0 until contents.length()) {
            val msg = contents.optJSONObject(i) ?: continue
            val role = msg.optString("role", "user")
            val parts = msg.optJSONArray("parts") ?: continue
            if (role == "model") {
                val text = StringBuilder()
                val toolCalls = JSONArray()
                for (j in 0 until parts.length()) {
                    val part = parts.optJSONObject(j) ?: continue
                    val piece = part.optString("text", "")
                    if (piece.isNotEmpty()) text.append(piece)
                    val fc = part.optJSONObject("functionCall") ?: continue
                    val name = fc.optString("name", "").trim()
                    if (name.isEmpty()) continue
                    val id = "call_${++idCounter}"
                    pendingIds.getOrPut(name) { ArrayDeque() }.addLast(id)
                    val args = fc.optJSONObject("args") ?: JSONObject()
                    toolCalls.put(
                        JSONObject()
                            .put("id", id)
                            .put("type", "function")
                            .put(
                                "function",
                                JSONObject().put("name", name).put("arguments", args.toString())
                            )
                    )
                }
                if (toolCalls.length() > 0) {
                    val outMsg = JSONObject().put("role", "assistant").put("tool_calls", toolCalls)
                    if (text.isNotEmpty()) outMsg.put("content", text.toString())
                    messages.put(outMsg)
                } else if (text.isNotEmpty()) {
                    messages.put(JSONObject().put("role", "assistant").put("content", text.toString()))
                }
            } else {
                val text = StringBuilder()
                val toolMessages = mutableListOf<JSONObject>()
                for (j in 0 until parts.length()) {
                    val part = parts.optJSONObject(j) ?: continue
                    val piece = part.optString("text", "")
                    if (piece.isNotEmpty()) text.append(piece)
                    val fr = part.optJSONObject("functionResponse") ?: continue
                    val name = fr.optString("name", "")
                    val resp = fr.optJSONObject("response") ?: JSONObject()
                    val id = pendingIds[name]?.removeFirstOrNull() ?: "call_${name.ifBlank { "unknown" }}"
                    toolMessages.add(
                        JSONObject()
                            .put("role", "tool")
                            .put("tool_call_id", id)
                            .put("content", resp.toString())
                    )
                }
                for (tm in toolMessages) messages.put(tm)
                if (text.isNotEmpty()) {
                    messages.put(JSONObject().put("role", "user").put("content", text.toString()))
                }
            }
        }
        return messages
    }

    private fun toOpenAiTools(declarations: JSONArray): JSONArray {
        val tools = JSONArray()
        for (i in 0 until declarations.length()) {
            val decl = declarations.optJSONObject(i) ?: continue
            val name = decl.optString("name", "").trim()
            if (name.isEmpty()) continue
            val fn = JSONObject().put("name", name)
            val desc = decl.optString("description", "")
            if (desc.isNotBlank()) fn.put("description", desc)
            val params = decl.optJSONObject("parameters")
            if (params != null) fn.put("parameters", convertSchema(params))
            tools.put(JSONObject().put("type", "function").put("function", fn))
        }
        return tools
    }

    private fun convertSchema(src: JSONObject): JSONObject {
        val out = JSONObject()
        val keys = src.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            when (val value = src.opt(key)) {
                is String -> out.put(key, if (key == "type") value.lowercase() else value)
                is JSONObject -> out.put(key, convertSchema(value))
                is JSONArray -> {
                    val arr = JSONArray()
                    for (i in 0 until value.length()) {
                        val item = value.opt(i)
                        if (item is JSONObject) arr.put(convertSchema(item)) else arr.put(item)
                    }
                    out.put(key, arr)
                }
                else -> out.put(key, value)
            }
        }
        return out
    }

    private fun isCooling(id: String): Boolean {
        val until = cooldowns[id] ?: return false
        if (until <= System.currentTimeMillis()) {
            cooldowns.remove(id)
            return false
        }
        return true
    }

    private fun markCooling(id: String) {
        cooldowns[id] = System.currentTimeMillis() + COOLDOWN_MS
    }

    private fun clearCooling(id: String) {
        cooldowns.remove(id)
    }

    private fun isQuotaLike(err: String): Boolean {
        val l = err.lowercase()
        return l.contains("quota") || l.contains("429") || l.contains("resource_exhausted") ||
            l.contains("rate limit") || l.contains("rate-limit") || l.contains("too many requests")
    }
}
