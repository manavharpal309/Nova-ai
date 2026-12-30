package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuditCoreTest {

    @Test
    fun startupSamplesKeepLastTen() {
        var csv: String? = null
        for (i in 1..12) csv = AuditCore.appendStartup(csv, i * 100L)
        val samples = AuditCore.parseSamples(csv)
        assertEquals(10, samples.size)
        assertEquals(300L, samples.first())
        assertEquals(1200L, samples.last())
    }

    @Test
    fun invalidStartupSamplesIgnored() {
        assertEquals(listOf(500L, 700L), AuditCore.parseSamples("abc,500,,-2,700"))
        assertEquals("", AuditCore.appendStartup(null, 0L))
        assertEquals("", AuditCore.appendStartup("x,y", -5L))
    }

    @Test
    fun startupSummaryShowsLastAvgMax() {
        val csv = AuditCore.appendStartup("800,1000", 1200L)
        assertEquals("last 1.20s · avg 1.00s · max 1.20s (n=3)", AuditCore.startupSummary(csv))
        assertEquals("last 450ms · avg 450ms · max 450ms (n=1)", AuditCore.startupSummary("450"))
        assertEquals("no data", AuditCore.startupSummary(null))
        assertEquals("last 900ms", AuditCore.startupSummary(null, 900L))
    }

    @Test
    fun formatsMilliseconds() {
        assertEquals("999ms", AuditCore.formatMs(999))
        assertEquals("1.00s", AuditCore.formatMs(1000))
        assertEquals("2.35s", AuditCore.formatMs(2350))
    }

    @Test
    fun mapsThermalStatuses() {
        assertEquals("Normal", AuditCore.thermalLabel(0))
        assertEquals("Light", AuditCore.thermalLabel(1))
        assertEquals("Severe", AuditCore.thermalLabel(3))
        assertEquals("Shutdown", AuditCore.thermalLabel(6))
        assertEquals("Unknown", AuditCore.thermalLabel(-1))
    }

    @Test
    fun batterySummaryAndVerdict() {
        assertEquals("78% (charging) · 31.5°C", AuditCore.batterySummary(78, true, 31.5f))
        assertEquals("unknown (discharging)", AuditCore.batterySummary(-1, false, null))
        assertTrue(AuditCore.batteryVerdict(10, false, 30f)!!.contains("low"))
        assertTrue(AuditCore.batteryVerdict(60, false, 46f)!!.contains("bahut garam"))
        assertTrue(AuditCore.batteryVerdict(60, true, 41f)!!.contains("garam"))
        assertNull(AuditCore.batteryVerdict(80, false, 32f))
        assertNull(AuditCore.batteryVerdict(10, true, 30f))
    }
}
