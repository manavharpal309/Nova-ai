package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceGateCoreTest {

    @Test
    fun quietNoiseStaysClosed() {
        val d = VoiceGateCore.decide(0.005f, 1000L, VoiceGateCore.State())
        assertFalse(d.forward)
        assertEquals(VoiceGateCore.State(0L), d.state)
    }

    @Test
    fun speechOpensGate() {
        val d = VoiceGateCore.decide(0.06f, 2000L, VoiceGateCore.State())
        assertTrue(d.forward)
        assertEquals(VoiceGateCore.State(2000L + VoiceGateCore.HOLD_MS), d.state)
    }

    @Test
    fun holdKeepsQuietTailThenExpires() {
        val opened = VoiceGateCore.decide(0.05f, 1000L, VoiceGateCore.State())
        val tail = VoiceGateCore.decide(0.002f, 1200L, opened.state)
        assertTrue(tail.forward)
        val expired = VoiceGateCore.decide(0.002f, 1600L, tail.state)
        assertFalse(expired.forward)
        assertEquals(VoiceGateCore.State(0L), expired.state)
    }

    @Test
    fun invalidLevelsTreatedAsSilence() {
        val nan = VoiceGateCore.decide(Float.NaN, 100L, VoiceGateCore.State())
        assertFalse(nan.forward)
        val negative = VoiceGateCore.decide(-0.5f, 100L, VoiceGateCore.State())
        assertFalse(negative.forward)
        val loud = VoiceGateCore.decide(5f, 100L, VoiceGateCore.State())
        assertTrue(loud.forward)
    }
}
