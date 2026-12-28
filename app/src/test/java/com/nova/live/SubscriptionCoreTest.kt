package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SubscriptionCoreTest {

    private val utc: ZoneId = ZoneId.of("UTC")
    private fun at(y: Int, m: Int, d: Int): Long =
        LocalDate.of(y, m, d).atStartOfDay(utc).toInstant().toEpochMilli()

    @Test
    fun normalizeCycleMapsAliases() {
        assertEquals("monthly", SubscriptionCore.normalizeCycle(""))
        assertEquals("monthly", SubscriptionCore.normalizeCycle("Monthly"))
        assertEquals("monthly", SubscriptionCore.normalizeCycle("mahina"))
        assertEquals("weekly", SubscriptionCore.normalizeCycle("week"))
        assertEquals("quarterly", SubscriptionCore.normalizeCycle("3-months"))
        assertEquals("halfyearly", SubscriptionCore.normalizeCycle("half-yearly"))
        assertEquals("yearly", SubscriptionCore.normalizeCycle("annual"))
        assertNull(SubscriptionCore.normalizeCycle("daily"))
        assertNull(SubscriptionCore.normalizeCycle("random"))
    }

    @Test
    fun monthlyAndYearlyEquivalents() {
        assertEquals(100.0, SubscriptionCore.monthlyEquivalent(100.0, "monthly"), 0.0001)
        assertEquals(100.0, SubscriptionCore.monthlyEquivalent(1200.0, "yearly"), 0.0001)
        assertEquals(1200.0, SubscriptionCore.yearlyEquivalent(1200.0, "yearly"), 0.0001)
        assertEquals(100.0, SubscriptionCore.monthlyEquivalent(300.0, "quarterly"), 0.0001)
        assertEquals(100.0, SubscriptionCore.monthlyEquivalent(600.0, "halfyearly"), 0.0001)
        assertEquals(520.0, SubscriptionCore.monthlyEquivalent(120.0, "weekly"), 0.0001)
        assertEquals(6240.0, SubscriptionCore.yearlyEquivalent(120.0, "weekly"), 0.0001)
    }

    @Test
    fun parseDateFormats() {
        val expected = at(2027, 1, 5)
        assertEquals(expected, SubscriptionCore.parseDate("2027-01-05", utc))
        assertEquals(expected, SubscriptionCore.parseDate("05-01-2027", utc))
        assertEquals(expected, SubscriptionCore.parseDate("5/1/2027", utc))
        assertEquals(expected, SubscriptionCore.parseDate("05/01/27", utc))
        assertEquals(expected, SubscriptionCore.parseDate("5 Jan 2027", utc))
        assertNull(SubscriptionCore.parseDate("not a date", utc))
    }

    @Test
    fun parseDateTodayTomorrowAndDayOfMonth() {
        val today = LocalDate.now(utc)
        assertEquals(today.atStartOfDay(utc).toInstant().toEpochMilli(), SubscriptionCore.parseDate("today", utc))
        assertEquals(today.plusDays(1).atStartOfDay(utc).toInstant().toEpochMilli(), SubscriptionCore.parseDate("tomorrow", utc))
        val sameDay = SubscriptionCore.parseDate(today.dayOfMonth.toString(), utc)
        assertEquals(today.atStartOfDay(utc).toInstant().toEpochMilli(), sameDay)
        val day31 = SubscriptionCore.parseDate("31", utc)
        assertNotNull(day31)
        val date31 = java.time.Instant.ofEpochMilli(day31!!).atZone(utc).toLocalDate()
        assertTrue(!date31.isBefore(today))
        assertEquals(31, date31.dayOfMonth)
    }

    @Test
    fun parseDueDefaultsToNextCycle() {
        val now = at(2026, 12, 28)
        assertEquals(at(2027, 1, 28), SubscriptionCore.parseDue("", "monthly", now, utc))
        assertEquals(at(2027, 1, 4), SubscriptionCore.parseDue("", "weekly", now, utc))
        assertEquals(at(2027, 12, 28), SubscriptionCore.parseDue("", "yearly", now, utc))
    }

    @Test
    fun addCycleAdvancesDates() {
        assertEquals(at(2027, 1, 28), SubscriptionCore.addCycle(at(2026, 12, 28), "monthly", utc))
        assertEquals(at(2027, 1, 4), SubscriptionCore.addCycle(at(2026, 12, 28), "weekly", utc))
        assertEquals(at(2027, 3, 28), SubscriptionCore.addCycle(at(2026, 12, 28), "quarterly", utc))
        assertEquals(at(2027, 6, 28), SubscriptionCore.addCycle(at(2026, 12, 28), "halfyearly", utc))
        assertEquals(at(2027, 12, 28), SubscriptionCore.addCycle(at(2026, 12, 28), "yearly", utc))
    }

    @Test
    fun daysUntilAndLabels() {
        val now = at(2026, 12, 28)
        assertEquals(8L, SubscriptionCore.daysUntil(at(2027, 1, 5), now, utc))
        assertEquals(-2L, SubscriptionCore.daysUntil(at(2026, 12, 26), now, utc))
        assertEquals("overdue 2d", SubscriptionCore.dueLabel(-2))
        assertEquals("due today", SubscriptionCore.dueLabel(0))
        assertEquals("due tomorrow", SubscriptionCore.dueLabel(1))
        assertEquals("in 8d", SubscriptionCore.dueLabel(8))
    }

    @Test
    fun cycleDays() {
        assertEquals(7L, SubscriptionCore.cycleDays("weekly"))
        assertEquals(30L, SubscriptionCore.cycleDays("monthly"))
        assertEquals(91L, SubscriptionCore.cycleDays("quarterly"))
        assertEquals(182L, SubscriptionCore.cycleDays("halfyearly"))
        assertEquals(365L, SubscriptionCore.cycleDays("yearly"))
    }
}
