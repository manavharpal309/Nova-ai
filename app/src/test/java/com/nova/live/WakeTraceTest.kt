package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class WakeTraceTest {

    @Test
    fun recordsGrammarHearsAndHits() {
        WakeTrace.clear()
        WakeTrace.started(grammar = true, wakeWord = "nova")
        WakeTrace.final("hey nova")
        WakeTrace.final("hey ultra")
        WakeTrace.partial("hey no")
        WakeTrace.hit("", ultron = true, heard = "hey ultra")

        assertEquals(true, WakeTrace.grammarUsed)
        assertEquals("nova", WakeTrace.wakeWordUsed)
        assertEquals("hey no", WakeTrace.lastPartial)
        assertEquals("hey nova | hey ultra", WakeTrace.finalsSummary())
        assertNotNull(WakeTrace.hitsSummary().contains("ULTRA"))
        WakeTrace.clear()
        assertEquals("", WakeTrace.finalsSummary())
    }
}
