package com.nova.live

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DocScanTool {

    private const val PAGE_W = 595
    private const val PAGE_H = 842
    private const val MAX_PAGES = 60

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun openStream(ctx: Context, src: String): InputStream? {
        val path = src.trim()
        if (path.isEmpty()) return null
        return if (path.startsWith("content://")) {
            try {
                ctx.contentResolver.openInputStream(Uri.parse(path))
            } catch (_: Throwable) {
                null
            }
        } else {
            try {
                val f = File(path)
                if (!f.exists() || !f.isFile) null else FileInputStream(f)
            } catch (_: Throwable) {
                null
            }
        }
    }

    fun decodeBitmap(ctx: Context, src: String, maxDim: Int = 1800): Bitmap? {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openStream(ctx, src)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return null
            var sample = 1
            while (maxOf(w, h) / sample > maxDim) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            return openStream(ctx, src)?.use { BitmapFactory.decodeStream(it, null, opts) }
        } catch (_: Throwable) {
            return null
        }
    }

    fun ocrSources(ctx: Context, sources: List<String>): String {
        val apiKey = Prefs.apiKey(ctx)
        if (apiKey.isBlank()) return ""
        val sb = StringBuilder()
        for ((idx, src) in sources.withIndex()) {
            val bmp = decodeBitmap(ctx, src, 1800) ?: continue
            try {
                val text = try {
                    ScreenVision.callGemini(
                        apiKey,
                        "Extract all readable text from this scanned document page (OCR). Preserve paragraphs and line breaks. Reply with only the extracted text.",
                        bmp
                    )
                } catch (_: Throwable) {
                    ""
                }
                if (text.isNotBlank()) {
                    if (sb.isNotEmpty()) sb.append("\n\n")
                    sb.append("Page ").append(idx + 1).append("\n").append(text.trim())
                }
            } finally {
                bmp.recycle()
            }
        }
        return sb.toString().trim()
    }

    private fun sanitizeBase(raw: String): String {
        val cleaned = raw.trim()
            .removeSuffix(".pdf")
            .removeSuffix(".PDF")
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("\\s+"), "_")
            .trim('_', '.', ' ')
        return if (cleaned.isEmpty()) {
            "NovaScan-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
        } else {
            cleaned.take(80)
        }
    }

    private fun saveBytes(ctx: Context, name: String, mime: String, bytes: ByteArray): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = ctx.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, mime)
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Nova")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Downloads me file create nahi hui")
            try {
                resolver.openOutputStream(uri)?.use { it.write(bytes) }
                    ?: throw IllegalStateException("File write nahi hui")
                val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
            } catch (t: Throwable) {
                try {
                    resolver.delete(uri, null, null)
                } catch (_: Throwable) {
                }
                throw t
            }
            return "Downloads/Nova/$name"
        }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Nova")
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("Downloads/Nova folder create nahi hua")
        val file = File(dir, name)
        file.writeBytes(bytes)
        return "Downloads/Nova/$name"
    }

    fun buildAndSavePdf(
        ctx: Context,
        sources: List<String>,
        ocrText: String = "",
        name: String = ""
    ): JSONObject {
        if (sources.isEmpty()) return fail("Koi page/image nahi diya. images=path1,path2 do.")
        val doc = PdfDocument()
        var pages = 0
        try {
            for (src in sources) {
                if (pages >= MAX_PAGES) break
                val bmp = decodeBitmap(ctx, src, 1800) ?: continue
                try {
                    val pageInfo = PdfDocument.PageInfo.Builder(PAGE_W, PAGE_H, pages + 1).create()
                    val page = doc.startPage(pageInfo)
                    val canvas = page.canvas
                    canvas.drawColor(Color.WHITE)
                    val margin = 20f
                    val availW = PAGE_W - margin * 2
                    val availH = PAGE_H - margin * 2
                    val scale = minOf(availW / bmp.width, availH / bmp.height)
                    val dw = bmp.width * scale
                    val dh = bmp.height * scale
                    val left = (PAGE_W - dw) / 2f
                    val top = margin + (availH - dh) / 2f
                    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
                    canvas.drawBitmap(bmp, null, RectF(left, top, left + dw, top + dh), paint)
                    doc.finishPage(page)
                    pages++
                } finally {
                    bmp.recycle()
                }
            }
            if (pages == 0) {
                doc.close()
                return fail("Koi readable image nahi mili. Valid image paths ya content URIs do.")
            }
            val out = ByteArrayOutputStream()
            doc.writeTo(out)
            doc.close()
            val base = sanitizeBase(name)
            val pdfName = "$base.pdf"
            val pdfPath = saveBytes(ctx, pdfName, "application/pdf", out.toByteArray())
            var ocrName: String? = null
            if (ocrText.isNotBlank()) {
                val txtName = "$base.txt"
                saveBytes(ctx, txtName, "text/plain", ocrText.toByteArray(Charsets.UTF_8))
                ocrName = txtName
            }
            val msg = StringBuilder()
            msg.append("PDF save ho gaya: ").append(pdfPath).append(" (").append(pages).append(" page)")
            if (ocrName != null) {
                msg.append("\nOCR text: Downloads/Nova/").append(ocrName)
            } else if (ocrText.isBlank()) {
                msg.append("\nOCR text nahi hai (OCR off tha ya API key set nahi hai).")
            }
            return JSONObject()
                .put("ok", true)
                .put("result", msg.toString())
                .put("pdf_name", pdfName)
                .put("pdf_path", pdfPath)
                .put("ocr_name", ocrName ?: JSONObject.NULL)
                .put("pages", pages)
        } catch (t: Throwable) {
            try {
                doc.close()
            } catch (_: Throwable) {
            }
            return fail("PDF banane me error: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun listScans(ctx: Context): JSONObject {
        val entries = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val projection = arrayOf(
                    MediaStore.Downloads.DISPLAY_NAME,
                    MediaStore.Downloads.SIZE
                )
                val selection = "${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE ?"
                val args = arrayOf(Environment.DIRECTORY_DOWNLOADS + "/Nova%", "%.pdf")
                ctx.contentResolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    projection,
                    selection,
                    args,
                    "${MediaStore.Downloads.DATE_ADDED} DESC"
                )?.use { c ->
                    while (c.moveToNext() && entries.size < 10) {
                        val name = c.getString(0) ?: continue
                        val sizeKb = (c.getLong(1) / 1024L).coerceAtLeast(1L)
                        entries.add("• $name (${sizeKb} KB) — Downloads/Nova/$name")
                    }
                }
            } catch (_: Throwable) {
            }
        } else {
            try {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Nova")
                dir.listFiles { f -> f.isFile && f.name.lowercase().endsWith(".pdf") }
                    ?.sortedByDescending { it.lastModified() }
                    ?.take(10)
                    ?.forEach { f ->
                        entries.add("• ${f.name} (${(f.length() / 1024L).coerceAtLeast(1L)} KB) — Downloads/Nova/${f.name}")
                    }
            } catch (_: Throwable) {
            }
        }
        return if (entries.isEmpty()) {
            ok("Downloads/Nova me abhi koi scanned PDF nahi hai. Nova se bolo 'document scan karo'.")
        } else {
            ok("Recent scanned PDFs (Downloads/Nova):\n" + entries.joinToString("\n"))
        }
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        return try {
        val action = args.optString("action").trim().lowercase().ifEmpty { "open" }
        when (action) {
            "open", "scan", "camera", "start" -> {
                val intent = Intent(ctx, DocScannerActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                Handler(Looper.getMainLooper()).post {
                    try {
                        ctx.startActivity(intent)
                    } catch (_: Throwable) {
                    }
                }
                ok("Document scanner khul raha hai. Camera se pages capture karo, phir Done dabao — PDF Downloads/Nova me save hoga.")
                    .put("opened", true)
            }
            "pdf", "build", "create" -> {
                val raw = args.optString("images").trim()
                val sources = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                if (sources.isEmpty()) return fail("images=path1,path2 do (comma separated image paths ya content URIs)")
                val wantOcr = args.optBoolean("ocr", false) && Prefs.apiKey(ctx).isNotBlank()
                val ocrText = if (wantOcr) ocrSources(ctx, sources) else ""
                buildAndSavePdf(ctx, sources, ocrText, args.optString("name"))
            }
            "list", "recent", "status" -> listScans(ctx)
            else -> fail("Unknown action: $action. Use open, pdf or list.")
        }
        } catch (t: Throwable) {
            fail("Document scanner failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
