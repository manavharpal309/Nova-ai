package com.nova.live

object LatencyCore {
    const val BYTES_PER_SEC = 48000 // 24kHz mono 16-bit out
    const val START_PREBUFFER_BYTES = 11520 // 240ms
    const val STEP_BYTES = 4800 // 100ms
    const val MAX_PREBUFFER_BYTES = 28800 // 600ms
    const val MAX_WAIT_MS = 550L
    const val LATE_CHUNK_MS = 700L
    const val CLEAN_TURNS_TO_SHRINK = 2

    data class State(val bytes: Int = START_PREBUFFER_BYTES, val cleanTurns: Int = 0)

    fun cushionMs(bytes: Int): Int = (bytes.coerceAtLeast(0) * 1000 / BYTES_PER_SEC)

    fun onLateChunk(state: State): State =
        state.copy(
            bytes = minOf(MAX_PREBUFFER_BYTES, state.bytes.coerceAtLeast(START_PREBUFFER_BYTES) + STEP_BYTES),
            cleanTurns = 0
        )

    fun onTurnEnd(state: State): State {
        if (state.bytes <= START_PREBUFFER_BYTES) return State(START_PREBUFFER_BYTES, 0)
        val clean = state.cleanTurns + 1
        return if (clean >= CLEAN_TURNS_TO_SHRINK) {
            State(maxOf(START_PREBUFFER_BYTES, state.bytes - STEP_BYTES), 0)
        } else {
            state.copy(cleanTurns = clean)
        }
    }
}
