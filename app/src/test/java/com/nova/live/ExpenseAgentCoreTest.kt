package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ExpenseAgentCoreTest {

    private val utc: ZoneId = ZoneId.of("UTC")

    private fun at(y: Int, m: Int, d: Int, h: Int = 0, min: Int = 0): Long =
        LocalDate.of(y, m, d).atTime(h, min).atZone(utc).toInstant().toEpochMilli()

    private fun txn(amount: Double, category: String, at: Long, type: String = "debit") =
        WeeklyReviewCore.Expense(amount, type, category, at)

    @Test
    fun dayAndMonthRanges() {
        val now = at(2026, 12, 29, 15, 0)
        val day = ExpenseAgentCore.dayRange(now, utc)
        assertEquals(at(2026, 12, 29), day.first)
        assertEquals(now, day.second)

        val month = ExpenseAgentCore.monthRange(now, utc)
        assertEquals(at(2026, 12, 1), month.first)
        assertEquals(now, month.second)
    }

    @Test
    fun summarizeFiltersDebitsAndSortsCategories() {
        val items = listOf(
            txn(200.0, "Food", at(2026, 12, 29, 9, 0)),
            txn(300.0, "Travel", at(2026, 12, 29, 11, 0)),
            txn(100.0, "Food", at(2026, 12, 29, 13, 0)),
            txn(5000.0, "Income", at(2026, 12, 29, 10, 0), "credit"),
            txn(999.0, "Old", at(2026, 12, 1, 10, 0))
        )
        val now = at(2026, 12, 29, 20, 0)
        val day = ExpenseAgentCore.summarize(items, at(2026, 12, 29), now)
        assertEquals(600.0, day.total, 0.001)
        assertEquals(3, day.count)
        assertEquals("Food", day.topCategory)
        assertEquals(300.0, day.topAmount, 0.001)
        assertEquals(listOf("Food" to 300.0, "Travel" to 300.0), day.byCategory)

        val month = ExpenseAgentCore.summarize(items, at(2026, 12, 1), now)
        assertEquals(1599.0, month.total, 0.001)
        assertEquals(4, month.count)
    }

    @Test
    fun budgetPercentAndMoney() {
        assertEquals(0, ExpenseAgentCore.budgetPercent(500.0, 0.0))
        assertEquals(50, ExpenseAgentCore.budgetPercent(5000.0, 10000.0))
        assertEquals(150, ExpenseAgentCore.budgetPercent(15000.0, 10000.0))
        assertEquals("Rs 1,250.50", ExpenseAgentCore.money(1250.5))
    }

    @Test
    fun suggestionsForNoSpendAndNoBudget() {
        val tips = ExpenseAgentCore.suggestions(0.0, 0, "", 0.0, 0.0)
        assertEquals(
            listOf(
                "Aaj koi kharcha record nahi hua.",
                "Monthly budget set nahi hai — bolo 'expenses budget 15000'."
            ),
            tips
        )
    }

    @Test
    fun suggestionsForOverBudgetDay() {
        val tips = ExpenseAgentCore.suggestions(500.0, 6, "Food", 12000.0, 10000.0)
        assertEquals(3, tips.size)
        assertEquals("Aaj sabse zyada kharcha Food par tha.", tips[0])
        assertTrue(tips[1].contains("Rs 2,000.00 zyada kharch"))
        assertEquals("Aaj 6 transactions hue — chhoti kharchon par nazar rakho.", tips[2])
    }

    @Test
    fun suggestionsForNearBudgetAndQuietDay() {
        val near = ExpenseAgentCore.suggestions(200.0, 2, "Travel", 8500.0, 10000.0)
        assertEquals(2, near.size)
        assertTrue(near[1].contains("Monthly budget ka 85% use"))

        val quiet = ExpenseAgentCore.suggestions(0.0, 0, "", 5000.0, 10000.0)
        assertEquals(listOf("Aaj koi kharcha record nahi hua."), quiet)

        val normal = ExpenseAgentCore.suggestions(100.0, 2, "Food", 2000.0, 10000.0)
        assertEquals(listOf("Aaj sabse zyada kharcha Food par tha."), normal)
    }
}
