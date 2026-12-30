package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

object SubAgent {

    private val TOOL_NAMES = setOf(
        "web_search", "web_fetch", "get_weather", "get_news", "live_rates",
        "translate_text", "convert_units", "list_notes", "list_apps", "device_info"
    )

    private const val SYSTEM =
        "You are a specialist research sub-agent working for Nova. " +
            "Use the provided read-only information tools when real-world, current, local or personal data would make your answer more accurate " +
            "(web_search, web_fetch, get_weather, get_news, live_rates, translate_text, convert_units, list_notes, list_apps, device_info). " +
            "Never fabricate tool results. If tools are not needed, answer directly. Keep tool use brief and focused (at most a few calls). " +
            "Reply in the user's language (Hindi, Hinglish or English)."

    private fun declarations(): JSONArray {
        val all = NovaTools.declarations()
        val out = JSONArray()
        for (i in 0 until all.length()) {
            val decl = all.optJSONObject(i) ?: continue
            if (decl.optString("name") in TOOL_NAMES) out.put(decl)
        }
        return out
    }

    fun solve(context: Context, apiKey: String, prompt: String, maxSteps: Int = 3): String? {
        val appCtx = context.applicationContext
        val decls = declarations()
        val contents = JSONArray().put(
            JSONObject().put("role", "user").put(
                "parts",
                JSONArray().put(JSONObject().put("text", prompt))
            )
        )
        val steps = maxSteps.coerceIn(1, 5)
        var lastText = ""
        for (i in 0..steps) {
            val useTools = i < steps
            val out = LlmRouter.generate(
                appCtx,
                contents,
                SYSTEM,
                if (useTools) decls else JSONArray(),
                temperature = 0.5,
                maxTokens = 2048,
                primaryKey = apiKey,
                task = LlmRouteCore.TASK_AGENT
            )
            if (out.content == null) return lastText.trim().ifEmpty { null }
            contents.put(out.content)
            val parts = out.content.optJSONArray("parts")
            val tb = StringBuilder()
            val calls = mutableListOf<Pair<String, JSONObject>>()
            if (parts != null) {
                for (j in 0 until parts.length()) {
                    val part = parts.optJSONObject(j) ?: continue
                    val piece = part.optString("text", "")
                    if (piece.isNotEmpty()) tb.append(piece)
                    val fc = part.optJSONObject("functionCall") ?: continue
                    val nm = fc.optString("name", "")
                    if (nm.isEmpty()) continue
                    calls.add(nm to (fc.optJSONObject("args") ?: JSONObject()))
                }
            }
            if (calls.isEmpty()) {
                lastText = tb.toString().trim()
                break
            }
            val resp = JSONArray()
            for ((name, args) in calls) {
                val res = if (name in TOOL_NAMES) {
                    executeSync(appCtx, name, args)
                } else {
                    JSONObject().put("ok", false).put("error", "Tool '$name' is not allowed for sub-agents.")
                }
                resp.put(
                    JSONObject().put(
                        "functionResponse",
                        JSONObject().put("name", name).put("response", res)
                    )
                )
            }
            contents.put(JSONObject().put("role", "user").put("parts", resp))
        }
        return lastText.trim().ifEmpty { null }
    }

    private fun executeSync(ctx: Context, name: String, args: JSONObject): JSONObject {
        return try {
            if (ToolRunner.isAsync(name)) {
                val latch = CountDownLatch(1)
                val ref = AtomicReference(
                    JSONObject().put("ok", false).put("error", "Tool timed out: $name")
                )
                ToolRunner.executeAsync(ctx, name, args) { result ->
                    ref.set(result)
                    latch.countDown()
                }
                try {
                    latch.await(45, TimeUnit.SECONDS)
                } catch (_: InterruptedException) {
                }
                ref.get()
            } else {
                ToolRunner.execute(ctx, name, args)
            }
        } catch (t: Throwable) {
            JSONObject().put("ok", false).put("error", "${t.javaClass.simpleName}: ${t.message ?: "failed"}")
        }
    }
}
