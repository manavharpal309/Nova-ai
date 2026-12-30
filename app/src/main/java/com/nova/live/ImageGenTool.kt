package com.nova.live

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit

object ImageGenTool {
    private val JSON = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .callTimeout(150, TimeUnit.SECONDS)
            .build()
    }

    private val IMAGE_MODELS = listOf(
        "gemini-2.5-flash-image",
        "gemini-2.5-flash-image-preview",
        "gemini-2.0-flash-preview-image-generation"
    )

    private val ASPECTS = mapOf(
        "square" to "1:1",
        "1:1" to "1:1",
        "portrait" to "2:3",
        "2:3" to "2:3",
        "3:4" to "3:4",
        "landscape" to "3:2",
        "3:2" to "3:2",
        "4:3" to "4:3",
        "16:9" to "16:9",
        "9:16" to "9:16"
    )

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun generate(context: Context, args: JSONObject): JSONObject {
        return try {
            val ctx = context.applicationContext
            val prompt = args.optString("prompt").trim()
            if (prompt.isEmpty()) return fail("prompt is required")
            if (prompt.length > 4000) return fail("prompt too long (max 4000 characters)")
            val style = args.optString("style").trim()
            val fullPrompt = if (style.isEmpty()) prompt else "$prompt, $style style"
            val aspectKey = args.optString("aspect").trim().lowercase(Locale.US)
            val aspect = ASPECTS[aspectKey] ?: "1:1"

            val errors = mutableListOf<String>()
            var bytes: ByteArray? = null
            var mime = "image/png"
            var source = ""
            var note = ""

            val keys = try {
                LlmRouter.geminiKeys(ctx).take(6)
            } catch (_: Throwable) {
                emptyList()
            }
            if (keys.isNotEmpty()) {
                for (model in IMAGE_MODELS) {
                    val variants = buildVariants(model, aspect)
                    for (variant in variants) {
                        if (bytes != null) break
                        for (key in keys) {
                            if (bytes != null) break
                            val outcome = geminiAttempt(key, model, fullPrompt, variant)
                            if (outcome.bytes != null) {
                                bytes = outcome.bytes
                                mime = outcome.mime
                                source = model
                                note = outcome.note
                                UsageStats.record(ctx, "Gemini Image", true)
                                break
                            }
                            val err = outcome.error.orEmpty()
                            UsageStats.record(ctx, "Gemini Image", false)
                            if (err.isNotEmpty()) errors.add("$model: $err")
                            val lower = err.lowercase(Locale.US)
                            val modelProblem = lower.contains("not found") || lower.contains("not supported") ||
                                lower.contains("invalid model") || lower.contains("404") ||
                                lower.contains("not available")
                            if (modelProblem) break
                        }
                    }
                    if (bytes != null) break
                }
            }

            if (bytes == null && args.optBoolean("fallback", true)) {
                val pool = pollinations(fullPrompt, aspect)
                if (pool.bytes != null) {
                    bytes = pool.bytes
                    mime = pool.mime
                    source = "Pollinations"
                    UsageStats.record(ctx, "Pollinations", true)
                } else {
                    UsageStats.record(ctx, "Pollinations", false)
                    pool.error?.let { errors.add("Pollinations: $it") }
                }
            }

            val imageBytes = bytes ?: return fail(
                if (errors.isEmpty()) "Image generation failed: koi API key ya provider available nahi"
                else "Image generation failed: ${errors.takeLast(3).joinToString(" | ")}"
            )
            val ext = when {
                mime.contains("jpeg", true) || mime.contains("jpg", true) -> "jpg"
                mime.contains("webp", true) -> "webp"
                else -> "png"
            }
            val cleanMime = when (ext) {
                "jpg" -> "image/jpeg"
                "webp" -> "image/webp"
                else -> "image/png"
            }
            val slug = prompt.lowercase(Locale.US)
                .replace(Regex("[^a-z0-9]+"), "_")
                .trim('_')
                .take(28)
                .ifEmpty { "image" }
            val name = "nova_${slug}_${System.currentTimeMillis()}.$ext"
            val (path, uri) = saveImage(ctx, imageBytes, cleanMime, ext, name)
            if (args.optBoolean("share", false) && uri != null) {
                try {
                    val send = Intent(Intent.ACTION_SEND)
                        .setType(cleanMime)
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    ctx.startActivity(
                        Intent.createChooser(send, "Share image")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                } catch (_: Throwable) {
                }
            }
            val extra = buildString {
                if (note.isNotBlank()) append("\nCaption: ").append(note.take(500))
                if (errors.isNotEmpty() && source == "Pollinations") {
                    append("\n(Gemini fallback ke baad Pollinations se bana)")
                }
            }
            ok("Image generated via $source and saved at $path.$extra")
        } catch (t: Throwable) {
            fail("Image generation failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun buildVariants(model: String, aspect: String): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        val is25 = model.contains("2.5")
        if (is25) {
            val cfg = JSONObject().put("responseModalities", JSONArray().put("IMAGE"))
            if (aspect.isNotEmpty()) cfg.put("imageConfig", JSONObject().put("aspectRatio", aspect))
            out.add(cfg)
        }
        val cfg2 = JSONObject().put(
            "responseModalities",
            JSONArray().put("TEXT").put("IMAGE")
        )
        if (is25 && aspect.isNotEmpty()) cfg2.put("imageConfig", JSONObject().put("aspectRatio", aspect))
        out.add(cfg2)
        return out
    }

    private data class GenResult(
        val bytes: ByteArray? = null,
        val mime: String = "image/png",
        val note: String = "",
        val error: String? = null
    )

    private fun geminiAttempt(
        apiKey: String,
        model: String,
        prompt: String,
        generationConfig: JSONObject
    ): GenResult {
        return try {
            val payload = JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(JSONObject().put("text", prompt))
                        )
                    )
                )
                .put("generationConfig", generationConfig)
            val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent"
            val request = Request.Builder()
                .url(url)
                .header("x-goog-api-key", apiKey)
                .post(payload.toString().toRequestBody(JSON))
                .build()
            client.newCall(request).execute().use { response ->
                val raw = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val msg = try {
                        JSONObject(raw).optJSONObject("error")?.optString("message")
                    } catch (_: Throwable) {
                        null
                    }
                    return GenResult(error = msg?.ifBlank { null } ?: "HTTP ${response.code}")
                }
                val json = JSONObject(raw)
                val candidate = json.optJSONArray("candidates")?.optJSONObject(0)
                val parts = candidate?.optJSONObject("content")?.optJSONArray("parts")
                if (parts == null || parts.length() == 0) {
                    val blocked = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
                    val finish = candidate?.optString("finishReason").orEmpty()
                    val why = when {
                        blocked.isNotEmpty() -> "blocked: $blocked"
                        finish.isNotEmpty() -> "finish: $finish"
                        else -> "empty response"
                    }
                    return GenResult(error = why)
                }
                var image: ByteArray? = null
                var mime = "image/png"
                val texts = mutableListOf<String>()
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    val text = part.optString("text", "").trim()
                    if (text.isNotEmpty()) texts.add(text)
                    val inline = part.optJSONObject("inlineData") ?: part.optJSONObject("inline_data")
                    if (inline != null) {
                        val data = inline.optString("data", "")
                        val mt = inline.optString("mimeType").ifEmpty { inline.optString("mime_type") }
                        if (data.isNotEmpty()) {
                            image = try {
                                Base64.decode(data, Base64.DEFAULT)
                            } catch (_: Throwable) {
                                null
                            }
                            if (image != null) {
                                mime = mt.ifEmpty { "image/png" }
                                break
                            }
                        }
                    }
                }
                if (image == null) {
                    return GenResult(error = texts.firstOrNull()?.take(300) ?: "no image returned")
                }
                GenResult(bytes = image, mime = mime, note = texts.joinToString(" ").trim())
            }
        } catch (t: Throwable) {
            GenResult(error = t.message ?: t.javaClass.simpleName)
        }
    }

    private fun pollinations(prompt: String, aspect: String): GenResult {
        return try {
            val (w, h) = when (aspect) {
                "16:9" -> 1280 to 720
                "9:16" -> 720 to 1280
                "3:2" -> 1200 to 800
                "2:3" -> 800 to 1200
                "4:3" -> 1024 to 768
                "3:4" -> 768 to 1024
                else -> 1024 to 1024
            }
            val encoded = URLEncoder.encode(prompt, "UTF-8").replace("+", "%20")
            val url = "https://image.pollinations.ai/prompt/$encoded" +
                "?width=$w&height=$h&nologo=true"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Nova/2.25 (Android)")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return GenResult(error = "HTTP ${response.code}")
                }
                val contentType = response.header("Content-Type").orEmpty()
                val bytes = response.body?.bytes() ?: ByteArray(0)
                if (bytes.size < 200) return GenResult(error = "empty image")
                if (contentType.contains("json", true)) return GenResult(error = "service returned JSON instead of image")
                val mime = when {
                    contentType.contains("png", true) -> "image/png"
                    contentType.contains("webp", true) -> "image/webp"
                    else -> "image/jpeg"
                }
                GenResult(bytes = bytes, mime = mime)
            }
        } catch (t: Throwable) {
            GenResult(error = t.message ?: t.javaClass.simpleName)
        }
    }

    private fun saveImage(
        context: Context,
        bytes: ByteArray,
        mime: String,
        ext: String,
        name: String
    ): Pair<String, Uri?> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val relative = Environment.DIRECTORY_PICTURES + "/Nova"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, mime)
                put(MediaStore.Images.Media.RELATIVE_PATH, relative)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = try {
                resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            } catch (_: Throwable) {
                null
            }
            if (uri != null) {
                try {
                    resolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: throw IllegalStateException("No output stream")
                    val done = ContentValues().apply {
                        put(MediaStore.Images.Media.IS_PENDING, 0)
                    }
                    resolver.update(uri, done, null, null)
                    return "$relative/$name" to uri
                } catch (_: Throwable) {
                    try {
                        resolver.delete(uri, null, null)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        val base = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
        val dir = File(base, "Nova")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, name)
        FileOutputStream(file).use { it.write(bytes) }
        return file.absolutePath to null
    }
}
