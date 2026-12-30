package com.nova.live

import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class CancelToken {
    val cancelled = AtomicBoolean(false)
    @Volatile
    var activeCall: Call? = null

    fun cancel() {
        cancelled.set(true)
        try {
            activeCall?.cancel()
        } catch (_: Throwable) {
        }
    }

    fun isCancelled(): Boolean = cancelled.get()
}

object GeminiApi {
    private val JSON = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .callTimeout(75, TimeUnit.SECONDS)
            .build()
    }

    data class Outcome(
        val content: JSONObject?,
        val error: String?,
        val model: String?,
        val cancelled: Boolean = false
    )

    fun generate(
        apiKey: String,
        contents: JSONArray,
        system: String,
        declarations: JSONArray?,
        temperature: Double = 0.4,
        maxTokens: Int = 4096,
        modelHint: String? = null,
        token: CancelToken? = null
    ): Outcome {
        val candidates = buildList {
            if (!modelHint.isNullOrEmpty()) add(modelHint)
            addAll(ScreenVision.modelCandidates(apiKey))
        }.distinct()
        var lastError = "unknown error"
        var tried = 0
        for (model in candidates) {
            if (tried >= 3) break
            if (token?.isCancelled() == true) return Outcome(null, "cancelled", null, true)
            tried++
            val out = generateOnce(apiKey, model, contents, system, declarations, temperature, maxTokens, token)
            if (out.content != null) return out
            if (out.cancelled || token?.isCancelled() == true) {
                return Outcome(null, "cancelled", null, true)
            }
            lastError = out.error ?: "unknown error"
            val lower = lastError.lowercase()
            val retryWithNextModel = lower.contains("not found") || lower.contains("not supported") ||
                lower.contains("invalid model") || lower.contains("404") ||
                lower.contains("quota") || lower.contains("429") ||
                lower.contains("resource_exhausted") || lower.contains("rate limit") ||
                lower.contains("rate-limit") || lower.contains("too many requests")
            val fatal = lower.contains("api key") || lower.contains("api_key") ||
                lower.contains("permission") || lower.contains("billing") ||
                lower.contains("blocked") || lower.contains("safety")
            if (fatal || (!retryWithNextModel && tried >= 1)) {
                return Outcome(null, lastError, null)
            }
        }
        return Outcome(null, lastError, null)
    }

    private fun generateOnce(
        apiKey: String,
        model: String,
        contents: JSONArray,
        system: String,
        declarations: JSONArray?,
        temperature: Double,
        maxTokens: Int,
        token: CancelToken?
    ): Outcome {
        var call: Call? = null
        return try {
            val payload = JSONObject()
                .put(
                    "systemInstruction",
                    JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system)))
                )
                .put("contents", contents)
                .put(
                    "generationConfig",
                    JSONObject().put("temperature", temperature).put("maxOutputTokens", maxTokens)
                )
            if (declarations != null && declarations.length() > 0) {
                payload.put(
                    "tools",
                    JSONArray().put(JSONObject().put("functionDeclarations", declarations))
                )
            }
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            val request = Request.Builder()
                .url(url)
                .header("x-goog-api-key", apiKey)
                .post(payload.toString().toRequestBody(JSON))
                .build()
            if (token?.isCancelled() == true) return Outcome(null, "cancelled", null, true)
            val newCall = client.newCall(request)
            call = newCall
            token?.activeCall = newCall
            newCall.execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    UsageStats.record(NovaApp.appContext, "Gemini", false)
                    val message = try {
                        JSONObject(raw).optJSONObject("error")?.optString("message")
                    } catch (_: Throwable) {
                        null
                    }
                    return Outcome(null, message?.ifBlank { null } ?: "HTTP ${response.code}", null)
                }
                val json = JSONObject(raw)
                val usage = json.optJSONObject("usageMetadata")
                val promptTokens = usage?.optInt("promptTokenCount", 0) ?: 0
                val completionTokens = usage?.optInt("candidatesTokenCount", 0) ?: 0
                val totalTokens = usage?.optInt("totalTokenCount", 0) ?: (promptTokens + completionTokens)
                val candidate = json.optJSONArray("candidates")?.optJSONObject(0)
                val content = candidate?.optJSONObject("content")
                if (content == null) {
                    UsageStats.record(NovaApp.appContext, "Gemini", false, promptTokens, completionTokens, totalTokens)
                    val blocked = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                    val finish = candidate?.optString("finishReason").orEmpty()
                    val why = when {
                        blocked.isNotEmpty() -> "blocked: $blocked"
                        finish.isNotEmpty() -> "finish: $finish"
                        else -> "empty response"
                    }
                    return Outcome(null, why, null)
                }
                val parts = content.optJSONArray("parts")
                if (parts == null || parts.length() == 0) {
                    UsageStats.record(NovaApp.appContext, "Gemini", false, promptTokens, completionTokens, totalTokens)
                    return Outcome(null, "empty content", null)
                }
                UsageStats.record(NovaApp.appContext, "Gemini", true, promptTokens, completionTokens, totalTokens)
                Outcome(content, null, model)
            }
        } catch (t: Throwable) {
            if (token?.isCancelled() == true) Outcome(null, "cancelled", null, true)
            else {
                UsageStats.record(NovaApp.appContext, "Gemini", false)
                Outcome(null, t.message ?: t.javaClass.simpleName, null)
            }
        } finally {
            if (token?.activeCall === call) token?.activeCall = null
        }
    }

    fun extractText(content: JSONObject?): String {
        if (content == null) return ""
        val sb = StringBuilder()
        val parts = content.optJSONArray("parts") ?: return ""
        for (i in 0 until parts.length()) {
            val piece = parts.optJSONObject(i)?.optString("text", "").orEmpty()
            if (piece.isNotEmpty()) sb.append(piece)
        }
        return sb.toString()
    }

    fun parseLooseJson(text: String): JSONObject? {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            JSONObject(text.substring(start, end + 1))
        } catch (_: Throwable) {
            null
        }
    }
}
