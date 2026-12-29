package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class RelationshipAgentCoreTest {

    private val utc: ZoneId = ZoneId.of("UTC")

    private fun ts(y: Int, m: Int, d: Int, h: Int = 12): Long =
        LocalDate.of(y, m, d).atTime(h, 0).atZone(utc).toInstant().toEpochMilli()

    private fun person(
        id: String,
        name: String,
        relation: String = "",
        birthday: String = "",
        followUp: String = "",
        lastContactAt: Long = 0L,
        createdAt: Long = 0L,
        promises: List<RelationshipCore.Promise> = emptyList(),
        gifts: List<RelationshipCore.Gift> = emptyList()
    ) = RelationshipCore.Person(
        id = id,
        name = name,
        relation = relation,
        phone = "",
        birthday = birthday,
        notes = "",
        tags = emptyList(),
        followUpDate = followUp,
        lastContactAt = lastContactAt,
        createdAt = createdAt,
        updatedAt = createdAt,
        promises = promises,
        gifts = gifts
    )

    private fun promise(id: String, text: String, due: String = "", done: Boolean = false) =
        RelationshipCore.Promise(id, text, due, done, 0L, 0L)

    private fun gift(id: String, idea: String, status: String = "idea", occasion: String = "") =
        RelationshipCore.Gift(id, idea, occasion, status, "", 0L)

    @Test
    fun dueLabels() {
        assertEquals("3 din late", RelationshipAgentCore.dueLabel(-3))
        assertEquals("1 din late", RelationshipAgentCore.dueLabel(-1))
        assertEquals("Aaj", RelationshipAgentCore.dueLabel(0))
        assertEquals("Kal", RelationshipAgentCore.dueLabel(1))
        assertEquals("5 din baad", RelationshipAgentCore.dueLabel(5))
    }

    @Test
    fun staleContactsFlagsOldAndNeverContacted() {
        val now = ts(2026, 12, 29)
        val people = listOf(
            person("a", "Amit", lastContactAt = ts(2026, 11, 20)),
            person("b", "Bina", lastContactAt = ts(2026, 12, 20)),
            person("c", "Chetan", createdAt = ts(2026, 11, 1)),
            person("d", "Deepa", createdAt = ts(2026, 12, 25)),
            person("e", "Esha", lastContactAt = ts(2026, 10, 1))
        )
        val stale = RelationshipAgentCore.staleContacts(people, 30, now)
        assertEquals(listOf("Esha", "Chetan", "Amit"), stale.map { it.name })
        assertEquals(89L, stale[0].daysSince)
        assertFalse(stale[0].neverContacted)
        assertEquals(58L, stale[1].daysSince)
        assertTrue(stale[1].neverContacted)
        assertEquals(39L, stale[2].daysSince)

        assertTrue(RelationshipAgentCore.staleContacts(people, 90, now).isEmpty())
    }

    @Test
    fun promiseStatsCountsOpenAndOverdueOnly() {
        val today = LocalDate.of(2026, 12, 29)
        val people = listOf(
            person(
                "p1", "Rahul",
                promises = listOf(
                    promise("q1", "Call back", "2026-12-25"),
                    promise("q2", "Book tickets", "2026-12-29"),
                    promise("q3", "Lend book"),
                    promise("q4", "Old done", "2026-12-01", done = true)
                )
            ),
            person("p2", "Priya", promises = listOf(promise("q5", "Send photos", "2026-12-20")))
        )
        val stats = RelationshipAgentCore.promiseStats(people, today)
        assertEquals(4, stats.open)
        assertEquals(2, stats.overdue)
    }

    @Test
    fun birthdayGiftIdeasOnlyForUpcomingBirthdays() {
        val today = LocalDate.of(2026, 12, 29)
        val people = listOf(
            person(
                "p1", "Rahul", birthday = "01-02",
                gifts = listOf(gift("g1", "Watch", occasion = "Birthday"), gift("g2", "Shoes", status = "bought"))
            ),
            person(
                "p2", "Priya", birthday = "12-30",
                gifts = listOf(gift("g3", "Book"))
            ),
            person(
                "p3", "Aman", birthday = "06-15",
                gifts = listOf(gift("g4", "Pen"))
            )
        )
        val ideas = RelationshipAgentCore.birthdayGiftIdeas(people, 30, today)
        assertEquals(listOf("Priya", "Rahul"), ideas.map { it.personName })
        assertEquals("Book", ideas[0].idea)
        assertEquals(1L, ideas[0].daysToBirthday)
        assertEquals("Watch", ideas[1].idea)
        assertEquals(4L, ideas[1].daysToBirthday)
    }

    @Test
    fun suggestionsOrderAndLimit() {
        val tips = RelationshipAgentCore.suggestions(
            overdue = 2,
            birthdaysToday = 1,
            birthdaysSoon = 3,
            stale = 4,
            staleDays = 30,
            openPromises = 5,
            giftIdeas = 2
        )
        assertEquals(4, tips.size)
        assertTrue(tips[0].contains("2 follow-up ya promise overdue"))
        assertTrue(tips[1].contains("Aaj 1 logon ka birthday"))
        assertTrue(tips[2].contains("3 birthday(s) jald"))
        assertTrue(tips[3].contains("2 gift idea(s) saved"))

        val staleOnly = RelationshipAgentCore.suggestions(0, 0, 0, 3, 21, 0, 0)
        assertEquals(listOf("3 logon se 21+ din se baat nahi hui — ek message bhejo."), staleOnly)
        assertEquals(
            listOf("Sab relationships track par hain."),
            RelationshipAgentCore.suggestions(0, 0, 0, 0, 30, 0, 0)
        )
    }

    @Test
    fun dueItemsParseIntoReadableTags() {
        val today = LocalDate.of(2026, 12, 29)
        val people = listOf(
            person("p1", "Rahul", followUp = "2026-12-25"),
            person("p2", "Priya", followUp = "2027-01-03")
        )
        val due = RelationshipCore.dueItems(people, 7, today)
        assertEquals(listOf(-4L, 5L), due.map { it.daysAway })
        assertEquals("4 din late", RelationshipAgentCore.dueLabel(-4))
        assertEquals("5 din baad", RelationshipAgentCore.dueLabel(5))
    }
}
