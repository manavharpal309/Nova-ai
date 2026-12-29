package com.nova.live

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

object WeeklyReviewCore {

    data class Expense(
        val amount: Double,
        val type: String,
        val category: String,
        val at: Long
    )

    data class ExpenseSummary(
        val total: Double,
        val count: Int,
        val byCategory: List<Pair<String, Double>>
    ) {
        val topCategory: String get() = byCategory.firstOrNull()?.first ?: ""
        val topAmount: Double get() = byCategory.firstOrNull()?.second ?: 0.0
    }

    data class Window(val start: Long, val end: Long)

    val WEEKDAYS = listOf("sun", "mon", "tue", "wed", "thu", "fri", "sat")

    fun normalizeWeekday(raw: String): String? {
        val v = raw.trim().lowercase(Locale.ROOT)
        return when (v) {
            "", "sun", "sunday", "ravivar", "ravi", "itwar", "0", "7" -> "sun"
            "mon", "monday", "somvar", "som", "1" -> "mon"
            "tue", "tues", "tuesday", "mangalvar", "mangal", "2" -> "tue"
            "wed", "weds", "wednesday", "budhvar", "budh", "3" -> "wed"
            "thu", "thur", "thurs", "thursday", "guruvar", "guru", "4" -> "thu"
            "fri", "friday", "shukravar", "shukra", "5" -> "fri"
            "sat", "saturday", "shanivar", "shani", "6" -> "sat"
            else -> null
        }
    }

    fun weekdayLabel(raw: String): String = when (normalizeWeekday(raw)) {
        "mon" -> "Monday"
        "tue" -> "Tuesday"
        "wed" -> "Wednesday"
        "thu" -> "Thursday"
        "fri" -> "Friday"
        "sat" -> "Saturday"
        else -> "Sunday"
    }

    private fun dayOfWeek(raw: String): DayOfWeek = when (normalizeWeekday(raw)) {
        "mon" -> DayOfWeek.MONDAY
        "tue" -> DayOfWeek.TUESDAY
        "wed" -> DayOfWeek.WEDNESDAY
        "thu" -> DayOfWeek.THURSDAY
        "fri" -> DayOfWeek.FRIDAY
        "sat" -> DayOfWeek.SATURDAY
        else -> DayOfWeek.SUNDAY
    }

    fun normalizeTime(raw: String): String? {
        val parts = raw.trim().split(":")
        if (parts.size < 2) return null
        val h = parts[0].trim().toIntOrNull() ?: return null
        val m = parts[1].trim().toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    fun nextWeeklyMillis(
        time: String,
        day: String,
        from: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): Long {
        val t = normalizeTime(time) ?: "20:00"
        val localTime = LocalTime.of(t.substring(0, 2).toInt(), t.substring(3, 5).toInt())
        val target = dayOfWeek(day)
        val fromInstant = Instant.ofEpochMilli(from)
        val fromDate = fromInstant.atZone(zone).toLocalDate()
        var candidate = fromDate.atTime(localTime).atZone(zone)
        if (!candidate.toInstant().isAfter(fromInstant) || candidate.dayOfWeek != target) {
            var date = fromDate
            if (!candidate.toInstant().isAfter(fromInstant)) date = date.plusDays(1)
            var guard = 0
            while (date.dayOfWeek != target && guard < 8) {
                date = date.plusDays(1)
                guard++
            }
            candidate = date.atTime(localTime).atZone(zone)
        }
        return candidate.toInstant().toEpochMilli()
    }

    fun weekWindow(
        now: Long,
        days: Int = 7,
        zone: ZoneId = ZoneId.systemDefault()
    ): Window {
        val d = days.coerceIn(1, 31)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val start = today.minusDays((d - 1).toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
        return Window(start, now)
    }

    fun summarizeExpenses(items: List<Expense>, start: Long, end: Long): ExpenseSummary {
        val debits = items.filter {
            it.type.equals("debit", ignoreCase = true) && it.at in start..end && it.amount > 0.0
        }
        val total = debits.sumOf { it.amount }
        val byCategory = debits
            .groupBy { it.category.trim().ifEmpty { "Other" } }
            .mapValues { entry -> entry.value.sumOf { it.amount } }
            .toList()
            .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
        return ExpenseSummary(total, debits.size, byCategory)
    }

    fun habitPercent(done: Int, total: Int): Int =
        if (total <= 0) 0 else ((done.toDouble() / total) * 100.0).toInt().coerceIn(0, 100)

    fun suggestions(
        expenseTotal: Double,
        topCategory: String,
        habitPct: Int,
        remindersPending: Int,
        subscriptionsDue: Int,
        agentDone: Int,
        agentFailed: Int,
        storageLow: Boolean = false,
        batteryLow: Boolean = false
    ): List<String> {
        val out = mutableListOf<String>()
        if (storageLow) out.add("Storage kam hai — purane APK, cache aur badi files delete karo.")
        if (batteryLow) out.add("Battery low chal rahi hai — charging schedule aur background apps check karo.")
        if (habitPct == 0) out.add("Is hafte koi habit complete nahi hui — chhoti daily habit se shuru karo.")
        else if (habitPct < 60) out.add("Habits $habitPct% complete hue — daily reminder set karo.")
        if (expenseTotal > 0.0 && topCategory.isNotBlank()) {
            out.add("Sabse zyada kharcha $topCategory par tha — agle hafte control karo.")
        }
        if (remindersPending > 0) out.add("$remindersPending reminder(s) next week hain — time par check karo.")
        if (subscriptionsDue > 0) out.add("$subscriptionsDue subscription(s) agle 7 din me due hain — renew ya cancel decide karo.")
        if (agentFailed > 0) out.add("$agentFailed agent task fail hue — un goals ko dobara try karo.")
        if (agentDone > 0 && agentFailed == 0) out.add("$agentDone agent task complete hue — badi tasks aur delegate karo.")
        if (out.isEmpty()) out.add("Sab track par hai — agle hafte ke 2-3 goals likh kar routine me daalo.")
        return out.take(4)
    }
}
