package com.nova.live

import java.util.UUID

object PortfolioCore {

    const val MAX_HOLDINGS = 100

    val TYPES = listOf("stock", "crypto", "mutual_fund", "other")

    val TYPE_LABELS = mapOf(
        "stock" to "Stock",
        "crypto" to "Crypto",
        "mutual_fund" to "Mutual Fund",
        "other" to "Other"
    )

    data class Holding(
        val id: String,
        val symbol: String,
        val name: String,
        val type: String,
        val quantity: Double,
        val avgPrice: Double,
        val currency: String,
        val notes: String,
        val createdAt: Long,
        val updatedAt: Long,
        val lastPrice: Double = 0.0,
        val priceAt: Long = 0L,
        val dayChangePct: Double = Double.NaN
    )

    data class Draft(
        val symbol: String,
        val name: String = "",
        val type: String = "stock",
        val quantity: Double,
        val avgPrice: Double,
        val currency: String = "INR",
        val notes: String = ""
    )

    data class Changes(
        val name: String? = null,
        val type: String? = null,
        val quantity: Double? = null,
        val avgPrice: Double? = null,
        val currency: String? = null,
        val notes: String? = null
    )

    data class Result(
        val ok: Boolean,
        val holdings: List<Holding> = emptyList(),
        val holding: Holding? = null,
        val error: String = ""
    )

    data class Totals(
        val invested: Double,
        val current: Double,
        val pnl: Double,
        val pnlPct: Double,
        val dayChangePct: Double?,
        val priced: Int,
        val unpriced: Int
    )

    data class Alloc(val label: String, val value: Double, val pct: Double)

    private val TYPE_ALIASES = mapOf(
        "stock" to "stock", "stocks" to "stock", "share" to "stock", "shares" to "stock",
        "equity" to "stock", "equities" to "stock", "etf" to "stock", "share market" to "stock",
        "crypto" to "crypto", "cryptocurrency" to "crypto", "coin" to "crypto", "coins" to "crypto",
        "mutual_fund" to "mutual_fund", "mutual fund" to "mutual_fund", "mutual funds" to "mutual_fund",
        "mf" to "mutual_fund", "fund" to "mutual_fund", "sip" to "mutual_fund",
        "other" to "other", "gold" to "other", "fd" to "other", "fixed deposit" to "other", "bond" to "other"
    )

    fun normalizeType(raw: String?): String {
        val key = raw.orEmpty().trim().lowercase().replace(Regex("\\s+"), " ")
        if (key.isEmpty()) return "stock"
        return TYPE_ALIASES[key] ?: TYPES.firstOrNull { it == key } ?: "other"
    }

    fun normalizeSymbol(type: String, raw: String?): String {
        val cleaned = raw.orEmpty().trim()
            .replace(" ", "")
            .removePrefix("$")
            .removePrefix("₹")
            .take(24)
        if (cleaned.isEmpty()) return ""
        return if (normalizeType(type) == "crypto") cleaned.lowercase() else cleaned.uppercase()
    }

    fun normalizeCurrency(raw: String?): String {
        val text = raw.orEmpty().trim()
        val mapped = when (text.lowercase()) {
            "", "₹", "rs", "rs.", "inr", "rupee", "rupees" -> "INR"
            "$", "usd", "dollar", "dollars" -> "USD"
            "€", "eur", "euro", "euros" -> "EUR"
            "£", "gbp", "pound", "pounds" -> "GBP"
            else -> text.uppercase()
        }
        return if (Regex("^[A-Z]{3}$").matches(mapped)) mapped else "INR"
    }

    private fun clean(raw: String?, max: Int): String =
        raw.orEmpty().replace("\u0000", "").trim().take(max)

    fun newId(existing: Collection<Holding> = emptyList()): String {
        var id: String
        do {
            id = "p" + UUID.randomUUID().toString().replace("-", "").take(8)
        } while (existing.any { it.id == id })
        return id
    }

    private fun validQty(q: Double): Boolean = !q.isNaN() && !q.isInfinite() && q > 0.0 && q <= 1_000_000_000_000.0

    private fun validPrice(p: Double): Boolean = !p.isNaN() && !p.isInfinite() && p >= 0.0 && p <= 1_000_000_000_000.0

    fun add(holdings: List<Holding>, draft: Draft, now: Long, id: String = newId(holdings)): Result {
        val type = normalizeType(draft.type)
        val symbol = normalizeSymbol(type, draft.symbol)
        if (symbol.isEmpty()) return Result(false, holdings = holdings, error = "Symbol zaroori hai (jaise RELIANCE, BTC, NIFTYBEES).")
        if (!validQty(draft.quantity)) return Result(false, holdings = holdings, error = "Quantity 0 se zyada honi chahiye (e.g. 10, 0.5).")
        if (!validPrice(draft.avgPrice)) return Result(false, holdings = holdings, error = "Buy price 0 ya usse zyada honi chahiye.")
        if (holdings.size >= MAX_HOLDINGS) {
            return Result(false, holdings = holdings, error = "Portfolio full hai ($MAX_HOLDINGS holdings max). Kuch remove karo.")
        }
        if (holdings.any { it.id == id }) return Result(false, holdings = holdings, error = "Ye id pehle se maujood hai.")
        if (holdings.any { it.symbol.equals(symbol, ignoreCase = true) && it.type == type }) {
            return Result(false, holdings = holdings, error = "$symbol ($type) pehle se portfolio me hai; quantity/price update karo.")
        }
        val name = clean(draft.name, 80).ifEmpty { symbol }
        val holding = Holding(
            id = id,
            symbol = symbol,
            name = name,
            type = type,
            quantity = draft.quantity,
            avgPrice = draft.avgPrice,
            currency = normalizeCurrency(draft.currency),
            notes = clean(draft.notes, 500),
            createdAt = now,
            updatedAt = now
        )
        return Result(true, holdings + holding, holding)
    }

