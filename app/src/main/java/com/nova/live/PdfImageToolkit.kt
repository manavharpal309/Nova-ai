package com.nova.live

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object PdfImageToolkit {
    private const val MAX_MERGE_PAGES = 200
    private const val MAX_SPLIT_PAGES = 30
    private const val MAX_IMAGE_PAGES = 20

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needsFilesPermission(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", "Files access permission is off. Ask the user to allow Nova 'All files access' in the settings screen that just opened, then try again.")
            .put("needs_files_permission", true)

    private fun stamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())

    private fun cleanRaw(raw: String): String {
        var r = raw.trim()
        if (r.startsWith("file://")) {
            r = r.removePrefix("file://")
            try {
                r = java.net.URLDecoder.decode(r, "UTF-8")
            } catch (_: Throwable) {
            }
        }
        return r
    }

    private fun isSharedExternal(ctx: Context, file: File): Boolean {
        return try {
            val f = file.canonicalPath
            val ext = Environment.getExternalStorageDirectory().canonicalPath
            if (f != ext && !f.startsWith(ext + File.separator)) return false
            val appExt = ctx.getExternalFilesDir(null)?.canonicalPath
            if (appExt != null && (f == appExt || f.startsWith(appExt + File.separator))) return false
            true
        } catch (_: Throwable) {
            true
        }
    }

    private fun inputError(ctx: Context, raw: String): JSONObject? {
        val r = cleanRaw(raw)
        if (r.isEmpty()) return fail("File path ya content URI chahiye")
        if (r.startsWith("content://")) return null
        val file = FileDocTool.resolvePath(r)
        if (!file.exists() || !file.isFile) return fail("File nahi mili: ${file.absolutePath}")
        if (isSharedExternal(ctx, file) && !FileDocTool.hasFilesAccess(ctx)) return needsFilesPermission()
        return null
    }

    private fun openInput(ctx: Context, raw: String): InputStream? {
        val r = cleanRaw(raw)
        return if (r.startsWith("content://")) {
            ctx.contentResolver.openInputStream(Uri.parse(r))
        } else {
            FileInputStream(FileDocTool.resolvePath(r))
        }
    }

    private fun openPfd(ctx: Context, raw: String): ParcelFileDescriptor? {
        val r = cleanRaw(raw)
        return if (r.startsWith("content://")) {
            ctx.contentResolver.openFileDescriptor(Uri.parse(r), "r")
        } else {
            ParcelFileDescriptor.open(FileDocTool.resolvePath(r), ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    private fun sanitizeBase(raw: String, fallback: String): String {
        val cleaned = cleanRaw(raw)
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .substringBeforeLast('.', "")
            .ifEmpty { cleanRaw(raw).substringAfterLast('/') }
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .replace(Regex("\\s+"), "_")
            .trim('_', '.', ' ')
        return cleaned.ifEmpty { fallback }.take(80)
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
            val uri = try {
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            } catch (_: Throwable) {
                null
            }
            if (uri != null) {
                try {
                    resolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: throw IllegalStateException("File write nahi hui")
                    val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
                    resolver.update(uri, done, null, null)
                    return "Downloads/Nova/$name"
                } catch (_: Throwable) {
                    try {
                        resolver.delete(uri, null, null)
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        val base = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir
        val dir = File(base, "Nova")
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("Nova folder create nahi hua")
        val file = File(dir, name)
        FileOutputStream(file).use { it.write(bytes) }
        return file.absolutePath
    }

    private fun decodeBitmap(ctx: Context, raw: String, maxDim: Int): Bitmap? {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openInput(ctx, raw)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val w = bounds.outWidth
            val h = bounds.outHeight
            if (w <= 0 || h <= 0) return null
            var sample = 1
            while (maxOf(w, h) / sample > maxDim.coerceAtLeast(64)) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            return openInput(ctx, raw)?.use { BitmapFactory.decodeStream(it, null, opts) }
        } catch (_: Throwable) {
            return null
        }
    }

    private fun parsePages(specRaw: String, pageCount: Int): List<Int>? {
        val spec = specRaw.trim()
        if (spec.isEmpty()) return (0 until pageCount).toList()
        val out = sortedSetOf<Int>()
        for (part in spec.split(',', ';')) {
            val p = part.trim()
            if (p.isEmpty()) continue
            if (p.contains('-')) {
                val bounds = p.split('-', limit = 2)
                val a = bounds[0].trim().toIntOrNull() ?: return null
                val b = bounds[1].trim().toIntOrNull() ?: return null
                if (a <= 0 || b < a) return null
                for (i in a..b) if (i in 1..pageCount) out.add(i - 1)
            } else {
                val n = p.toIntOrNull() ?: return null
                if (n in 1..pageCount) out.add(n - 1)
            }
        }
        return out.toList()
    }

    private fun renderPageToDoc(
        renderer: PdfRenderer,
        index: Int,
        doc: PdfDocument,
        pageNumber: Int
    ): Boolean {
        val page = renderer.openPage(index)
        var bmp: Bitmap? = null
        try {
            val pw = page.width
            val ph = page.height
            if (pw <= 0 || ph <= 0) return false
            val scale = (1600f / maxOf(pw, ph)).coerceIn(1f, 2.5f)
            val bw = (pw * scale).toInt().coerceAtLeast(1)
            val bh = (ph * scale).toInt().coerceAtLeast(1)
            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            val info = PdfDocument.PageInfo.Builder(pw, ph, pageNumber).create()
            val outPage = doc.startPage(info)
            outPage.canvas.drawColor(Color.WHITE)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            outPage.canvas.drawBitmap(
                bmp,
                null,
                RectF(0f, 0f, pw.toFloat(), ph.toFloat()),
                paint
            )
            doc.finishPage(outPage)
            return true
        } catch (_: Throwable) {
            return false
        } finally {
            try {
                bmp?.recycle()
            } catch (_: Throwable) {
            }
            try {
                page.close()
            } catch (_: Throwable) {
            }
        }
    }

    private fun pdfInfo(ctx: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path").trim()
        inputError(ctx, raw)?.let { return it }
        return try {
            val pfd = openPfd(ctx, raw) ?: return fail("PDF open nahi hui: $raw")
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    val count = renderer.pageCount
                    if (count <= 0) return fail("PDF me koi page nahi hai")
                    val sb = StringBuilder("PDF info: $count page(s)\nPath: $raw")
                    val shown = minOf(count, 5)
                    for (i in 0 until shown) {
                        val p = renderer.openPage(i)
                        try {
                            sb.append("\nPage ${i + 1}: ${p.width} × ${p.height} pt")
                        } finally {
                            p.close()
                        }
                    }
                    if (count > shown) sb.append("\n… aur ${count - shown} pages")
                    ok(sb.toString())
                }
            }
        } catch (t: Throwable) {
            fail("PDF info failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun mergePdf(ctx: Context, args: JSONObject): JSONObject {
        val rawPaths = args.optString("paths").trim().ifEmpty { args.optString("path").trim() }
        if (rawPaths.isBlank()) return fail("paths me comma-separated PDF paths/URIs do")
        val sources = rawPaths.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (sources.size < 2) return fail("Merge ke liye kam se kam 2 PDFs do (comma-separated)")
        for (src in sources) inputError(ctx, src)?.let { return it }
        val doc = PdfDocument()
        var outPages = 0
        return try {
            for (src in sources) {
                val pfd = openPfd(ctx, src) ?: return fail("PDF open nahi hui: $src")
                pfd.use { descriptor ->
                    PdfRenderer(descriptor).use { renderer ->
                        for (i in 0 until renderer.pageCount) {
                            if (outPages >= MAX_MERGE_PAGES) break
                            if (renderPageToDoc(renderer, i, doc, outPages + 1)) outPages++
                        }
                    }
                }
                if (outPages >= MAX_MERGE_PAGES) break
            }
            if (outPages == 0) {
                doc.close()
                return fail("Koi readable PDF page nahi mila")
            }
            val out = ByteArrayOutputStream()
            doc.writeTo(out)
            doc.close()
            val base = args.optString("name").trim().ifEmpty { "merged_${stamp()}" }.let { sanitizeBase(it, "merged_${stamp()}") }
            val saved = saveBytes(ctx, "$base.pdf", "application/pdf", out.toByteArray())
            ok("PDF merge ho gayi: $outPages pages\nSaved: $saved")
        } catch (t: Throwable) {
            try {
                doc.close()
            } catch (_: Throwable) {
            }
            fail("PDF merge failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun splitPdf(ctx: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path").trim()
        inputError(ctx, raw)?.let { return it }
        return try {
            val pfd = openPfd(ctx, raw) ?: return fail("PDF open nahi hui: $raw")
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    val count = renderer.pageCount
                    if (count <= 0) return fail("PDF me koi page nahi hai")
                    val wanted = parsePages(args.optString("pages"), count)
                        ?: return fail("pages format galat hai. Example: 1-3,5")
                    if (wanted.isEmpty()) return fail("Selected pages valid nahi hain (PDF has $count pages)")
                    val selected = wanted.take(MAX_SPLIT_PAGES)
                    val base = sanitizeBase(args.optString("name").ifBlank { raw }, "split_${stamp()}")
                    val saved = mutableListOf<String>()
                    for (idx in selected) {
                        val doc = PdfDocument()
                        try {
                            if (!renderPageToDoc(renderer, idx, doc, 1)) {
                                doc.close()
                                continue
                            }
                            val out = ByteArrayOutputStream()
                            doc.writeTo(out)
                            doc.close()
                            val name = "${base}_p${idx + 1}.pdf"
                            saved.add(saveBytes(ctx, name, "application/pdf", out.toByteArray()))
                        } catch (_: Throwable) {
                            try {
                                doc.close()
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    if (saved.isEmpty()) return fail("Koi page split nahi hua")
                    val extra = if (wanted.size > selected.size) "\nNote: max $MAX_SPLIT_PAGES pages per split; ${wanted.size - selected.size} chhode gaye." else ""
                    ok("PDF split ho gayi: ${saved.size} page(s)\n" + saved.joinToString("\n") + extra)
                }
            }
        } catch (t: Throwable) {
            fail("PDF split failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun pdfToImages(ctx: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path").trim()
        inputError(ctx, raw)?.let { return it }
        return try {
            val pfd = openPfd(ctx, raw) ?: return fail("PDF open nahi hui: $raw")
            pfd.use { descriptor ->
                PdfRenderer(descriptor).use { renderer ->
                    val count = renderer.pageCount
                    if (count <= 0) return fail("PDF me koi page nahi hai")
                    val wanted = parsePages(args.optString("pages"), count)
                        ?: return fail("pages format galat hai. Example: 1-3")
                    if (wanted.isEmpty()) return fail("Selected pages valid nahi hain (PDF has $count pages)")
                    val selected = wanted.take(MAX_IMAGE_PAGES)
                    val base = sanitizeBase(args.optString("name").ifBlank { raw }, "pdf_${stamp()}")
                    val saved = mutableListOf<String>()
                    for (idx in selected) {
                        val page = renderer.openPage(idx)
                        var bmp: Bitmap? = null
                        try {
                            val pw = page.width.coerceAtLeast(1)
                            val ph = page.height.coerceAtLeast(1)
                            val scale = minOf(1600f / pw, 1600f / ph).coerceAtLeast(0.5f)
                            val bw = (pw * scale).toInt().coerceAtLeast(1)
                            val bh = (ph * scale).toInt().coerceAtLeast(1)
                            bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val out = ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, 88, out)
                            saved.add(saveBytes(ctx, "${base}_p${idx + 1}.jpg", "image/jpeg", out.toByteArray()))
                        } finally {
                            try {
                                bmp?.recycle()
                            } catch (_: Throwable) {
                            }
                            try {
                                page.close()
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    if (saved.isEmpty()) return fail("Koi page image me convert nahi hua")
                    val extra = if (wanted.size > selected.size) "\nNote: max $MAX_IMAGE_PAGES pages per call." else ""
                    ok("PDF to images: ${saved.size} JPG(s)\n" + saved.joinToString("\n") + extra)
                }
            }
        } catch (t: Throwable) {
            fail("PDF to images failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun imagesToPdf(ctx: Context, args: JSONObject): JSONObject {
        val raw = args.optString("paths").trim().ifEmpty { args.optString("path").trim() }
        if (raw.isBlank()) return fail("paths me comma-separated image paths/URIs do")
        val sources = raw.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (sources.isEmpty()) return fail("Koi image path nahi mila")
        for (src in sources) inputError(ctx, src)?.let { return it }
        val name = args.optString("name").trim().ifEmpty { "images_${stamp()}" }
        return DocScanTool.buildAndSavePdf(ctx, sources, "", name)
    }

    private fun imageInfo(ctx: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path").trim()
        inputError(ctx, raw)?.let { return it }
        return try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            openInput(ctx, raw)?.use { BitmapFactory.decodeStream(it, null, opts) }
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return fail("Image decode nahi hui")
            val name = if (cleanRaw(raw).startsWith("content://")) cleanRaw(raw).substringAfterLast('/') else FileDocTool.resolvePath(cleanRaw(raw)).name
            val mime = opts.outMimeType ?: "unknown"
            ok("Image: $name\nDimensions: ${opts.outWidth} × ${opts.outHeight}\nMIME: $mime")
        } catch (t: Throwable) {
            fail("Image info failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun compressImage(ctx: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path").trim()
        inputError(ctx, raw)?.let { return it }
        val quality = args.optInt("quality", 80).coerceIn(1, 100)
        val maxDim = args.optInt("max_dim", 1920).coerceIn(128, 6000)
        val format = args.optString("format").trim().lowercase(Locale.ROOT).ifEmpty { "jpeg" }
        return try {
            val bmp = decodeBitmap(ctx, raw, maxDim) ?: return fail("Image decode nahi hui: $raw")
            try {
                val out = ByteArrayOutputStream()
                val isPng = format == "png"
                val mime = if (isPng) "image/png" else "image/jpeg"
                val ext = if (isPng) "png" else "jpg"
                bmp.compress(
                    if (isPng) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG,
                    quality,
                    out
                )
                val base = sanitizeBase(args.optString("name").ifBlank {
                    if (cleanRaw(raw).startsWith("content://")) "image" else raw
                }, "image_${stamp()}")
                val saved = saveBytes(ctx, "${base}_compressed.$ext", mime, out.toByteArray())
                ok("Image compress ho gayi (${bmp.width}×${bmp.height}, ${if (isPng) "PNG" else "JPEG $quality%"}, ${out.size() / 1024} KB)\nSaved: $saved")
            } finally {
                try {
                    bmp.recycle()
                } catch (_: Throwable) {
                }
            }
        } catch (t: Throwable) {
            fail("Image compress failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun resizeImage(ctx: Context, args: JSONObject): JSONObject {
        val raw = args.optString("path").trim()
        inputError(ctx, raw)?.let { return it }
        return try {
            val src = decodeBitmap(ctx, raw, 6000) ?: return fail("Image decode nahi hui: $raw")
            var dst: Bitmap? = null
            try {
                val percent = args.optDouble("percent", Double.NaN)
                val reqW = args.optInt("width", 0)
                val reqH = args.optInt("height", 0)
                val targetW: Int
                val targetH: Int
                when {
                    !percent.isNaN() && percent > 0 -> {
                        val scale = (percent / 100.0).coerceIn(0.05, 5.0)
                        targetW = (src.width * scale).toInt().coerceIn(1, 8000)
                        targetH = (src.height * scale).toInt().coerceIn(1, 8000)
                    }
                    reqW > 0 && reqH > 0 -> {
                        targetW = reqW.coerceIn(1, 8000)
                        targetH = reqH.coerceIn(1, 8000)
                    }
                    reqW > 0 -> {
                        targetW = reqW.coerceIn(1, 8000)
                        targetH = (src.height.toDouble() * targetW / src.width).toInt().coerceAtLeast(1)
                    }
                    reqH > 0 -> {
                        targetH = reqH.coerceIn(1, 8000)
                        targetW = (src.width.toDouble() * targetH / src.height).toInt().coerceAtLeast(1)
                    }
                    else -> return fail("width, height ya percent do")
                }
                if (targetW == src.width && targetH == src.height) return fail("Naya size original jaisa hi hai")
                dst = Bitmap.createScaledBitmap(src, targetW, targetH, true)
                val out = ByteArrayOutputStream()
                dst.compress(Bitmap.CompressFormat.JPEG, 90, out)
                val base = sanitizeBase(args.optString("name").ifBlank {
                    if (cleanRaw(raw).startsWith("content://")) "image" else raw
                }, "image_${stamp()}")
                val saved = saveBytes(ctx, "${base}_${targetW}x${targetH}.jpg", "image/jpeg", out.toByteArray())
                ok("Image resize ho gayi: ${src.width}×${src.height} -> ${targetW}×$targetH\nSaved: $saved")
            } finally {
                try {
                    dst?.recycle()
                } catch (_: Throwable) {
                }
                try {
                    src.recycle()
                } catch (_: Throwable) {
                }
            }
        } catch (t: Throwable) {
            fail("Image resize failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "info" }
        return try {
            when (action) {
                "info", "pdf_info" -> pdfInfo(ctx, args)
                "merge", "pdf_merge" -> mergePdf(ctx, args)
                "split", "pdf_split" -> splitPdf(ctx, args)
                "pdf_to_images", "to_images", "pages" -> pdfToImages(ctx, args)
                "images_to_pdf", "image_to_pdf" -> imagesToPdf(ctx, args)
                "image_info", "img_info" -> imageInfo(ctx, args)
                "compress", "compress_image", "image_compress" -> compressImage(ctx, args)
                "resize", "resize_image", "image_resize" -> resizeImage(ctx, args)
                else -> fail("Unknown pdf_image_toolkit action: $action. Use info, merge, split, pdf_to_images, images_to_pdf, image_info, compress or resize.")
            }
        } catch (t: Throwable) {
            fail("PDF/image toolkit error: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
