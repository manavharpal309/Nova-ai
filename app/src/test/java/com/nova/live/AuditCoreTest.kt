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
    fun redactsSecretsFromDiagnostics() {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/x:generateContent?key=AIzaSyA1234567890abcdefghijklmnop"
        val cleanUrl = AuditCore.redactSecrets(url)
        assertTrue(cleanUrl.contains("key=[REDACTED]"))
        assertTrue(!cleanUrl.contains("AIzaSyA1234567890"))
        assertEquals(
            "Authorization: [REDACTED]",
            AuditCore.redactSecrets("Authorization: Bearer abc.def-123")
        )
        assertEquals(
            "header Bearer [REDACTED] done",
            AuditCore.redactSecrets("header Bearer sk-or-v1-abcdef1234567890abcdef done")
        )
        assertTrue(!AuditCore.redactSecrets("token=supersecret123&x=1").contains("supersecret123"))
        assertTrue(!AuditCore.redactSecrets("password: mera_password").contains("mera_password"))
        assertTrue(!AuditCore.redactSecrets("https://user:pass123@example.com/a").contains("pass123"))
        assertTrue(!AuditCore.redactSecrets("ghp_abcdefghijklmnopqrstuvwxyz123456").contains("ghp_"))
    }

    @Test
    fun redactionKeepsNormalDiagnosticsIntact() {
        val messages = listOf(
            "Gemini API key set nahi hai",
            "Health check theek hai (78% charging)",
            "https://example.com/path?page=2",
            "Wake word battery saver on"
        )
        for (msg in messages) assertEquals(msg, AuditCore.redactSecrets(msg))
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
