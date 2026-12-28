package com.nova.live

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object SwarmTool {

    private data class Role(val name: String, val brief: String)

    private val ROLES = listOf(
        Role(
            "Researcher",
            "Gather the most relevant facts, data, context and domain knowledge needed for this task. " +
                "Be accurate, mention important details and clearly separate facts from assumptions."
        ),
        Role(
            "Builder",
            "Directly produce the concrete solution or deliverable for the task in full detail " +
                "(for example the actual plan, draft, code, steps or answer the user needs)."
        ),
        Role(
            "Critic",
            "Look at the task from a skeptical angle: find risks, mistakes, missing information, edge cases, " +
                "weak assumptions and better alternatives. Point out what could go wrong."
        ),
        Role(
            "Planner",
            "Create a clear, practical, step-by-step plan or strategy to complete the task successfully, " +
                "with priorities and the best order of execution."
        ),
        Role(
            "Verifier",
            "Independently check correctness, quality and completeness. State what the final answer must get right " +
                "and correct or improve anything that looks wrong."
        )
    )

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun run(context: Context, apiKey: String, taskRaw: String, agentCountRaw: Int, focusRaw: String): JSONObject {
        val task = taskRaw.trim()
        if (task.isEmpty()) return fail("task is required")
        val appCtx = context.applicationContext
        if (!LlmRouter.hasAnyProvider(appCtx)) return fail("Koi LLM API key set nahi hai. Nova Settings me Gemini, DeepSeek ya OpenRouter key daalo.")
        val focus = focusRaw.trim()
        val count = if (agentCountRaw <= 0) 3 else agentCountRaw.coerceIn(2, ROLES.size)
        val roles = ROLES.take(count)
        val results = arrayOfNulls<String>(count)
        val pool = Executors.newFixedThreadPool(count)
        val latch = CountDownLatch(count)
        for ((i, role) in roles.withIndex()) {
            pool.execute {
                try {
                    val prompt = buildString {
                        append("You are the ").append(role.name)
                            .append(" agent in a multi-agent swarm working on this task:\n\"")
                            .append(task).append("\"\n")
                        if (focus.isNotEmpty()) {
                            append("\nExtra context from the user: ").append(focus).append('\n')
                        }
                        append("\nYour role: ").append(role.brief).append('\n')
                        append("Give your best focused contribution for the whole task. Be specific and concise. ")
                        append("Reply in the user's language (Hindi, Hinglish or English).")
                    }
                    results[i] = try {
                        val promptText = prompt
                        SubAgent.solve(appCtx, apiKey, promptText)
                            ?: ScreenVision.callGemini(apiKey, promptText, null)
                    } catch (t: Throwable) {
                        "(${role.name} agent failed: ${t.message ?: t.javaClass.simpleName})"
                    }
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await(80, TimeUnit.SECONDS)
        pool.shutdownNow()
        val gathered = roles.mapIndexedNotNull { i, role ->
            val text = results[i]?.trim()
            if (text.isNullOrEmpty()) null else "${role.name}:\n$text"
        }
        if (gathered.isEmpty()) return fail("All swarm agents failed")
        val synthesisPrompt = buildString {
            append("You are the lead orchestrator of a multi-agent swarm. The user asked:\n\"")
                .append(task).append("\"\n\n")
            if (focus.isNotEmpty()) {
                append("Extra context from the user: ").append(focus).append("\n\n")
            }
            append("Different specialist agents produced these contributions:\n\n")
            append(gathered.joinToString("\n\n"))
            append("\n\nSynthesize the best complete final answer for the user. ")
            append("Resolve conflicts, remove repetition, and make it accurate, practical and concise. ")
            append("Reply in the user's language (Hindi, Hinglish or English).")
        }
        val synthesized = try {
            ScreenVision.callGemini(apiKey, synthesisPrompt, null)
        } catch (_: Throwable) {
            null
        }
        val answer = synthesized?.trim()?.takeIf { it.isNotEmpty() } ?: gathered.joinToString("\n\n")
        return ok(answer)
    }
}
