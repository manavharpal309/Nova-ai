package com.nova.live

import java.time.LocalDate
import java.util.Locale

object HealthAgentCore {

    data class MedToday(val taken: Int, val skipped: Int, val pending: Int) {
        val total: Int get() = taken + skipped + pending
    }

    data class HealthConnectSnapshot(
        val steps: Int?,
        val sleepMinutes: Int?,
        val workoutsWeek: Int?
    )

    fun waterPercent(ml: Int, goalMl: Int): Int {
        if (goalMl <= 0) return 0
        return ((ml.toDouble() / goalMl) * 100.0).toInt().coerceIn(0, 100)
    }

    fun habitPercent(done: Int, total: Int): Int =
        if (total <= 0) 0 else ((done.toDouble() / total) * 100.0).toInt().coerceIn(0, 100)

    fun lastDates(today: LocalDate, days: Int): List<String> {
        val d = days.coerceIn(1, 31)
        return (d - 1 downTo 0).map { today.minusDays(it.toLong()).toString() }
    }

    fun waterAverage(water: Map<String, Int>, dates: List<String>): Pair<Int, Int> {
        var sum = 0
        var count = 0
        for (date in dates) {
            val ml = water[date] ?: 0
            if (ml > 0) {
                sum += ml
                count++
            }
        }
        return (if (count == 0) 0 else sum / count) to count
    }

    fun habitTotals(logs: Map<String, Set<String>>, habitIds: List<String>, dates: List<String>): Pair<Int, Int> {
        if (habitIds.isEmpty()) return 0 to 0
        val ids = habitIds.toSet()
        var done = 0
        for (date in dates) {
            val logged = logs[date] ?: emptySet()
            done += logged.count { it in ids }
        }
        return done to ids.size * dates.size
    }

    fun medStats(statuses: List<String>): MedToday {
        var taken = 0
        var skipped = 0
        var pending = 0
        for (status in statuses) {
            when (status.trim().lowercase(Locale.ROOT)) {
                "taken" -> taken++
                "skipped" -> skipped++
                else -> pending++
            }
        }
        return MedToday(taken, skipped, pending)
    }

    fun parseHealthSummary(text: String): HealthConnectSnapshot {
        val steps = Regex("(?m)^Steps:\\s*([\\d,]+)").find(text)
            ?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()
        val sleepText = Regex("(?m)^Sleep:\\s*(.+)$").find(text)?.groupValues?.get(1)?.trim().orEmpty()
        val workouts = Regex("(?m)^Workouts \\(7d\\):\\s*(\\d+)").find(text)
            ?.groupValues?.get(1)?.toIntOrNull()
        return HealthConnectSnapshot(steps, parseDurationMinutes(sleepText), workouts)
    }

    fun parseDurationMinutes(text: String): Int? {
        val hm = Regex("(\\d+)\\s*h\\s*(?:(\\d+)\\s*m?)?").find(text)
        if (hm != null) {
            val h = hm.groupValues[1].toIntOrNull() ?: 0
            val min = hm.groupValues[2].toIntOrNull() ?: 0
            if (h > 0 || min > 0) return h * 60 + min
        }
        val onlyM = Regex("(\\d+)\\s*m\\b").find(text)
        return onlyM?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
    }

    fun stepsAverage(text: String): Int? =
        Regex("daily avg\\s*([\\d,]+)").find(text)
            ?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull()

    fun formatDuration(minutes: Int): String {
        val m = minutes.coerceAtLeast(0)
        val h = m / 60
        val min = m % 60
        return if (h > 0) "${h}h ${min}m" else "${min}m"
    }

    fun formatInt(value: Int): String = String.format(Locale.US, "%,d", value)

    fun suggestions(
        medPending: Int,
        medAdherencePct: Double,
        medLogged: Int,
        waterMl: Int,
        waterGoalMl: Int,
        habitsDone: Int,
        habitsTotal: Int,
        steps: Int?,
        sleepMinutes: Int?,
        workoutsWeek: Int?
    ): List<String> {
        val out = mutableListOf<String>()
        if (medPending > 0) {
            out.add("$medPending medicine dose pending hain — time par lo aur medication action=taken se mark karo.")
        }
        if (medLogged >= 3 && medAdherencePct < 80.0) {
            out.add(
                "Medicine adherence " + String.format(Locale.US, "%.0f", medAdherencePct) +
                    "% hai — reminders check karo."
            )
        }
        if (waterGoalMl > 0 && waterMl < waterGoalMl) {
            if (waterMl <= 0) {
                out.add("Aaj paani track nahi hua — goal ${waterGoalMl} ml hai, paani piyo aur habits se log karo.")
            } else {
                out.add("Paani kam hai — ${waterGoalMl - waterMl} ml aur piyo (goal ${waterGoalMl} ml).")
            }
        }
        if (habitsTotal > 0 && habitsDone < habitsTotal) {
            out.add("${habitsTotal - habitsDone} habit(s) aaj baaki hain — ek-ek karke complete karo.")
        }
        if (steps != null && steps < 5000) {
            out.add("Steps kam hain (${formatInt(steps)}) — thodi walk karo.")
        }
        if (sleepMinutes != null && sleepMinutes < 360) {
            out.add("Neend 6 ghante se kam thi (${formatDuration(sleepMinutes)}) — aaj jaldi so jao.")
        }
        if (workoutsWeek != null && workoutsWeek == 0) {
            out.add("Is hafte koi workout nahi hua — 20 min walk ya exercise se shuru karo.")
        }
        if (out.isEmpty()) out.add("Health track par hai — aise hi continue karo.")
        return out.take(4)
    }
}
