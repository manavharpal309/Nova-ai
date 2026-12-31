package com.nova.live

import org.json.JSONObject
import java.util.Locale

/**
 * Pure-logic bus for Ultron orb task animations. Tool calls publish a short-lived
 * animation state; the orb WebView polls [bridgeValue] every frame.
 */
object UltronTaskAnimator {
    const val CORE = "core"
    const val SCAN = "scan"
    const val EXECUTE = "execute"
    const val SEARCH = "search"
    const val MEMORY = "memory"
    const val NETWORK = "network"
    const val DEVICE = "device"
    const val VOICE = "voice"
    const val SECURITY = "security"
    const val SWARM = "swarm"
    const val EVOLVE = "evolve"

    data class Spec(val category: String, val label: String, val ms: Long)

    data class Task(
        val category: String,
        val label: String,
        val startedAt: Long,
        val ms: Long,
        val source: String? = null
    )

    val specs: List<Spec> = listOf(
        Spec(CORE, "CORE SYNC", 1100L),
        Spec(SCAN, "SCANNING", 1600L),
        Spec(EXECUTE, "EXECUTING", 1200L),
        Spec(SEARCH, "SEARCHING", 1500L),
        Spec(MEMORY, "MEMORY ACCESS", 1400L),
        Spec(NETWORK, "NETWORK UPLINK", 1500L),
        Spec(DEVICE, "DEVICE CONTROL", 1200L),
        Spec(VOICE, "VOICE MATRIX", 1000L),
        Spec(SECURITY, "SENTRY PROTOCOL", 1600L),
        Spec(SWARM, "SWARM TELEMETRY", 1800L),
        Spec(EVOLVE, "PROJECT PROMETHEUS", 1900L)
    )

    private val byId: Map<String, Spec> = specs.associateBy { it.category }
    val categories: List<String> get() = specs.map { it.category }

    private val SCAN_TOOLS = setOf(
        "screen_vision", "translate_screen", "screenshot", "screenshot_ai",
        "screen_text", "camera_vision", "scan_qr", "qr_code", "doc_scan",
        "screen_recorder", "take_photo", "list_apps"
    )

    private val SEARCH_TOOLS = setOf(
        "web_search", "web_fetch", "deep_research", "get_news", "summarize_link",
        "doc_chat", "price_tracker", "page_monitor", "rss_digest", "github",
        "travel", "translate_text"
    )

    private val MEMORY_TOOLS = setOf(
        "memory", "memory_sync", "save_note", "list_notes", "delete_note",
        "visual_memory", "study", "birthdays", "relationship", "relationship_agent",
        "expenses", "expense_agent", "bill_agent", "health_agent", "health_data",
        "habits", "medication", "clipboard_ai", "portfolio"
    )

    private val NETWORK_TOOLS = setOf(
        "get_weather", "location", "pc_control", "smart_home", "media_cast",
        "email", "email_agent", "telegram_discord", "live_rates"
    )

    private val DEVICE_TOOLS = setOf(
        "device_action", "device_info", "device_health", "set_brightness",
        "volume_exact", "set_reminder", "set_alarm", "set_timer", "alarms_manage",
        "reminders_manage", "play_media", "navigate", "read_notifications",
        "reply_notification", "call_log", "contacts", "add_contact", "list_files",
        "read_file", "file_manager", "read_sms", "smart_reply", "share_inbox",
        "share_text", "auto_reply", "clipboard", "media_gallery",
        "pdf_image_toolkit", "calendar", "macro_recorder", "focus_automation",
        "screen_time", "floating_bubble"
    )

    private val VOICE_TOOLS = setOf(
        "voice_guardian", "call_screening", "voice_note_transcribe", "call_contact"
    )

    private val SECURITY_TOOLS = setOf(
        "permission_audit", "phishing_scan", "secure_vault", "security_recon"
    )

    private val SWARM_TOOLS = setOf(
        "swarm", "council", "agent_task", "agent_control", "trigger_agent",
        "schedule_agent"
    )

    private val EVOLVE_TOOLS = setOf(
        "build_apk", "termux_check", "termux_job", "termux_run", "opencode",
        "plugin_store", "generate_image"
    )

    private val CORE_TOOLS = setOf(
        "wait", "mood", "persona", "convert_units", "routine", "daily_briefing",
        "morning_briefing", "night_review", "weekly_review",
        "notification_triage", "notification_intelligence"
    )

    @Volatile
    var current: Task? = null
        private set

    fun spec(category: String): Spec =
        byId[category.trim().lowercase(Locale.ROOT)] ?: byId.getValue(CORE)

    fun categoryForTool(name: String, action: String? = null): String {
        val n = name.trim().lowercase(Locale.ROOT)
        if (n == "pilot") {
            return when (action.orEmpty().trim().lowercase(Locale.ROOT)) {
                "", "status", "state", "read", "screen_text", "read_screen" -> SCAN
                "start", "on", "begin", "stop", "off", "cancel" -> CORE
                else -> EXECUTE
            }
        }
        if (n.startsWith("custom_") || n.startsWith("mcp_")) return EVOLVE
        return when (n) {
            in SCAN_TOOLS -> SCAN
            in SEARCH_TOOLS -> SEARCH
            in MEMORY_TOOLS -> MEMORY
            in NETWORK_TOOLS -> NETWORK
            in DEVICE_TOOLS -> DEVICE
            in VOICE_TOOLS -> VOICE
            in SECURITY_TOOLS -> SECURITY
            in SWARM_TOOLS -> SWARM
            in EVOLVE_TOOLS -> EVOLVE
            in CORE_TOOLS -> CORE
            else -> EXECUTE
        }
    }

    fun trigger(
        category: String,
        label: String? = null,
        ms: Long? = null,
        source: String? = null,
        now: Long = System.currentTimeMillis()
    ): Task {
        val s = spec(category)
        val clean = (label ?: s.label)
            .replace('|', ' ')
            .replace('\n', ' ')
            .replace('\r', ' ')
            .trim()
            .uppercase(Locale.ROOT)
            .take(40)
            .ifEmpty { s.label }
        val task = Task(
            category = s.category,
            label = clean,
            startedAt = now,
            ms = (ms ?: s.ms).coerceIn(300L, 6000L),
            source = source
        )
        current = task
        return task
    }

    fun triggerTool(name: String, args: JSONObject? = null) {
        val action = args?.optString("action").orEmpty()
        val category = categoryForTool(name, action)
        trigger(category, source = name)
    }

    fun active(now: Long = System.currentTimeMillis()): Task? {
        val c = current ?: return null
        val age = now - c.startedAt
        if (age < 0 || age >= c.ms) return null
        return c
    }

    fun bridgeValue(now: Long = System.currentTimeMillis()): String {
        val t = active(now) ?: return ""
        val remain = (t.ms - (now - t.startedAt)).coerceAtLeast(0L)
        return t.category + "|" + t.label + "|" + remain
    }

    fun clear() {
        current = null
    }
}
