package com.nova.live

import java.time.Instant
import java.time.ZoneId
import java.util.Locale

object ExpenseAgentCore {

    data class Summary(
        val total: Double,
        val count: Int,
        val byCategory: List<Pair<String, Double>>
    ) {
        val topCategory: String get() = byCategory.firstOrNull()?.first ?: ""
        val topAmount: Double get() = byCategory.firstOrNull()?.second ?: 0.0
    }

    fun money(value: Double): String =
        "Rs " + String.format(Locale.US, "%,.2f", value)

    fun dayRange(now: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        return start to now
    }

    fun monthRange(now: Long, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val start = today.withDayOfMonth(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return start to now
    }

    fun summarize(items: List<WeeklyReviewCore.Expense>, start: Long, end: Long): Summary {
        val debits = items.filter {
            it.type.equals("debit", ignoreCase = true) && it.at in start..end && it.amount > 0.0
        }
        val total = debits.sumOf { it.amount }
        val byCategory = debits
            .groupBy { it.category.trim().ifEmpty { "Other" } }
            .mapValues { entry -> entry.value.sumOf { it.amount } }
            .toList()
            .sortedWith(compareByDescending<Pair<String, Double>> { it.second }.thenBy { it.first })
        return Summary(total, debits.size, byCategory)
    }

    fun budgetPercent(spent: Double, budget: Double): Int =
        if (budget <= 0.0) 0 else ((spent / budget) * 100.0).toInt().coerceAtLeast(0)

    fun suggestions(
        dayTotal: Double,
        dayCount: Int,
        topCategory: String,
        monthTotal: Double,
        budget: Double
    ): List<String> {
        val out = mutableListOf<String>()
        if (dayCount == 0) {
            out.add("Aaj koi kharcha record nahi hua.")
        } else if (topCategory.isNotBlank()) {
            out.add("Aaj sabse zyada kharcha $topCategory par tha.")
        }
        if (budget > 0.0) {
            when {
                monthTotal > budget -> out.add(
                    "Monthly budget se " + money(monthTotal - budget) + " zyada kharch ho gaya — kharcha control karo."
                )
                monthTotal >= budget * 0.8 -> out.add(
                    "Monthly budget ka " + budgetPercent(monthTotal, budget) +
                        "% use ho chuka hai — bache hue din sambhal ke."
                )
            }
        } else {
            out.add("Monthly budget set nahi hai — bolo 'expenses budget 15000'.")
        }
        if (dayCount >= 5) out.add("Aaj $dayCount transactions hue — chhoti kharchon par nazar rakho.")
        if (out.isEmpty()) out.add("Aaj ka kharcha track par hai.")
        return out.take(4)
    }
}
