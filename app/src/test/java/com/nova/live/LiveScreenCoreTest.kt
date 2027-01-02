package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveScreenCoreTest {

    @Test
    fun normalizesModes() {
        assertEquals("qa", LiveScreenCore.normalizeMode(""))
        assertEquals("qa", LiveScreenCore.normalizeMode("screen share"))
        assertEquals("game", LiveScreenCore.normalizeMode("game commentary"))
        assertEquals("game", LiveScreenCore.normalizeMode("GAME"))
    }

    @Test
    fun computesIntervalsWithBatteryGuard() {
        assertEquals(1000L, LiveScreenCore.baseIntervalMs("qa", 0))
        assertEquals(700L, LiveScreenCore.baseIntervalMs("game", 0))
        assertEquals(500L, LiveScreenCore.baseIntervalMs("qa", 2))
        assertEquals(1000L, LiveScreenCore.batteryAdjustedInterval(1000L, 80, false))
        assertEquals(500L, LiveScreenCore.batteryAdjustedInterval(500L, 80, true))
        assertEquals(2000L, LiveScreenCore.batteryAdjustedInterval(1000L, 18, false))
        assertEquals(2100L, LiveScreenCore.batteryAdjustedInterval(700L, 8, false))
        assertEquals(4000L, LiveScreenCore.batteryAdjustedInterval(2000L, 5, false))
    }

    @Test
    fun capsDurationByBattery() {
        assertEquals(45, LiveScreenCore.durationSeconds("qa", 0, 80, false))
        assertEquals(60, LiveScreenCore.durationSeconds("game", 0, 80, false))
        assertEquals(120, LiveScreenCore.durationSeconds("game", 500, 80, true))
        assertEquals(90, LiveScreenCore.durationSeconds("qa", 500, 80, true))
        assertEquals(30, LiveScreenCore.durationSeconds("qa", 0, 18, false))
        assertEquals(15, LiveScreenCore.durationSeconds("game", 0, 9, false))
        assertEquals(0, LiveScreenCore.durationSeconds("qa", 0, 5, false))
        assertEquals(45, LiveScreenCore.durationSeconds("qa", 0, 5, true))
    }

    @Test
    fun scalesResolutionToEvenLowWidth() {
        assertEquals(720 to 1600, LiveScreenCore.resolutionFor(1080, 2400, false))
        assertEquals(540 to 1200, LiveScreenCore.resolutionFor(1080, 2400, true))
        assertEquals(480 to 800, LiveScreenCore.resolutionFor(480, 800, false))
        assertEquals(540 to 960, LiveScreenCore.resolutionFor(0, 0, false))
    }

    @Test
    fun lowPowerAndPrompts() {
        assertTrue(LiveScreenCore.lowPowerMode(15, false))
        assertFalse(LiveScreenCore.lowPowerMode(15, true))
        assertFalse(LiveScreenCore.lowPowerMode(50, false))
        assertTrue(LiveScreenCore.livePrompt("game").contains("Game Commentary"))
        assertTrue(LiveScreenCore.livePrompt("qa").contains("Live Screen Share"))
    }
}
