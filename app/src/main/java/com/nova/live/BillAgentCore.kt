package com.nova.live

import java.time.ZoneId

object BillAgentCore {

    data class Bill(
        val name: String,
        val amount: Double,
        val cycle: String,
        val dueAt: Long
    )

    data class DueItem(
        val name: String,
        val amount: Double,
        val dueAt: Long,
        val daysUntil: Long
    )

    data class Summary(
        val overdue: List<DueItem>,
        val dueSoon: List<DueItem>,
        val monthlyTotal: Double,
        val activeCount: Int
    ) {
        val totalDue: Double get() = (overdue + dueSoon).sumOf { it.amount }
    }

    fun summarize(
        bills: List<Bill>,
        now: Long,
        days: Int = 7,
        zone: ZoneId = ZoneId.systemDefault()
    ): Summary {
        val window = days.coerceIn(0, 60)
        val overdue = mutableListOf<DueItem>()
        val dueSoon = mutableListOf<DueItem>()
        var monthlyTotal = 0.0
        for (b in bills) {
            if (b.amount <= 0.0) continue
            monthlyTotal += SubscriptionCore.monthlyEquivalent(b.amount, b.cycle)
            if (b.dueAt <= 0L) continue
            val d = SubscriptionCore.daysUntil(b.dueAt, now, zone)
            val name = b.name.trim().ifEmpty { "Bill" }
            when {
                d < 0 -> overdue.add(DueItem(name, b.amount, b.dueAt, d))
                d <= window -> dueSoon.add(DueItem(name, b.amount, b.dueAt, d))
            }
        }
        overdue.sortBy { it.dueAt }
        dueSoon.sortBy { it.dueAt }
        return Summary(overdue, dueSoon, monthlyTotal, bills.count { it.amount > 0.0 })
    }

    fun suggestions(summary: Summary, days: Int = 7): List<String> {
        val out = mutableListOf<String>()
        if (summary.overdue.isNotEmpty()) {
            out.add("${summary.overdue.size} bill(s) overdue hain — pehle unhe pay karo aur paid mark karo.")
        }
        if (summary.dueSoon.isNotEmpty()) {
            out.add(
                "${summary.dueSoon.size} bill(s) agle $days din me due hain — total " +
                    ExpenseAgentCore.money(summary.totalDue) + "."
            )
        }
        if (summary.overdue.isEmpty() && summary.dueSoon.isEmpty()) {
            out.add("Agle $days din me koi bill due nahi hai.")
        }
        if (summary.monthlyTotal > 0.0) {
            out.add(
                "Subscriptions ka monthly total ~" + ExpenseAgentCore.money(summary.monthlyTotal) +
                    " hai — unused wale cancel karo."
            )
        } else if (summary.activeCount == 0) {
            out.add("Koi subscription save nahi hai — bolo 'Netflix 649 monthly subscription add karo'.")
        }
        return out.take(4)
    }
}
