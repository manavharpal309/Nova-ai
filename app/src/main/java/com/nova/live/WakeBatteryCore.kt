package com.nova.live

import kotlin.math.sqrt

object WakeBatteryCore {
    const val THRESHOLD = 0.007f
    const val HOLD_MS = 1100L

    data class State(val openUntil: Long = 0L, val resetSent: Boolean = true)

    data class Decision(val feed: Boolean, val reset: Boolean, val state: State)

    fun decide(level: Float, nowMs: Long, state: State): Decision {
        val clean = if (level.isNaN() || level < 0f) 0f else level.coerceAtMost(1f)
        if (clean >= THRESHOLD) {
            return Decision(true, false, State(nowMs + HOLD_MS, false))
        }
        if (nowMs <= state.openUntil) {
            return Decision(true, false, state)
        }
        val reset = !state.resetSent
        return Decision(false, reset, State(0L, true))
    }

    fun rms(bytes: ByteArray, length: Int): Float {
        val n = length.coerceIn(0, bytes.size)
        if (n < 2) return 0f
        var sum = 0.0
        var count = 0
        var i = 0
        while (i + 1 < n) {
            val s = ((bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8)).toShort().toInt()
            sum += s.toDouble() * s
            count++
            i += 2
        }
        if (count == 0) return 0f
        return (sqrt(sum / count) / 32768.0).toFloat().coerceIn(0f, 1f)
    }
}
