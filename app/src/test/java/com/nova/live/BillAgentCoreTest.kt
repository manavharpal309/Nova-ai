package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class BillAgentCoreTest {

    private val utc: ZoneId = ZoneId.of("UTC")

    private fun day(y: Int, m: Int, d: Int, h: Int = 0): Long =
        LocalDate.of(y, m, d).atTime(h, 0).atZone(utc).toInstant().toEpochMilli()

    private val now = day(2026, 12, 29, 12)

    private fun bills() = listOf(
        BillAgentCore.Bill("Netflix", 649.0, "monthly", day(2026, 12, 27)),
        BillAgentCore.Bill("Spotify", 119.0, "monthly", day(2026, 12, 29)),
        BillAgentCore.Bill("Prime", 1499.0, "yearly", day(2027, 1, 1)),
        BillAgentCore.Bill("Gym", 500.0, "monthly", day(2027, 1, 20)),
        BillAgentCore.Bill("Zero", 0.0, "monthly", day(2026, 12, 29)),
        BillAgentCore.Bill("  ", 50.0, "monthly", 0L)
    )

    @Test
    fun summarizeSeparatesOverdueDueSoonAndTotals() {
        val s = BillAgentCore.summarize(bills(), now, 7, utc)
        assertEquals(1, s.overdue.size)
        assertEquals("Netflix", s.overdue[0].name)
        assertEquals(-2L, s.overdue[0].daysUntil)

        assertEquals(2, s.dueSoon.size)
        assertEquals("Spotify", s.dueSoon[0].name)
        assertEquals(0L, s.dueSoon[0].daysUntil)
        assertEquals("Prime", s.dueSoon[1].name)
        assertEquals(3L, s.dueSoon[1].daysUntil)

        assertEquals(5, s.activeCount)
        assertEquals(649.0 + 119.0 + 1499.0, s.totalDue, 0.001)
        val expectedMonthly = 649.0 + 119.0 + 1499.0 / 12.0 + 500.0 + 50.0
        assertEquals(expectedMonthly, s.monthlyTotal, 0.001)
    }

    @Test
    fun summarizeRespectsWindowAndBlankName() {
        val onlyToday = BillAgentCore.summarize(bills(), now, 0, utc)
        assertEquals(1, onlyToday.dueSoon.size)
        assertEquals("Spotify", onlyToday.dueSoon[0].name)

        val blank = BillAgentCore.summarize(
            listOf(BillAgentCore.Bill("  ", 100.0, "monthly", day(2026, 12, 29))),
            now,
            7,
            utc
        )
        assertEquals("Bill", blank.dueSoon[0].name)
    }

    @Test
    fun suggestionsWhenNothingTracked() {
        val empty = BillAgentCore.summarize(emptyList(), now, 7, utc)
        val tips = BillAgentCore.suggestions(empty, 7)
        assertEquals(
            listOf(
                "Agle 7 din me koi bill due nahi hai.",
                "Koi subscription save nahi hai — bolo 'Netflix 649 monthly subscription add karo'."
            ),
            tips
        )
    }

    @Test
    fun suggestionsForDueAndOverdue() {
        val s = BillAgentCore.summarize(bills(), now, 7, utc)
        val tips = BillAgentCore.suggestions(s, 7)
        assertEquals(3, tips.size)
        assertTrue(tips[0].contains("1 bill(s) overdue"))
        assertTrue(tips[1].contains("2 bill(s) agle 7 din me due"))
        assertTrue(tips[1].contains("Rs 2,267.00"))
        assertTrue(tips[2].contains("Subscriptions ka monthly total"))
    }

    @Test
    fun suggestionsWhenOnlyUpcomingExists() {
        val s = BillAgentCore.summarize(
            listOf(BillAgentCore.Bill("Gym", 500.0, "monthly", day(2027, 1, 20))),
            now,
            7,
            utc
        )
        assertEquals(0.0, s.totalDue, 0.001)
        val tips = BillAgentCore.suggestions(s, 7)
        assertEquals(2, tips.size)
        assertEquals("Agle 7 din me koi bill due nahi hai.", tips[0])
        assertTrue(tips[1].contains("monthly total"))
    }
}
