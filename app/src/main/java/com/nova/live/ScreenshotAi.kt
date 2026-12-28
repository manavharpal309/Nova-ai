package com.nova.live

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

object ScreenshotAi {
    private val worker = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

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

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    private fun savePng(ctx: Context, bitmap: Bitmap, name: String): String? {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        val bytes = out.toByteArray()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Nova")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = try {
                resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            } catch (_: Throwable) {
                null
            }
            if (uri != null) {
                try {
                    resolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: throw IllegalStateException("File write nahi hui")
                    val done = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                    return "Pictures/Nova/$name"
                } catch (_: Throwable) {
                    try {
                        resolver.delete(uri, null, null)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        val base = ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: ctx.filesDir
        val dir = File(base, "Nova")
        if (!dir.exists() && !dir.mkdirs()) return null
        val file = File(dir, name)
        return try {
            FileOutputStream(file).use { it.write(bytes) }
            file.absolutePath
        } catch (_: Throwable) {
            null
        }
    }

    private fun latest(ctx: Context): JSONObject {
        val name = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val projection = arrayOf(
                    MediaStore.Images.Media.DISPLAY_NAME,
                    MediaStore.Images.Media.DATE_ADDED
                )
                val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
                val args = arrayOf("%Pictures/Nova%", "screenshot_%")
                ctx.contentResolver.query(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    projection,
                    selection,
                    args,
                    "${MediaStore.Images.Media.DATE_ADDED} DESC"
                )?.use { c ->
                    if (c.moveToFirst()) "Pictures/Nova/${c.getString(0)}" else null
                }
            } else {
                val base = ctx.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
                val dir = File(base, "Nova")
                dir.listFiles()
                    ?.filter { it.isFile && it.name.startsWith("screenshot_") }
                    ?.maxByOrNull { it.lastModified() }
                    ?.absolutePath
            }
        } catch (_: Throwable) {
            null
        }
        return if (name.isNullOrBlank()) {
            fail("Koi Nova screenshot nahi mila. Pehle screenshot_ai action=capture chalao.")
        } else {
            ok("Latest Nova screenshot: $name")
        }
    }

    fun command(ctx: Context, args: JSONObject, callback: (JSONObject) -> Unit) {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "capture" }
        if (action == "latest" || action == "last" || action == "find") {
            worker.execute { main.post { callback(latest(ctx)) } }
            return
        }
        if (action != "capture" && action != "take" && action != "screenshot" &&
            action != "analyze" && action != "explain" && action != "ask" && action != "save"
        ) {
            callback(fail("Unknown screenshot_ai action. Use capture, analyze, save or latest."))
            return
        }
        val appCtx = ctx.applicationContext
        val svc = NovaAccessibilityService.instance
        if (!NovaAccessibilityService.isEnabled(appCtx) || svc == null) {
            callback(needsAccessibility())
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            callback(fail("Screenshot AI needs Android 11 or newer with Nova accessibility enabled."))
            return
        }
        val analyze = when (action) {
            "save" -> false
            "capture", "take", "screenshot", "analyze", "explain", "ask" ->
                args.optBoolean("analyze", action != "save")
            else -> args.optBoolean("analyze", true)
        }
        val question = args.optString("question").trim().ifEmpty { args.optString("description").trim() }
        val wantedName = args.optString("name").trim()
        svc.captureScreen { bitmap, error ->
            if (bitmap == null) {
                callback(fail(error ?: "Screen capture failed"))
                return@captureScreen
            }
            worker.execute {
                val result = try {
                    val safeName = if (wantedName.isNotBlank()) {
                        wantedName.replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
                            .trim('.') + if (wantedName.endsWith(".png", true)) "" else ".png"
                    } else {
                        "screenshot_${stamp()}.png"
                    }
                    val saved = savePng(appCtx, bitmap, safeName)
                    if (saved == null) {
                        fail("Screenshot save nahi hua (storage unavailable).")
                    } else {
                        val parts = mutableListOf<String>()
                        parts.add("Screenshot saved: $saved")
                        var aiDone = false
                        if (analyze) {
                            if (LlmRouter.geminiKeys(appCtx).isNotEmpty()) {
                                try {
                                    val prompt = if (question.isBlank()) {
                                        "You are looking at the user's phone screen. Briefly describe what is on the screen and mention the most important content. Reply in the user's language (Hindi, Hinglish or English), concisely."
                                    } else {
                                        "The user is looking at their phone screen and asks: \"$question\". Use this screenshot to answer accurately and concisely in the user's language (Hindi, Hinglish or English)."
                                    }
                                    val answer = ScreenVision.callGemini(Prefs.apiKey(appCtx), prompt, bitmap)
                                    parts.add(answer.trim())
                                    aiDone = true
                                } catch (t: Throwable) {
                                    parts.add("AI analysis failed: ${t.message ?: t.javaClass.simpleName}")
                                }
                            } else {
                                parts.add("AI analysis ke liye Gemini API key nahi hai (Nova Settings me set karo).")
                            }
                        }
                        if (analyze && !aiDone) {
                            val text = try {
                                svc.screenText()
                            } catch (_: Throwable) {
                                ""
                            }
                            if (text.isNotBlank()) {
                                parts.add("Screen text (on-device):\n" + text.take(1400))
                            }
                        }
                        ok(parts.joinToString("\n\n"))
                    }
                } catch (t: Throwable) {
                    fail("Screenshot AI failed: ${t.message ?: t.javaClass.simpleName}")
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
}
