package com.nova.live

import android.content.ContentValues
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DocumentStudioTool {

    private fun ok(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", true).put("result", message).apply(extra)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "docx" }
        return try {
            when (action) {
                "docx", "word", "doc", "document" -> makeDocx(ctx, args)
                "xlsx", "excel", "spreadsheet", "sheet" -> makeXlsx(ctx, args)
                "pptx", "ppt", "powerpoint", "slides", "presentation" -> makePptx(ctx, args)
                "pdf", "hindi_pdf", "hindi-pdf" -> makePdf(ctx, args)
                "resume", "cv", "biodata" -> makeResume(ctx, args)
                else -> fail("Unknown document_studio action: $action. Use docx, xlsx, pptx, pdf or resume.")
            }
        } catch (t: Throwable) {
            fail("Document studio error: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    private fun fileBase(args: JSONObject, title: String, fallback: String): String {
        val explicit = args.optString("filename", "").trim()
        if (explicit.isNotEmpty()) return DocumentStudioCore.safeFileName(explicit, fallback)
        val base = if (title.trim().isNotEmpty()) DocumentStudioCore.safeFileName(title, fallback) else fallback
        return "$base-${stamp()}"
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

    private fun saveGenerated(ctx: Context, name: String, mime: String, bytes: ByteArray): JSONObject {
        val saved = saveBytes(ctx, name, mime, bytes)
        var shareUri = ""
        try {
            val dir = File(ctx.cacheDir, "shares")
            if (!dir.exists()) dir.mkdirs()
            File(dir, name).writeBytes(bytes)
            shareUri = "content://${ctx.packageName}.share/${Uri.encode(name)}"
        } catch (_: Throwable) {
        }
        return JSONObject()
            .put("file", saved)
            .put("uri", shareUri)
            .put("name", name)
            .put("mime", mime)
            .put("bytes", bytes.size)
    }

    private fun makeDocx(ctx: Context, args: JSONObject): JSONObject {
        val model = DocumentStudioCore.parseDoc(args)
        val data = DocumentStudioCore.docx(model)
        val name = fileBase(args, model.title, "document") + ".docx"
        val saved = saveGenerated(ctx, name, DocumentStudioCore.MIME_DOCX, data)
        val sections = model.sections.size
        return ok(
            "Word document '${model.title}' ban gaya ($sections sections, ${data.size / 1024} KB). Saved: ${saved.optString("file")}. Share ke liye URI: ${saved.optString("uri")}"
        ) {
            put("title", model.title)
            put("action", "docx")
            put("sections", sections)
            put("file", saved.optString("file"))
            put("uri", saved.optString("uri"))
            put("filename", name)
            put("mime", DocumentStudioCore.MIME_DOCX)
            put("bytes", data.size)
        }
    }

    private fun makeXlsx(ctx: Context, args: JSONObject): JSONObject {
        val sheets = DocumentStudioCore.parseSheets(args)
        val data = DocumentStudioCore.xlsx(sheets)
        val baseTitle = args.optString("title", "").ifEmpty { args.optString("filename", "") }.ifEmpty { "spreadsheet" }
        val name = fileBase(args, baseTitle, "spreadsheet") + ".xlsx"
        val saved = saveGenerated(ctx, name, DocumentStudioCore.MIME_XLSX, data)
        val rows = sheets.sumOf { it.rows.size }
        val names = sheets.joinToString(", ") { it.name }
        return ok(
            "Excel file ban gayi ($rows rows, sheets: $names, ${data.size / 1024} KB). Saved: ${saved.optString("file")}. Share ke liye URI: ${saved.optString("uri")}"
        ) {
            put("action", "xlsx")
            put("sheets", sheets.size)
            put("sheet_names", JSONArray(sheets.map { it.name }))
            put("rows", rows)
            put("file", saved.optString("file"))
            put("uri", saved.optString("uri"))
            put("filename", name)
            put("mime", DocumentStudioCore.MIME_XLSX)
            put("bytes", data.size)
        }
    }

    private fun makePptx(ctx: Context, args: JSONObject): JSONObject {
        val slides = DocumentStudioCore.parseSlides(args)
        val data = DocumentStudioCore.pptx(slides)
        val baseTitle = args.optString("title", "").ifEmpty { args.optString("filename", "") }.ifEmpty { "presentation" }
        val name = fileBase(args, baseTitle, "presentation") + ".pptx"
        val saved = saveGenerated(ctx, name, DocumentStudioCore.MIME_PPTX, data)
        return ok(
            "PowerPoint presentation ban gayi (${slides.size} slides, ${data.size / 1024} KB). Saved: ${saved.optString("file")}. Share ke liye URI: ${saved.optString("uri")}"
        ) {
            put("action", "pptx")
            put("slides", slides.size)
            put("file", saved.optString("file"))
            put("uri", saved.optString("uri"))
            put("filename", name)
            put("mime", DocumentStudioCore.MIME_PPTX)
            put("bytes", data.size)
        }
    }

    private fun makePdf(ctx: Context, args: JSONObject): JSONObject {
        val model = DocumentStudioCore.parseDoc(args)
        val pdf = buildPdf(model)
        val data = pdf.first
        val name = fileBase(args, model.title, "document") + ".pdf"
        val saved = saveGenerated(ctx, name, DocumentStudioCore.MIME_PDF, data)
        return ok(
            "PDF '${model.title}' ban gaya (${data.size / 1024} KB, ${pdf.second} pages, Hindi/English dono support). Saved: ${saved.optString("file")}. Share ke liye URI: ${saved.optString("uri")}"
        ) {
            put("title", model.title)
            put("action", "pdf")
            put("pages", pdf.second)
            put("file", saved.optString("file"))
            put("uri", saved.optString("uri"))
            put("filename", name)
            put("mime", DocumentStudioCore.MIME_PDF)
            put("bytes", data.size)
        }
    }

    private fun makeResume(ctx: Context, args: JSONObject): JSONObject {
        val model = DocumentStudioCore.resumeModel(args)
        val format = args.optString("format", "both").trim().lowercase(Locale.ROOT).ifEmpty { "both" }
        if (format !in setOf("pdf", "docx", "word", "both", "all")) {
            return fail("Resume format pdf, docx ya both hona chahiye (mila: $format).")
        }
        val base = fileBase(args, model.title, "resume")
        val files = JSONArray()
        val lines = mutableListOf<String>()
        if (format == "pdf" || format == "both" || format == "all") {
            val pdf = buildPdf(model)
            val info = saveGenerated(ctx, "$base.pdf", DocumentStudioCore.MIME_PDF, pdf.first)
            info.put("format", "pdf")
            info.put("pages", pdf.second)
            files.put(info)
            lines.add("PDF: ${info.optString("file")} (${pdf.first.size / 1024} KB, ${pdf.second} pages)")
        }
        if (format == "docx" || format == "word" || format == "both" || format == "all") {
            val docx = DocumentStudioCore.docx(model)
            val info = saveGenerated(ctx, "$base.docx", DocumentStudioCore.MIME_DOCX, docx)
            info.put("format", "docx")
            files.put(info)
            lines.add("Word: ${info.optString("file")} (${docx.size / 1024} KB)")
        }
        if (files.length() == 0) return fail("Resume file nahi ban payi.")
        val msg = "Resume '${model.title}' ban gaya.\n" + lines.joinToString("\n") +
            "\nShare URI: ${files.getJSONObject(0).optString("uri")}"
        return ok(msg) {
            put("action", "resume")
            put("name", model.title)
            put("count", files.length())
            put("files", files)
            put("file", files.getJSONObject(0).optString("file"))
            put("uri", files.getJSONObject(0).optString("uri"))
        }
    }

    private fun buildPdf(model: DocumentStudioCore.DocModel): Pair<ByteArray, Int> {
        val pdf = PdfDocument()
        val pageW = 595
        val pageH = 842
        val margin = 46f
        val top = 46f
        val bottom = 46f
        val contentW = (pageW - margin * 2).toInt()
        val ink = Color.parseColor("#111827")
        val headingColor = Color.parseColor("#1F4E79")
        val lineColor = Color.parseColor("#2563EB")
        val footColor = Color.parseColor("#94A3B8")

        var pageNum = 0
        var page: PdfDocument.Page? = null
        var canvas: Canvas? = null
        var y = top

        fun startPage() {
            pageNum++
            val p = pdf.startPage(PdfDocument.PageInfo.Builder(pageW, pageH, pageNum).create())
            page = p
            canvas = p.canvas
            y = top
        }

        fun finishPage() {
            val p = page ?: return
            try {
                val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = footColor
                    textSize = 8.5f
                    textAlign = Paint.Align.CENTER
                    typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                }
                p.canvas.drawText(pageNum.toString(), pageW / 2f, pageH - 20f, fp)
            } catch (_: Throwable) {
            }
            pdf.finishPage(p)
            page = null
            canvas = null
        }

        fun newPageIfNeeded(needed: Float) {
            if (y + needed <= pageH - bottom) return
            if (pageNum >= 250) return
            finishPage()
            startPage()
        }

        fun drawBlock(
            text: String,
            size: Float,
            bold: Boolean,
            color: Int,
            align: Layout.Alignment,
            spaceAfter: Float,
            underline: Boolean
        ) {
            if (text.isBlank()) return
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = size
                this.color = color
                typeface = Typeface.create("sans-serif", if (bold) Typeface.BOLD else Typeface.NORMAL)
                isSubpixelText = true
            }
            val layout = StaticLayout.Builder
                .obtain(text, 0, text.length, tp, contentW.coerceAtLeast(40))
                .setAlignment(align)
                .setIncludePad(false)
                .setLineSpacing(0f, 1.15f)
                .build()
            newPageIfNeeded(layout.height + spaceAfter + 28f)
            val c = canvas ?: return
            c.save()
            c.translate(margin, y)
            layout.draw(c)
            c.restore()
            y += layout.height
            if (underline && canvas != null) {
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = lineColor
                    strokeWidth = 1.4f
                }
                c.drawLine(margin, y + 2.5f, pageW - margin, y + 2.5f, p)
                y += 4f
            }
            y += spaceAfter
        }

        startPage()
        drawBlock(model.title, 20f, true, headingColor, Layout.Alignment.ALIGN_CENTER, 14f, false)
        for (s in model.sections) {
            if (s.heading.isNotBlank()) {
                drawBlock(s.heading, 13.5f, true, headingColor, Layout.Alignment.ALIGN_NORMAL, 7f, true)
            }
            for (item in s.items) {
                when (item.kind) {
                    DocumentStudioCore.KIND_SUB -> drawBlock(
                        item.text, 11.5f, true, ink, Layout.Alignment.ALIGN_NORMAL, 4f, false
                    )
                    DocumentStudioCore.KIND_BULLET -> drawBlock(
                        "• " + item.text, 10.5f, false, ink, Layout.Alignment.ALIGN_NORMAL, 3.5f, false
                    )
                    else -> drawBlock(
                        item.text, 10.5f, false, ink, Layout.Alignment.ALIGN_NORMAL, 6f, false
                    )
                }
            }
        }
        finishPage()
        val out = ByteArrayOutputStream()
        pdf.writeTo(out)
        pdf.close()
        return out.toByteArray() to pageNum
    }
}
