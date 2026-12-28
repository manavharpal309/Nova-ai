package com.nova.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.Inflater
import java.util.zip.ZipFile

object FileDocTool {

    private val TEXT_EXTS = setOf(
        "txt", "md", "markdown", "csv", "tsv", "json", "xml", "html", "htm", "log",
        "kt", "java", "py", "js", "ts", "css", "yml", "yaml", "ini", "conf", "sh",
        "gradle", "properties", "srt", "vtt", "sql", "c", "cpp", "h", "rs", "go", "php"
    )
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif")
    private val MAX_FILE_BYTES = 25L * 1024L * 1024L

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needsFilesPermission(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("error", "Files access permission is off. Ask the user to allow Nova 'All files access' in the settings screen that just opened, then try again.")
            .put("needs_files_permission", true)

    fun hasFilesAccess(ctx: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ctx.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
                PackageManager.PERMISSION_GRANTED
        }
    } catch (_: Throwable) {
        false
    }

    private fun resolvePath(raw: String): File {
        val p = raw.trim()
        return when {
            p.startsWith("/") -> File(p)
            p.startsWith("sdcard/", ignoreCase = true) -> File("/$p")
            p.startsWith("storage/", ignoreCase = true) -> File("/$p")
            else -> File(Environment.getExternalStorageDirectory(), p)
        }
    }

