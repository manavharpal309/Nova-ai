package com.nova.live

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object CouncilTool {

    private data class Approach(val name: String, val brief: String)

    private val APPROACHES = listOf(
        Approach(
            "Strategist",
            "You solve it by first working out the smartest high-level strategy and plan, then delivering a complete answer built on that strategy."
        ),
        Approach(
            "Expert",
            "You answer as a deep domain expert with precise facts, strong reasoning and concrete detail."
        ),
        Approach(
            "Innovator",
            "You think creatively and bring fresh, original, outside-the-box ideas and solutions."
        ),
        Approach(
            "Pragmatist",
            "You focus on practical, realistic, actionable steps that work in the real world with limited time and resources."
        ),
        Approach(
            "Analyst",
            "You analyse the task logically, weigh pros/cons and trade-offs, and justify every recommendation with clear evidence."
        )
    )

    private data class Candidate(val label: String, val approach: Approach, val text: String)

    private data class Vote(val ranking: List<String>, val reason: String)

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun runParallel(count: Int, timeoutSec: Long, task: (Int) -> String?): Array<String?> {
        val results = arrayOfNulls<String>(count)
        if (count <= 0) return results
        val pool = Executors.newFixedThreadPool(count)
        val latch = CountDownLatch(count)
        for (i in 0 until count) {
            pool.execute {
                try {
                    results[i] = task(i)?.trim()?.takeIf { it.isNotEmpty() }
                } catch (_: Throwable) {
                    results[i] = null
                } finally {
                    latch.countDown()
                }
            }
        }
        try {
            latch.await(timeoutSec, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
        }
        pool.shutdownNow()
        return results
    }

    private fun clip(text: String, max: Int): String =
        if (text.length <= max) text else text.take(max).trimEnd() + "..."

    private fun proposalPrompt(approach: Approach, task: String, focus: String): String = buildString {
        append("You are the ").append(approach.name).append(" on an elite multi-agent council.\n\n")
        append("TASK: ").append(task).append("\n\n")
        if (focus.isNotEmpty()) {
            append("EXTRA CONTEXT / CONSTRAINTS: ").append(focus).append("\n\n")
        }
        append("Your approach: ").append(approach.brief).append('\n')
        append("Give your own complete, self-contained, high-quality answer to the task from your angle. ")
        append("Be accurate, specific and genuinely useful; don't hold back or just outline. ")
        append("Reply in the user's language (Hindi, Hinglish or English).")
    }

    private fun judgePrompt(task: String, focus: String, candidates: List<Candidate>): String = buildString {
        append("You are an independent, impartial judge on an elite answer council.\n\n")
        append("TASK: ").append(task).append("\n\n")
        if (focus.isNotEmpty()) {
            append("EXTRA CONTEXT / CONSTRAINTS: ").append(focus).append("\n\n")
        }
        append("Several anonymous candidates answered the task:\n\n")
        for (c in candidates) {
            append("--- CANDIDATE ").append(c.label).append(" ---\n")
            append(clip(c.text, 3500)).append("\n\n")
        }
        append("Review all candidates honestly. Judge them on correctness, completeness, usefulness to the user, clarity and originality.\n")
        append("Rank them from best to worst and pick the single best one.\n")
        append("Reply ONLY with valid JSON, no markdown and no extra text, in exactly this format:\n")
        append("{\"ranking\":[\"B\",\"A\",\"C\"],\"best\":\"B\",\"reason\":\"one short sentence\"}")
    }

    private fun chairPrompt(
        task: String,
        focus: String,
        candidates: List<Candidate>,
        winner: Candidate,
        voteSummary: String
    ): String = buildString {
        append("You are the chair of an elite agent council. The user's task:\n\"")
        append(task).append("\"\n\n")
        if (focus.isNotEmpty()) {
            append("EXTRA CONTEXT / CONSTRAINTS: ").append(focus).append("\n\n")
        }
        append("Independent judges reviewed the anonymous candidates. Result: ").append(voteSummary).append("\n\n")
        append("Candidates:\n\n")
        for (c in candidates) {
            append("--- CANDIDATE ").append(c.label).append(" (").append(c.approach.name).append(")")
                .append(if (c.label == winner.label) " [WINNER]" else "").append(" ---\n")
            append(clip(c.text, 3000)).append("\n\n")
        }
        append("Write the final best answer for the user. Use the winning candidate as your core, keep its strong parts, ")
        append("and if other candidates clearly add something valuable, blend that in without making the answer longer or weaker. ")
        append("Make it accurate, complete, well-structured and natural. ")
        append("Do not mention candidates, judges, voting or the council inside the answer itself. ")
        append("Reply in the user's language (Hindi, Hinglish or English).")
    }

    private fun extractJson(raw: String): String? {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return raw.substring(start, end + 1)
    }

    private fun parseVote(raw: String, valid: Set<String>): Vote? {
        val jsonText = extractJson(raw) ?: return null
        return try {
            val obj = JSONObject(jsonText)
            val ranking = mutableListOf<String>()
            val arr = obj.optJSONArray("ranking")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val label = arr.optString(i).trim().uppercase()
                    if (label in valid && label !in ranking) ranking.add(label)
                }
            }
            val best = obj.optString("best").trim().uppercase().takeIf { it in valid }
            if (best != null && best !in ranking) ranking.add(0, best)
            if (ranking.isEmpty()) return null
            Vote(ranking, obj.optString("reason").trim())
        } catch (_: Throwable) {
            null
        }
    }

    fun run(context: Context, apiKey: String, taskRaw: String, agentCountRaw: Int, focusRaw: String): JSONObject {
        val task = taskRaw.trim()
        if (task.isEmpty()) return fail("task is required")
        val appCtx = context.applicationContext
        if (!LlmRouter.hasAnyProvider(appCtx)) return fail("Koi LLM API key set nahi hai. Nova Settings me Gemini, DeepSeek ya OpenRouter key daalo.")
        val focus = focusRaw.trim()
        val count = if (agentCountRaw <= 0) 3 else agentCountRaw.coerceIn(2, APPROACHES.size)
        val approaches = APPROACHES.take(count)

        val proposals = runParallel(count, 80L) { i ->
            val promptText = proposalPrompt(approaches[i], task, focus)
            SubAgent.solve(appCtx, apiKey, promptText)
                ?: ScreenVision.callGemini(apiKey, promptText, null)
        }
        val alive = approaches.mapIndexedNotNull { i, approach ->
            proposals[i]?.let { text -> approach to text }
        }
        if (alive.isEmpty()) return fail("All council agents failed to answer")

        val candidates = alive.shuffled().mapIndexed { i, (approach, text) ->
            Candidate(('A' + i).toString(), approach, text)
        }
        val validLabels = candidates.map { it.label }.toSet()

        val judgeCount = maxOf(3, candidates.size).coerceAtMost(5)
        val rawVotes = runParallel(judgeCount, 60L) { _ ->
            ScreenVision.callGemini(apiKey, judgePrompt(task, focus, candidates), null)
        }
        val votes = rawVotes.mapNotNull { raw ->
            raw?.let { parseVote(it, validLabels) }
        }

        val n = candidates.size
        val points = mutableMapOf<String, Int>()
        val firsts = mutableMapOf<String, Int>()
        for (vote in votes) {
            for ((idx, label) in vote.ranking.withIndex()) {
                points[label] = (points[label] ?: 0) + (n - idx)
                if (idx == 0) firsts[label] = (firsts[label] ?: 0) + 1
            }
        }

        val winner = candidates.maxWithOrNull(
            compareBy<Candidate> { points[it.label] ?: 0 }
                .thenBy { firsts[it.label] ?: 0 }
        ) ?: candidates.first()

        val voteSummary = if (votes.isEmpty()) {
            "Judges could not produce a valid vote; the final answer synthesizes all candidates."
        } else {
            val scores = candidates
                .sortedWith(
                    compareByDescending<Candidate> { points[it.label] ?: 0 }
                        .thenByDescending { firsts[it.label] ?: 0 }
                )
                .joinToString(", ") {
                    "${it.label} (${it.approach.name})=${points[it.label] ?: 0} pts"
                }
            val firstsWon = firsts[winner.label] ?: 0
            val reason = votes.mapNotNull { it.reason.takeIf { r -> r.isNotBlank() } }.firstOrNull() ?: ""
            "Winner: ${winner.label} (${winner.approach.name}) with $firstsWon/${votes.size} first-place votes. " +
                "Scores: $scores." + if (reason.isNotEmpty()) " Judge note: $reason" else ""
        }

        val synthesized = runParallel(1, 60L) { _ ->
            ScreenVision.callGemini(apiKey, chairPrompt(task, focus, candidates, winner, voteSummary), null)
        }[0]

        val answer = synthesized?.takeIf { it.isNotEmpty() } ?: winner.text
        return ok(answer + "\n\n---\nCouncil vote: " + voteSummary)
    }
}
