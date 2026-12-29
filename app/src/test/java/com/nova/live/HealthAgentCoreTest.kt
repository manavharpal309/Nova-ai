package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HealthAgentCoreTest {

    @Test
    fun waterAndHabitPercent() {
        assertEquals(0, HealthAgentCore.waterPercent(500, 0))
        assertEquals(60, HealthAgentCore.waterPercent(1500, 2500))
        assertEquals(100, HealthAgentCore.waterPercent(3000, 2500))
        assertEquals(0, HealthAgentCore.habitPercent(3, 0))
        assertEquals(50, HealthAgentCore.habitPercent(2, 4))
    }

    @Test
    fun lastDatesEndsTodayInOrder() {
        val today = LocalDate.of(2026, 12, 29)
        val dates = HealthAgentCore.lastDates(today, 7)
        assertEquals(7, dates.size)
        assertEquals("2026-12-23", dates.first())
        assertEquals("2026-12-29", dates.last())
        assertEquals(listOf("2026-12-29"), HealthAgentCore.lastDates(today, 1))
    }

    @Test
    fun waterAverageOnlyCountsDaysWithData() {
        val dates = listOf("2026-12-27", "2026-12-28", "2026-12-29")
        val water = mapOf("2026-12-27" to 2000, "2026-12-29" to 1000, "2026-12-20" to 5000)
        assertEquals(1500 to 2, HealthAgentCore.waterAverage(water, dates))
        assertEquals(0 to 0, HealthAgentCore.waterAverage(emptyMap(), dates))
    }

    @Test
    fun habitTotalsCountsOnlyConfiguredHabits() {
        val dates = listOf("2026-12-28", "2026-12-29")
        val logs = mapOf(
            "2026-12-28" to setOf("h1", "h2", "other"),
            "2026-12-29" to setOf("h1")
        )
        assertEquals(3 to 4, HealthAgentCore.habitTotals(logs, listOf("h1", "h2"), dates))
        assertEquals(0 to 0, HealthAgentCore.habitTotals(logs, emptyList(), dates))
    }

    @Test
    fun medStatsGroupsStatuses() {
        val stats = HealthAgentCore.medStats(listOf("taken", "taken", "skipped", "pending", "TAKEN", "weird"))
        assertEquals(3, stats.taken)
        assertEquals(1, stats.skipped)
        assertEquals(2, stats.pending)
        assertEquals(6, stats.total)
        assertEquals(0, HealthAgentCore.medStats(emptyList()).total)
    }

    @Test
    fun durationParsing() {
        assertEquals(444, HealthAgentCore.parseDurationMinutes("7h 24m (11:02 PM - 6:30 AM)"))
        assertEquals(420, HealthAgentCore.parseDurationMinutes("7h"))
        assertEquals(45, HealthAgentCore.parseDurationMinutes("45m"))
        assertEquals(600, HealthAgentCore.parseDurationMinutes("10h 0m"))
        assertNull(HealthAgentCore.parseDurationMinutes("no data (last night)"))
        assertEquals("7h 24m", HealthAgentCore.formatDuration(444))
        assertEquals("45m", HealthAgentCore.formatDuration(45))
        assertEquals("0m", HealthAgentCore.formatDuration(-5))
    }

    @Test
    fun parseHealthConnectSummary() {
        val text = """
            Health summary (29 Dec):
            Steps: 5,432
            Distance: 3.20 km
            Calories burned: 1,900 kcal (active 300 kcal)
            Heart rate: 72 bpm (latest 9:00 AM) · min 55, max 120, avg 74 (24h)
            Sleep: 7h 24m (11:02 PM - 6:30 AM)
            Workouts (7d): 3
            - 28 Dec: Walk · 30m
        """.trimIndent()
        val snap = HealthAgentCore.parseHealthSummary(text)
        assertEquals(5432, snap.steps)
        assertEquals(444, snap.sleepMinutes)
        assertEquals(3, snap.workoutsWeek)

        val noData = HealthAgentCore.parseHealthSummary("Steps: no data\nSleep: no data (last night)\nWorkouts (7d): 0")
        assertNull(noData.steps)
        assertNull(noData.sleepMinutes)
        assertEquals(0, noData.workoutsWeek)
    }

    @Test
    fun stepsAverageFromWeeklyText() {
        val text = "Steps (last 7 day(s)):\n23 Dec: 5,000 steps\n...\nTotal: 49,994 steps · daily avg 7,142"
        assertEquals(7142, HealthAgentCore.stepsAverage(text))
        assertNull(HealthAgentCore.stepsAverage("Steps (last 1 day(s)):"))
    }

    @Test
    fun suggestionsCoverPendingMedsWaterHabitsAndActivity() {
        val tips = HealthAgentCore.suggestions(
            medPending = 2,
            medAdherencePct = 60.0,
            medLogged = 5,
            waterMl = 1000,
            waterGoalMl = 2500,
            habitsDone = 1,
            habitsTotal = 3,
            steps = 3000,
            sleepMinutes = 300,
            workoutsWeek = 0
        )
        assertEquals(4, tips.size)
        assertTrue(tips[0].contains("2 medicine dose pending"))
        assertTrue(tips[1].contains("60%"))
        assertTrue(tips[2].contains("1500 ml aur piyo"))
        assertTrue(tips[3].contains("2 habit(s) aaj baaki"))
    }

    @Test
    fun suggestionsForQuietDayAndAllGood() {
        val quiet = HealthAgentCore.suggestions(
            medPending = 0,
            medAdherencePct = 0.0,
            medLogged = 0,
            waterMl = 0,
            waterGoalMl = 2500,
            habitsDone = 0,
            habitsTotal = 0,
            steps = null,
            sleepMinutes = null,
            workoutsWeek = null
        )
        assertEquals(listOf("Aaj paani track nahi hua — goal 2500 ml hai, paani piyo aur habits se log karo."), quiet)

        val good = HealthAgentCore.suggestions(
            medPending = 0,
            medAdherencePct = 95.0,
            medLogged = 10,
            waterMl = 2600,
            waterGoalMl = 2500,
            habitsDone = 2,
            habitsTotal = 2,
            steps = 8000,
            sleepMinutes = 450,
            workoutsWeek = 3
        )
        assertEquals(listOf("Health track par hai — aise hi continue karo."), good)

        val shortSleep = HealthAgentCore.suggestions(
            medPending = 0,
            medAdherencePct = 100.0,
            medLogged = 5,
            waterMl = 2500,
            waterGoalMl = 2500,
            habitsDone = 1,
            habitsTotal = 1,
            steps = 7000,
            sleepMinutes = 300,
            workoutsWeek = 1
        )
        assertEquals(listOf("Neend 6 ghante se kam thi (5h 0m) — aaj jaldi so jao."), shortSleep)
    }
}
