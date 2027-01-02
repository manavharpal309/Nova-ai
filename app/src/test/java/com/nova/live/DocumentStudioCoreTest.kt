package com.nova.live

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

class DocumentStudioCoreTest {

    private fun unzip(bytes: ByteArray): Map<String, String> {
        val out = mutableMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                out[entry.name] = zis.readBytes().toString(Charsets.UTF_8)
            }
        }
        return out
    }

    @Test
    fun parsesMarkdownContentIntoOrderedSections() {
        val content = """
            # Intro
            Hello world
            second line.

            - point A
            - point B
            ## Sub
            1. first
            2. second

            # Next
            Para
        """.trimIndent()
        val doc = DocumentStudioCore.parseContent("My Doc", content)
        assertEquals("My Doc", doc.title)
        assertEquals(2, doc.sections.size)
        val first = doc.sections[0]
        assertEquals("Intro", first.heading)
        val kinds = first.items.map { it.kind }
        assertEquals(
            listOf(
                DocumentStudioCore.KIND_P,
                DocumentStudioCore.KIND_BULLET,
                DocumentStudioCore.KIND_BULLET,
                DocumentStudioCore.KIND_SUB,
                DocumentStudioCore.KIND_BULLET,
                DocumentStudioCore.KIND_BULLET
            ),
            kinds
        )
        assertEquals("Hello world second line.", first.items[0].text)
        assertEquals("point A", first.items[1].text)
        assertEquals("Sub", first.items[3].text)
        assertEquals("first", first.items[4].text)
        assertEquals("Next", doc.sections[1].heading)
        assertEquals(listOf(DocumentStudioCore.Item(DocumentStudioCore.KIND_P, "Para")), doc.sections[1].items)
    }

    @Test
    fun parsesStructuredSectionsAndRejectsEmpty() {
        val sections = JSONArray().put(
            JSONObject()
                .put("heading", "Summary")
                .put("paragraphs", JSONArray().put("Line one").put("Line two"))
                .put("bullets", JSONArray().put("Bullet one"))
        )
        val doc = DocumentStudioCore.parseDoc(JSONObject().put("sections", sections))
        assertEquals("Summary", doc.title)
        assertEquals(1, doc.sections.size)
        val items = doc.sections[0].items
        assertEquals(3, items.size)
        assertEquals("Line one", items[0].text)
        assertEquals("Bullet one", items[2].text)
        assertTrue(doc.sections[0].items[2].kind == DocumentStudioCore.KIND_BULLET)

        val fromContent = DocumentStudioCore.parseDoc(
            JSONObject().put("title", "Letter").put("content", "- a\n- b")
        )
        assertEquals("Letter", fromContent.title)
        assertEquals(2, fromContent.sections[0].items.size)

        var threw = false
        try {
            DocumentStudioCore.parseDoc(JSONObject().put("title", "Empty"))
        } catch (_: IllegalArgumentException) {
            threw = true
        }
        assertTrue(threw)
    }

    @Test
    fun buildsResumeModelFromStructuredFields() {
        val args = JSONObject()
            .put("name", "Aarav Sharma")
            .put("role", "Android Developer")
            .put("phone", "+91 90000 00000")
            .put("email", "aarav@example.com")
            .put("location", "Jaipur")
            .put("summary", "Kotlin aur Android apps banata hoon.")
            .put("skills", JSONArray().put("Kotlin").put("Android, Jetpack"))
            .put(
                "experience",
                JSONArray().put(
                    JSONObject()
                        .put("role", "Android Intern")
                        .put("company", "Nova Labs")
                        .put("period", "2024 - 2025")
                        .put("bullets", JSONArray().put("Built 3 features"))
                )
            )
            .put(
                "education",
                JSONArray().put(
                    JSONObject()
                        .put("degree", "B.Tech CSE")
                        .put("institution", "XYZ College")
                        .put("period", "2020 - 2024")
                        .put("score", "8.5 CGPA")
                )
            )
            .put(
                "projects",
                JSONArray().put(
                    JSONObject()
                        .put("name", "Nova")
                        .put("bullets", JSONArray().put("AI phone assistant"))
                )
            )
            .put("languages", JSONArray().put("Hindi").put("English"))
        val model = DocumentStudioCore.resumeModel(args)
        assertEquals("Aarav Sharma", model.title)
        val headings = model.sections.map { it.heading }
        assertTrue(headings.contains("Summary"))
        assertTrue(headings.contains("Skills"))
        assertTrue(headings.contains("Experience"))
        assertTrue(headings.contains("Education"))
        assertTrue(headings.contains("Projects"))
        assertTrue(headings.contains("Languages"))
        val contact = model.sections.first().items.first().text
        assertTrue(contact.contains("Android Developer"))
        assertTrue(contact.contains("aarav@example.com"))
        val skillsSection = model.sections.first { it.heading == "Skills" }
        assertEquals("Kotlin, Android, Jetpack", skillsSection.items.first().text)
        val exp = model.sections.first { it.heading == "Experience" }
        assertTrue(exp.items[0].text.contains("Android Intern"))
        assertTrue(exp.items[0].text.contains("Nova Labs"))
        assertEquals("Built 3 features", exp.items[1].text)
    }

    @Test
    fun escapesXmlAndSanitizesNames() {
        assertEquals(
            "a &lt; b &amp; &quot;c&quot; &apos;d&apos;",
            DocumentStudioCore.xmlEscape("a < b & \"c\" 'd'", 200)
        )
        assertEquals("My_Resume", DocumentStudioCore.safeFileName("My Resume.pdf", "resume"))
        assertEquals("c", DocumentStudioCore.safeFileName("a/b/c.docx", "x"))
        assertEquals("resume", DocumentStudioCore.safeFileName("", "resume"))
        assertEquals("Sales Q1 2026", DocumentStudioCore.cleanSheetName("Sales/Q1: [2026]*?", "Sheet1"))
        assertEquals("Sheet1", DocumentStudioCore.cleanSheetName("[//:*?]", "Sheet1"))
        assertEquals("A", DocumentStudioCore.columnName(0))
        assertEquals("Z", DocumentStudioCore.columnName(25))
        assertEquals("AA", DocumentStudioCore.columnName(26))
        assertEquals("AB", DocumentStudioCore.columnName(27))
    }

    @Test
    fun buildsDocxPackage() {
        val args = JSONObject()
            .put("title", "Report & <Notes>")
            .put("content", "# Intro\nHello <world>\n- point & one\n- point two")
        val model = DocumentStudioCore.parseDoc(args)
        val entries = unzip(DocumentStudioCore.docx(model))
        assertTrue(entries.containsKey("[Content_Types].xml"))
        assertTrue(entries.containsKey("_rels/.rels"))
        assertTrue(entries.containsKey("word/document.xml"))
        val xml = entries["word/document.xml"].orEmpty()
        assertTrue(xml.contains("Report &amp; &lt;Notes&gt;"))
        assertTrue(xml.contains("Hello &lt;world&gt;"))
        assertTrue(xml.contains("• point &amp; one"))
        assertTrue(xml.contains("Intro"))
        assertTrue(xml.contains("w:pgSz w:w=\"11906\""))
        assertTrue(entries["[Content_Types].xml"].orEmpty().contains("wordprocessingml.document.main+xml"))
    }

    @Test
    fun buildsXlsxPackageWithInlineStringsAndNumbers() {
        val sheetArgs = JSONObject().put(
            "sheets",
            JSONArray()
                .put(
                    JSONObject()
                        .put("name", "Sales/Q1")
                        .put(
                            "rows",
                            JSONArray()
                                .put(JSONArray().put("Item").put("Qty").put("Price"))
                                .put(JSONArray().put("Pen").put(12).put("007"))
                                .put(JSONArray().put("Book").put(3).put("45.50"))
                        )
                )
                .put(
                    JSONObject()
                        .put("name", "Sales:Q1")
                        .put("rows", JSONArray().put(JSONArray().put("x")))
                )
        )
        val sheets = DocumentStudioCore.parseSheets(sheetArgs)
        assertEquals(2, sheets.size)
        assertEquals("Sales Q1", sheets[0].name)
        assertEquals("Sales Q1 (2)", sheets[1].name)
        assertEquals(3, sheets[0].rows.size)
        assertEquals("Pen", sheets[0].rows[1][0])
        val entries = unzip(DocumentStudioCore.xlsx(sheets))
        assertTrue(entries.containsKey("[Content_Types].xml"))
        assertTrue(entries.containsKey("xl/workbook.xml"))
        assertTrue(entries.containsKey("xl/_rels/workbook.xml.rels"))
        assertTrue(entries.containsKey("xl/styles.xml"))
        assertTrue(entries.containsKey("xl/worksheets/sheet1.xml"))
        assertTrue(entries.containsKey("xl/worksheets/sheet2.xml"))
        val wb = entries["xl/workbook.xml"].orEmpty()
        assertTrue(wb.contains("name=\"Sales Q1\""))
        assertTrue(wb.contains("name=\"Sales Q1 (2)\""))
        val s1 = entries["xl/worksheets/sheet1.xml"].orEmpty()
        assertTrue(s1.contains("<c r=\"A2\" t=\"inlineStr\"><is><t xml:space=\"preserve\">Pen</t></is></c>"))
        assertTrue(s1.contains("<c r=\"B2\"><v>12</v></c>"))
        assertTrue(s1.contains("<c r=\"C2\" t=\"inlineStr\"><is><t xml:space=\"preserve\">007</t></is></c>"))
        assertTrue(s1.contains("<c r=\"C3\"><v>45.50</v></c>"))
        val rels = entries["xl/_rels/workbook.xml.rels"].orEmpty()
        assertTrue(rels.contains("Target=\"worksheets/sheet2.xml\""))
        assertTrue(rels.contains("Target=\"styles.xml\""))

        val csvSheets = DocumentStudioCore.parseSheets(
            JSONObject().put("csv", "Name,Score\n\"Kumar, A\",9\nB,10")
        )
        assertEquals(1, csvSheets.size)
        assertEquals(listOf("Kumar, A", "9"), csvSheets[0].rows[1])
        assertEquals(listOf("B", "10"), csvSheets[0].rows[2])
    }

    @Test
    fun parsesSlidesFromStructuredAndText() {
        val args = JSONObject()
            .put("title", "Deck")
            .put(
                "slides",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("title", "Intro")
                            .put("bullets", JSONArray().put("A < B").put("Point 2"))
                    )
                    .put(JSONObject().put("title", "End"))
                    .put("Thanks")
            )
        val slides = DocumentStudioCore.parseSlides(args)
        assertEquals(3, slides.size)
        assertEquals("Intro", slides[0].title)
        assertEquals(listOf("A < B", "Point 2"), slides[0].bullets)
        assertEquals("End", slides[1].title)
        assertTrue(slides[1].bullets.isEmpty())
        assertEquals("Thanks", slides[2].title)

        val fromText = DocumentStudioCore.parseSlides(
            JSONObject().put("title", "Class").put("content", "# Slide A\n- one\n- two\n# Slide B\n- three\nplain")
        )
        assertEquals(2, fromText.size)
        assertEquals("Slide A", fromText[0].title)
        assertEquals(listOf("one", "two"), fromText[0].bullets)
        assertEquals("Slide B", fromText[1].title)
        assertEquals(listOf("three", "plain"), fromText[1].bullets)
    }

    @Test
    fun buildsPptxPackage() {
        val args = JSONObject().put(
            "slides",
            JSONArray()
                .put(
                    JSONObject()
                        .put("title", "Intro")
                        .put("bullets", JSONArray().put("A < B").put("Point 2"))
                )
                .put(JSONObject().put("title", "End"))
        )
        val slides = DocumentStudioCore.parseSlides(args)
        val entries = unzip(DocumentStudioCore.pptx(slides))
        val required = listOf(
            "[Content_Types].xml",
            "_rels/.rels",
            "ppt/presentation.xml",
            "ppt/_rels/presentation.xml.rels",
            "ppt/slideMasters/slideMaster1.xml",
            "ppt/slideMasters/_rels/slideMaster1.xml.rels",
            "ppt/slideLayouts/slideLayout1.xml",
            "ppt/slideLayouts/_rels/slideLayout1.xml.rels",
            "ppt/theme/theme1.xml",
            "ppt/slides/slide1.xml",
            "ppt/slides/slide2.xml",
            "ppt/slides/_rels/slide1.xml.rels",
            "ppt/slides/_rels/slide2.xml.rels"
        )
        for (name in required) assertTrue("missing $name", entries.containsKey(name))
        val pres = entries["ppt/presentation.xml"].orEmpty()
        assertTrue(pres.contains("p:sldId id=\"256\""))
        assertTrue(pres.contains("p:sldId id=\"257\""))
        val s1 = entries["ppt/slides/slide1.xml"].orEmpty()
        assertTrue(s1.contains("Intro"))
        assertTrue(s1.contains("A &lt; B"))
        assertTrue(s1.contains("Point 2"))
        val s2 = entries["ppt/slides/slide2.xml"].orEmpty()
        assertTrue(s2.contains("End"))
        assertFalse(s2.contains("name=\"Content\""))
        val types = entries["[Content_Types].xml"].orEmpty()
        assertTrue(types.contains("/ppt/slides/slide2.xml"))
        assertTrue(types.contains("theme+xml"))
        val rels = entries["ppt/_rels/presentation.xml.rels"].orEmpty()
        assertTrue(rels.contains("slides/slide2.xml"))
        val theme = entries["ppt/theme/theme1.xml"].orEmpty()
        assertTrue(theme.contains("<a:clrScheme"))
        assertTrue(theme.contains("<a:fmtScheme"))
    }
}