    fun find(holdings: List<Holding>, key: String): Holding? {
        val k = key.trim()
        if (k.isEmpty()) return null
        holdings.firstOrNull { it.id.equals(k, ignoreCase = true) }?.let { return it }
        holdings.firstOrNull { it.symbol.equals(k, ignoreCase = true) }?.let { return it }
        val matches = holdings.filter { it.name.contains(k, ignoreCase = true) }
        return if (matches.size == 1) matches[0] else null
    }

    fun update(holdings: List<Holding>, key: String, changes: Changes, now: Long): Result {
        val current = find(holdings, key)
            ?: return Result(false, holdings = holdings, error = "'$key' portfolio me nahi mila.")
        val newType = changes.type?.let { normalizeType(it) } ?: current.type
        if (newType != current.type) {
            if (holdings.any { it.id != current.id && it.symbol.equals(current.symbol, ignoreCase = true) && it.type == newType }) {
                return Result(false, holdings = holdings, error = "${current.symbol} ($newType) pehle se portfolio me hai.")
            }
        }
        changes.quantity?.let { q ->
            if (!validQty(q)) return Result(false, holdings = holdings, error = "Quantity 0 se zyada honi chahiye.")
        }
        changes.avgPrice?.let { p ->
            if (!validPrice(p)) return Result(false, holdings = holdings, error = "Buy price 0 ya usse zyada honi chahiye.")
        }
        val updated = current.copy(
            name = changes.name?.let { clean(it, 80) }?.ifEmpty { current.name } ?: current.name,
            type = newType,
            quantity = changes.quantity ?: current.quantity,
            avgPrice = changes.avgPrice ?: current.avgPrice,
            currency = changes.currency?.let { normalizeCurrency(it) } ?: current.currency,
            notes = changes.notes?.let { clean(it, 500) } ?: current.notes,
            updatedAt = maxOf(now, current.updatedAt)
        )
        return Result(true, holdings.map { if (it.id == current.id) updated else it }, updated)
    }

    fun remove(holdings: List<Holding>, key: String): Result {
        val current = find(holdings, key)
            ?: return Result(false, holdings = holdings, error = "'$key' portfolio me nahi mila.")
        return Result(true, holdings.filter { it.id != current.id }, current)
    }

    fun applyPrice(h: Holding, price: Double, dayChangePct: Double, at: Long): Holding {
        if (price.isNaN() || price.isInfinite() || price <= 0.0) return h
        val change = if (dayChangePct.isNaN() || dayChangePct.isInfinite()) Double.NaN else dayChangePct
        return h.copy(lastPrice = price, priceAt = at, dayChangePct = change)
    }

    fun effectivePrice(h: Holding): Double = if (h.lastPrice > 0.0) h.lastPrice else h.avgPrice

    fun effectiveValue(h: Holding): Double = h.quantity * effectivePrice(h)

    fun invested(h: Holding): Double = h.quantity * h.avgPrice

    fun totals(holdings: List<Holding>): Totals {
        if (holdings.isEmpty()) return Totals(0.0, 0.0, 0.0, 0.0, null, 0, 0)
        val invested = holdings.sumOf { invested(it) }
        val current = holdings.sumOf { effectiveValue(it) }
        val pnl = current - invested
        val pnlPct = if (invested > 0.0) pnl / invested * 100.0 else 0.0
        var weight = 0.0
        var weighted = 0.0
        for (h in holdings) {
            if (h.lastPrice > 0.0 && !h.dayChangePct.isNaN()) {
                val value = h.quantity * h.lastPrice
                weight += value
                weighted += value * h.dayChangePct
            }
        }
        val day = if (weight > 0.0) weighted / weight else null
        return Totals(
            invested = invested,
            current = current,
            pnl = pnl,
            pnlPct = pnlPct,
            dayChangePct = day,
            priced = holdings.count { it.lastPrice > 0.0 },
            unpriced = holdings.count { it.lastPrice <= 0.0 }
        )
    }

    private fun allocationOf(items: List<Pair<String, Double>>): List<Alloc> {
        val total = items.sumOf { it.second }
        if (total <= 0.0) return emptyList()
        return items.groupBy { it.first }
            .map { (label, list) ->
                val value = list.sumOf { it.second }
                Alloc(label, value, value / total * 100.0)
            }
            .sortedWith(compareByDescending<Alloc> { it.value }.thenBy { it.label.lowercase() })
    }

    fun allocation(holdings: List<Holding>): List<Alloc> =
        allocationOf(holdings.map { it.symbol to effectiveValue(it) })

    fun typeAllocation(holdings: List<Holding>): List<Alloc> =
        allocationOf(holdings.map { it.type to effectiveValue(it) })
}
