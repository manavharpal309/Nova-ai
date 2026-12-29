package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceHealthCoreTest {

    private val gb = 1024L * 1024L * 1024L

    private fun healthy() = DeviceHealthCore.Snapshot(
        batteryPct = 80,
        charging = false,
        storageFreeBytes = 20 * gb,
        storageTotalBytes = 64 * gb,
        ramAvailBytes = 2 * gb,
        ramTotalBytes = 6 * gb
    )

    @Test
    fun formatBytesUsesReadableUnits() {
        assertEquals("0 B", DeviceHealthCore.formatBytes(0))
        assertEquals("512 B", DeviceHealthCore.formatBytes(512))
        assertEquals("1.0 KB", DeviceHealthCore.formatBytes(1024))
        assertEquals("1.5 KB", DeviceHealthCore.formatBytes(1536))
        assertEquals("1.0 MB", DeviceHealthCore.formatBytes(1024L * 1024L))
        assertEquals("2.0 GB", DeviceHealthCore.formatBytes(2 * gb))
        assertEquals("120 GB", DeviceHealthCore.formatBytes(120 * gb))
    }

    @Test
    fun freePercentagesAndLowFlags() {
        assertEquals(0, DeviceHealthCore.storageFreePct(10, 0))
        assertEquals(50, DeviceHealthCore.storageFreePct(50, 100))
        assertEquals(50, DeviceHealthCore.ramFreePct(50, 100))
        assertTrue(DeviceHealthCore.storageLow(5, 100))
        assertFalse(DeviceHealthCore.storageLow(10, 100))
        assertTrue(DeviceHealthCore.ramLow(11, 100))
        assertFalse(DeviceHealthCore.ramLow(12, 100))
        assertTrue(DeviceHealthCore.batteryLow(15, false))
        assertFalse(DeviceHealthCore.batteryLow(15, true))
        assertFalse(DeviceHealthCore.batteryLow(25, false))
    }

    @Test
    fun scoreHealthySnapshotIsFull() {
        assertEquals(100, DeviceHealthCore.score(healthy()))
        assertEquals("Healthy", DeviceHealthCore.verdict(100))
    }

    @Test
    fun scorePenalizesLowBatteryStorageAndRam() {
        val bad = DeviceHealthCore.Snapshot(
            batteryPct = 10,
            charging = false,
            storageFreeBytes = gb,
            storageTotalBytes = 64 * gb,
            ramAvailBytes = 300 * 1024L * 1024L,
            ramTotalBytes = 6 * gb
        )
        assertEquals(100 - 30 - 35 - 25, DeviceHealthCore.score(bad))
        assertEquals("Critical", DeviceHealthCore.verdict(DeviceHealthCore.score(bad)))
    }

    @Test
    fun chargingBatteryAvoidsBatteryPenalty() {
        val s = healthy().copy(batteryPct = 10, charging = true)
        assertEquals(100, DeviceHealthCore.score(s))
    }

    @Test
    fun verdictThresholds() {
        assertEquals("Healthy", DeviceHealthCore.verdict(85))
        assertEquals("Theek hai", DeviceHealthCore.verdict(84))
        assertEquals("Theek hai", DeviceHealthCore.verdict(65))
        assertEquals("Dhyan do", DeviceHealthCore.verdict(64))
        assertEquals("Dhyan do", DeviceHealthCore.verdict(40))
        assertEquals("Critical", DeviceHealthCore.verdict(39))
    }

    @Test
    fun suggestionsMentionIssuesOrAllGood() {
        val healthySuggestions = DeviceHealthCore.suggestions(healthy())
        assertEquals(1, healthySuggestions.size)
        assertTrue(healthySuggestions[0].contains("theek hai"))

        val bad = healthy().copy(
            batteryPct = 12,
            storageFreeBytes = 2 * gb,
            ramAvailBytes = gb / 2
        )
        val lines = DeviceHealthCore.suggestions(bad)
        assertEquals(3, lines.size)
        assertTrue(lines.any { it.contains("Storage kam") })
        assertTrue(lines.any { it.contains("RAM kam") })
        assertTrue(lines.any { it.contains("Battery 12%") })

        val full = DeviceHealthCore.suggestions(healthy().copy(batteryPct = 95, charging = true))
        assertTrue(full.any { it.contains("charger nikal do") })

        val mid = DeviceHealthCore.suggestions(healthy().copy(batteryPct = 30))
        assertTrue(mid.any { it.contains("power saving") })
    }

    @Test
    fun composeReportIncludesAllSections() {
        val report = DeviceHealthCore.composeReport(healthy())
        assertTrue(report.contains("DEVICE HEALTH — Healthy (100/100)"))
        assertTrue(report.contains("Battery: 80%"))
        assertTrue(report.contains("Storage: 20.0 GB free of 64.0 GB (31% free)"))
        assertTrue(report.contains("RAM: 2.0 GB free of 6.0 GB (33% free)"))
        assertTrue(report.contains("SUGGESTIONS"))
    }
}
