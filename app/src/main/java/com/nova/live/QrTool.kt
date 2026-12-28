package com.nova.live

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

object QrTool {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun generate(context: Context, args: JSONObject): JSONObject {
        return try {
            val text = args.optString("text").trim()
            if (text.isEmpty()) return fail("text is required")
            if (text.length > 1800) {
                return fail("Text too long for a QR code (max 1800 characters)")
            }
            val size = args.optInt("size", 512).let {
                if (it <= 0) 512 else it.coerceIn(200, 1024)
            }
            val url = "https://api.qrserver.com/v1/create-qr-code/" +
                "?size=${size}x${size}&format=png&margin=16&data=${Uri.encode(text)}"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) Nova/1.95")
                .build()
            val bytes = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return fail("QR service failed: HTTP ${response.code}")
                }
                response.body?.bytes() ?: ByteArray(0)
            }
            if (bytes.isEmpty()) return fail("QR service returned empty image")
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            if (bmp == null) return fail("QR service returned an invalid image")
            val name = "nova_qr_" + System.currentTimeMillis() + ".png"
            val saved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                saveToGallery(context, bytes, name)
            } else {
                saveToAppPictures(context, bytes, name)
            }
            if (args.optBoolean("share", false)) {
                val uri = saved.second
                if (uri != null) {
                    try {
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("image/png")
                            .putExtra(Intent.EXTRA_STREAM, uri)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        context.startActivity(
                            Intent.createChooser(send, "Share QR code")
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (_: Throwable) {
                    }
                }
            }
            val preview = if (text.length > 120) text.take(120) + "…" else text
            ok("QR code saved at ${saved.first}. Encoded text: $preview")
        } catch (t: Throwable) {
            fail("QR failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun saveToGallery(
        context: Context,
        bytes: ByteArray,
        name: String
    ): Pair<String, Uri?> {
        val relative = Environment.DIRECTORY_PICTURES + "/Nova"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, relative)
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("could not create image in gallery")
        try {
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
                ?: throw IllegalStateException("could not write image")
            val done = ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }
            resolver.update(uri, done, null, null)
        } catch (t: Throwable) {
            try {
                resolver.delete(uri, null, null)
            } catch (_: Throwable) {
            }
            throw t
        }
        return "$relative/$name" to uri
    }

    private fun saveToAppPictures(
        context: Context,
        bytes: ByteArray,
        name: String
    ): Pair<String, Uri?> {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
        val dir = File(base, "Nova")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, name)
        FileOutputStream(file).use { it.write(bytes) }
        return file.absolutePath to null
    }
}
