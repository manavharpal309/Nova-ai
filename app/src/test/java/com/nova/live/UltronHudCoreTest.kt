package com.nova.live

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UltronHudCoreTest {

    private fun mission(
        id: String,
        status: String,
        updatedAt: Long,
        steps: Int = 0,
        maxSteps: Int = 80,
        goal: String = "Goal $id",
        plan: List<Pair<String, String>> = emptyList(),
        notes: List<String> = emptyList(),
        verified: Boolean = false,
        summary: String = ""
    ): JSONObject {
        val planArr = JSONArray()
        for ((title, st) in plan) {
            planArr.put(JSONObject().put("title", title).put("status", st))
        }
        val notesArr = JSONArray()
        for (n in notes) notesArr.put(JSONObject().put("text", n))
        return JSONObject()
            .put("id", id)
            .put("goal", goal)
            .put("status", status)
            .put("steps", steps)
            .put("maxSteps", maxSteps)
            .put("createdAt", updatedAt - 10)
            .put("updatedAt", updatedAt)
            .put("summary", summary)
            .put("plan", planArr)
            .put("notes", notesArr)
            .put("verified", verified)
    }

    @Test
    fun labelsAndMarksMatchStatuses() {
        assertEquals("LIVE // RUNNING", UltronHudCore.statusLabel("running", true))
        assertEquals("RUNNING", UltronHudCore.statusLabel("running", false))
        assertEquals("PAUSED", UltronHudCore.statusLabel("paused"))
        assertEquals("DONE", UltronHudCore.statusLabel("done"))
        assertEquals("FAILED", UltronHudCore.statusLabel("failed"))
        assertEquals("ABORTED", UltronHudCore.statusLabel("cancelled"))
        assertEquals("CUSTOM", UltronHudCore.statusLabel("custom"))
        assertEquals("[x]", UltronHudCore.planMark("done"))
        assertEquals("[~]", UltronHudCore.planMark("in_progress"))
        assertEquals("[!]", UltronHudCore.planMark("failed"))
        assertEquals("[-]", UltronHudCore.planMark("skipped"))
        assertEquals("[ ]", UltronHudCore.planMark("pending"))
    }

    @Test
    fun missionViewShowsLiveProgressPlanAndLatestNotes() {
        val m = mission(
            "M1", "running", 2000L, steps = 3, maxSteps = 20,
            plan = listOf(
                "Open app" to "done",
                "Search" to "in_progress",
                "Verify" to "pending"
            ),
            notes = listOf("n1", "n2", "n3"),
            verified = true,
            summary = "working"
        )
        val v = UltronHudCore.missionView(m, "M1", liveStep = 7, liveMaxSteps = 20)
        assertEquals("M1", v.id)
        assertTrue(v.live)
        assertEquals("LIVE // RUNNING", v.statusLabel)
        assertEquals(7, v.steps)
        assertEquals(20, v.maxSteps)
        assertEquals(0.35f, v.progress, 0.0001f)
        assertEquals(1, v.planDone)
        assertEquals(3, v.planTotal)
        assertEquals("[x]", v.plan[0].mark)
        assertEquals("[~]", v.plan[1].mark)
        assertEquals("[ ]", v.plan[2].mark)
        assertEquals(listOf("n3", "n2"), v.notes)
        assertTrue(v.verified)
        assertTrue(v.canPause)
        assertFalse(v.canResume)
        assertEquals(2000L, v.updatedAt)
    }

    @Test
    fun pausedFailedAndDoneMissionsGetExpectedFlags() {
        val paused = UltronHudCore.missionView(
            mission("M2", "paused", 100L, steps = 4, maxSteps = 10),
            null
        )
        assertEquals("PAUSED", paused.statusLabel)
        assertFalse(paused.live)
        assertFalse(paused.canPause)
        assertTrue(paused.canResume)
        assertEquals(0.4f, paused.progress, 0.0001f)

        val failed = UltronHudCore.missionView(mission("M3", "failed", 100L), null)
        assertEquals("FAILED", failed.statusLabel)
        assertTrue(failed.canResume)

        val done = UltronHudCore.missionView(
            mission("M4", "done", 100L, steps = 2, maxSteps = 10),
            null
        )
        assertEquals("DONE", done.statusLabel)
        assertEquals(1f, done.progress, 0.0001f)
        assertFalse(done.canPause)
        assertFalse(done.canResume)

        val cancelled = UltronHudCore.missionView(mission("M5", "cancelled", 100L), null)
        assertEquals("ABORTED", cancelled.statusLabel)
        assertFalse(cancelled.canPause)
        assertFalse(cancelled.canResume)
    }

    @Test
    fun viewsSortByRecentAndRespectLimits() {
        val old = mission("old", "done", 100L)
        val fresh = mission("new", "paused", 300L)
        val mid = mission("mid", "done", 200L)
        val views = UltronHudCore.views(listOf(old, fresh, mid), null, limit = 2)
        assertEquals(listOf("new", "mid"), views.map { it.id })

        val manyPlan = mission(
            "P", "running", 500L,
            plan = (1..8).map { "Step $it" to "pending" }
        )
        val v = UltronHudCore.missionView(manyPlan, "P")
        assertEquals(6, v.plan.size)
        assertEquals(8, v.planTotal)
    }
}
