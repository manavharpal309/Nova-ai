package com.nova.live

import java.util.Locale

object HeavyTaskCore {
    private val EXPLICIT = listOf(
        Regex("""\b(?:heavy|bhaari|bhari|haavi|havy)\s+(?:task|kaam|work|job|project)\b"""),
        Regex("""\b(?:ultron|overdrive)\b"""),
        Regex("""\b(?:long|lamba|lambi|bada|badi|complex|complicated|mushkil)\s+(?:running\s+)?(?:task|kaam|work|job|project)\b"""),
        Regex("""\b(?:multi[- ]?(?:day|step|app)|end[- ]to[- ]end|overnight|from\s+scratch)\b"""),
        Regex("""\b(?:complete|full|entire|whole|poora|poori)\s+(?:project|app|application|codebase|system)\b"""),
        Regex("""\b(?:deep\s+research|in[- ]depth\s+(?:research|analysis|report)|detailed\s+(?:report|research)|research\s+report|comprehensive\s+(?:report|analysis|research)|case\s+study)\b"""),
        Regex("""\b(?:build|create|develop|implement|code|program)\b\s+(?:a|an|the|new|full|complete|whole)?\s*(?:app|application|project|website|web\s*app|game|script|program|automation|tool|system)\b"""),
        Regex("""\b(?:app|application|project|website|web\s*app|game|script|automation|tool|system)\b\s+(?:banao|bana\s+do|banaao|build\s+karo|develop\s+karo|code\s+karo|implement\s+karo)\b"""),
        Regex("""\b(?:coding|programming|refactor|debug|termux\s+project|apk\s+build|system\s+automation|automation\s+workflow)\b""")
    )

    private val SEQUENCE_MARKERS = listOf(
        " then ", " and then", " after that", " uske baad", " phir ", " ke baad ",
        ";", "\n", " step by step", " step-by-step"
    )

    fun isHeavy(goal: String, maxSteps: Int = 0): Boolean {
        if (maxSteps > 50) return true
        val raw = goal.trim()
        if (raw.isEmpty()) return false
        val lower = raw.lowercase(Locale.ROOT)
        val spaced = " " + lower.replace(Regex("\\s+"), " ") + " "
        if (EXPLICIT.any { it.containsMatchIn(spaced) }) return true
        val markers = SEQUENCE_MARKERS.count { spaced.contains(it) }
        val words = lower.split(Regex("\\s+")).size
        if (markers >= 2 && words >= 24) return true
        return words >= 55 && markers >= 1
    }
}
