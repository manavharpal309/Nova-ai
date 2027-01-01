package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeBatteryCoreTest {

    @Test
    fun quietNoiseIsSkipped() {
        val d = WakeBatteryCore.decide(0.004f, 100L, WakeBatteryCore.State())
        assertFalse(d.feed)
        assertFalse(d.reset)
        assertEquals(WakeBatteryCore.State(0L, true), d.state)
    }

    @Test
    fun softSpeechStillFeeds() {
        val d = WakeBatteryCore.decide(0.009f, 200L, WakeBatteryCore.State())
        assertTrue(d.feed)
        assertFalse(d.reset)
    }

    @Test
    fun speechFeedsAndHoldsTail() {
        val opened = WakeBatteryCore.decide(0.05f, 1000L, WakeBatteryCore.State())
        assertTrue(opened.feed)
        assertFalse(opened.reset)
        assertEquals(1000L + WakeBatteryCore.HOLD_MS, opened.state.openUntil)
        val tail = WakeBatteryCore.decide(0.001f, 1500L, opened.state)
        assertTrue(tail.feed)
        assertFalse(tail.reset)
    }

    @Test
    fun longSilenceResetsRecognizerOnce() {
        val opened = WakeBatteryCore.decide(0.05f, 1000L, WakeBatteryCore.State())
        val afterHold = WakeBatteryCore.decide(0.001f, 1000L + WakeBatteryCore.HOLD_MS + 1, opened.state)
        assertFalse(afterHold.feed)
        assertTrue(afterHold.reset)
        assertTrue(afterHold.state.resetSent)
        val again = WakeBatteryCore.decide(0.001f, 1000L + WakeBatteryCore.HOLD_MS + 200, afterHold.state)
        assertFalse(again.feed)
        assertFalse(again.reset)
    }

    @Test
    fun speechAfterResetReopens() {
        val resetState = WakeBatteryCore.State(0L, true)
        val d = WakeBatteryCore.decide(0.03f, 5000L, resetState)
        assertTrue(d.feed)
        assertFalse(d.reset)
        assertFalse(d.state.resetSent)
    }

    @Test
    fun rmsMeasuresPcmLevel() {
        assertEquals(0f, WakeBatteryCore.rms(ByteArray(10), 10), 0.0001f)
        val loud = ByteArray(4) { i -> if (i % 2 == 0) 0xFF.toByte() else 0x7F.toByte() }
        val level = WakeBatteryCore.rms(loud, 4)
        assertTrue(level > 0.9f)
        assertEquals(0f, WakeBatteryCore.rms(loud, 1), 0.0001f)
    }
}
