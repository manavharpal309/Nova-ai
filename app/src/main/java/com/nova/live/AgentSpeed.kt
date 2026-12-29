package com.nova.live

object AgentSpeed {

    const val FAST_MODEL_HINT = "gemini-2.5-flash-lite"

    private val SEQUENCE_MARKERS = listOf(
        " then ", "then ", " and then", "after that", "afterwards",
        " uske baad", " phir ", " ke baad ", " aur phir", " ek ke baad",
        " and ", " aur ", " phir ", " फिर ", " इसके बाद", " और ",
        ";", "\n", "step by step", " pahle ", " pehle ", " first,", " first "
    )

    private val PARALLEL_SAFE = setOf(
        "web_search", "web_fetch", "get_weather", "get_news", "live_rates",
        "translate_text", "daily_briefing", "swarm", "council", "convert_units",
        "list_notes", "list_apps", "device_info", "screen_text", "read_notifications",
        "read_sms", "contacts", "call_log", "location", "screen_time", "media_gallery",
        "list_files", "read_file", "health_data", "memory", "mood", "calendar",
        "qr_code", "permission_audit", "phishing_scan", "security_recon", "github",
        "visual_memory", "study", "portfolio", "travel", "relationship", "media_cast",
        "plugin_store", "medication", "weekly_review", "device_health",
        "expense_agent", "bill_agent", "health_agent", "relationship_agent"
    )

    fun isSimpleGoal(goal: String): Boolean {
        val trimmed = goal.trim()
        if (trimmed.isEmpty() || trimmed.length > 100 || trimmed.contains('\n')) return false
        val lower = trimmed.lowercase()
        if (SEQUENCE_MARKERS.any { lower.contains(it) }) return false
        return lower.split(Regex("\\s+")).size <= 16
    }

    fun shouldSkipPlanning(goal: String, quickMode: Boolean): Boolean =
        quickMode || isSimpleGoal(goal)

    fun shouldVerify(verifyEnabled: Boolean, quickMode: Boolean, usedSideEffect: Boolean): Boolean =
        verifyEnabled && !quickMode && usedSideEffect

    fun stepModelHint(quickMode: Boolean, current: String?): String? {
        val hint = current?.trim().orEmpty()
        if (hint.isNotEmpty()) return hint
        return if (quickMode) FAST_MODEL_HINT else null
    }

    fun verificationModelHint(current: String?): String {
        val hint = current?.trim().orEmpty()
        return hint.ifEmpty { FAST_MODEL_HINT }
    }

    fun isParallelSafe(tool: String): Boolean = tool in PARALLEL_SAFE
}
