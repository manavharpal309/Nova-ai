package com.nova.live

import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object ScreenVision {

    private val JSON = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .callTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val worker = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var cachedModel: String? = null

    private val fallbackModels = listOf(
        "gemini-flash-latest",
        "gemini-3.8-flash",
        "gemini-2.5-flash",
        "gemini-2.5-flash-lite",
        "gemini-2.0-flash",
        "gemini-1.5-flash"
    )

    fun modelCandidates(apiKey: String): List<String> {
        val preferred = cachedModel ?: resolveModel(apiKey).also { cachedModel = it }
        return linkedSetOf(preferred).apply { addAll(fallbackModels) }.toList()
    }

    private data class GenOutcome(val text: String?, val error: String)

    fun analyze(context: Context, question: String, callback: (JSONObject) -> Unit) {
        val appCtx = context.applicationContext
        val svc = NovaAccessibilityService.instance
        if (!NovaAccessibilityService.isEnabled(appCtx) || svc == null) {
            callback(needsAccessibility())
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            callback(fail("Screen vision needs Android 11 or newer with Nova accessibility enabled."))
            return
        }
        svc.captureScreen { bitmap, error ->
            if (bitmap == null) {
                callback(fail(error ?: "Screen capture failed"))
                return@captureScreen
            }
            val prompt = if (question.isBlank()) {
                "You are looking at the user's phone screen. Briefly describe what is on the screen and mention the most important content. Reply in the user's language (Hindi, Hinglish or English), concisely."
            } else {
                "The user is looking at their phone screen and asks: \"$question\". Use this screenshot to answer accurately and concisely in the user's language (Hindi, Hinglish or English)."
            }
            worker.execute {
                val result = try {
                    val apiKey = Prefs.apiKey(appCtx)
                    if (LlmRouter.geminiKeys(appCtx).isEmpty()) {
                        throw IllegalStateException("Vision ke liye Gemini API key chahiye (Nova Settings).")
                    }
                    ok(callGemini(apiKey, prompt, bitmap))
                } catch (t: Throwable) {
                    fail("Screen vision failed: ${t.message ?: t.javaClass.simpleName}")
                } finally {
                    try {
                        bitmap.recycle()
                    } catch (_: Throwable) {
                    }
                }
                main.post { callback(result) }
            }
        }
    }

    fun translate(context: Context, language: String, callback: (JSONObject) -> Unit) {
        val appCtx = context.applicationContext
        val svc = NovaAccessibilityService.instance
        if (!NovaAccessibilityService.isEnabled(appCtx) || svc == null) {
            callback(needsAccessibility())
            return
        }
        val target = language.trim().ifEmpty { "Hindi" }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || LlmRouter.geminiKeys(appCtx).isEmpty()) {
            translateText(appCtx, svc, target, callback)
            return
        }
        svc.captureScreen { bitmap, error ->
            if (bitmap == null) {
                val text = try {
                    svc.screenText()
                } catch (_: Throwable) {
                    ""
                }
                if (text.isNotBlank()) {
                    translateText(appCtx, svc, target, callback)
                } else {
                    callback(fail(error ?: "Screen capture failed and no screen text was readable"))
                }
                return@captureScreen
            }
            val prompt = "Read all the text visible on this phone screen and translate it into $target. " +
                "Preserve the layout with line breaks. Reply with only the translated text."
            worker.execute {
                val result = try {
                    val apiKey = Prefs.apiKey(appCtx)
                    if (LlmRouter.geminiKeys(appCtx).isEmpty()) {
                        throw IllegalStateException("Vision ke liye Gemini API key chahiye (Nova Settings).")
                    }
                    ok(callGemini(apiKey, prompt, bitmap))
                } catch (t: Throwable) {
                    fail("Screen translate failed: ${t.message ?: t.javaClass.simpleName}")
                } finally {
                    try {
                        bitmap.recycle()
                    } catch (_: Throwable) {
                    }
                }
                main.post { callback(result) }
            }
        }
    }

    fun locate(context: Context, description: String, callback: (JSONObject) -> Unit) {
        val appCtx = context.applicationContext
        val desc = description.trim()
        if (desc.isEmpty()) {
            callback(fail("describe is required: kis element par tap karna hai batao."))
            return
        }
        val svc = NovaAccessibilityService.instance
        if (!NovaAccessibilityService.isEnabled(appCtx) || svc == null) {
            callback(needsAccessibility())
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            callback(fail("Vision locate needs Android 11 or newer with Nova accessibility enabled."))
            return
        }
        svc.captureScreen { bitmap, error ->
            if (bitmap == null) {
                callback(fail(error ?: "Screen capture failed"))
                return@captureScreen
            }
            worker.execute {
                val result = try {
                    if (LlmRouter.geminiKeys(appCtx).isEmpty()) {
                        throw IllegalStateException("Vision ke liye Gemini API key chahiye (Nova Settings).")
                    }
                    val apiKey = Prefs.apiKey(appCtx)
                    val prompt = "You are a phone UI grounding model. Look at this screenshot and locate the UI element matching: \"$desc\". " +
                        "Pick the center of the tappable element (button, icon, field, text). " +
                        "Reply with ONLY JSON: {\"found\":true,\"x\":0.0,\"y\":0.0,\"label\":\"short label\"} " +
                        "where x and y are normalized 0..1 from the top-left of the image. " +
                        "If no matching element is visible reply ONLY {\"found\":false}."
                    val raw = callGemini(apiKey, prompt, bitmap)
                    val point = VisionCore.parsePoint(raw)
                    if (point.found) {
                        JSONObject()
                            .put("ok", true)
                            .put("found", true)
                            .put("x", point.x)
                            .put("y", point.y)
                            .put("label", point.label)
                            .put("raw", raw.take(300))
                    } else {
                        JSONObject()
                            .put("ok", false)
                            .put("found", false)
                            .put("error", "Screen par \"$desc\" nahi mila.")
                            .put("raw", raw.take(300))
                    }
                } catch (t: Throwable) {
                    fail("Vision locate failed: ${t.message ?: t.javaClass.simpleName}")
                } finally {
                    try {
                        bitmap.recycle()
                    } catch (_: Throwable) {
                    }
                }
                main.post { callback(result) }
            }
        }
    }

    private fun translateText(
        context: Context,
        svc: NovaAccessibilityService,
        target: String,
        callback: (JSONObject) -> Unit
    ) {
        val text = try {
            svc.screenText()
        } catch (_: Throwable) {
            ""
        }
        if (text.isBlank()) {
            callback(fail("No text found on the current screen."))
            return
        }
        worker.execute {
            val result = try {
                val apiKey = Prefs.apiKey(context)
                if (!LlmRouter.hasAnyProvider(context)) {
                    throw IllegalStateException("No LLM API key set in Nova Settings")
                }
                val prompt = "Translate the following text into $target. " +
                    "Preserve line breaks and reply with only the translation:\n\n$text"
                ok(callGemini(apiKey, prompt, null))
            } catch (t: Throwable) {
                fail("Screen translate failed: ${t.message ?: t.javaClass.simpleName}")
            }
            main.post { callback(result) }
        }
    }

    fun callGemini(apiKey: String, prompt: String, bitmap: Bitmap?): String {
        val ctx = NovaApp.appContext
        if (bitmap == null && ctx != null) {
            return LlmRouter.generateText(ctx, prompt)
        }
        val keys = if (ctx != null) LlmRouter.geminiKeys(ctx, apiKey) else listOf(apiKey).filter { it.isNotBlank() }
        if (keys.isEmpty()) throw IllegalStateException("No API key is set in Nova Settings")
        var lastError = "unknown error"
        for (key in keys) {
            val preferred = cachedModel ?: resolveModel(key).also { cachedModel = it }
            val models = linkedSetOf(preferred).apply { addAll(fallbackModels) }
            var tried = 0
            for (model in models) {
                if (tried >= 3) break
                tried++
                val outcome = generate(key, model, prompt, bitmap)
                if (outcome.text != null) {
                    if (cachedModel != model) cachedModel = model
                    return outcome.text
                }
                lastError = outcome.error
                val lower = lastError.lowercase()
                val retryNextModel = lower.contains("not found") || lower.contains("not supported") ||
                    lower.contains("invalid model") || lower.contains("404") ||
                    lower.contains("quota") || lower.contains("429") ||
                    lower.contains("resource_exhausted") || lower.contains("rate limit") ||
                    lower.contains("too many requests")
                val fatal = lower.contains("api key") || lower.contains("api_key") ||
                    lower.contains("permission") || lower.contains("billing")
                if (fatal) break
                if (!retryNextModel && tried >= 1) break
            }
        }
        throw IllegalStateException(lastError)
    }

    private fun generate(
        apiKey: String,
        model: String,
        prompt: String,
        bitmap: Bitmap?
    ): GenOutcome {
        return try {
            val parts = JSONArray().put(JSONObject().put("text", prompt))
            if (bitmap != null) {
                val scaled = scaleDown(bitmap)
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
                if (scaled !== bitmap) scaled.recycle()
                val base64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                parts.put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject().put("mimeType", "image/jpeg").put("data", base64)
                    )
                )
            }
            val payload = JSONObject()
                .put("contents", JSONArray().put(JSONObject().put("parts", parts)))
                .put(
                    "generationConfig",
                    JSONObject().put("temperature", 0.3).put("maxOutputTokens", 2048)
                )
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            val request = Request.Builder()
                .url(url)
                .header("x-goog-api-key", apiKey)
                .post(payload.toString().toRequestBody(JSON))
                .build()
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val message = try {
                        JSONObject(raw).optJSONObject("error")?.optString("message")
                    } catch (_: Throwable) {
                        null
                    }
                    return GenOutcome(null, message?.ifBlank { null } ?: "HTTP ${response.code}")
                }
                val json = JSONObject(raw)
                val candidate = json.optJSONArray("candidates")?.optJSONObject(0)
                val responseParts = candidate?.optJSONObject("content")?.optJSONArray("parts")
                val text = StringBuilder()
                if (responseParts != null) {
                    for (i in 0 until responseParts.length()) {
                        val piece = responseParts.optJSONObject(i)?.optString("text").orEmpty()
                        if (piece.isNotEmpty()) text.append(piece)
                    }
                }
                val answer = text.toString().trim()
                if (answer.isEmpty()) {
                    val blocked = json.optJSONObject("promptFeedback")
                        ?.optString("blockReason").orEmpty()
                    val finish = candidate?.optString("finishReason").orEmpty()
                    val why = when {
                        blocked.isNotEmpty() -> blocked
                        finish.isNotEmpty() && finish != "STOP" -> finish
                        else -> "empty response"
                    }
                    return GenOutcome(null, "Gemini returned $why")
                }
                return GenOutcome(answer.take(4000), "")
            }
        } catch (t: Throwable) {
            return GenOutcome(null, t.message ?: t.javaClass.simpleName)
        }
    }

    private fun resolveModel(apiKey: String): String {
        try {
            val url = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=1000"
            val request = Request.Builder()
                .url(url)
                .header("x-goog-api-key", apiKey)
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return fallbackModels.first()
                val json = JSONObject(response.body?.string().orEmpty())
                val models = json.optJSONArray("models") ?: return fallbackModels.first()
                var best: String? = null
                var bestScore = Int.MIN_VALUE
                for (i in 0 until models.length()) {
                    val model = models.optJSONObject(i) ?: continue
                    val name = model.optString("name").substringAfter("models/")
                    val lower = name.lowercase()
                    if (!lower.startsWith("gemini")) continue
                    if (listOf(
                            "live", "embedding", "image", "tts", "audio",
                            "aqa", "learnlm", "veo", "imagen", "robotics"
                        ).any { lower.contains(it) }
                    ) {
                        continue
                    }
                    val methods = model.optJSONArray("supportedGenerationMethods")
                    var canGenerate = false
                    if (methods != null) {
                        for (j in 0 until methods.length()) {
                            if (methods.optString(j) == "generateContent") {
                                canGenerate = true
                                break
                            }
                        }
                    }
                    if (!canGenerate) continue
                    var score = 0
                    if (lower.contains("flash")) score += 100
                    if (lower.contains("lite")) score -= 10
                    if (lower.contains("preview") || lower.contains("exp")) score -= 5
                    val version = Regex("""gemini-(\d+(?:\.\d+)?)""")
                        .find(lower)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                    score += (version * 10).toInt()
                    if (score > bestScore) {
                        bestScore = score
                        best = name
                    }
                }
                return best ?: fallbackModels.first()
            }
        } catch (_: Throwable) {
            return fallbackModels.first()
        }
    }

    private fun scaleDown(src: Bitmap): Bitmap {
        val maxDim = maxOf(src.width, src.height)
        if (maxDim <= 1024) return src
        val scale = 1024f / maxDim
        val width = (src.width * scale).toInt().coerceAtLeast(1)
        val height = (src.height * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, width, height, true)
    }

    private fun ok(text: String): JSONObject =
        JSONObject().put("ok", true).put("result", text)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needsAccessibility(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put(
                "error",
                "Accessibility service is off. Ask the user to enable Nova in Settings > Accessibility."
            )
            .put("needs_accessibility", true)
}
