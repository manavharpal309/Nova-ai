package com.nova.live

import java.util.Locale
import kotlin.math.roundToInt

object LiveScreenCore {

    const val MODE_QA = "qa"
    const val MODE_GAME = "game"

    fun normalizeMode(raw: String): String {
        val m = raw.trim().lowercase(Locale.ROOT)
        return when {
            m.isEmpty() -> MODE_QA
            m.contains("game") || m.contains("commentary") || m == "live_game" -> MODE_GAME
            else -> MODE_QA
        }
    }

    fun baseIntervalMs(mode: String, fps: Int): Long {
        if (fps in 1..5) return 1000L / fps
        return if (normalizeMode(mode) == MODE_GAME) 700L else 1000L
    }

    fun batteryAdjustedInterval(baseMs: Long, batteryPercent: Int, charging: Boolean): Long {
        val base = baseMs.coerceIn(200L, 5000L)
        if (charging || batteryPercent < 0) return base
        return when {
            batteryPercent <= 10 -> (base * 3).coerceAtMost(4000L)
            batteryPercent <= 20 -> (base * 2).coerceAtMost(3000L)
            else -> base
        }
    }

    fun durationSeconds(mode: String, requested: Int, batteryPercent: Int, charging: Boolean): Int {
        val game = normalizeMode(mode) == MODE_GAME
        val max = if (game) 120 else 90
        val fallback = if (game) 60 else 45
        var d = if (requested > 0) requested.coerceAtMost(max) else fallback
        if (!charging && batteryPercent >= 0) {
            if (batteryPercent <= 5) return 0
            if (batteryPercent <= 10) d = minOf(d, 15)
            else if (batteryPercent <= 20) d = minOf(d, 30)
        }
        return d.coerceAtLeast(5)
    }

    fun lowPowerMode(batteryPercent: Int, charging: Boolean): Boolean =
        !charging && batteryPercent in 0..20

    fun resolutionFor(srcW: Int, srcH: Int, lowPower: Boolean): Pair<Int, Int> {
        if (srcW <= 0 || srcH <= 0) return 540 to 960
        val targetW = if (lowPower) 540 else 720
        val scale = minOf(1f, targetW.toFloat() / srcW.toFloat())
        val w = even((srcW * scale).roundToInt().coerceAtLeast(64))
        val h = even((srcH * scale).roundToInt().coerceAtLeast(64))
        return w to h
    }

    fun livePrompt(mode: String): String = if (normalizeMode(mode) == MODE_GAME) {
        "Nova Game Commentary mode is ON: game screen frames are streaming to you now at low FPS. " +
            "Give short, energetic Hinglish commentary about what is happening in the game every few seconds. " +
            "Keep each line brief so it does not overlap with game audio. Stop when the user says band karo."
    } else {
        "Nova Live Screen Share is ON: screen frames are streaming to you now at low FPS. " +
            "Use them to answer the user's questions about the current screen accurately and concisely " +
            "in the user's language (Hindi, Hinglish or English). Say when screen sharing stops."
    }

    private fun even(value: Int): Int = if (value % 2 == 0) value else value - 1
}
