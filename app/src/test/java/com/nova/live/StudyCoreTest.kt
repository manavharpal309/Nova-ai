package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StudyCoreTest {

    private val now = 1_800_000_000_000L
    private val day = StudyCore.DAY_MS

    private fun card(
        id: String = "s1",
        deck: String = "General",
        front: String = "Q",
        back: String = "A",
        createdAt: Long = now,
        dueAt: Long = now,
        reps: Int = 0,
        interval: Int = 0,
        ease: Double = 2.5,
        lapses: Int = 0
    ) = StudyCore.Card(id, deck, front, back, emptyList(), createdAt, dueAt, interval, ease, reps, lapses, 0L)

    @Test
    fun normalizeDeckAndTags() {
        assertEquals("General", StudyCore.normalizeDeck(""))
        assertEquals("General", StudyCore.normalizeDeck("   "))
        assertEquals("my deck", StudyCore.normalizeDeck("  my   deck "))
        assertEquals(StudyCore.MAX_DECK, StudyCore.normalizeDeck("d".repeat(60)).length)

        val tags = StudyCore.normalizeTags(listOf(" Bio ", "#NEET", "bio,physics", "", "x".repeat(40)))
        assertEquals(listOf("bio", "neet", "physics", "x".repeat(StudyCore.MAX_TAG_LEN)), tags)
        assertEquals(listOf("a", "b"), StudyCore.normalizeTags("a, #b"))
        assertEquals(StudyCore.MAX_TAGS, StudyCore.normalizeTags((1..12).map { "t$it" }).size)
    }

    @Test
    fun addCardValidatesAndNormalizes() {
        val res = StudyCore.add(
            emptyList(),
            deck = "  Indian   History ",
            front = "  Who built the Taj Mahal?  ",
            back = "  Shah Jahan  ",
            tags = listOf("Mughal", "#mughal", "Agra"),
            now = now,
            id = "s1"
        )
        assertTrue(res.error, res.ok)
        assertEquals(1, res.cards.size)
        val c = res.card!!
        assertEquals("s1", c.id)
        assertEquals("Indian History", c.deck)
        assertEquals("Who built the Taj Mahal?", c.front)
        assertEquals("Shah Jahan", c.back)
        assertEquals(listOf("mughal", "agra"), c.tags)
        assertEquals(now, c.createdAt)
        assertEquals(now, c.dueAt)
        assertEquals(0, c.reps)
        assertEquals(2.5, c.ease, 0.0001)

        val auto = StudyCore.add(emptyList(), "", "Q?", "A", emptyList(), now)
        assertTrue(auto.ok)
        assertEquals("General", auto.card!!.deck)
        assertTrue(auto.card!!.id.startsWith("s"))
        assertEquals(9, auto.card!!.id.length)

        assertFalse(StudyCore.add(emptyList(), "", "  ", "A", emptyList(), now).ok)
        assertFalse(StudyCore.add(emptyList(), "", "Q", "  ", emptyList(), now).ok)
        assertFalse(StudyCore.add(res.cards, "", "Another", "A", emptyList(), now, id = "s1").ok)

        val full = List(StudyCore.MAX_CARDS) { card(id = "s$it") }
        val over = StudyCore.add(full, "", "New", "Card", emptyList(), now)
        assertFalse(over.ok)
        assertTrue(over.error.contains("full"))
    }

    @Test
    fun parseCardsSupportsFormats() {
        val text = """
            Q: What is the capital of France?
            A: Paris

            India's capital?
            New Delhi

            Q: List three oceans
            A: Pacific
            Indian
            Atlantic

            photosynthesis | process plants make food
            mitochondria :: powerhouse of cell
            2+2 = 4
            Capital of Japan - Tokyo
            Q: One line? A: Answer
            1. Bullet question | bullet answer
            - Dash item | dash answer
            feat: add travel planner | travel planner feature
        """.trimIndent()

        val cards = StudyCore.parseCards(text)
        assertEquals(11, cards.size)
        assertEquals(StudyCore.Draft("What is the capital of France?", "Paris"), cards[0])
        assertEquals(StudyCore.Draft("India's capital?", "New Delhi"), cards[1])
        assertEquals(StudyCore.Draft("List three oceans", "Pacific Indian Atlantic"), cards[2])
        assertEquals(StudyCore.Draft("photosynthesis", "process plants make food"), cards[3])
        assertEquals(StudyCore.Draft("mitochondria", "powerhouse of cell"), cards[4])
        assertEquals(StudyCore.Draft("2+2", "4"), cards[5])
        assertEquals(StudyCore.Draft("Capital of Japan", "Tokyo"), cards[6])
        assertEquals(StudyCore.Draft("One line?", "Answer"), cards[7])
        assertEquals(StudyCore.Draft("Bullet question", "bullet answer"), cards[8])
        assertEquals(StudyCore.Draft("Dash item", "dash answer"), cards[9])
        assertEquals(StudyCore.Draft("feat: add travel planner", "travel planner feature"), cards[10])
    }

    @Test
    fun parseCardsHandlesEdgeCases() {
        assertTrue(StudyCore.parseCards("").isEmpty())
        assertTrue(StudyCore.parseCards("just a plain sentence without any answer").isEmpty())
        assertTrue(StudyCore.parseCards("Q: only question\nA: \n\nA: orphan answer").isEmpty())

        val dupes = StudyCore.parseCards("2+2 = 4\n2+2  =  4\nwater | H2O")
        assertEquals(listOf(StudyCore.Draft("2+2", "4"), StudyCore.Draft("water", "H2O")), dupes)

        val limited = StudyCore.parseCards((1..10).joinToString("\n") { "Q$it | A$it" }, max = 3)
        assertEquals(3, limited.size)

        val same = StudyCore.parseCards("repeat | repeat")
        assertTrue(same.isEmpty())

        val blankFront = StudyCore.parseCards(" | answer")
        assertTrue(blankFront.isEmpty())

        val longLine = StudyCore.parseCards("Q: What is this?\nA: " + "word ".repeat(400))
        assertEquals(1, longLine.size)
        assertTrue(longLine[0].back.length <= StudyCore.MAX_BACK)
    }

    @Test
    fun gradeFollowsSpacedRepetitionSchedule() {
        val fresh = card()

        val g1 = StudyCore.grade(fresh, "good", now)
        assertEquals(1, g1.intervalDays)
        assertEquals(1, g1.reps)
        assertEquals(2.5, g1.ease, 0.0001)
        assertEquals(now + day, g1.dueAt)
        assertEquals(now, g1.lastReviewed)

        val t1 = now + day
        val g2 = StudyCore.grade(g1, "good", t1)
        assertEquals(3, g2.intervalDays)
        assertEquals(2, g2.reps)
        assertEquals(t1 + 3 * day, g2.dueAt)

        val t2 = t1 + 3 * day
        val g3 = StudyCore.grade(card(interval = 4, reps = 2, ease = 2.5), "good", t2)
        assertEquals(10, g3.intervalDays)
        assertEquals(3, g3.reps)
        assertEquals(t2 + 10 * day, g3.dueAt)

        val easyFresh = StudyCore.grade(fresh, "easy", now)
        assertEquals(4, easyFresh.intervalDays)
        assertEquals(2.65, easyFresh.ease, 0.0001)
        assertEquals(1, easyFresh.reps)

        val easyAgain = StudyCore.grade(g1, "easy", t1)
        assertEquals(4, easyAgain.intervalDays)
        assertEquals(2.65, easyAgain.ease, 0.0001)
        assertEquals(2, easyAgain.reps)

        val hardFresh = StudyCore.grade(fresh, "hard", now)
        assertEquals(1, hardFresh.intervalDays)
        assertEquals(2.45, hardFresh.ease, 0.0001)

        val hardLater = StudyCore.grade(card(interval = 4, reps = 3, ease = 2.5), "hard", now)
        assertEquals(5, hardLater.intervalDays)
        assertEquals(2.45, hardLater.ease, 0.0001)
        assertEquals(4, hardLater.reps)

        val again = StudyCore.grade(card(interval = 5, reps = 3, ease = 2.5), "again", now)
        assertEquals(0, again.intervalDays)
        assertEquals(2.3, again.ease, 0.0001)
        assertEquals(1, again.lapses)
        assertEquals(4, again.reps)
        assertEquals(now + StudyCore.RELEARN_MS, again.dueAt)

        val floorEase = StudyCore.grade(card(ease = 1.4), "again", now)
        assertEquals(1.3, floorEase.ease, 0.0001)
        assertEquals(1.3, StudyCore.grade(card(ease = 1.3), "hard", now).ease, 0.0001)

        val cappedEase = StudyCore.grade(card(ease = 3.4), "easy", now)
        assertEquals(3.5, cappedEase.ease, 0.0001)

        val fallback = StudyCore.grade(fresh, "banana", now)
        assertEquals("good schedule", 1, fallback.intervalDays)
        assertEquals(1, fallback.reps)
    }

    @Test
    fun scoreAnswerAndCheckGrade() {
        assertEquals(1.0, StudyCore.scoreAnswer("Paris", "paris"), 0.0001)
        assertEquals(1.0, StudyCore.scoreAnswer("The mitochondria", "mitochondria"), 0.0001)
        assertEquals(0.95, StudyCore.scoreAnswer("New Delhi", "delhi"), 0.0001)
        assertEquals(0.9, StudyCore.scoreAnswer("Jupiter", "Jupiter planet"), 0.0001)
        assertEquals(0.0, StudyCore.scoreAnswer("Jupiter", "Mars"), 0.0001)
        assertEquals(0.83, StudyCore.scoreAnswer("Pacific Indian Atlantic", "Pacific Atlantic"), 0.0001)
        assertEquals(0.42, StudyCore.scoreAnswer("red green blue", "red yellow"), 0.0001)
        assertEquals(0.0, StudyCore.scoreAnswer("x", ""), 0.0001)
        assertEquals(0.0, StudyCore.scoreAnswer("a an the", "the"), 0.0001)

        val paris = card(back = "Paris")
        val exact = StudyCore.check(paris, "paris")
        assertEquals(1.0, exact.score, 0.0001)
        assertEquals("easy", exact.grade)
        assertTrue(exact.matched)

        val partial = StudyCore.check(card(back = "Pacific Indian Atlantic"), "Pacific Atlantic")
        assertEquals("good", partial.grade)
        assertTrue(partial.matched)

        val hard = StudyCore.check(card(back = "red green blue"), "red yellow")
        assertEquals("hard", hard.grade)
        assertFalse(hard.matched)

        val wrong = StudyCore.check(paris, "Mars")
        assertEquals("again", wrong.grade)
        assertFalse(wrong.matched)
        assertEquals("again", StudyCore.check(paris, "  ").grade)
    }

    @Test
    fun dueAndNextDueFilterByDeckAndTime() {
        val cards = listOf(
            card(id = "a1", deck = "Math", dueAt = 100),
            card(id = "a2", deck = "Math", dueAt = 300),
            card(id = "a3", deck = "math", dueAt = 200),
            card(id = "b1", deck = "Bio", dueAt = 50)
        )
        assertEquals(listOf("a1", "a3"), StudyCore.due(cards, "Math", 250, 10).map { it.id })
        assertEquals(listOf("a1"), StudyCore.due(cards, "Math", 250, 1).map { it.id })
        assertEquals(listOf("b1", "a1", "a3", "a2"), StudyCore.due(cards, "", 1000, 10).map { it.id })
        assertTrue(StudyCore.due(cards, "Math", 50, 10).isEmpty())
        assertTrue(StudyCore.due(cards, "Physics", 1000, 10).isEmpty())

        assertEquals(100L, StudyCore.nextDueAt(cards, "Math"))
        assertEquals(50L, StudyCore.nextDueAt(cards, "Bio"))
        assertEquals(50L, StudyCore.nextDueAt(cards, ""))
        assertNull(StudyCore.nextDueAt(cards, "Physics"))
    }

    @Test
    fun decksAndStatsSummarizeProgress() {
        val cards = listOf(
            card(id = "a1", deck = "Math", reps = 0, interval = 0, ease = 2.5, dueAt = 0, createdAt = 1),
            card(id = "a2", deck = "Math", reps = 2, interval = 3, ease = 2.6, dueAt = 5000, createdAt = 2),
            card(id = "a3", deck = "Math", reps = 5, interval = 30, ease = 2.7, dueAt = 5000, createdAt = 3),
            card(id = "b1", deck = "Bio", reps = 0, interval = 0, ease = 2.6, dueAt = 0, createdAt = 4)
        )

        val decks = StudyCore.decks(cards, 1000)
        assertEquals(listOf("Bio", "Math"), decks.map { it.name })
        assertEquals(StudyCore.DeckInfo("Math", 3, 1, 1), decks[1])
        assertEquals(StudyCore.DeckInfo("Bio", 1, 1, 1), decks[0])

        val math = StudyCore.stats(cards, "Math", 1000)
        assertEquals(3, math.total)
        assertEquals(1, math.due)
        assertEquals(1, math.newCount)
        assertEquals(1, math.learning)
        assertEquals(1, math.mature)
        assertEquals(2.6, math.avgEase, 0.0001)

        val all = StudyCore.stats(cards, "", 1000)
        assertEquals(4, all.total)
        assertEquals(2, all.due)
        assertEquals(2, all.newCount)
        assertEquals(1, all.learning)
        assertEquals(1, all.mature)
        assertEquals(2.6, all.avgEase, 0.0001)

        assertTrue(StudyCore.decks(emptyList(), 1000).isEmpty())
        val empty = StudyCore.stats(emptyList(), "Math", 1000)
        assertEquals(0, empty.total)
        assertEquals(0.0, empty.avgEase, 0.0001)
    }

    @Test
    fun searchUpdateFindAndDelete() {
        val res1 = StudyCore.add(emptyList(), "Math", "2+2", "4", listOf("easy"), now, id = "s1")
        val res2 = StudyCore.add(res1.cards, "Bio", "Powerhouse of cell", "Mitochondria", listOf("cell"), now + 1, id = "s2")
        val res3 = StudyCore.add(res2.cards, "Math", "Capital of France", "Paris", emptyList(), now + 2, id = "s3")
        val cards = res3.cards

        assertEquals(listOf("s2"), StudyCore.search(cards, "mitochondria").map { it.id })
        assertEquals(listOf("s3"), StudyCore.search(cards, "france").map { it.id })
        assertEquals(listOf("s1"), StudyCore.search(cards, "easy").map { it.id })
        assertEquals(listOf("s2", "s1", "s3"), StudyCore.search(cards, "").map { it.id })
        assertTrue(StudyCore.search(cards, "nothing").isEmpty())

        val found = StudyCore.find(cards, "S2")
        assertEquals("Bio", found!!.deck)

        val updated = StudyCore.update(cards, "s1", front = " 3+3 ", back = null, deck = null, tags = listOf("new"))
        assertTrue(updated.error, updated.ok)
        val u = updated.card!!
        assertEquals("3+3", u.front)
        assertEquals("4", u.back)
        assertEquals("Math", u.deck)
        assertEquals(listOf("new"), u.tags)
        assertEquals(now, u.dueAt)

        assertFalse(StudyCore.update(cards, "s1", front = "  ", back = null, deck = null, tags = null).ok)
        assertFalse(StudyCore.update(cards, "nope", front = "x", back = null, deck = null, tags = null).ok)

        val deleted = StudyCore.delete(cards, "s2")
        assertTrue(deleted.ok)
        assertEquals(listOf("s1", "s3"), deleted.cards.map { it.id })
        assertEquals("s2", deleted.card!!.id)
        assertFalse(StudyCore.delete(cards, "nope").ok)
    }
}
