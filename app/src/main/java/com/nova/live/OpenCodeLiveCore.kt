package com.nova.live

import org.json.JSONObject
import java.util.Locale

object OpenCodeLiveCore {

    data class Event(val kind: String, val text: String)

    data class Snapshot(
        val exists: Boolean = false,
        val steps: Int = 0,
        val tools: Int = 0,
        val errors: Int = 0,
        val tokens: Long = 0L,
        val costUsd: Double = 0.0,
        val sessionId: String = "",
        val status: String = "",
        val file: String = "",
        val lastError: String = "",
        val answer: String = "",
        val stderr: String = "",
        val events: List<Event> = emptyList()
    )

    fun parseSnapshot(raw: String?): Snapshot? {
        if (raw.isNullOrBlank()) return null
        val text = raw.trim()
        val obj = parseObject(text) ?: return null
        val arr = obj.optJSONArray("events")
        val events = ArrayList<Event>()
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val e = arr.optJSONObject(i) ?: continue
                val t = e.optString("t").trim()
                if (t.isEmpty()) continue
                val k = e.optString("k").trim().lowercase(Locale.ROOT).ifEmpty { "info" }
                events.add(Event(k, t))
            }
        }
        return Snapshot(
            exists = obj.optBoolean("exists", true),
            steps = obj.optInt("steps", 0).coerceAtLeast(0),
            tools = obj.optInt("tools", 0).coerceAtLeast(0),
            errors = obj.optInt("errors", 0).coerceAtLeast(0),
            tokens = obj.optLong("tokens", 0L).coerceAtLeast(0L),
            costUsd = obj.optDouble("cost", 0.0).let { if (it.isNaN() || it.isInfinite()) 0.0 else it },
            sessionId = obj.optString("session").trim(),
            status = obj.optString("status").trim(),
            file = obj.optString("file").trim(),
            lastError = obj.optString("last_error").trim(),
            answer = obj.optString("answer").trim(),
            stderr = obj.optString("stderr").trim(),
            events = events
        )
    }

    private fun parseObject(text: String): JSONObject? {
        try {
            return JSONObject(text)
        } catch (_: Throwable) {
        }
        val candidate = text.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.startsWith("{") && it.endsWith("}") }
            ?: return null
        return try {
            JSONObject(candidate)
        } catch (_: Throwable) {
            null
        }
    }

    fun elapsedText(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return when {
            h > 0 -> String.format(Locale.US, "%dh %02dm", h, m)
            m > 0 -> String.format(Locale.US, "%dm %02ds", m, s)
            else -> "${s}s"
        }
    }

    fun compactTokens(tokens: Long): String {
        val t = tokens.coerceAtLeast(0L)
        return when {
            t >= 1_000_000L -> String.format(Locale.US, "%.1fM", t / 1_000_000.0)
            t >= 1_000L -> String.format(Locale.US, "%.1fk", t / 1_000.0)
            else -> t.toString()
        }
    }

    fun metaText(steps: Int, tools: Int, errors: Int, tokens: Long, costUsd: Double): String {
        val parts = ArrayList<String>()
        if (steps > 0) parts.add("Step $steps")
        if (tools > 0) parts.add("$tools tools")
        if (errors > 0) parts.add(if (errors == 1) "1 error" else "$errors errors")
        if (tokens > 0L) parts.add(compactTokens(tokens) + " tokens")
        if (costUsd > 0.00005) parts.add(String.format(Locale.US, "$%.4f", costUsd).trimEnd('0').trimEnd('.'))
        return parts.joinToString(" · ")
    }

    fun badgeLabel(active: Boolean, ok: Boolean?, stopped: Boolean): String = when {
        active -> "LIVE"
        stopped -> "STOPPED"
        ok == true -> "DONE"
        ok == false -> "FAILED"
        else -> "IDLE"
    }

    fun statusTone(status: String): String {
        val s = status.lowercase(Locale.ROOT)
        return when {
            s.contains("error") || s.contains("fail") || s.contains("galti") -> "error"
            s.contains("ho gaya") || s.contains("✓") || s.contains("complete") -> "done"
            s.contains("stop") || s.contains("ruka") -> "warn"
            else -> "live"
        }
    }

    fun answerFromResult(result: String): String {
        val trimmed = result.trim()
        if (trimmed.isEmpty()) return ""
        if (!trimmed.startsWith("OpenCode task complete")) return trimmed
        val cut = trimmed.indexOf("\n\n")
        return if (cut > 0) trimmed.substring(cut + 2).trim() else trimmed
    }

    fun cleanLine(text: String, max: Int): String {
        val flat = text.replace(Regex("\\s+"), " ").trim()
        if (flat.length <= max) return flat
        return flat.take(max - 1) + "…"
    }

    fun fallbackModels(requested: String, freeModels: List<String>): List<String> {
        val out = ArrayList<String>()
        val req = requested.trim()
        if (req.isNotEmpty()) out.add(req)
        for (m in freeModels) {
            val clean = m.trim()
            if (clean.isNotEmpty() && !out.contains(clean)) out.add(clean)
        }
        return out
    }
}
