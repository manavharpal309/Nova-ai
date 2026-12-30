package com.nova.live

object CallAutoReplyCore {
    const val COOLDOWN_MS = 10 * 60 * 1000L

    data class Decision(
        val reply: Boolean,
        val reason: String,
        val state: Map<String, Long> = emptyMap()
    )

    fun normalize(number: String): String {
        val d = number.filter { it.isDigit() }
        return if (d.length > 10) d.takeLast(10) else d
    }

    fun decide(
        enabled: Boolean,
        mode: String,
        dndActive: Boolean,
        knownContact: Boolean,
        smsAllowed: Boolean,
        number: String,
        nowMs: Long,
        lastAt: Map<String, Long>
    ): Decision {
        if (!enabled) return Decision(false, "disabled")
        val m = mode.trim().lowercase()
        if (m != "always" && m != "dnd") return Decision(false, "mode_off")
        if (m == "dnd" && !dndActive) return Decision(false, "not_dnd")
        if (!knownContact) return Decision(false, "unknown")
        val key = normalize(number)
        if (key.isEmpty()) return Decision(false, "invalid_number")
        if (!smsAllowed) return Decision(false, "sms_permission")
        val last = lastAt[key] ?: 0L
        if (last > 0 && nowMs - last < COOLDOWN_MS) return Decision(false, "cooldown")
        val next = LinkedHashMap(lastAt)
        next[key] = nowMs
        if (next.size > 200) {
            val cutoff = nowMs - COOLDOWN_MS
            next.entries.removeAll { it.value < cutoff }
        }
        return Decision(true, "reply", next)
    }
}
