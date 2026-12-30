package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryCoreTest {

    private val day = 86_400_000L
    private val now = 1000 * day

    @Test
    fun kindsAndTextLimits() {
        assertEquals("preference", MemoryCore.kindOf(" Preference "))
        assertEquals("episode", MemoryCore.kindOf("episode"))
        assertEquals("summary", MemoryCore.kindOf("summary"))
        assertEquals("fact", MemoryCore.kindOf("unknown"))
        assertTrue("episode" in MemoryCore.KINDS)
        assertTrue("summary" in MemoryCore.KINDS)
        assertEquals(600, MemoryCore.maxTextFor("summary"))
        assertEquals(300, MemoryCore.maxTextFor("fact"))
    }

    @Test
    fun normalizeTokensAndSimilarity() {
        assertEquals("user ka favourite colour blue", MemoryCore.normalize("  User ka favourite Colour: BLUE!! "))
        assertEquals(
            setOf("favourite", "colour", "blue"),
            MemoryCore.tokens("User ka favourite colour blue hai")
        )
        assertEquals(1.0, MemoryCore.similarity("User ka favourite colour blue hai", "user favourite colour blue"), 0.001)
        assertEquals(0.5, MemoryCore.similarity("Rahul ko cricket pasand hai", "Rahul ko football pasand hai"), 0.001)
        assertEquals(0.0, MemoryCore.similarity("", "x"), 0.001)
        assertTrue(MemoryCore.tokens("kya hai ka ki").isEmpty())
    }

    @Test
    fun duplicateDetection() {
        assertTrue(MemoryCore.isDuplicate(listOf("User ka naam Rahul hai"), "user ka naam rahul hai!"))
        assertTrue(MemoryCore.isDuplicate(listOf("User ka favourite colour blue hai"), "User favourite colour blue"))
        assertFalse(MemoryCore.isDuplicate(listOf("User ka favourite colour blue hai"), "User ko cricket pasand hai"))
        assertFalse(MemoryCore.isDuplicate(emptyList(), " kya "))
        assertFalse(MemoryCore.isDuplicate(emptyList(), "User ka naam Rahul hai"))
    }

    @Test
    fun rankAutoRecallsRelevantMemories() {
        val entries = listOf(
            MemoryCore.Entry("User ka favourite colour blue hai", "preference", now - day),
            MemoryCore.Entry("User ki mummy ka birthday 15 August hai", "fact", now - 2 * day),
            MemoryCore.Entry("Kal user ne cricket match dekha", "episode", now - 3 * day),
            MemoryCore.Entry("User ko chai pasand hai", "preference", now - 100 * day)
        )
        assertEquals("User ka favourite colour blue hai", MemoryCore.rank(entries, "favourite colour kya hai", 5, now).first().text)
        assertEquals("User ki mummy ka birthday 15 August hai", MemoryCore.rank(entries, "birthday", 5, now).first().text)
        assertEquals("Kal user ne cricket match dekha", MemoryCore.rank(entries, "cricket", 5, now).first().text)
        assertEquals("User ka favourite colour blue hai", MemoryCore.rank(entries, "  ", 5, now).first().text)
        assertEquals(1, MemoryCore.rank(entries, "cricket", 1, now).size)
        assertEquals("User ka favourite colour blue hai", MemoryCore.rank(entries, "quantum physics", 5, now).first().text)
        assertTrue(MemoryCore.rank(emptyList(), "cricket", 5, now).isEmpty())
        assertTrue(MemoryCore.rank(entries, "cricket", 0, now).isEmpty())
    }

    @Test
    fun pruneExpiresOldEpisodesButKeepsFactsAndEvents() {
        val entries = listOf(
            MemoryCore.Entry("Purana episode", "episode", now - 40 * day),
            MemoryCore.Entry("Naya episode", "episode", now - 5 * day),
            MemoryCore.Entry("Purani event", "event", now - 100 * day),
            MemoryCore.Entry("Fact", "fact", now - 200 * day),
            MemoryCore.Entry("  ", "fact", now)
        )
        val kept = MemoryCore.prune(entries, now)
        assertEquals(listOf("Naya episode", "Purani event", "Fact"), kept.map { it.text })
    }

    @Test
    fun pruneKeepsOnlyNewestSummaries() {
        val entries = (1..14).map {
            MemoryCore.Entry("summary$it", "summary", now - it * day)
        }
        val kept = MemoryCore.prune(entries, now)
        assertEquals(MemoryCore.MAX_SUMMARIES, kept.size)
        assertTrue(kept.any { it.text == "summary1" })
        assertTrue(kept.any { it.text == "summary12" })
        assertFalse(kept.any { it.text == "summary13" })
        assertFalse(kept.any { it.text == "summary14" })
    }

    @Test
    fun pruneEnforcesMaxItemsByLowestPriorityThenOldest() {
        val factOld = MemoryCore.Entry("fact old", "fact", now - 10 * day)
        val episode1 = MemoryCore.Entry("episode1", "episode", now - day)
        val episode2 = MemoryCore.Entry("episode2", "episode", now - 2 * day)
        val episode3 = MemoryCore.Entry("episode3", "episode", now - 3 * day)
        val prefNew = MemoryCore.Entry("pref new", "preference", now - 60_000L)
        val kept = MemoryCore.prune(listOf(factOld, episode1, episode2, episode3, prefNew), now, maxItems = 3)
        assertEquals(listOf("fact old", "episode1", "pref new"), kept.map { it.text })
    }

    @Test
    fun mergeAddsNewSkipsDuplicatesAndTruncatesSummary() {
        val existing = listOf(MemoryCore.Entry("User ka naam Rahul hai", "fact", 100L))
        val longSummary = "S".repeat(700)
        val incoming = listOf(
            MemoryCore.Entry("User ka naam Rahul hai!", "fact", 200L),
            MemoryCore.Entry("User ka favourite colour blue hai", "preference", 300L),
            MemoryCore.Entry("User ka favourite colour blue hai", "preference", 400L),
            MemoryCore.Entry("   ", "fact", 500L),
            MemoryCore.Entry(longSummary, "summary", 600L)
        )
        val (merged, added) = MemoryCore.merge(existing, incoming)
        assertEquals(2, added)
        assertEquals(3, merged.size)
        assertEquals("User ka favourite colour blue hai", merged[1].text)
        assertEquals("preference", merged[1].kind)
        assertEquals(MemoryCore.MAX_SUMMARY_TEXT, merged[2].text.length)
        assertEquals("summary", merged[2].kind)
    }

    @Test
    fun digestFiltersWindowOrdersNewestAndLimits() {
        val from = now - 5 * day
        val entries = listOf(
            MemoryCore.Entry("purani", "fact", now - 10 * day),
            MemoryCore.Entry("episode naya", "episode", now - day),
            MemoryCore.Entry("pref", "preference", now - 2 * day),
            MemoryCore.Entry("   ", "fact", now)
        )
        val digest = MemoryCore.digest(entries, from, now, 2)
        assertEquals("- [episode] episode naya\n- [preference] pref", digest)
        assertEquals("", MemoryCore.digest(entries, now + day, now + 2 * day, 5))
    }
}
