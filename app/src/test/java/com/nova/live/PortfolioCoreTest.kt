package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioCoreTest {

    private val now = 1_800_000_000_000L

    private fun holding(
        id: String,
        symbol: String,
        type: String = "stock",
        quantity: Double = 1.0,
        avgPrice: Double = 100.0,
        name: String = "",
        currency: String = "INR",
        lastPrice: Double = 0.0,
        dayChangePct: Double = Double.NaN,
        createdAt: Long = now
    ) = PortfolioCore.Holding(
        id = id,
        symbol = symbol,
        name = name.ifEmpty { symbol },
        type = type,
        quantity = quantity,
        avgPrice = avgPrice,
        currency = currency,
        notes = "",
        createdAt = createdAt,
        updatedAt = createdAt,
        lastPrice = lastPrice,
        priceAt = if (lastPrice > 0.0) createdAt else 0L,
        dayChangePct = dayChangePct
    )

    private fun add(
        holdings: List<PortfolioCore.Holding>,
        draft: PortfolioCore.Draft,
        at: Long = now,
        id: String? = null
    ): PortfolioCore.Result {
        val res = if (id != null) PortfolioCore.add(holdings, draft, at, id) else PortfolioCore.add(holdings, draft, at)
        assertTrue("add failed: ${res.error}", res.ok)
        return res
    }

    @Test
    fun normalizeTypeHandlesAliases() {
        assertEquals("stock", PortfolioCore.normalizeType("Stocks"))
        assertEquals("stock", PortfolioCore.normalizeType("equity"))
        assertEquals("stock", PortfolioCore.normalizeType("etf"))
        assertEquals("stock", PortfolioCore.normalizeType(""))
        assertEquals("crypto", PortfolioCore.normalizeType("Crypto"))
        assertEquals("crypto", PortfolioCore.normalizeType("coin"))
        assertEquals("mutual_fund", PortfolioCore.normalizeType("MF"))
        assertEquals("mutual_fund", PortfolioCore.normalizeType("mutual fund"))
        assertEquals("mutual_fund", PortfolioCore.normalizeType("SIP"))
        assertEquals("other", PortfolioCore.normalizeType("gold"))
        assertEquals("other", PortfolioCore.normalizeType("banana"))
    }

    @Test
    fun normalizeSymbolAndCurrency() {
        assertEquals("RELIANCE", PortfolioCore.normalizeSymbol("stock", " reliance "))
        assertEquals("TCS", PortfolioCore.normalizeSymbol("stock", "₹tcs"))
        assertEquals("BTC", PortfolioCore.normalizeSymbol("stock", "\$BTC"))
        assertEquals("btc", PortfolioCore.normalizeSymbol("crypto", "\$BTC"))
        assertEquals("eth", PortfolioCore.normalizeSymbol("crypto", " ETH "))
        assertEquals("", PortfolioCore.normalizeSymbol("stock", "   "))
        assertEquals(24, PortfolioCore.normalizeSymbol("stock", "A".repeat(40)).length)

        assertEquals("INR", PortfolioCore.normalizeCurrency(""))
        assertEquals("INR", PortfolioCore.normalizeCurrency("₹"))
        assertEquals("INR", PortfolioCore.normalizeCurrency("rs."))
        assertEquals("USD", PortfolioCore.normalizeCurrency("$"))
        assertEquals("USD", PortfolioCore.normalizeCurrency("usd"))
        assertEquals("EUR", PortfolioCore.normalizeCurrency("eur"))
        assertEquals("GBP", PortfolioCore.normalizeCurrency("£"))
        assertEquals("XYZ", PortfolioCore.normalizeCurrency("XYZ"))
        assertEquals("INR", PortfolioCore.normalizeCurrency("abcd"))
    }

    @Test
    fun addValidatesAndNormalizesHolding() {
        val res = add(
            emptyList(),
            PortfolioCore.Draft(
                symbol = " reliance ",
                name = "",
                type = "Stocks",
                quantity = 10.0,
                avgPrice = 2500.0,
                currency = "₹",
                notes = " long term "
            ),
            id = "h1"
        )
        assertEquals(1, res.holdings.size)
        val h = res.holding!!
        assertEquals("h1", h.id)
        assertEquals("RELIANCE", h.symbol)
        assertEquals("RELIANCE", h.name)
        assertEquals("stock", h.type)
        assertEquals(10.0, h.quantity, 0.0001)
        assertEquals(2500.0, h.avgPrice, 0.0001)
        assertEquals("INR", h.currency)
        assertEquals("long term", h.notes)
        assertEquals(0.0, h.lastPrice, 0.0001)
        assertTrue(h.dayChangePct.isNaN())
        assertEquals(now, h.createdAt)
        assertEquals(now, h.updatedAt)

        val btc = add(res.holdings, PortfolioCore.Draft(symbol = "\$BTC", type = "crypto", quantity = 0.5, avgPrice = 5000000.0))
        assertEquals("btc", btc.holding!!.symbol)
        assertEquals("btc", btc.holding!!.name)
        assertTrue(btc.holding!!.id.startsWith("p"))
        assertEquals(9, btc.holding!!.id.length)

        val zeroPrice = add(btc.holdings, PortfolioCore.Draft(symbol = "NIFTYBEES", type = "mutual_fund", quantity = 10.0, avgPrice = 0.0))
        assertEquals(0.0, zeroPrice.holding!!.avgPrice, 0.0001)
    }

    @Test
    fun addRejectsInvalidDrafts() {
        val base = add(emptyList(), PortfolioCore.Draft("TCS", "Tata", "stock", 5.0, 3000.0), id = "h1").holdings

        fun fails(draft: PortfolioCore.Draft, msg: String) {
            val res = PortfolioCore.add(base, draft, now)
            assertFalse(res.ok)
            assertTrue("expected '$msg' in '${res.error}'", res.error.contains(msg))
            assertEquals(base, res.holdings)
        }

        fails(PortfolioCore.Draft("  ", "", "stock", 1.0, 10.0), "Symbol")
        fails(PortfolioCore.Draft("INFY", "", "stock", 0.0, 10.0), "Quantity")
        fails(PortfolioCore.Draft("INFY", "", "stock", -5.0, 10.0), "Quantity")
        fails(PortfolioCore.Draft("INFY", "", "stock", Double.NaN, 10.0), "Quantity")
        fails(PortfolioCore.Draft("INFY", "", "stock", 1.0, -1.0), "Buy price")
        fails(PortfolioCore.Draft("INFY", "", "stock", 1.0, Double.NaN), "Buy price")
        fails(PortfolioCore.Draft("tcs", "", "stock", 1.0, 10.0), "pehle se")

        val otherType = PortfolioCore.add(base, PortfolioCore.Draft("TCS", "", "other", 1.0, 10.0), now)
        assertTrue(otherType.ok)

        val full = List(PortfolioCore.MAX_HOLDINGS) { holding("h$it", "SYM$it") }
        val over = PortfolioCore.add(full, PortfolioCore.Draft("NEW", "", "stock", 1.0, 10.0), now)
        assertFalse(over.ok)
        assertTrue(over.error.contains("full"))

        val duplicateId = PortfolioCore.add(base, PortfolioCore.Draft("INFY", "", "stock", 1.0, 10.0), now, id = "h1")
        assertFalse(duplicateId.ok)
        assertTrue(duplicateId.error.contains("pehle se"))
    }

    @Test
    fun findAndRemoveHoldings() {
        var holdings = add(
            emptyList(),
            PortfolioCore.Draft("RELIANCE", "Reliance Industries", "stock", 10.0, 2500.0),
            id = "h1"
        ).holdings
        holdings = add(holdings, PortfolioCore.Draft("BTC", "Bitcoin", "crypto", 0.5, 4000000.0), id = "h2").holdings
        holdings = add(holdings, PortfolioCore.Draft("TCS", "Tata Consultancy Services", "stock", 5.0, 3000.0), id = "h3").holdings

        assertEquals("h1", PortfolioCore.find(holdings, "H1")?.id)
        assertEquals("h1", PortfolioCore.find(holdings, " reliance ")?.id)
        assertEquals("h2", PortfolioCore.find(holdings, "bitcoin")?.id)
        assertEquals("h3", PortfolioCore.find(holdings, "Tata")?.id)
        assertNull(PortfolioCore.find(holdings, "i"))
        assertNull(PortfolioCore.find(holdings, ""))
        assertNull(PortfolioCore.find(holdings, "ZZZ"))

        val removed = PortfolioCore.remove(holdings, "btc")
        assertTrue(removed.ok)
        assertEquals(listOf("h1", "h3"), removed.holdings.map { it.id })
        assertEquals("h2", removed.holding!!.id)

        val missing = PortfolioCore.remove(holdings, "ZZZ")
        assertFalse(missing.ok)
        assertTrue(missing.error.contains("nahi mila"))
        assertEquals(holdings, missing.holdings)
    }

    @Test
    fun updateChangesOnlyProvidedFields() {
        val base = add(
            emptyList(),
            PortfolioCore.Draft("RELIANCE", "Reliance", "stock", 10.0, 2500.0, "INR", "old note"),
            id = "h1"
        ).holdings

        val res = PortfolioCore.update(
            base,
            "h1",
            PortfolioCore.Changes(quantity = 15.0, avgPrice = 2400.0, notes = "updated"),
            now + 500
        )
        assertTrue(res.error, res.ok)
        val u = res.holding!!
        assertEquals(15.0, u.quantity, 0.0001)
        assertEquals(2400.0, u.avgPrice, 0.0001)
        assertEquals("updated", u.notes)
        assertEquals("RELIANCE", u.symbol)
        assertEquals("Reliance", u.name)
        assertEquals("INR", u.currency)
        assertEquals(now, u.createdAt)
        assertEquals(now + 500, u.updatedAt)

        val renamed = PortfolioCore.update(base, "RELIANCE", PortfolioCore.Changes(name = "Reliance Industries", currency = "usd"), now)
        assertTrue(renamed.ok)
        assertEquals("Reliance Industries", renamed.holding!!.name)
        assertEquals("USD", renamed.holding!!.currency)
        assertEquals(now, renamed.holding!!.updatedAt)

        val blankName = PortfolioCore.update(base, "h1", PortfolioCore.Changes(name = "  "), now + 10)
        assertTrue(blankName.ok)
        assertEquals("Reliance", blankName.holding!!.name)

        assertFalse(PortfolioCore.update(base, "h1", PortfolioCore.Changes(quantity = 0.0), now).ok)
        assertFalse(PortfolioCore.update(base, "h1", PortfolioCore.Changes(avgPrice = -2.0), now).ok)
        assertFalse(PortfolioCore.update(base, "ZZZ", PortfolioCore.Changes(quantity = 2.0), now).ok)

        var mixed = add(base, PortfolioCore.Draft("RELIANCE", "", "other", 1.0, 10.0), now, id = "h2").holdings
        val clash = PortfolioCore.update(mixed, "h2", PortfolioCore.Changes(type = "stock"), now)
        assertFalse(clash.ok)
        assertTrue(clash.error.contains("pehle se"))
        mixed = PortfolioCore.update(mixed, "h2", PortfolioCore.Changes(type = "crypto"), now).holdings
        assertEquals("crypto", mixed.first { it.id == "h2" }.type)
    }

    @Test
    fun pricesUpdateAndEffectiveValue() {
        val h = holding("h1", "TCS", quantity = 10.0, avgPrice = 100.0)
        assertEquals(100.0, PortfolioCore.effectivePrice(h), 0.0001)

        val priced = PortfolioCore.applyPrice(h, 120.0, 2.5, 999L)
        assertEquals(120.0, priced.lastPrice, 0.0001)
        assertEquals(999L, priced.priceAt)
        assertEquals(2.5, priced.dayChangePct, 0.0001)
        assertEquals(120.0, PortfolioCore.effectivePrice(priced), 0.0001)
        assertEquals(1200.0, PortfolioCore.effectiveValue(priced), 0.0001)
        assertEquals(1000.0, PortfolioCore.invested(priced), 0.0001)

        assertEquals(priced, PortfolioCore.applyPrice(priced, 0.0, 1.0, 1000L))
        assertEquals(priced, PortfolioCore.applyPrice(priced, -5.0, 1.0, 1000L))
        assertEquals(priced, PortfolioCore.applyPrice(priced, Double.NaN, 1.0, 1000L))

        val nanDay = PortfolioCore.applyPrice(h, 110.0, Double.NaN, 1000L)
        assertEquals(110.0, nanDay.lastPrice, 0.0001)
        assertTrue(nanDay.dayChangePct.isNaN())
    }

    @Test
    fun totalsComputesPnlAndWeightedDayChange() {
        val holdings = listOf(
            holding("h1", "RELIANCE", type = "stock", quantity = 10.0, avgPrice = 100.0, lastPrice = 120.0, dayChangePct = 2.0),
            holding("h2", "BTC", type = "crypto", quantity = 5.0, avgPrice = 200.0, lastPrice = 0.0, dayChangePct = Double.NaN),
            holding("h3", "TCS", type = "stock", quantity = 2.0, avgPrice = 50.0, lastPrice = 60.0, dayChangePct = -1.0)
        )
        val t = PortfolioCore.totals(holdings)
        assertEquals(2100.0, t.invested, 0.0001)
        assertEquals(2320.0, t.current, 0.0001)
        assertEquals(220.0, t.pnl, 0.0001)
        assertEquals(220.0 / 2100.0 * 100.0, t.pnlPct, 0.0001)
        assertEquals(2280.0 / 1320.0, t.dayChangePct!!, 0.0001)
        assertEquals(2, t.priced)
        assertEquals(1, t.unpriced)

        val empty = PortfolioCore.totals(emptyList())
        assertEquals(0.0, empty.invested, 0.0001)
        assertEquals(0.0, empty.current, 0.0001)
        assertEquals(0.0, empty.pnl, 0.0001)
        assertEquals(0.0, empty.pnlPct, 0.0001)
        assertNull(empty.dayChangePct)
        assertEquals(0, empty.priced)
        assertEquals(0, empty.unpriced)

        val unpricedOnly = PortfolioCore.totals(listOf(holdings[1]))
        assertEquals(1000.0, unpricedOnly.invested, 0.0001)
        assertEquals(1000.0, unpricedOnly.current, 0.0001)
        assertEquals(0.0, unpricedOnly.pnl, 0.0001)
        assertEquals(0.0, unpricedOnly.pnlPct, 0.0001)
        assertNull(unpricedOnly.dayChangePct)
        assertEquals(0, unpricedOnly.priced)
        assertEquals(1, unpricedOnly.unpriced)

        val noDay = PortfolioCore.totals(listOf(holding("h4", "INFY", quantity = 2.0, avgPrice = 0.0, lastPrice = 100.0)))
        assertEquals(1, noDay.priced)
        assertEquals(0, noDay.unpriced)
        assertEquals(0.0, noDay.invested, 0.0001)
        assertEquals(0.0, noDay.pnlPct, 0.0001)
        assertNull(noDay.dayChangePct)
    }

    @Test
    fun allocationSplitsBySymbolAndType() {
        val holdings = listOf(
            holding("h1", "RELIANCE", type = "stock", quantity = 10.0, avgPrice = 100.0, lastPrice = 120.0),
            holding("h2", "BTC", type = "crypto", quantity = 5.0, avgPrice = 200.0, lastPrice = 0.0),
            holding("h3", "TCS", type = "stock", quantity = 2.0, avgPrice = 50.0, lastPrice = 60.0)
        )
        val alloc = PortfolioCore.allocation(holdings)
        assertEquals(listOf("RELIANCE", "BTC", "TCS"), alloc.map { it.label })
        assertEquals(1200.0, alloc[0].value, 0.0001)
        assertEquals(1200.0 / 2320.0 * 100.0, alloc[0].pct, 0.0001)
        assertEquals(1000.0, alloc[1].value, 0.0001)
        assertEquals(120.0, alloc[2].value, 0.0001)
        assertEquals(100.0, alloc.sumOf { it.pct }, 0.001)

        val byType = PortfolioCore.typeAllocation(holdings)
        assertEquals(listOf("stock", "crypto"), byType.map { it.label })
        assertEquals(1320.0, byType[0].value, 0.0001)
        assertEquals(1320.0 / 2320.0 * 100.0, byType[0].pct, 0.0001)
        assertEquals(1000.0, byType[1].value, 0.0001)
        assertEquals(100.0, byType.sumOf { it.pct }, 0.001)

        assertTrue(PortfolioCore.allocation(emptyList()).isEmpty())
        assertTrue(PortfolioCore.typeAllocation(emptyList()).isEmpty())
        assertTrue(PortfolioCore.allocation(listOf(holding("h9", "ZERO", quantity = 1.0, avgPrice = 0.0))).isEmpty())
    }
}
