package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentSpeedTest {

    @Test
    fun simpleGoalsDetected() {
        assertTrue(AgentSpeed.isSimpleGoal("YouTube kholo"))
        assertTrue(AgentSpeed.isSimpleGoal("Delhi ka weather batao"))
        assertTrue(AgentSpeed.isSimpleGoal("Kal 7 baje ka reminder lagao"))
        assertTrue(AgentSpeed.isSimpleGoal("  Screenshot lo  "))
        assertFalse(AgentSpeed.isSimpleGoal(""))
        assertFalse(AgentSpeed.isSimpleGoal("   "))
    }

    @Test
    fun multiStepGoalsAreNotSimple() {
        assertFalse(AgentSpeed.isSimpleGoal("YouTube kholo aur song search karo"))
        assertFalse(AgentSpeed.isSimpleGoal("Open WhatsApp and send hello to mom"))
        assertFalse(AgentSpeed.isSimpleGoal("Settings kholo phir WiFi on karo"))
        assertFalse(AgentSpeed.isSimpleGoal("Pehle note banao uske baad share karo"))
        assertFalse(AgentSpeed.isSimpleGoal("Line one\nLine two"))
        assertFalse(AgentSpeed.isSimpleGoal("a".repeat(120)))
    }

    @Test
    fun planningSkipsForQuickModeAndSimpleGoals() {
        assertTrue(AgentSpeed.shouldSkipPlanning("YouTube kholo", quickMode = false))
        assertTrue(AgentSpeed.shouldSkipPlanning("multi step kaam karo phir aur karo", quickMode = true))
        assertFalse(AgentSpeed.shouldSkipPlanning("YouTube kholo phir video play karo", quickMode = false))
    }

    @Test
    fun verificationCanBeSkippedInQuickMode() {
        assertTrue(AgentSpeed.shouldVerify(verifyEnabled = true, quickMode = false, usedSideEffect = true))
        assertFalse(AgentSpeed.shouldVerify(verifyEnabled = true, quickMode = true, usedSideEffect = true))
        assertFalse(AgentSpeed.shouldVerify(verifyEnabled = false, quickMode = false, usedSideEffect = true))
        assertFalse(AgentSpeed.shouldVerify(verifyEnabled = true, quickMode = false, usedSideEffect = false))
    }

    @Test
    fun modelHintsPreferExistingThenQuickFastModel() {
        assertNull(AgentSpeed.stepModelHint(quickMode = false, current = null))
        assertEquals(AgentSpeed.FAST_MODEL_HINT, AgentSpeed.stepModelHint(quickMode = true, current = null))
        assertEquals("gemini-2.5-flash", AgentSpeed.stepModelHint(quickMode = true, current = "gemini-2.5-flash"))
        assertEquals("gemini-2.5-flash", AgentSpeed.verificationModelHint("gemini-2.5-flash"))
        assertEquals(AgentSpeed.FAST_MODEL_HINT, AgentSpeed.verificationModelHint(null))
    }

    @Test
    fun parallelSafeOnlyReadOnlyTools() {
        assertTrue(AgentSpeed.isParallelSafe("web_search"))
        assertTrue(AgentSpeed.isParallelSafe("get_weather"))
        assertTrue(AgentSpeed.isParallelSafe("list_notes"))
        assertTrue(AgentSpeed.isParallelSafe("calendar"))
        assertTrue(AgentSpeed.isParallelSafe("github"))
        assertFalse(AgentSpeed.isParallelSafe("open_app"))
        assertFalse(AgentSpeed.isParallelSafe("send_sms"))
        assertFalse(AgentSpeed.isParallelSafe("tap"))
        assertFalse(AgentSpeed.isParallelSafe("wait"))
        assertFalse(AgentSpeed.isParallelSafe("screen_vision"))
        assertFalse(AgentSpeed.isParallelSafe("screenshot"))
    }
}
