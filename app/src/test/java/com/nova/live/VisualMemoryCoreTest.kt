package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VisualMemoryCoreTest {

    private val now = 1_800_000_000_000L

    private fun draft(
        desc: String,
        details: String = "",
        source: String = "manual",
        tags: List<String> = emptyList(),
        imagePath: String = ""
    ) = VisualMemoryCore.Draft(desc, details, source, tags, imagePath)

    private fun entry(
        id: String,
        summary: String,
        createdAt: Long = now,
        details: String = "",
        tags: List<String> = emptyList(),
        source: String = "manual"
    ) = VisualMemoryCore.Entry(id, source, summary, details, tags, "", createdAt)

    @Test
    fun normalizeSourceAndTags() {
        assertEquals("screen", VisualMemoryCore.normalizeSource("Screen"))
        assertEquals("screen", VisualMemoryCore.normalizeSource("screenshot"))
        assertEquals("camera", VisualMemoryCore.normalizeSource("photo"))
        assertEquals("manual", VisualMemoryCore.normalizeSource("note"))
        assertEquals("share", VisualMemoryCore.normalizeSource("shared"))
        assertEquals("other", VisualMemoryCore.normalizeSource("weird"))
        assertEquals("other", VisualMemoryCore.normalizeSource(""))
        assertEquals("other", VisualMemoryCore.normalizeSource(null))

        val tags = VisualMemoryCore.normalizeTags(listOf(" Work ", "#Finance", "work,ott", "", "A".repeat(30)))
        assertEquals(listOf("work", "finance", "ott", "a".repeat(VisualMemoryCore.MAX_TAG_LEN)), tags)
        assertEquals(listOf("react", "android"), VisualMemoryCore.normalizeTags(" react , #android "))

        val many = VisualMemoryCore.normalizeTags((1..12).map { "tag$it" })
        assertEquals(VisualMemoryCore.MAX_TAGS, many.size)
        assertEquals("tag8", many.last())
    }

    @Test
    fun addStoresNormalizedEntry() {
        val res = VisualMemoryCore.add(
            emptyList(),
            draft(
                "  Jupiter is the largest planet  ",
                details = "Seen in telescope",
                source = "screenshot",
                tags = listOf("Space", "#space", "Planet"),
                imagePath = "  /storage/pic.png "
            ),
            now,
            id = "m1"
        )
        assertTrue(res.error, res.ok)
        assertEquals(1, res.entries.size)
        val e = res.entry!!
        assertEquals("m1", e.id)
        assertEquals("screen", e.source)
        assertEquals("Jupiter is the largest planet", e.summary)
        assertEquals("Seen in telescope", e.details)
        assertEquals(listOf("space", "planet"), e.tags)
        assertEquals("/storage/pic.png", e.imagePath)
        assertEquals(now, e.createdAt)
        assertEquals(e, res.entries[0])
    }

    @Test
    fun addGeneratesIdAndValidates() {
        val first = VisualMemoryCore.add(emptyList(), draft("First memory"), now)
        assertTrue(first.ok)
        val id = first.entry!!.id
        assertTrue(id.startsWith("m"))
        assertEquals(9, id.length)

        val second = VisualMemoryCore.add(first.entries, draft("Second memory"), now + 1)
        assertTrue(second.ok)
        assertFalse(second.entry!!.id == id)

        val blank = VisualMemoryCore.add(emptyList(), draft("   "), now)
        assertFalse(blank.ok)
        assertTrue(blank.error.contains("Description"))
        assertTrue(blank.entries.isEmpty())

        val duplicate = VisualMemoryCore.add(first.entries, draft("Again"), now, id = id)
        assertFalse(duplicate.ok)
        assertTrue(duplicate.error.contains("pehle se"))

        val long = VisualMemoryCore.add(
            emptyList(),
            draft("x".repeat(2500), details = "y".repeat(5000), imagePath = "p".repeat(900)),
            now
        )
        assertTrue(long.ok)
        assertEquals(VisualMemoryCore.MAX_TEXT, long.entry!!.summary.length)
        assertEquals(VisualMemoryCore.MAX_DETAILS, long.entry!!.details.length)
        assertEquals(VisualMemoryCore.MAX_IMAGE, long.entry!!.imagePath.length)
    }

    @Test
    fun addRejectsWhenFull() {
        val full = List(VisualMemoryCore.MAX_ENTRIES) { entry("m$it", "mem $it") }
        val res = VisualMemoryCore.add(full, draft("one more"), now)
        assertFalse(res.ok)
        assertTrue(res.error.contains("full"))
        assertEquals(VisualMemoryCore.MAX_ENTRIES, full.size)
    }

    @Test
    fun sortedAndLatestUseNewestFirst() {
        var entries = emptyList<VisualMemoryCore.Entry>()
        entries = VisualMemoryCore.add(entries, draft("oldest"), 100, id = "m1").entries
        entries = VisualMemoryCore.add(entries, draft("newest"), 300, id = "m2").entries
        entries = VisualMemoryCore.add(entries, draft("middle"), 200, id = "m3").entries

        assertEquals(listOf("m2", "m3", "m1"), VisualMemoryCore.sorted(entries).map { it.id })
        assertEquals(listOf("m2", "m3"), VisualMemoryCore.latest(entries, 2).map { it.id })
        assertEquals(listOf("m2"), VisualMemoryCore.latest(entries, 0).map { it.id })
    }

    @Test
    fun searchMatchesAllTokensAcrossFields() {
        var entries = emptyList<VisualMemoryCore.Entry>()
        entries = VisualMemoryCore.add(
            entries,
            draft("Jupiter planet seen in telescope", details = "gas giant", tags = listOf("space", "planet")),
            100,
            id = "m1"
        ).entries
        entries = VisualMemoryCore.add(
            entries,
            draft("Chem formula for water", details = "H2O in notebook", tags = listOf("chemistry")),
            200,
            id = "m2"
        ).entries
        entries = VisualMemoryCore.add(
            entries,
            draft("Jupiter moon note", details = "Europa", tags = listOf("space")),
            300,
            id = "m3"
        ).entries

        assertEquals(listOf("m3", "m1"), VisualMemoryCore.search(entries, "jupiter").map { it.id })
        assertEquals(listOf("m1"), VisualMemoryCore.search(entries, "JUPITER gas").map { it.id })
        assertEquals(listOf("m3"), VisualMemoryCore.search(entries, "jupiter europa").map { it.id })
        assertEquals(listOf("m3", "m1"), VisualMemoryCore.search(entries, "space").map { it.id })
        assertEquals(listOf("m2"), VisualMemoryCore.search(entries, "h2o").map { it.id })
        assertEquals(listOf("m3", "m2", "m1"), VisualMemoryCore.search(entries, "  ").map { it.id })
        assertTrue(VisualMemoryCore.search(entries, "nomatch").isEmpty())
    }

    @Test
    fun deleteRemovesByIdIgnoringCase() {
        val entries = listOf(
            entry("m1", "one", 100),
            entry("m2", "two", 200),
            entry("m3", "three", 300)
        )
        val res = VisualMemoryCore.delete(entries, "M2")
        assertTrue(res.error, res.ok)
        assertEquals(listOf("m1", "m3"), res.entries.map { it.id })
        assertEquals("m2", res.entry!!.id)

        val missing = VisualMemoryCore.delete(entries, "m9")
        assertFalse(missing.ok)
        assertTrue(missing.error.contains("nahi mili"))
        assertEquals(entries, missing.entries)

        val blank = VisualMemoryCore.delete(entries, " ")
        assertFalse(blank.ok)
        assertEquals(entries, blank.entries)
    }

    @Test
    fun oneLineCondensesSummary() {
        val multi = entry("m1", "first line\nsecond line")
        assertEquals("first line", VisualMemoryCore.oneLine(multi))

        val short = entry("m2", "short note")
        assertEquals("short note", VisualMemoryCore.oneLine(short))

        val long = entry("m3", "a".repeat(200))
        val line = VisualMemoryCore.oneLine(long)
        assertEquals(120, line.length)
        assertTrue(line.endsWith("..."))
    }
}
