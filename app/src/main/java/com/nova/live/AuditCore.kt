package com.nova.live

import java.util.Locale

object AuditCore {
    const val MAX_STARTUP_SAMPLES = 10
    private const val MAX_STARTUP_MS = 600_000L
    private const val REDACTED = "[REDACTED]"

    private val AUTH_HEADER = Regex(
        "(?i)\\b(authorization\\s*[:=]\\s*)(?:bearer\\s+)?([^\\s,;\"'&]+)"
    )
    private val BEARER = Regex("(?i)\\bBearer\\s+[A-Za-z0-9._~+/=\\-]+")
    private val URL_USERINFO = Regex("(?i)(https?://[^/\\s:@]+:)([^@\\s/]+)(@)")
    private val QUERY_SECRET = Regex(
        "(?i)([?&](?:key|api[_-]?key|apikey|token|access[_-]?token|auth|password|passwd|secret|signature|sig)=)([^&#\\s\"']+)"
    )
    private val ASSIGN_SECRET = Regex(
        "(?i)\\b(api[_-]?key|apikey|x-goog-api-key|access[_-]?token|token|password|passwd|pwd|secret|key)(\\s*[:=]\\s*)([^\\s,;\"'&]+)"
    )
    private val GOOGLE_KEY = Regex("\\bAIza[0-9A-Za-z_\\-]{20,}")
    private val SK_KEY = Regex("\\bsk-(?:or-v1-)?[A-Za-z0-9_\\-]{16,}")
    private val GITHUB_TOKEN = Regex("\\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}")

    fun redactSecrets(text: String): String {
        if (text.isEmpty()) return text
        var out = AUTH_HEADER.replace(text) { "${it.groupValues[1]}$REDACTED" }
        out = BEARER.replace(out, "Bearer $REDACTED")
        out = URL_USERINFO.replace(out) { "${it.groupValues[1]}$REDACTED${it.groupValues[3]}" }
        out = QUERY_SECRET.replace(out) { "${it.groupValues[1]}$REDACTED" }
        out = ASSIGN_SECRET.replace(out) { "${it.groupValues[1]}${it.groupValues[2]}$REDACTED" }
        out = GOOGLE_KEY.replace(out, REDACTED)
        out = SK_KEY.replace(out, REDACTED)
        out = GITHUB_TOKEN.replace(out, REDACTED)
        return out
    }

    fun appendStartup(previousCsv: String?, ms: Long): String {
        val list = parseSamples(previousCsv)
        val next = if (ms > 0L) list + ms.coerceAtMost(MAX_STARTUP_MS) else list
        return next.takeLast(MAX_STARTUP_SAMPLES).joinToString(",")
    }

    fun parseSamples(csv: String?): List<Long> =
        csv.orEmpty()
            .split(',')
            .mapNotNull { it.trim().toLongOrNull() }
            .filter { it > 0L }
            .takeLast(MAX_STARTUP_SAMPLES)

    fun startupSummary(csv: String?, lastMs: Long = 0L): String {
        val samples = parseSamples(csv)
        if (samples.isEmpty()) {
            return if (lastMs > 0L) "last ${formatMs(lastMs)}" else "no data"
        }
        val last = if (lastMs > 0L) lastMs else samples.last()
        val avg = samples.sum() / samples.size
        return "last ${formatMs(last)} · avg ${formatMs(avg)} · max ${formatMs(samples.max())} (n=${samples.size})"
    }

    fun formatMs(ms: Long): String =
        if (ms < 1000L) "${ms}ms" else String.format(Locale.US, "%.2fs", ms / 1000.0)

    fun thermalLabel(status: Int): String = when (status) {
        0 -> "Normal"
        1 -> "Light"
        2 -> "Moderate"
        3 -> "Severe"
        4 -> "Critical"
        5 -> "Emergency"
        6 -> "Shutdown"
        else -> "Unknown"
    }

    fun batterySummary(levelPct: Int, charging: Boolean, tempC: Float?): String {
        val pct = if (levelPct >= 0) "$levelPct%" else "unknown"
        val state = if (charging) "charging" else "discharging"
        val temp = if (tempC != null) String.format(Locale.US, " · %.1f°C", tempC) else ""
        return "$pct ($state)$temp"
    }

    fun batteryVerdict(levelPct: Int, charging: Boolean, tempC: Float?): String? {
        if (tempC != null && tempC >= 45f) return "battery bahut garam — charging/heavy use pause karo"
        if (!charging && levelPct in 1..15) return "battery low"
        if (tempC != null && tempC >= 40f) return "battery garam"
        return null
    }
}
