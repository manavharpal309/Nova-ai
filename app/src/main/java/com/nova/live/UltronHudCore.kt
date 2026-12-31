package com.nova.live

import org.json.JSONObject
import java.util.Locale

object UltronHudCore {

    data class PlanLine(val title: String, val status: String, val mark: String)

    data class MissionView(
        val id: String,
        val goal: String,
        val status: String,
        val statusLabel: String,
        val steps: Int,
        val maxSteps: Int,
        val live: Boolean,
        val verified: Boolean,
        val summary: String,
        val plan: List<PlanLine>,
        val notes: List<String>,
        val updatedAt: Long,
        val progress: Float,
        val planDone: Int,
        val planTotal: Int,
        val canPause: Boolean,
        val canResume: Boolean
    )

    fun statusLabel(status: String, live: Boolean = false): String =
        when (status.trim().lowercase(Locale.ROOT)) {
            "running" -> if (live) "LIVE // RUNNING" else "RUNNING"
            "paused" -> "PAUSED"
            "done", "completed", "success" -> "DONE"
            "failed", "error" -> "FAILED"
            "cancelled", "canceled", "aborted" -> "ABORTED"
            else -> status.trim().uppercase(Locale.ROOT).ifEmpty { "UNKNOWN" }
        }

    fun planMark(status: String): String =
        when (status.trim().lowercase(Locale.ROOT)) {
            "done", "completed" -> "[x]"
            "in_progress", "running" -> "[~]"
            "failed" -> "[!]"
            "skipped" -> "[-]"
            else -> "[ ]"
        }

    fun missionView(
        mission: JSONObject,
        liveId: String?,
        liveStep: Int = 0,
        liveMaxSteps: Int = 0,
        maxPlan: Int = 6,
        maxNotes: Int = 2
    ): MissionView {
        val id = mission.optString("id").trim()
        val status = mission.optString("status", "unknown").trim().lowercase(Locale.ROOT)
        val live = status == "running" && liveId != null && id == liveId
        val maxSteps = mission.optInt("maxSteps", 0).coerceAtLeast(0)
        val savedSteps = mission.optInt("steps", 0).coerceAtLeast(0)
        val steps = if (live) maxOf(savedSteps, liveStep, 0) else savedSteps
        val planAll = mutableListOf<PlanLine>()
        val planArr = mission.optJSONArray("plan")
        if (planArr != null) {
            for (i in 0 until planArr.length()) {
                val item = planArr.optJSONObject(i) ?: continue
                val title = item.optString("title").trim()
                if (title.isEmpty()) continue
                val st = item.optString("status", "pending").trim().lowercase(Locale.ROOT)
                planAll.add(PlanLine(title, st, planMark(st)))
            }
        }
        val notesAll = mutableListOf<String>()
        val notesArr = mission.optJSONArray("notes")
        if (notesArr != null) {
            for (i in 0 until notesArr.length()) {
                val item = notesArr.optJSONObject(i) ?: continue
                val text = item.optString("text").trim()
                if (text.isNotEmpty()) notesAll.add(text)
            }
        }
        val planDone = planAll.count {
            it.status == "done" || it.status == "completed" || it.status == "skipped"
        }
        val progress = when {
            status == "done" -> 1f
            maxSteps > 0 -> (steps.toFloat() / maxSteps.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
        return MissionView(
            id = id,
            goal = mission.optString("goal").trim(),
            status = status,
            statusLabel = statusLabel(status, live),
            steps = steps,
            maxSteps = maxSteps,
            live = live,
            verified = mission.optBoolean("verified", false),
            summary = mission.optString("summary").trim(),
            plan = planAll.take(maxPlan.coerceAtLeast(0)),
            notes = notesAll.takeLast(maxNotes.coerceAtLeast(0)).reversed(),
            updatedAt = maxOf(mission.optLong("updatedAt"), mission.optLong("createdAt")),
            progress = progress,
            planDone = planDone,
            planTotal = planAll.size,
            canPause = status == "running",
            canResume = status == "paused" || status == "failed"
        )
    }

    fun views(
        missions: List<JSONObject>,
        liveId: String?,
        liveStep: Int = 0,
        liveMaxSteps: Int = 0,
        limit: Int = 5
    ): List<MissionView> =
        missions
            .sortedByDescending { maxOf(it.optLong("updatedAt"), it.optLong("createdAt")) }
            .take(limit.coerceAtLeast(1))
            .map { missionView(it, liveId, liveStep, liveMaxSteps) }
}
