package com.nova.live

import java.util.Locale

/**
 * Pure policy for Ultron Pilot 2.0: Ask / Auto / Observe modes, per-app allowlist
 * and action classification. No Android dependencies so it is JVM-testable.
 */
object UltronPilotPolicy {
    const val MODE_ASK = "ask"
    const val MODE_AUTO = "auto"
    const val MODE_OBSERVE = "observe"

    val MODES = listOf(MODE_AUTO, MODE_ASK, MODE_OBSERVE)

    private val READ_ONLY = setOf(
        "status", "state", "read", "screen_text", "read_screen", "wait", "audit",
        "clipboard_get", "vision_read", "plan", "allow_list", "mode_get"
    )

    private val MUTATING = setOf(
        "tap", "click", "type", "type_text", "input", "swipe", "scroll",
        "long_press", "drag", "key", "launch", "deep_link", "clipboard_set",
        "vision_tap", "vision_type", "run", "scroll_find"
    )

    private val CONTROL = setOf("start", "on", "begin", "stop", "off", "cancel", "mode", "allow", "clear_audit")

    fun normalizeMode(raw: String?): String {
        val m = raw.orEmpty().trim().lowercase(Locale.ROOT)
        return when (m) {
            "ask", "confirm", "manual" -> MODE_ASK
            "observe", "read", "readonly", "read_only", "watch" -> MODE_OBSERVE
            "auto", "automatic", "full", "" -> MODE_AUTO
            else -> MODE_AUTO
        }
    }

    fun modeLabel(mode: String): String = when (normalizeMode(mode)) {
        MODE_ASK -> "Ask (har screen action confirm)"
        MODE_OBSERVE -> "Observe (sirf read/wait/audit)"
        else -> "Auto (risky actions confirm)"
    }

    fun isReadOnly(action: String?): Boolean =
        action.orEmpty().trim().lowercase(Locale.ROOT) in READ_ONLY

    fun isMutating(action: String?): Boolean =
        action.orEmpty().trim().lowercase(Locale.ROOT) in MUTATING

    fun isControl(action: String?): Boolean =
        action.orEmpty().trim().lowercase(Locale.ROOT) in CONTROL

    fun actionAllowed(mode: String?, action: String?): Boolean {
        if (normalizeMode(mode) != MODE_OBSERVE) return true
        val a = action.orEmpty().trim().lowercase(Locale.ROOT)
        return a in READ_ONLY || a in CONTROL
    }

    fun needsConfirm(mode: String?, action: String?, risky: Boolean): Boolean {
        val m = normalizeMode(mode)
        if (m == MODE_OBSERVE) return false
        if (risky) return true
        return m == MODE_ASK && isMutating(action)
    }

    fun parseAllowlist(raw: String?): List<String> {
        val out = LinkedHashSet<String>()
        for (piece in raw.orEmpty().split(',', '\n', ';')) {
            val p = piece.trim().lowercase(Locale.ROOT)
            if (p.isNotEmpty()) out.add(p)
        }
        return out.toList()
    }

    private fun packageMatches(entry: String, pkg: String): Boolean {
        if (entry == "*" || entry == "all") return true
        if (entry.endsWith("*")) return pkg.startsWith(entry.dropLast(1))
        return pkg == entry
    }

    fun packageAllowed(pkg: String?, allowRaw: String?): Boolean {
        val p = pkg.orEmpty().trim().lowercase(Locale.ROOT)
        if (p.isEmpty()) return true
        if (UltronCore.isBlockedPackage(p)) return false
        val allow = parseAllowlist(allowRaw)
        if (allow.isEmpty()) return true
        return allow.any { packageMatches(it, p) }
    }

    fun maskTyped(text: String?): String {
        val n = text?.length ?: 0
        return "typed $n chars"
    }

    fun stepSummary(action: String, args: org.json.JSONObject): String {
        val a = action.trim().lowercase(Locale.ROOT)
        return when (a) {
            "tap", "click" -> "tap " + (args.optString("text").ifBlank {
                val x = args.optDouble("x", Double.NaN)
                val y = args.optDouble("y", Double.NaN)
                if (!x.isNaN() && !y.isNaN()) "(${x.toInt()},${y.toInt()})" else "?"
            })
            "long_press" -> "long_press " + (args.optString("text").ifBlank { "?" })
            "type", "type_text", "input" -> "type (${args.optString("text").length} chars)"
            "swipe", "scroll" -> "swipe " + args.optString("direction").ifBlank { "custom" }
            "drag" -> "drag"
            "key" -> "key " + args.optString("name").ifBlank { "enter" }
            "launch" -> "launch " + (args.optString("app_name").ifBlank { args.optString("package") })
            "deep_link" -> "deep_link " + args.optString("url").take(60)
            "wait" -> "wait " + (args.optString("for").ifBlank { args.optLong("ms", 800).toString() + "ms" })
            "scroll_find" -> "scroll_find " + args.optString("text").take(40)
            "vision_tap" -> "vision_tap " + args.optString("describe").take(40)
            "vision_read" -> "vision_read " + args.optString("question").take(40)
            "clipboard_get" -> "clipboard_get"
            "clipboard_set" -> "clipboard_set (${args.optString("text").length} chars)"
            "run" -> "run plan"
            else -> a
        }.trim()
    }
}
