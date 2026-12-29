package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MedicationCoreTest {

    @Test
    fun normalizeTimeHandles24hAnd12h() {
        assertEquals("08:00", MedicationCore.normalizeTime("08:00"))
        assertEquals("20:30", MedicationCore.normalizeTime("20:30"))
        assertEquals("08:00", MedicationCore.normalizeTime("8:00"))
        assertEquals("08:05", MedicationCore.normalizeTime("8:5"))
        assertEquals("08:00", MedicationCore.normalizeTime("8"))
        assertEquals("08:30", MedicationCore.normalizeTime("8.30"))
        assertEquals("08:00", MedicationCore.normalizeTime("8 am"))
        assertEquals("08:00", MedicationCore.normalizeTime("8AM"))
        assertEquals("08:00", MedicationCore.normalizeTime("8 a.m."))
        assertEquals("20:15", MedicationCore.normalizeTime("8:15 pm"))
        assertEquals("20:00", MedicationCore.normalizeTime("8 PM"))
        assertEquals("00:00", MedicationCore.normalizeTime("12 am"))
        assertEquals("12:00", MedicationCore.normalizeTime("12 pm"))
        assertEquals("00:30", MedicationCore.normalizeTime("12:30 AM"))
        assertEquals("23:59", MedicationCore.normalizeTime("23:59"))
        assertNull(MedicationCore.normalizeTime("24:00"))
        assertNull(MedicationCore.normalizeTime("25"))
        assertNull(MedicationCore.normalizeTime("13 pm"))
        assertNull(MedicationCore.normalizeTime("8:60"))
        assertNull(MedicationCore.normalizeTime("abc"))
        assertNull(MedicationCore.normalizeTime(""))
        assertNull(MedicationCore.normalizeTime(null))
    }

    @Test
    fun parseTimesExtractsAndSorts() {
        assertEquals(listOf("08:00", "20:00"), MedicationCore.parseTimes("08:00, 20:00"))
        assertEquals(listOf("08:00", "13:30", "21:15"), MedicationCore.parseTimes("9:15 pm, 8am, 1:30pm"))
        assertEquals(listOf("06:00", "18:00"), MedicationCore.parseTimes("6 6pm"))
        assertEquals(listOf("09:00"), MedicationCore.parseTimes("9:00 am, 9:00 am"))
        assertEquals(emptyList<String>(), MedicationCore.parseTimes("  "))
        assertEquals(emptyList<String>(), MedicationCore.parseTimes(null))
        assertNull(MedicationCore.parseTimes("after food"))
        assertNull(MedicationCore.parseTimes("25:00"))
        assertNull(MedicationCore.parseTimes("13pm"))
    }

    @Test
    fun sortTimesOrdersByMinutes() {
        assertEquals(listOf("00:30", "08:00", "12:00", "23:59"), MedicationCore.sortTimes(listOf("23:59", "8:00", "00:30", "12:00", "8:00")))
        assertEquals(emptyList<String>(), MedicationCore.sortTimes(emptyList()))
        assertEquals(510, MedicationCore.timeMinutes("08:30"))
        assertEquals(0, MedicationCore.timeMinutes("00:00"))
        assertEquals(1439, MedicationCore.timeMinutes("23:59"))
        assertNull(MedicationCore.timeMinutes("8"))
        assertNull(MedicationCore.timeMinutes("24:00"))
    }

    @Test
    fun displayTimeFormatsTwelveHour() {
        assertEquals("8:00 AM", MedicationCore.displayTime("08:00"))
        assertEquals("12:00 PM", MedicationCore.displayTime("12:00"))
        assertEquals("12:30 AM", MedicationCore.displayTime("00:30"))
        assertEquals("8:05 PM", MedicationCore.displayTime("20:05"))
        assertEquals("11:59 PM", MedicationCore.displayTime("23:59"))
        assertEquals("bad", MedicationCore.displayTime("bad"))
    }

    @Test
    fun pendingAndNextUpcoming() {
        val times = listOf("08:00", "14:00", "20:00")
        assertEquals(times, MedicationCore.pendingTimes(times, emptySet()))
        assertEquals(listOf("14:00", "20:00"), MedicationCore.pendingTimes(times, setOf("08:00")))
        assertEquals(listOf("20:00"), MedicationCore.pendingTimes(times, setOf("14:00", "08:00")))
        assertEquals(emptyList<String>(), MedicationCore.pendingTimes(times, setOf("08:00", "14:00", "20:00")))
        assertEquals("14:00", MedicationCore.nextUpcoming(times, 9 * 60))
        assertNull(MedicationCore.nextUpcoming(times, 21 * 60))
        assertNull(MedicationCore.nextUpcoming(emptyList(), 0))
        assertEquals("20:00", MedicationCore.nextUpcoming(listOf("20:00", "14:00"), 13 * 60))
    }

    @Test
    fun routineHelpersCleanAndParse() {
        assertEquals("Medicine: Metformin (500mg)", MedicationCore.routineName("  Metformin ", " 500mg "))
        assertEquals("Medicine: Metformin", MedicationCore.routineName("Metformin", "  "))
        assertTrue(MedicationCore.routineName("x".repeat(100), "y".repeat(50)).length <= 60)
        assertEquals("notify|Medicine Reminder|Metformin (500mg) lene ka time ho gaya", MedicationCore.routineStep("Metformin", "500mg"))
        assertEquals("notify|Medicine Reminder|Crocin (1 dose) lene ka time ho gaya", MedicationCore.routineStep("Crocin", " "))
        assertEquals("r12ab3c", MedicationCore.parseRoutineId("Routine #r12ab3c \"Medicine: X\" set: daily 08:00, 2 steps."))
        assertNull(MedicationCore.parseRoutineId("Routine set ho gayi"))
        assertNull(MedicationCore.parseRoutineId(null))
        assertEquals("1 dose", MedicationCore.normalizeDose("   "))
        assertEquals("2 tablets", MedicationCore.normalizeDose("  2   tablets "))
    }

    @Test
    fun logStatusAliases() {
        assertEquals("taken", MedicationCore.normalizeLogStatus("Taken"))
        assertEquals("taken", MedicationCore.normalizeLogStatus("le liya"))
        assertEquals("taken", MedicationCore.normalizeLogStatus("OK"))
        assertEquals("skipped", MedicationCore.normalizeLogStatus("SKIP"))
        assertEquals("skipped", MedicationCore.normalizeLogStatus("nahi liya"))
        assertEquals("skipped", MedicationCore.normalizeLogStatus("chhod diya"))
        assertNull(MedicationCore.normalizeLogStatus("maybe"))
        assertNull(MedicationCore.normalizeLogStatus(""))
    }

    @Test
    fun percentAndDateLabels() {
        assertEquals(0.0, MedicationCore.percent(0, 0), 1e-9)
        assertEquals(50.0, MedicationCore.percent(1, 2), 1e-9)
        assertEquals(33.3, MedicationCore.percent(1, 3), 1e-9)
        assertEquals(66.7, MedicationCore.percent(2, 3), 1e-9)
        assertEquals(100.0, MedicationCore.percent(5, 5), 1e-9)
        assertEquals("29 Dec", MedicationCore.dateLabel("2026-12-29"))
        assertEquals("garbage", MedicationCore.dateLabel("garbage"))
        assertEquals("Tue, 29 Dec 2026", MedicationCore.dateHeader("2026-12-29"))
        assertEquals("m00000007", MedicationCore.idFor(7))
    }
}
