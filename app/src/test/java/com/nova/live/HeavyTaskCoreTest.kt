package com.nova.live

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeavyTaskCoreTest {

    @Test
    fun simpleGoalIsNotHeavy() {
        assertFalse(HeavyTaskCore.isHeavy("remind me to drink water in 10 minutes"))
        assertFalse(HeavyTaskCore.isHeavy("aaj ka mausam batao"))
        assertFalse(HeavyTaskCore.isHeavy(""))
    }

    @Test
    fun explicitHeavyGoalsAreDetected() {
        assertTrue(HeavyTaskCore.isHeavy("ek app banao"))
        assertTrue(HeavyTaskCore.isHeavy("heavy task: build a complete website"))
        assertTrue(HeavyTaskCore.isHeavy("ultron mode chalu karo"))
        assertTrue(HeavyTaskCore.isHeavy("deep research karo on EV market"))
        assertTrue(HeavyTaskCore.isHeavy("system automation workflow banao"))
    }

    @Test
    fun longMultiStepSequenceIsHeavy() {
        val goal = "pehle notes app kholo then naya note banao then title likho " +
            "then body me aaj ka plan likho then save karo uske baad share karo " +
            "phir reminder set karo ke kal subah yaad dilana"
        assertTrue(HeavyTaskCore.isHeavy(goal))
    }

    @Test
    fun largeStepBudgetForcesHeavy() {
        assertTrue(HeavyTaskCore.isHeavy("simple kaam", maxSteps = 80))
        assertFalse(HeavyTaskCore.isHeavy("simple kaam", maxSteps = 50))
    }

    @Test
    fun veryLongGoalWithOneSequenceMarkerIsHeavy() {
        val filler = (1..60).joinToString(" ") { "word$it" }
        assertTrue(HeavyTaskCore.isHeavy("$filler then finish"))
        assertFalse(HeavyTaskCore.isHeavy(filler))
    }
}
