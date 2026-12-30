package com.nova.live

object VoiceGateCore {
    const val THRESHOLD = 0.014f
    const val HOLD_MS = 550L

    data class State(val openUntil: Long = 0L)

    data class Decision(val forward: Boolean, val state: State)

    fun decide(level: Float, nowMs: Long, state: State): Decision {
        val clean = if (level.isNaN() || level < 0f) 0f else level.coerceAtMost(1f)
        if (clean >= THRESHOLD) {
            return Decision(true, State(nowMs + HOLD_MS))
        }
        val held = nowMs <= state.openUntil
        return Decision(held, if (held) state else State(0L))
    }
}
