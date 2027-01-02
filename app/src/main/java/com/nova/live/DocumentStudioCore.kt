package com.nova.live

import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object DocumentStudioCore {

    const val MIME_DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
    const val MIME_XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
    const val MIME_PPTX = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
    const val MIME_PDF = "application/pdf"

    const val KIND_P = "p"
    const val KIND_BULLET = "bullet"
    const val KIND_SUB = "sub"

    const val MAX_SECTIONS = 60
    const val MAX_ITEMS = 400
    const val MAX_SHEETS = 20
    const val MAX_ROWS = 2000
    const val MAX_COLS = 40
    const val MAX_SLIDES = 60
    const val MAX_SLIDE_BULLETS = 14

    data class Item(val kind: String, val text: String)
    data class Section(val heading: String, val items: List<Item>)
    data class DocModel(val title: String, val sections: List<Section>)
    data class SheetModel(val name: String, val rows: List<List<String>>)
    data class SlideModel(val title: String, val bullets: List<String>)

    fun clean(raw: String?, max: Int): String =
        raw.orEmpty().replace('\u0000', ' ').replace(Regex("\\s+"), " ").trim().take(max)

    fun xmlEscape(raw: String, max: Int = 4000): String {
        val text = raw.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ').replace('\t', ' ')
            .filter { ch -> ch.code >= 0x20 && ch.code != 0x7F && (ch.code < 0x7F || ch.code > 0x9F) }
            .take(max)
        val sb = StringBuilder(text.length + 16)
        for (ch in text) {
            when (ch) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun safeFileName(raw: String, fallback: String, max: Int = 60): String {
        val base = raw.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .substringBeforeLast('.', "")
            .ifEmpty { raw.trim().substringAfterLast('/').substringAfterLast('\\') }
            .ifEmpty { fallback }
            .replace(Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]"), "_")
            .replace(Regex("\\s+"), "_")
            .trim('_', '.', ' ')
        return base.ifEmpty { fallback }.take(max)
    }

    private fun rawList(value: Any?): List<String> {
        val out = mutableListOf<String>()
        when (value) {
            is JSONArray -> {
                for (i in 0 until value.length()) {
                    if (value.isNull(i)) continue
                    val item = value.opt(i)
                    val s = when (item) {
                        is JSONObject -> item.optString("text", item.optString("content", "")).trim()
                        else -> item?.toString()?.trim().orEmpty()
                    }
                    if (s.isNotEmpty()) out.add(s)
                }
            }
            is String -> {
                for (part in value.split('\n', ';')) {
                    val s = part.trim()
                    if (s.isNotEmpty()) out.add(s)
                }
            }
            null -> {
            }
            else -> {
                val s = value.toString().trim()
                if (s.isNotEmpty()) out.add(s)
            }
        }
        return out
    }

    private fun fieldList(o: JSONObject, vararg keys: String): List<String> {
        for (k in keys) {
            if (!o.has(k) || o.isNull(k)) continue
            val list = rawList(o.opt(k))
            if (list.isNotEmpty()) return list
        }
        return emptyList()
    }

    private fun fieldStr(o: JSONObject, vararg keys: String): String {
        for (k in keys) {
            if (o.isNull(k)) continue
            val v = o.optString(k, "").trim()
            if (v.isNotEmpty() && v != "null") return v
        }
        return ""
    }

    fun parseContent(titleRaw: String, contentRaw: String): DocModel {
        var title = clean(titleRaw, 160)
        val lines = contentRaw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val sections = mutableListOf<Section>()
        var heading = ""
        val items = mutableListOf<Item>()
        val para = StringBuilder()

        fun flushPara() {
            val t = clean(para.toString(), 4000)
            if (t.isNotEmpty()) items.add(Item(KIND_P, t))
            para.setLength(0)
        }

        fun flushSection() {
            flushPara()
            if (heading.isNotEmpty() || items.isNotEmpty()) {
                sections.add(Section(heading, items.toList()))
                items.clear()
                heading = ""
            }
        }

        for (rawLine in lines) {
            val line = rawLine.trim()
            if (line.isEmpty()) {
                flushPara()
                continue
            }
            if (line.startsWith("##")) {
                flushPara()
                val sub = clean(line.trimStart('#'), 160)
                if (sub.isNotEmpty()) items.add(Item(KIND_SUB, sub))
                continue
            }
            if (line.startsWith("#")) {
                flushSection()
                heading = clean(line.trimStart('#'), 160)
                continue
            }
            if (line == "---" || line == "***" || line == "___") {
                flushPara()
                continue
            }
            val bullet = when {
                line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ") ||
                    line.startsWith("– ") || line.startsWith("— ") -> true
                Regex("""^\d{1,3}[.)]\s+.*""").matches(line) -> true
                else -> false
            }
            if (bullet) {
                flushPara()
                val text = clean(line.drop(2), 1000)
                if (text.isNotEmpty()) items.add(Item(KIND_BULLET, text))
                continue
            }
            if (para.isNotEmpty()) para.append(' ')
            para.append(line)
        }
        flushSection()

        val limited = sections.take(MAX_SECTIONS).map { s -> Section(s.heading, s.items.take(MAX_ITEMS)) }
        if (title.isEmpty()) {
            title = limited.firstOrNull { it.heading.isNotEmpty() }?.heading ?: "Document"
        }
        return DocModel(title, limited)
    }

    fun parseDoc(args: JSONObject): DocModel {
        var title = clean(args.optString("title", ""), 160)
        val sections = mutableListOf<Section>()
        val arr = args.optJSONArray("sections")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                if (sections.size >= MAX_SECTIONS) break
                val o = arr.optJSONObject(i) ?: continue
                val heading = clean(fieldStr(o, "heading", "title", "name"), 160)
                val items = mutableListOf<Item>()
                for (p in fieldList(o, "paragraphs", "paragraph", "body", "content", "text")) {
                    val t = clean(p, 4000)
                    if (t.isNotEmpty()) items.add(Item(KIND_P, t))
                }
                for (b in fieldList(o, "bullets", "points", "lines")) {
                    val t = clean(b, 1000)
                    if (t.isNotEmpty()) items.add(Item(KIND_BULLET, t))
                }
                val blocks = o.optJSONArray("blocks")
                if (blocks != null) {
                    for (k in 0 until blocks.length()) {
                        val b = blocks.optJSONObject(k) ?: continue
                        val type = b.optString("type", "p").trim().lowercase(Locale.ROOT)
                        val text = clean(fieldStr(b, "text", "content"), 1000)
                        if (text.isEmpty()) continue
                        val kind = when {
                            type.startsWith("bul") -> KIND_BULLET
                            type.startsWith("sub") || type.startsWith("head") -> KIND_SUB
                            else -> KIND_P
                        }
                        items.add(Item(kind, text))
                    }
                }
                if (heading.isNotEmpty() || items.isNotEmpty()) {
                    sections.add(Section(heading, items.take(MAX_ITEMS)))
                }
            }
        }
        val content = args.optString("content", "").ifEmpty { args.optString("text", "") }
        if (sections.isEmpty()) {
            if (content.isBlank()) throw IllegalArgumentException("Document ke liye content ya sections do.")
            val parsed = parseContent(title, content)
            if (parsed.sections.isEmpty()) throw IllegalArgumentException("Document content khali hai.")
            return DocModel(if (title.isEmpty()) parsed.title else title, parsed.sections)
        }
        if (title.isEmpty()) title = sections.firstOrNull { it.heading.isNotEmpty() }?.heading ?: "Document"
        return DocModel(title, sections)
    }

    fun resumeModel(args: JSONObject): DocModel {
        val name = clean(fieldStr(args, "name", "full_name", "candidate"), 120).ifEmpty { "Resume" }
        val role = clean(fieldStr(args, "role", "title", "designation"), 120)
        val phone = clean(fieldStr(args, "phone", "mobile", "contact"), 80)
        val email = clean(fieldStr(args, "email", "mail"), 120)
        val location = clean(fieldStr(args, "location", "city", "address"), 120)
        val link = clean(fieldStr(args, "link", "linkedin", "portfolio", "website"), 160)
        val contact = listOf(role, phone, email, location, link).filter { it.isNotEmpty() }.joinToString(" • ")
        val sections = mutableListOf<Section>()
        if (contact.isNotEmpty()) sections.add(Section("", listOf(Item(KIND_P, contact))))

        val summary = clean(fieldStr(args, "summary", "objective", "about"), 3000)
        if (summary.isNotEmpty()) sections.add(Section("Summary", listOf(Item(KIND_P, summary))))

        val skills = fieldList(args, "skills")
            .flatMap { it.split(',') }
            .map { clean(it, 60) }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(40)
        if (skills.isNotEmpty()) {
            sections.add(Section("Skills", listOf(Item(KIND_P, skills.joinToString(", ")))))
        }

        val expItems = mutableListOf<Item>()
        val expArr = args.optJSONArray("experience")
        if (expArr != null) {
            for (i in 0 until expArr.length()) {
                val o = expArr.optJSONObject(i)
                if (o != null) {
                    val r = clean(fieldStr(o, "role", "title", "position"), 120)
                    val c = clean(fieldStr(o, "company", "organization", "org"), 120)
                    val period = clean(fieldStr(o, "period", "dates", "duration", "time"), 80)
                    val header = listOf(r, c, period).filter { it.isNotEmpty() }.joinToString(" • ")
                    if (header.isNotEmpty()) expItems.add(Item(KIND_SUB, header))
                    for (b in fieldList(o, "bullets", "points", "description", "details", "work")) {
                        val t = clean(b, 1000)
                        if (t.isNotEmpty()) expItems.add(Item(KIND_BULLET, t))
                    }
                } else {
                    val s = expArr.optString(i, "").trim()
                    if (s.isNotEmpty()) expItems.add(Item(KIND_SUB, clean(s, 200)))
                }
            }
        }
        val expText = fieldStr(args, "experience_text")
        if (expItems.isEmpty() && expText.isNotEmpty()) {
            for (line in expText.split('\n')) {
                val s = clean(line, 500)
                if (s.isNotEmpty()) expItems.add(Item(KIND_BULLET, s))
            }
        }
        if (expItems.isNotEmpty()) sections.add(Section("Experience", expItems.take(MAX_ITEMS)))

        val eduItems = mutableListOf<Item>()
        val eduArr = args.optJSONArray("education")
        if (eduArr != null) {
            for (i in 0 until eduArr.length()) {
                val o = eduArr.optJSONObject(i)
                if (o != null) {
                    val d = clean(fieldStr(o, "degree", "course", "title"), 120)
                    val inst = clean(fieldStr(o, "institution", "school", "college", "university"), 140)
                    val period = clean(fieldStr(o, "period", "year", "years", "dates"), 80)
                    val score = clean(fieldStr(o, "score", "grade", "cgpa", "percentage"), 60)
                    val header = listOf(d, inst, period, score).filter { it.isNotEmpty() }.joinToString(" • ")
                    if (header.isNotEmpty()) eduItems.add(Item(KIND_SUB, header))
                    for (b in fieldList(o, "bullets", "points", "details")) {
                        val t = clean(b, 1000)
                        if (t.isNotEmpty()) eduItems.add(Item(KIND_BULLET, t))
                    }
                } else {
                    val s = eduArr.optString(i, "").trim()
                    if (s.isNotEmpty()) eduItems.add(Item(KIND_SUB, clean(s, 200)))
                }
            }
        }
        if (eduItems.isNotEmpty()) sections.add(Section("Education", eduItems.take(MAX_ITEMS)))

        val projItems = mutableListOf<Item>()
        val projArr = args.optJSONArray("projects")
        if (projArr != null) {
            for (i in 0 until projArr.length()) {
                val o = projArr.optJSONObject(i) ?: continue
                val pname = clean(fieldStr(o, "name", "title", "project"), 120)
                val period = clean(fieldStr(o, "period", "dates"), 80)
                val desc = clean(fieldStr(o, "description", "desc", "summary"), 1000)
                val header = listOf(pname, period).filter { it.isNotEmpty() }.joinToString(" • ")
                if (header.isNotEmpty()) projItems.add(Item(KIND_SUB, header))
                val bullets = fieldList(o, "bullets", "points", "details")
                if (bullets.isNotEmpty()) {
                    for (b in bullets) {
                        val t = clean(b, 1000)
                        if (t.isNotEmpty()) projItems.add(Item(KIND_BULLET, t))
                    }
                } else if (desc.isNotEmpty()) {
                    projItems.add(Item(KIND_P, desc))
                }
            }
        }
        if (projItems.isNotEmpty()) sections.add(Section("Projects", projItems.take(MAX_ITEMS)))

        val extra = fieldList(args, "certifications", "achievements", "awards")
        if (extra.isNotEmpty()) {
            sections.add(Section("Certifications & Achievements", extra.map { Item(KIND_BULLET, clean(it, 1000)) }.take(40)))
        }
        val languages = fieldList(args, "languages")
            .flatMap { it.split(',') }
            .map { clean(it, 60) }
            .filter { it.isNotEmpty() }
        if (languages.isNotEmpty()) {
            sections.add(Section("Languages", listOf(Item(KIND_P, languages.joinToString(", ")))))
        }
        return DocModel(name, sections.take(MAX_SECTIONS))
    }

    fun cleanSheetName(raw: String, fallback: String): String {
        val base = raw.replace(Regex("[\\\\/\\[\\]:*?]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .trim('\'')
            .take(31)
        return base.ifEmpty { fallback }
    }

    private fun uniqueSheetName(raw: String, fallback: String, used: MutableSet<String>): String {
        val base = cleanSheetName(raw, fallback)
        var name = base
        var n = 2
        while (!used.add(name.lowercase(Locale.ROOT))) {
            val suffix = " ($n)"
            name = (base.take((31 - suffix.length).coerceAtLeast(1)) + suffix)
            n++
        }
        return name
    }

    private fun splitCsvLine(line: String, delimiter: Char): List<String> {
        if (!line.contains('"')) return line.split(delimiter).map { it.trim() }
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length && line[i + 1] == '"') {
                    cur.append('"')
                    i += 2
                    continue
                }
                inQuotes = !inQuotes
            } else if (ch == delimiter && !inQuotes) {
                out.add(cur.toString().trim())
                cur.setLength(0)
            } else {
                cur.append(ch)
            }
            i++
        }
        out.add(cur.toString().trim())
        return out
    }

    private fun parseDelimited(text: String): List<List<String>> {
        val lines = text.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val delimiter = if (lines.any { it.contains('\t') }) '\t' else ','
        return lines.filter { it.isNotEmpty() }.map { line ->
            splitCsvLine(line, delimiter).map { clean(it, 2000) }.take(MAX_COLS)
        }
    }

    private fun rowsFromArray(arr: JSONArray?): List<List<String>> {
        if (arr == null) return emptyList()
        val rows = mutableListOf<List<String>>()
        for (i in 0 until arr.length()) {
            if (rows.size >= MAX_ROWS) break
            val rowArr = arr.optJSONArray(i)
            val cells = mutableListOf<String>()
            if (rowArr != null) {
                for (c in 0 until minOf(rowArr.length(), MAX_COLS)) {
                    if (rowArr.isNull(c)) {
                        cells.add("")
                    } else {
                        val v = rowArr.opt(c)
                        cells.add(clean(if (v == null) "" else v.toString(), 2000))
                    }
                }
            } else {
                cells.add(clean(arr.optString(i, ""), 2000))
            }
            rows.add(cells)
        }
        return rows
    }

    fun parseSheets(args: JSONObject): List<SheetModel> {
        val out = mutableListOf<SheetModel>()
        val used = mutableSetOf<String>()
        val arr = args.optJSONArray("sheets")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                if (out.size >= MAX_SHEETS) break
                val o = arr.optJSONObject(i) ?: continue
                val fallback = "Sheet${out.size + 1}"
                val name = uniqueSheetName(fieldStr(o, "name", "title", "sheet"), fallback, used)
                var rows = rowsFromArray(o.optJSONArray("rows"))
                if (rows.isEmpty()) {
                    val content = fieldStr(o, "content", "text", "csv", "tsv")
                    if (content.isNotEmpty()) rows = parseDelimited(content)
                }
                out.add(SheetModel(name, rows))
            }
        }
        if (out.isEmpty()) {
            var rows = rowsFromArray(args.optJSONArray("rows"))
            if (rows.isEmpty()) {
                val content = args.optString("content", "").ifEmpty { args.optString("csv", "").ifEmpty { args.optString("tsv", "") } }
                if (content.isNotBlank()) rows = parseDelimited(content)
            }
            if (rows.isNotEmpty()) {
                val fallback = "Sheet1"
                val name = uniqueSheetName(fieldStr(args, "sheet_name", "name", "title"), fallback, used)
                out.add(SheetModel(name, rows))
            }
        }
        if (out.isEmpty()) throw IllegalArgumentException("Excel ke liye sheets (name + rows) ya rows/csv data do.")
        return out
    }

    fun parseSlides(args: JSONObject): List<SlideModel> {
        val deckTitle = clean(args.optString("title", ""), 160)
        val slides = mutableListOf<SlideModel>()
        val arr = args.optJSONArray("slides")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                if (slides.size >= MAX_SLIDES) break
                val raw = arr.opt(i)
                when (raw) {
                    is JSONObject -> {
                        val t = clean(fieldStr(raw, "title", "heading"), 160)
                        val bullets = fieldList(raw, "bullets", "points", "lines", "content", "text")
                            .map { clean(it, 700) }
                            .filter { it.isNotEmpty() }
                            .take(MAX_SLIDE_BULLETS)
                        if (t.isNotEmpty() || bullets.isNotEmpty()) {
                            slides.add(SlideModel(t.ifEmpty { "Slide ${slides.size + 1}" }, bullets))
                        }
                    }
                    is String -> {
                        val t = clean(raw, 160)
                        if (t.isNotEmpty()) slides.add(SlideModel(t, emptyList()))
                    }
                }
            }
        }
        val content = args.optString("content", "").ifEmpty { args.optString("text", "") }
        if (slides.isEmpty() && content.isNotBlank()) {
            var curTitle = ""
            val curBullets = mutableListOf<String>()
            fun flush() {
                if (curTitle.isNotEmpty() || curBullets.isNotEmpty()) {
                    slides.add(
                        SlideModel(
                            curTitle.ifEmpty { deckTitle.ifEmpty { "Slide ${slides.size + 1}" } },
                            curBullets.take(MAX_SLIDE_BULLETS)
                        )
                    )
                    curTitle = ""
                    curBullets.clear()
                }
            }
            for (rawLine in content.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
                val line = rawLine.trim()
                if (line.isEmpty()) continue
                if (line.startsWith("#")) {
                    flush()
                    curTitle = clean(line.trimStart('#'), 160)
                    continue
                }
                val text = if (line.startsWith("- ") || line.startsWith("* ") || line.startsWith("• ")) {
                    line.drop(2)
                } else {
                    line
                }
                val cleaned = clean(text, 700)
                if (cleaned.isNotEmpty()) curBullets.add(cleaned)
                if (slides.size >= MAX_SLIDES) break
            }
            flush()
        }
        if (slides.isEmpty() && deckTitle.isNotEmpty()) {
            slides.add(SlideModel(deckTitle, emptyList()))
        }
        if (slides.isEmpty()) throw IllegalArgumentException("PowerPoint ke liye slides (title + bullets) ya content do.")
        return slides.take(MAX_SLIDES).map { s ->
            SlideModel(
                clean(s.title, 160),
                s.bullets.map { clean(it, 700) }.filter { it.isNotEmpty() }.take(MAX_SLIDE_BULLETS)
            )
        }
    }

    private fun zip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((name, bytes) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun bytes(text: String): ByteArray = text.toByteArray(Charsets.UTF_8)

    private fun docxParagraph(text: String, style: String): String {
        val pPr: String
        val rPr: String
        val content: String
        when (style) {
            "title" -> {
                pPr = """<w:pPr><w:jc w:val="center"/><w:spacing w:after="240"/></w:pPr>"""
                rPr = """<w:rPr><w:b/><w:sz w:val="40"/><w:color w:val="1F4E79"/></w:rPr>"""
                content = text
            }
            "heading" -> {
                pPr = """<w:pPr><w:spacing w:before="260" w:after="100"/><w:pBdr><w:bottom w:val="single" w:sz="6" w:space="2" w:color="2563EB"/></w:pBdr></w:pPr>"""
                rPr = """<w:rPr><w:b/><w:sz w:val="28"/><w:color w:val="1F4E79"/></w:rPr>"""
                content = text
            }
            "sub" -> {
                pPr = """<w:pPr><w:spacing w:before="160" w:after="60"/></w:pPr>"""
                rPr = """<w:rPr><w:b/><w:sz w:val="24"/></w:rPr>"""
                content = text
            }
            "bullet" -> {
                pPr = """<w:pPr><w:spacing w:after="70"/><w:ind w:left="600" w:hanging="320"/></w:pPr>"""
                rPr = """<w:rPr><w:sz w:val="22"/></w:rPr>"""
                content = "• " + text
            }
            else -> {
                pPr = """<w:pPr><w:spacing w:after="110" w:line="276" w:lineRule="auto"/></w:pPr>"""
                rPr = """<w:rPr><w:sz w:val="22"/></w:rPr>"""
                content = text
            }
        }
        return """<w:p>$pPr<w:r>$rPr<w:t xml:space="preserve">${xmlEscape(content)}</w:t></w:r></w:p>"""
    }

    fun docx(model: DocModel): ByteArray {
        val body = StringBuilder()
        body.append(docxParagraph(model.title, "title"))
        for (s in model.sections) {
            if (s.heading.isNotBlank()) body.append(docxParagraph(s.heading, "heading"))
            for (item in s.items) {
                val style = when (item.kind) {
                    KIND_SUB -> "sub"
                    KIND_BULLET -> "bullet"
                    else -> "p"
                }
                body.append(docxParagraph(item.text, style))
            }
        }
        val document = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$body<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1440" w:right="1440" w:bottom="1440" w:left="1440" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr></w:body></w:document>"""
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>"""
        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>"""
        return zip(
            listOf(
                "[Content_Types].xml" to bytes(contentTypes),
                "_rels/.rels" to bytes(rels),
                "word/document.xml" to bytes(document)
            )
        )
    }

    fun columnName(index: Int): String {
        var n = index
        val sb = StringBuilder()
        while (n >= 0) {
            sb.append(('A' + (n % 26)))
            n = n / 26 - 1
        }
        return sb.reverse().toString()
    }

    private fun isNumericCell(raw: String): Boolean {
        val v = raw.trim()
        if (v.isEmpty() || v.length > 15) return false
        if (!Regex("""-?\d+(\.\d+)?([eE][+-]?\d+)?""").matches(v)) return false
        val unsigned = v.removePrefix("-")
        return !(unsigned.length > 1 && unsigned[0] == '0' && unsigned[1].isDigit())
    }

    private fun sheetXml(sheet: SheetModel): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>""")
        for ((r, row) in sheet.rows.withIndex()) {
            sb.append("""<row r="${r + 1}">""")
            for ((c, rawCell) in row.withIndex()) {
                val cell = rawCell.trim()
                if (cell.isEmpty()) continue
                val ref = columnName(c) + (r + 1)
                if (isNumericCell(cell)) {
                    sb.append("""<c r="$ref"><v>${xmlEscape(cell, 30)}</v></c>""")
                } else {
                    sb.append("""<c r="$ref" t="inlineStr"><is><t xml:space="preserve">${xmlEscape(cell, 2000)}</t></is></c>""")
                }
            }
            sb.append("</row>")
        }
        sb.append("</sheetData></worksheet>")
        return sb.toString()
    }

    fun xlsx(rawSheets: List<SheetModel>): ByteArray {
        if (rawSheets.isEmpty()) throw IllegalArgumentException("Excel sheet khali hai.")
        val used = mutableSetOf<String>()
        val sheets = rawSheets.take(MAX_SHEETS).mapIndexed { i, s ->
            SheetModel(uniqueSheetName(s.name, "Sheet${i + 1}", used), s.rows.take(MAX_ROWS).map { it.take(MAX_COLS) })
        }
        val entries = mutableListOf<Pair<String, ByteArray>>()
        val typeOverrides = StringBuilder()
        typeOverrides.append("""<Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/styles.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"/>""")
        val sheetTags = StringBuilder()
        val rels = StringBuilder()
        for ((i, sheet) in sheets.withIndex()) {
            val idx = i + 1
            sheetTags.append("""<sheet name="${xmlEscape(sheet.name, 31)}" sheetId="$idx" r:id="rId$idx"/>""")
            rels.append("""<Relationship Id="rId$idx" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet$idx.xml"/>""")
            typeOverrides.append("""<Override PartName="/xl/worksheets/sheet$idx.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>""")
            entries.add("xl/worksheets/sheet$idx.xml" to bytes(sheetXml(sheet)))
        }
        val stylesId = sheets.size + 1
        rels.append("""<Relationship Id="rId$stylesId" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles" Target="styles.xml"/>""")
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>$typeOverrides</Types>"""
        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>"""
        val workbook = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets>$sheetTags</sheets></workbook>"""
        val workbookRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">$rels</Relationships>"""
        val styles = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts><fills count="2"><fill><patternFill patternType="none"/></fill><fill><patternFill patternType="gray125"/></fill></fills><borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders><cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs><cellXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/></cellXfs></styleSheet>"""
        val all = mutableListOf<Pair<String, ByteArray>>()
        all.add("[Content_Types].xml" to bytes(contentTypes))
        all.add("_rels/.rels" to bytes(rootRels))
        all.add("xl/workbook.xml" to bytes(workbook))
        all.add("xl/_rels/workbook.xml.rels" to bytes(workbookRels))
        all.add("xl/styles.xml" to bytes(styles))
        all.addAll(entries)
        return zip(all)
    }

    private const val PPT_NS =
        """<p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main">"""

    private const val PPT_THEME = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="Nova"><a:themeElements><a:clrScheme name="Nova"><a:dk1><a:srgbClr val="000000"/></a:dk1><a:lt1><a:srgbClr val="FFFFFF"/></a:lt1><a:dk2><a:srgbClr val="1F2937"/></a:dk2><a:lt2><a:srgbClr val="F3F4F6"/></a:lt2><a:accent1><a:srgbClr val="2563EB"/></a:accent1><a:accent2><a:srgbClr val="059669"/></a:accent2><a:accent3><a:srgbClr val="EA580C"/></a:accent3><a:accent4><a:srgbClr val="7C3AED"/></a:accent4><a:accent5><a:srgbClr val="0EA5E9"/></a:accent5><a:accent6><a:srgbClr val="EC4899"/></a:accent6><a:hlink><a:srgbClr val="0563C1"/></a:hlink><a:folHlink><a:srgbClr val="954F72"/></a:folHlink></a:clrScheme><a:fontScheme name="Nova"><a:majorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:majorFont><a:minorFont><a:latin typeface="Calibri"/><a:ea typeface=""/><a:cs typeface=""/></a:minorFont></a:fontScheme><a:fmtScheme name="Nova"><a:fillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:fillStyleLst><a:lnStyleLst><a:ln w="6350" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/><a:miter lim="800000"/></a:ln><a:ln w="12700" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/><a:miter lim="800000"/></a:ln><a:ln w="19050" cap="flat" cmpd="sng" algn="ctr"><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:prstDash val="solid"/><a:miter lim="800000"/></a:ln></a:lnStyleLst><a:effectStyleLst><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle><a:effectStyle><a:effectLst/></a:effectStyle></a:effectStyleLst><a:bgFillStyleLst><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill><a:solidFill><a:schemeClr val="phClr"/></a:solidFill></a:bgFillStyleLst></a:fmtScheme></a:themeElements></a:theme>"""

    private fun pptGroup(sb: StringBuilder) {
        sb.append("""<p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr>""")
    }

    private fun slideXml(slide: SlideModel): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append(PPT_NS)
        sb.append("<p:cSld><p:spTree>")
        pptGroup(sb)
        sb.append("""<p:sp><p:nvSpPr><p:cNvPr id="2" name="Title"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x="609600" y="457200"/><a:ext cx="10972800" cy="1143000"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:noFill/></p:spPr><p:txBody><a:bodyPr wrap="square" lIns="91440" tIns="45720" rIns="91440" bIns="45720"/><a:lstStyle/><a:p><a:pPr algn="l"/><a:r><a:rPr lang="en-US" sz="3600" b="1" dirty="0"><a:solidFill><a:srgbClr val="1F4E79"/></a:solidFill></a:rPr><a:t>${xmlEscape(slide.title, 160)}</a:t></a:r></a:p></p:txBody></p:sp>""")
        if (slide.bullets.isNotEmpty()) {
            sb.append("""<p:sp><p:nvSpPr><p:cNvPr id="3" name="Content"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x="609600" y="1828800"/><a:ext cx="10972800" cy="4343400"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:noFill/></p:spPr><p:txBody><a:bodyPr wrap="square" lIns="91440" tIns="45720" rIns="91440" bIns="45720"/><a:lstStyle/>""")
            for (bullet in slide.bullets) {
                sb.append("""<a:p><a:pPr marL="342900" indent="-285750"><a:buChar char="•"/></a:pPr><a:r><a:rPr lang="en-US" sz="2000" dirty="0"><a:solidFill><a:srgbClr val="1F2937"/></a:solidFill></a:rPr><a:t>${xmlEscape(bullet, 700)}</a:t></a:r></a:p>""")
            }
            sb.append("</p:txBody></p:sp>")
        }
        sb.append("</p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>")
        return sb.toString()
    }

    fun pptx(rawSlides: List<SlideModel>): ByteArray {
        if (rawSlides.isEmpty()) throw IllegalArgumentException("PowerPoint ke liye slides khali hain.")
        val slides = rawSlides.take(MAX_SLIDES)
        val all = mutableListOf<Pair<String, ByteArray>>()
        val overrides = StringBuilder()
        overrides.append("""<Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/><Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/><Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/><Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/>""")
        val presentationRels = StringBuilder()
        presentationRels.append("""<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/>""")
        val slideIds = StringBuilder()
        for ((i, slide) in slides.withIndex()) {
            val n = i + 1
            slideIds.append("""<p:sldId id="${256 + i}" r:id="rId${n + 1}"/>""")
            presentationRels.append("""<Relationship Id="rId${n + 1}" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide$n.xml"/>""")
            overrides.append("""<Override PartName="/ppt/slides/slide$n.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slide+xml"/>""")
            all.add("ppt/slides/slide$n.xml" to bytes(slideXml(slide)))
            val slideRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/></Relationships>"""
            all.add("ppt/slides/_rels/slide$n.xml.rels" to bytes(slideRels))
        }
        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/>$overrides</Types>"""
        val rootRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/></Relationships>"""
        val presentation = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"><p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId1"/></p:sldMasterIdLst><p:sldIdLst>$slideIds</p:sldIdLst><p:sldSz cx="12192000" cy="6858000" type="screen16x9"/><p:notesSz cx="6858000" cy="9144000"/></p:presentation>"""
        val presRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">$presentationRels</Relationships>"""
        val master = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr></p:spTree></p:cSld><p:clrMap bg1="lt1" tx1="dk1" bg2="lt2" tx2="dk2" accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" hlink="hlink" folHlink="folHlink"/><p:sldLayoutIdLst><p:sldLayoutId id="2147483649" r:id="rId1"/></p:sldLayoutIdLst></p:sldMaster>"""
        val masterRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/></Relationships>"""
        val layout = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="blank" preserve="1"><p:cSld name="Blank"><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr><a:xfrm><a:off x="0" y="0"/><a:ext cx="0" cy="0"/><a:chOff x="0" y="0"/><a:chExt cx="0" cy="0"/></a:xfrm></p:grpSpPr></p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>"""
        val layoutRels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/></Relationships>"""
        val head = mutableListOf<Pair<String, ByteArray>>()
        head.add("[Content_Types].xml" to bytes(contentTypes))
        head.add("_rels/.rels" to bytes(rootRels))
        head.add("ppt/presentation.xml" to bytes(presentation))
        head.add("ppt/_rels/presentation.xml.rels" to bytes(presRels))
        head.add("ppt/slideMasters/slideMaster1.xml" to bytes(master))
        head.add("ppt/slideMasters/_rels/slideMaster1.xml.rels" to bytes(masterRels))
        head.add("ppt/slideLayouts/slideLayout1.xml" to bytes(layout))
        head.add("ppt/slideLayouts/_rels/slideLayout1.xml.rels" to bytes(layoutRels))
        head.add("ppt/theme/theme1.xml" to bytes(PPT_THEME))
        head.addAll(all)
        return zip(head)
    }
}
