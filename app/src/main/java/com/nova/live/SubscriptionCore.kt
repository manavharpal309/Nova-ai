package com.nova.live

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

object SubscriptionCore {

    val CYCLES = listOf("weekly", "monthly", "quarterly", "halfyearly", "yearly")

    fun normalizeCycle(raw: String): String? {
        val v = raw.trim().lowercase(Locale.ROOT)
            .replace("_", "")
            .replace("-", "")
            .replace(" ", "")
        return when (v) {
            "", "month", "monthly", "m", "mahina", "mahine", "everymonth" -> "monthly"
            "week", "weekly", "w", "hafta", "hafte", "everyweek" -> "weekly"
            "quarter", "quarterly", "q", "3month", "3months", "everyquarter" -> "quarterly"
            "halfyear", "halfyearly", "semi", "semiannual", "semiannually", "6month", "6months" -> "halfyearly"
            "year", "yearly", "annual", "annually", "y", "saal", "saalana", "everyyear" -> "yearly"
            else -> null
        }
    }

    fun cycleDays(cycle: String): Long = when (normalizeCycle(cycle)) {
        "weekly" -> 7L
        "quarterly" -> 91L
        "halfyearly" -> 182L
        "yearly" -> 365L
        else -> 30L
    }

    fun monthlyEquivalent(amount: Double, cycle: String): Double = when (normalizeCycle(cycle)) {
        "weekly" -> amount * 52.0 / 12.0
        "quarterly" -> amount / 3.0
        "halfyearly" -> amount / 6.0
        "yearly" -> amount / 12.0
        else -> amount
    }

    fun yearlyEquivalent(amount: Double, cycle: String): Double = monthlyEquivalent(amount, cycle) * 12.0

    private fun safeDate(year: Int, month: Int, day: Int): LocalDate? = try {
        val ym = YearMonth.of(year, month)
        LocalDate.of(year, month, day.coerceAtMost(ym.lengthOfMonth()))
    } catch (_: Throwable) {
        null
    }

    fun parseDate(raw: String, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val v = raw.trim()
        if (v.isEmpty()) return null
        val lower = v.lowercase(Locale.ROOT)
        val today = LocalDate.now(zone)
        when (lower) {
            "today", "aaj" -> return today.atStartOfDay(zone).toInstant().toEpochMilli()
            "tomorrow", "tomorow", "tommorow", "kal" ->
                return today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        }
        val dayOnly = v.toIntOrNull()
        if (dayOnly != null && dayOnly in 1..31) {
            var candidate = safeDate(today.year, today.monthValue, dayOnly)
            if (candidate == null || candidate.isBefore(today)) {
                val nextMonth = today.plusMonths(1)
                candidate = safeDate(nextMonth.year, nextMonth.monthValue, dayOnly)
            }
            return candidate?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()
        }
        val patterns = listOf(
            "yyyy-MM-dd", "yyyy/MM/dd",
            "dd-MM-yyyy", "dd/MM/yyyy", "d-M-yyyy", "d/M/yyyy",
            "dd-MM-yy", "dd/MM/yy", "d-M-yy", "d/M/yy",
            "dd MMM yyyy", "d MMM yyyy", "dd MMMM yyyy", "d MMMM yyyy"
        )
        for (p in patterns) {
            try {
                val fmt = DateTimeFormatter.ofPattern(p, Locale.ENGLISH)
                val parsed = LocalDate.parse(v, fmt)
                return parsed.atStartOfDay(zone).toInstant().toEpochMilli()
            } catch (_: Throwable) {
            }
        }
        return null
    }

    fun parseDue(
        raw: String,
        cycle: String,
        nowMillis: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): Long? {
        val v = raw.trim()
        if (v.isEmpty()) return addCycle(nowMillis, cycle, zone)
        return parseDate(v, zone)
    }

    fun addCycle(epochMs: Long, cycle: String, zone: ZoneId = ZoneId.systemDefault()): Long {
        val date = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()
        val next = when (normalizeCycle(cycle)) {
            "weekly" -> date.plusWeeks(1)
            "quarterly" -> date.plusMonths(3)
            "halfyearly" -> date.plusMonths(6)
            "yearly" -> date.plusYears(1)
            else -> date.plusMonths(1)
        }
        return next.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun daysUntil(dueMs: Long, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Long {
        val due = Instant.ofEpochMilli(dueMs).atZone(zone).toLocalDate()
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        return ChronoUnit.DAYS.between(today, due)
    }

    fun formatDate(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        DateTimeFormatter.ofPattern("d MMM yyyy", Locale.US).withZone(zone).format(Instant.ofEpochMilli(epochMs))

    fun dueLabel(days: Long): String = when {
        days < 0 -> "overdue ${-days}d"
        days == 0L -> "due today"
        days == 1L -> "due tomorrow"
        else -> "in ${days}d"
    }
}