    private fun clip(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max).trimEnd() + "\n…(truncated, ${text.length - max} chars more)"

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1L shl 30 -> String.format(Locale.US, "%.2f GB", bytes / 1073741824.0)
        bytes >= 1L shl 20 -> String.format(Locale.US, "%.1f MB", bytes / 1048576.0)
        bytes >= 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }

    fun listFiles(ctx: Context, args: JSONObject): JSONObject {
        return try {
            val raw = args.optString("path").trim()
            val query = args.optString("query").trim().lowercase(Locale.ROOT)
            val limit = args.optInt("limit", 30).coerceIn(1, 100)
            val dirs = if (raw.isEmpty()) {
                listOf(
                    File(Environment.getExternalStorageDirectory(), "Download"),
                    File(Environment.getExternalStorageDirectory(), "Documents"),
                    File(Environment.getExternalStorageDirectory(), "DCIM"),
                    File(Environment.getExternalStorageDirectory(), "Pictures")
                ).filter { it.exists() }
            } else {
                listOf(resolvePath(raw))
            }
            val found = mutableListOf<File>()
            var denied = false
            for (dir in dirs) {
                if (!dir.exists() || !dir.isDirectory) {
                    if (dir == dirs.last() && found.isEmpty()) return fail("Folder not found: ${dir.absolutePath}")
                    continue
                }
                val children = try {
                    dir.listFiles()
                } catch (_: Throwable) {
                    null
                }
                if (children == null) {
                    denied = true
                    continue
                }
                for (f in children) {
                    if (f.name.startsWith(".")) continue
                    if (query.isNotEmpty() && !f.name.lowercase(Locale.ROOT).contains(query)) continue
                    found.add(f)
                }
            }
            if (found.isEmpty() && denied) return needsFilesPermission()
            if (found.isEmpty() && !hasFilesAccess(ctx) && dirs.any { it.absolutePath.startsWith("/storage") || it.absolutePath.startsWith("/sdcard") }) {
                return needsFilesPermission()
            }
            if (found.isEmpty()) return ok("No files found" + (if (query.isNotEmpty()) " matching \"${args.optString("query")}\"" else ""))
            val sorted = found.sortedWith(
                compareBy<File> { if (it.isDirectory) 0 else 1 }.thenByDescending { it.lastModified() }
            ).take(limit)
            val fmt = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.US)
            val sb = StringBuilder()
            sb.append("Files (${sorted.size}):\n")
            for (f in sorted) {
                if (f.isDirectory) {
                    sb.append("[DIR] ").append(f.absolutePath).append("/\n")
                } else {
                    sb.append("[FILE] ").append(f.name)
                        .append(" — ").append(formatSize(f.length()))
                        .append(" · ").append(fmt.format(Date(f.lastModified())))
                        .append("\n   ").append(f.absolutePath).append("\n")
                }
            }
            sb.append("\nUse read_file with a full path to read a file.")
            ok(sb.toString().trim())
        } catch (t: Throwable) {
            if (!hasFilesAccess(ctx)) needsFilesPermission() else fail("List failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    fun readFile(ctx: Context, args: JSONObject): JSONObject {
        val rawPath = args.optString("path").trim()
        if (rawPath.isEmpty()) return fail("path is required")
        val query = args.optString("query").trim()
        val maxChars = args.optInt("max_chars", 6000).coerceIn(500, 16000)
        var tmpFile: File? = null
        return try {
            val isUri = rawPath.startsWith("content://") || rawPath.startsWith("file://")
            val file: File = if (isUri) {
                val uri = android.net.Uri.parse(rawPath)
                val ext = guessExtension(rawPath)
                val tmp = File(ctx.cacheDir, "nova_doc_${System.currentTimeMillis()}.${ext.ifEmpty { "bin" }}")
                val ins = ctx.contentResolver.openInputStream(uri)
                    ?: return fail("File could not be opened: $rawPath")
                ins.use { input -> tmp.outputStream().use { output -> input.copyTo(output) } }
                tmpFile = tmp
                tmp
            } else {
                resolvePath(rawPath)
            }
            if (!file.exists() || !file.isFile) return fail("File not found: $rawPath")
            if (file.length() > MAX_FILE_BYTES) return fail("File is too large (${formatSize(file.length())}). Max ${formatSize(MAX_FILE_BYTES)}.")
            if (!isUri && !file.canRead() && !hasFilesAccess(ctx)) return needsFilesPermission()
            val name = if (isUri) rawPath.substringAfterLast('/').substringAfterLast('%') else file.name
            val ext = (if (isUri) guessExtension(rawPath) else file.extension).lowercase(Locale.ROOT)
            val bytes = try {
                file.readBytes()
            } catch (se: SecurityException) {
                return if (hasFilesAccess(ctx)) fail("Cannot read file: ${se.message}") else needsFilesPermission()
            } catch (io: java.io.FileNotFoundException) {
                return if (hasFilesAccess(ctx)) fail("Cannot read file: ${io.message}") else needsFilesPermission()
            }
            var source = "text"
            val text: String = when {
                ext in TEXT_EXTS -> bytes.toString(Charsets.UTF_8)
                ext == "docx" -> { source = "docx"; docxText(file) }
                ext == "xlsx" -> { source = "xlsx"; xlsxText(file) }
                ext == "pptx" -> { source = "pptx"; pptxText(file) }
                ext == "pdf" -> {
                    val local = pdfLocalText(bytes)
                    if (local.length >= 80 && printableRatio(local) > 0.75) {
                        source = "pdf-text"
                        local
                    } else {
                        val key = Prefs.apiKey(ctx)
                        if (key.isNotBlank()) {
                            val ocr = pdfOcr(file, key)
                            if (ocr.isNotBlank()) { source = "pdf-ocr"; ocr } else {
                                if (local.isNotBlank()) { source = "pdf-text"; local } else return fail("PDF se text nahi nikla (empty ya password-protected)")
                            }
                        } else {
                            if (local.isNotBlank() && local.length >= 40) { source = "pdf-text"; local }
                            else return fail("Ye scanned PDF lagta hai. OCR ke liye Settings > Assistant me Gemini API key set karo.")
                        }
                    }
                }
                ext in IMAGE_EXTS -> {
                    source = "image-ocr"
                    val key = Prefs.apiKey(ctx)
                    if (key.isBlank()) return fail("Image se text padhne ke liye Gemini API key chahiye (Settings > Assistant).")
                    imageOcr(file, key)
                }
                else -> {
                    if (looksLikeText(bytes)) bytes.toString(Charsets.UTF_8)
                    else return fail("Unsupported file type: ${if (ext.isEmpty()) "unknown" else ".$ext"}. Supported: PDF, DOCX, XLSX, PPTX, TXT, CSV, JSON, code and images.")
                }
            }
            if (text.isBlank()) return fail("File is empty or no readable text found: $name")
            val body = applyQuery(text, query, maxChars)
            val out = StringBuilder()
            out.append("File: ").append(name).append(" (").append(formatSize(file.length())).append(", ").append(source).append(")\n")
            if (query.isNotEmpty()) out.append("Query: ").append(query).append("\n")
            out.append("\n").append(body)
            ok(clip(out.toString(), maxChars + 400))
        } catch (t: Throwable) {
            fail("Read failed: ${t.message ?: t.javaClass.simpleName}")
        } finally {
            tmpFile?.let { try { it.delete() } catch (_: Throwable) {} }
        }
    }

    private fun guessExtension(path: String): String {
        val clean = path.substringBefore('?').substringAfterLast('/').substringAfterLast('.')
        return if (clean.length in 1..8 && clean.all { it.isLetterOrDigit() }) clean.lowercase(Locale.ROOT) else ""
    }

    private fun looksLikeText(bytes: ByteArray): Boolean {
        val n = minOf(bytes.size, 2000)
        if (n == 0) return false
        var bad = 0
        for (i in 0 until n) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return false
            if (b < 9 || (b in 14..31)) bad++
        }
        return bad * 100 / n < 5
    }

    private fun printableRatio(s: String): Double {
        if (s.isEmpty()) return 0.0
        val sample = s.take(4000)
        var good = 0
        for (ch in sample) {
            if (ch.isLetterOrDigit() || ch.isWhitespace() || ch in ".,;:!?()-_'\"%/&@#[]{}<>+=*" ) good++
        }
        return good.toDouble() / sample.length
    }

    private fun applyQuery(text: String, query: String, maxChars: Int): String {
        val clean = text.replace("\r\n", "\n").replace("\r", "\n")
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
        if (query.isEmpty()) return clip(clean, maxChars)
        val tokens = Regex("[\\p{L}\\p{N}]+").findAll(query.lowercase(Locale.ROOT))
            .map { it.value }.filter { it.length > 2 }.toList()
        if (tokens.isEmpty()) return clip(clean, maxChars)
        val lines = clean.split('\n')
        val selected = LinkedHashSet<Int>()
        for ((i, line) in lines.withIndex()) {
            val lower = line.lowercase(Locale.ROOT)
            var score = if (lower.contains(query.lowercase(Locale.ROOT))) 5 else 0
            for (t in tokens) if (lower.contains(t)) score++
            if (score > 0) {
                for (j in maxOf(0, i - 1)..minOf(lines.lastIndex, i + 1)) selected.add(j)
            }
        }
        if (selected.isEmpty()) return clip(clean, maxChars)
        val sb = StringBuilder()
        var last = -2
        for (i in selected.sorted()) {
            if (last >= 0 && i > last + 1) sb.append("…\n")
            sb.append(lines[i]).append('\n')
            last = i
            if (sb.length > maxChars) break
        }
        return clip(sb.toString().trim(), maxChars)
    }

    private fun decodeEntities(s: String): String = s
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&nbsp;", " ")
        .replace(Regex("&#x([0-9a-fA-F]+);")) { m ->
            try { String(Character.toChars(m.groupValues[1].toInt(16))) } catch (_: Throwable) { "" }
        }
        .replace(Regex("&#(\\d+);")) { m ->
            try { String(Character.toChars(m.groupValues[1].toInt())) } catch (_: Throwable) { "" }
        }

    private fun xmlToText(xml: String): String =
        decodeEntities(xml.replace(Regex("<[^>]+>"), " ")).replace(Regex("[ \\t]+"), " ")
            .replace(Regex(" *\\n *"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()

    private fun docxText(file: File): String {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry("word/document.xml") ?: return ""
            val xml = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val marked = xml
                .replace("</w:p>", "\n")
                .replace("<w:tab/>", "\t")
                .replace("<w:br/>", "\n")
                .replace("<w:cr/>", "\n")
            return xmlToText(marked)
        }
    }

    private fun xlsxText(file: File): String {
        ZipFile(file).use { zip ->
            val shared = mutableListOf<String>()
            zip.getEntry("xl/sharedStrings.xml")?.let { entry ->
                val xml = zip.getInputStream(entry).bufferedReader(Charsets.UTF_8).use { it.readText() }
                for (m in Regex("<si>(.*?)</si>", RegexOption.DOT_MATCHES_ALL).findAll(xml)) {
                    shared.add(decodeEntities(m.groupValues[1].replace(Regex("<[^>]+>"), "")))
                }
            }
            val sheets = zip.entries().toList()
                .filter { it.name.matches(Regex("xl/worksheets/sheet\\d+\\.xml")) }
                .sortedBy { Regex("(\\d+)").find(it.name)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
            val sb = StringBuilder()
            for (sheet in sheets) {
                val xml = zip.getInputStream(sheet).bufferedReader(Charsets.UTF_8).use { it.readText() }
                for (row in Regex("<row[^>]*>(.*?)</row>", RegexOption.DOT_MATCHES_ALL).findAll(xml)) {
                    val cells = mutableListOf<String>()
                    for (cell in Regex("<c([^>]*)>(.*?)</c>", RegexOption.DOT_MATCHES_ALL).findAll(row.groupValues[1])) {
                        val attrs = cell.groupValues[1]
                        val inner = cell.groupValues[2]
                        val raw = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(inner)?.groupValues?.get(1)
                            ?: Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).find(inner)?.groupValues?.get(1)
                            ?: ""
                        val value = if (attrs.contains("t=\"s\"")) {
                            raw.trim().toIntOrNull()?.let { shared.getOrNull(it) } ?: ""
                        } else decodeEntities(raw)
                        cells.add(value.replace('\n', ' '))
                    }
                    if (cells.any { it.isNotBlank() }) sb.append(cells.joinToString("\t")).append('\n')
                }
                sb.append('\n')
            }
            return sb.toString().trim()
        }
    }

    private fun pptxText(file: File): String {
        ZipFile(file).use { zip ->
            val slides = zip.entries().toList()
                .filter { it.name.matches(Regex("ppt/slides/slide\\d+\\.xml")) }
                .sortedBy { Regex("(\\d+)").find(it.name)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
            val sb = StringBuilder()
            for ((idx, slide) in slides.withIndex()) {
                val xml = zip.getInputStream(slide).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val texts = Regex("<a:t>(.*?)</a:t>", RegexOption.DOT_MATCHES_ALL).findAll(xml)
                    .map { decodeEntities(it.groupValues[1]) }.filter { it.isNotBlank() }.toList()
                if (texts.isNotEmpty()) sb.append("Slide ${idx + 1}:\n").append(texts.joinToString("\n")).append("\n\n")
            }
            return sb.toString().trim()
        }
    }

    private fun inflate(data: ByteArray): ByteArray {
        return try {
            val inf = Inflater()
            inf.setInput(data)
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (!inf.finished()) {
                val n = inf.inflate(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
            inf.end()
            out.toByteArray()
        } catch (_: Throwable) {
            ByteArray(0)
        }
    }

    private fun unescapePdf(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '\\' || i == s.length - 1) {
                sb.append(c)
                i++
                continue
            }
            i++
            when (val e = s[i]) {
                'n' -> sb.append('\n')
                'r' -> sb.append('\r')
                't' -> sb.append('\t')
                'b' -> sb.append('\b')
                'f' -> sb.append('\u000C')
                '(', ')', '\\' -> sb.append(e)
                in '0'..'7' -> {
                    var oct = ""
                    var k = i
                    while (k < s.length && k < i + 3 && s[k] in '0'..'7') { oct += s[k]; k++ }
                    sb.append((oct.toIntOrNull(8) ?: 32).toChar())
                    i = k
                    continue
                }
                else -> sb.append(e)
            }
            i++
        }
        return sb.toString()
    }

    private fun pdfLocalText(bytes: ByteArray): String {
        val raw = String(bytes, Charsets.ISO_8859_1)
        val out = StringBuilder()
        val stringRe = Regex("\\((?:\\\\.|[^\\\\()])*\\)")
        var idx = 0
        while (true) {
            val s = raw.indexOf("stream", idx)
            if (s < 0) break
            var start = s + 6
            if (start < raw.length && raw[start] == '\r') start++
            if (start < raw.length && raw[start] == '\n') start++
            val e = raw.indexOf("endstream", start)
            if (e < 0) break
            idx = e + 9
            val dict = raw.substring(maxOf(0, s - 500), s)
            var data = raw.substring(start, e).toByteArray(Charsets.ISO_8859_1)
            if (dict.contains("FlateDecode") || dict.contains("/Fl")) data = inflate(data)
            if (data.isEmpty()) continue
            val content = String(data, Charsets.ISO_8859_1)
            if (!content.contains("BT") && !content.contains("Tj") && !content.contains("TJ")) continue
            for (m in stringRe.findAll(content)) {
                val token = m.value
                if (token.length < 3) continue
                val un = unescapePdf(token.substring(1, token.length - 1))
                if (un.isNotBlank()) out.append(un).append(' ')
            }
            if (out.length > 250000) break
        }
        return out.toString().replace(Regex("[ \\t]+"), " ").replace(Regex(" ?\\n ?"), "\n").trim()
    }

    private fun pdfOcr(file: File, apiKey: String): String {
        val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        pfd.use {
            PdfRenderer(it).use { renderer ->
                val pages = minOf(renderer.pageCount, 6)
                val sb = StringBuilder()
                for (i in 0 until pages) {
                    val page = renderer.openPage(i)
                    try {
                        val w = 1240
                        val h = ((w.toFloat() * page.height / page.width).toInt()).coerceIn(200, 2400)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val text = try {
                            ScreenVision.callGemini(
                                apiKey,
                                "Extract all readable text from this document page (OCR). Preserve paragraphs and line breaks. Reply with only the extracted text.",
                                bmp
                            )
                        } finally {
                            bmp.recycle()
                        }
                        if (text.isNotBlank()) sb.append(text.trim()).append("\n\n")
                    } finally {
                        page.close()
                    }
                }
                return sb.toString().trim()
            }
        }
    }

    private fun imageOcr(file: File, apiKey: String): String {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        var sample = 1
        while (opts.outWidth > 0 && opts.outWidth / sample > 1800) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: throw IllegalStateException("Could not decode image")
        return try {
            ScreenVision.callGemini(
                apiKey,
                "Read all text in this image (OCR). Preserve lines and layout. If there is no text, briefly describe the image. Reply concisely.",
                bmp
            )
        } finally {
            bmp.recycle()
        }
    }
}
