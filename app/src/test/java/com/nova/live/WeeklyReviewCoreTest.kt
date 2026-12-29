package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class WeeklyReviewCoreTest {

    private val utc: ZoneId = ZoneId.of("UTC")

    private fun at(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0): Long =
        LocalDate.of(y, m, d).atTime(h, min).atZone(utc).toInstant().toEpochMilli()

    @Test
    fun normalizeWeekdayMapsAliases() {
        assertEquals("sun", WeeklyReviewCore.normalizeWeekday("Sunday"))
        assertEquals("sun", WeeklyReviewCore.normalizeWeekday("ravivar"))
        assertEquals("mon", WeeklyReviewCore.normalizeWeekday("MON"))
        assertEquals("tue", WeeklyReviewCore.normalizeWeekday("mangalvar"))
        assertEquals("wed", WeeklyReviewCore.normalizeWeekday("3"))
        assertEquals("thu", WeeklyReviewCore.normalizeWeekday("guruvar"))
        assertEquals("fri", WeeklyReviewCore.normalizeWeekday("Fri"))
        assertEquals("sat", WeeklyReviewCore.normalizeWeekday("shanivar"))
        assertNull(WeeklyReviewCore.normalizeWeekday("funday"))
    }

    @Test
    fun normalizeTimeFormatsAndRejectsInvalid() {
        assertEquals("07:05", WeeklyReviewCore.normalizeTime("7:5"))
        assertEquals("20:00", WeeklyReviewCore.normalizeTime(" 20:00 "))
        assertNull(WeeklyReviewCore.normalizeTime("25:00"))
        assertNull(WeeklyReviewCore.normalizeTime("abc"))
        assertNull(WeeklyReviewCore.normalizeTime("12"))
    }

    @Test
    fun nextWeeklyMillisPicksNextTargetDay() {
        val wed = at(2026, 12, 30, 10, 0)
        assertEquals(at(2027, 1, 3, 20, 0), WeeklyReviewCore.nextWeeklyMillis("20:00", "sun", wed, utc))

        val sunMorning = at(2027, 1, 3, 9, 0)
        assertEquals(at(2027, 1, 3, 20, 0), WeeklyReviewCore.nextWeeklyMillis("20:00", "sun", sunMorning, utc))

        val sunNight = at(2027, 1, 3, 21, 0)
        assertEquals(at(2027, 1, 10, 20, 0), WeeklyReviewCore.nextWeeklyMillis("20:00", "sun", sunNight, utc))

        assertEquals(at(2026, 12, 31, 8, 30), WeeklyReviewCore.nextWeeklyMillis("8:30", "thu", wed, utc))
    }

    @Test
    fun weekWindowCoversSevenDaysIncludingToday() {
        val now = at(2026, 12, 29, 15, 0)
        val w = WeeklyReviewCore.weekWindow(now, 7, utc)
        assertEquals(at(2026, 12, 23, 0, 0), w.start)
        assertEquals(now, w.end)
    }

    @Test
    fun summarizeExpensesFiltersDebitsAndSortsCategories() {
        val items = listOf(
            WeeklyReviewCore.Expense(700.0, "debit", "Food", at(2026, 12, 25)),
            WeeklyReviewCore.Expense(300.0, "debit", "Travel", at(2026, 12, 26)),
            WeeklyReviewCore.Expense(250.0, "debit", "Food", at(2026, 12, 27)),
            WeeklyReviewCore.Expense(5000.0, "credit", "Income", at(2026, 12, 27)),
            WeeklyReviewCore.Expense(999.0, "debit", "Old", at(2026, 12, 1))
        )
        val start = at(2026, 12, 23)
        val end = at(2026, 12, 29, 23, 59)
        val summary = WeeklyReviewCore.summarizeExpenses(items, start, end)
        assertEquals(1250.0, summary.total, 0.001)
        assertEquals(3, summary.count)
        assertEquals("Food", summary.topCategory)
        assertEquals(950.0, summary.topAmount, 0.001)
        assertEquals(listOf("Food" to 950.0, "Travel" to 300.0), summary.byCategory)
    }

    @Test
    fun summarizeExpensesEmptyWhenNoDebitInWindow() {
        val summary = WeeklyReviewCore.summarizeExpenses(emptyList(), 0L, 100L)
        assertEquals(0.0, summary.total, 0.0)
        assertEquals(0, summary.count)
        assertEquals("", summary.topCategory)
        assertTrue(summary.byCategory.isEmpty())
    }

    @Test
    fun habitPercentClampsAndHandlesZero() {
        assertEquals(0, WeeklyReviewCore.habitPercent(0, 0))
        assertEquals(0, WeeklyReviewCore.habitPercent(0, 10))
        assertEquals(50, WeeklyReviewCore.habitPercent(5, 10))
        assertEquals(100, WeeklyReviewCore.habitPercent(12, 10))
        assertEquals(33, WeeklyReviewCore.habitPercent(1, 3))
    }

    @Test
    fun suggestionsCoverDifferentStates() {
        val healthy = WeeklyReviewCore.suggestions(
            expenseTotal = 0.0,
            topCategory = "",
            habitPct = 90,
            remindersPending = 0,
            subscriptionsDue = 0,
            agentDone = 0,
            agentFailed = 0
        )
        assertEquals(listOf("Sab track par hai — agle hafte ke 2-3 goals likh kar routine me daalo."), healthy)

        val busy = WeeklyReviewCore.suggestions(
            expenseTotal = 1200.0,
            topCategory = "Food",
            habitPct = 40,
            remindersPending = 2,
            subscriptionsDue = 1,
            agentDone = 3,
            agentFailed = 1,
            storageLow = true,
            batteryLow = true
        )
        assertEquals(4, busy.size)
        assertTrue(busy[0].contains("Storage kam"))
        assertTrue(busy[1].contains("Battery low"))
        assertTrue(busy.any { it.contains("Habits 40%") })
        assertTrue(busy.any { it.contains("Food") })
    }

    @Test
    fun suggestionsForAgentSuccessAndHabitZero() {
        val list = WeeklyReviewCore.suggestions(
            expenseTotal = 0.0,
            topCategory = "",
            habitPct = 0,
            remindersPending = 0,
            subscriptionsDue = 0,
            agentDone = 5,
            agentFailed = 0
        )
        assertNotNull(list)
        assertTrue(list.any { it.contains("koi habit complete nahi") })
        assertTrue(list.any { it.contains("5 agent task complete") })
    }
}
