package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Test

class LatencyCoreTest {

    @Test
    fun cushionMilliseconds() {
        assertEquals(240, LatencyCore.cushionMs(LatencyCore.START_PREBUFFER_BYTES))
        assertEquals(600, LatencyCore.cushionMs(LatencyCore.MAX_PREBUFFER_BYTES))
        assertEquals(100, LatencyCore.cushionMs(LatencyCore.STEP_BYTES))
    }

    @Test
    fun lateChunksGrowCushionUpToMax() {
        var state = LatencyCore.State()
        state = LatencyCore.onLateChunk(state)
        assertEquals(LatencyCore.START_PREBUFFER_BYTES + LatencyCore.STEP_BYTES, state.bytes)
        repeat(10) { state = LatencyCore.onLateChunk(state) }
        assertEquals(LatencyCore.MAX_PREBUFFER_BYTES, state.bytes)
    }

    @Test
    fun cleanTurnsShrinkCushion() {
        var state = LatencyCore.State(LatencyCore.MAX_PREBUFFER_BYTES, 0)
        state = LatencyCore.onTurnEnd(state)
        assertEquals(LatencyCore.MAX_PREBUFFER_BYTES, state.bytes)
        assertEquals(1, state.cleanTurns)
        state = LatencyCore.onTurnEnd(state)
        assertEquals(LatencyCore.MAX_PREBUFFER_BYTES - LatencyCore.STEP_BYTES, state.bytes)
        repeat(10) { state = LatencyCore.onTurnEnd(state) }
        assertEquals(LatencyCore.START_PREBUFFER_BYTES, state.bytes)
        assertEquals(0, state.cleanTurns)
    }

    @Test
    fun lateChunkResetsCleanTurnCounter() {
        var state = LatencyCore.State(LatencyCore.MAX_PREBUFFER_BYTES, 1)
        state = LatencyCore.onLateChunk(state)
        assertEquals(0, state.cleanTurns)
        state = LatencyCore.onTurnEnd(state)
        assertEquals(1, state.cleanTurns)
    }
}
