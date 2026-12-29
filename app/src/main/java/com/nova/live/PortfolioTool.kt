package com.nova.live

import android.content.Context
import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.TimeUnit

object PortfolioTool {

    private const val PREFS = "nova_portfolio"
    private const val KEY = "holdings_v1"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private fun ok(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", true).put("result", message).apply(extra)

    private fun fail(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", false).put("error", message).apply(extra)

    private fun holdingFromJson(o: JSONObject): PortfolioCore.Holding {
        val dayRaw = o.optDouble("dayChangePct", Double.NaN)
        return PortfolioCore.Holding(
            id = o.optString("id"),
            symbol = o.optString("symbol"),
            name = o.optString("name"),
            type = PortfolioCore.normalizeType(o.optString("type")),
            quantity = o.optDouble("quantity", 0.0),
            avgPrice = o.optDouble("avgPrice", 0.0),
            currency = PortfolioCore.normalizeCurrency(o.optString("currency")),
            notes = o.optString("notes"),
            createdAt = o.optLong("createdAt", 0L),
            updatedAt = o.optLong("updatedAt", 0L),
            lastPrice = o.optDouble("lastPrice", 0.0),
            priceAt = o.optLong("priceAt", 0L),
            dayChangePct = if (o.isNull("dayChangePct")) Double.NaN else dayRaw
        )
    }

    private fun holdingToJson(h: PortfolioCore.Holding): JSONObject {
        val o = JSONObject()
            .put("id", h.id)
            .put("symbol", h.symbol)
            .put("name", h.name)
            .put("type", h.type)
            .put("quantity", h.quantity)
            .put("avgPrice", h.avgPrice)
            .put("currency", h.currency)
            .put("notes", h.notes)
            .put("createdAt", h.createdAt)
            .put("updatedAt", h.updatedAt)
            .put("lastPrice", h.lastPrice)
            .put("priceAt", h.priceAt)
        if (h.dayChangePct.isNaN() || h.dayChangePct.isInfinite()) o.put("dayChangePct", JSONObject.NULL)
        else o.put("dayChangePct", h.dayChangePct)
        return o
    }

    private fun load(ctx: Context): List<PortfolioCore.Holding> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<PortfolioCore.Holding>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val h = holdingFromJson(o)
                if (h.id.isNotEmpty() && h.symbol.isNotEmpty() && h.quantity > 0.0) out.add(h)
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun save(ctx: Context, holdings: List<PortfolioCore.Holding>) {
        val arr = JSONArray()
        for (h in holdings) arr.put(holdingToJson(h))
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    private fun provided(args: JSONObject, vararg names: String): String {
        for (n in names) {
            val v = args.optString(n).trim()
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private fun keyArg(args: JSONObject): String =
        provided(args, "id", "symbol", "key", "ticker").ifEmpty { args.optString("name").trim() }

    private fun fmt(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return "?"
        val nf = NumberFormat.getNumberInstance(Locale.US)
        nf.minimumFractionDigits = 2
        nf.maximumFractionDigits = 2
        return nf.format(v)
    }

    private fun qtyText(q: Double): String =
        try {
            BigDecimal.valueOf(q).stripTrailingZeros().toPlainString()
        } catch (_: Throwable) {
            fmt(q)
        }

    private fun symbolOf(currency: String): String = when (currency) {
        "INR" -> "₹"
        "USD" -> "$"
        "EUR" -> "€"
        "GBP" -> "£"
        "JPY" -> "¥"
        else -> "$currency "
    }

    private fun money(v: Double, currency: String): String = symbolOf(currency) + fmt(v)

    private fun pct(v: Double): String =
        if (v.isNaN() || v.isInfinite()) "?" else String.format(Locale.US, "%+.2f%%", v)

    private fun getJson(url: String): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36 Nova/2.52"
            )
            .header("Accept", "application/json,text/plain,*/*")
            .build()
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
            if (body.isBlank()) throw IllegalStateException("empty response")
            return JSONObject(body)
        }
    }

    private fun coinId(symbol: String): String =
        LiveRatesTool.COIN_IDS[symbol.lowercase(Locale.ROOT)] ?: symbol.lowercase(Locale.ROOT)

    private fun yahooSymbols(h: PortfolioCore.Holding): List<String> {
        val sym = h.symbol.uppercase(Locale.ROOT)
        LiveRatesTool.SYMBOL_ALIASES[sym.lowercase(Locale.ROOT)]?.let { return listOf(it) }
        if (sym.contains('.')) return listOf(sym)
        if (sym.startsWith("^")) return listOf(sym)
        return if (h.currency == "INR") listOf("$sym.NS", "$sym.BO", sym) else listOf(sym)
    }

    private data class PriceUpdate(
        val holdings: List<PortfolioCore.Holding>,
        val updated: Int,
        val failed: List<String>,
        val note: String = ""
    )

    private fun refreshPrices(holdings: List<PortfolioCore.Holding>, now: Long): PriceUpdate {
        val out = holdings.toMutableList()
        val failed = mutableListOf<String>()
        var updated = 0
        var note = ""

        val cryptos = holdings.withIndex().filter { it.value.type == "crypto" }
        if (cryptos.isNotEmpty()) {
            val idMap = LinkedHashMap<String, MutableList<Int>>()
            for ((idx, h) in cryptos) {
                idMap.getOrPut(coinId(h.symbol)) { mutableListOf() }.add(idx)
            }
            val currencies = cryptos.map { it.value.currency.lowercase(Locale.ROOT) }.distinct().take(5)
            try {
                val url = "https://api.coingecko.com/api/v3/simple/price" +
                    "?ids=${Uri.encode(idMap.keys.joinToString(","))}" +
                    "&vs_currencies=${Uri.encode(currencies.joinToString(","))}" +
                    "&include_24hr_change=true"
                val json = getJson(url)
                for ((id, indices) in idMap) {
                    val o = json.optJSONObject(id)
                    if (o == null) {
                        indices.forEach { failed.add(out[it].symbol) }
                        continue
                    }
                    for (idx in indices) {
                        val h = out[idx]
                        val ccy = h.currency.lowercase(Locale.ROOT)
                        val price = o.optDouble(ccy, Double.NaN)
                        if (price.isNaN() || price <= 0.0) {
                            failed.add(h.symbol)
                            continue
                        }
                        val change = o.optDouble("${ccy}_24h_change", Double.NaN)
                        out[idx] = PortfolioCore.applyPrice(h, price, change, now)
                        updated++
                    }
                }
            } catch (t: Throwable) {
                cryptos.forEach { failed.add(it.value.symbol) }
                note = "Crypto prices fetch nahi hue (${t.message ?: t.javaClass.simpleName})."
            }
        }

        val stocks = holdings.filter { it.type == "stock" || it.type == "mutual_fund" }
        for (h in stocks) {
            var done = false
            for (cand in yahooSymbols(h)) {
                try {
                    val url = "https://query1.finance.yahoo.com/v8/finance/chart/" +
                        Uri.encode(cand) + "?interval=1d&range=1d"
                    val json = getJson(url)
                    val chart = json.optJSONObject("chart")
                    if (chart == null || chart.optJSONObject("error") != null) continue
                    val meta = chart.optJSONArray("result")?.optJSONObject(0)?.optJSONObject("meta") ?: continue
                    val price = meta.optDouble("regularMarketPrice", Double.NaN)
                    if (price.isNaN() || price <= 0.0) continue
                    val prev = listOf("chartPreviousClose", "previousClose")
                        .map { meta.optDouble(it, Double.NaN) }
                        .firstOrNull { !it.isNaN() } ?: Double.NaN
                    val change = if (!prev.isNaN() && prev > 0.0) (price - prev) / prev * 100.0 else Double.NaN
                    val idx = out.indexOfFirst { it.id == h.id }
                    if (idx >= 0) {
                        out[idx] = PortfolioCore.applyPrice(out[idx], price, change, now)
                        updated++
                    }
                    done = true
                    break
                } catch (_: Throwable) {
                }
            }
            if (!done) failed.add(h.symbol)
        }

        return PriceUpdate(out, updated, failed.distinct(), note)
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "summary" }
        return try {
            when (action) {
                "add", "buy", "new" -> add(ctx, args)
                "update", "edit", "set" -> update(ctx, args)
                "remove", "delete", "del", "sell" -> remove(ctx, args)
                "list", "all", "holdings" -> list(ctx, args)
                "summary", "refresh", "value", "pnl" -> summary(ctx, args)
                "allocation", "alloc", "split" -> allocation(ctx)
                "clear", "reset", "wipe" -> clear(ctx, args)
                "status", "info" -> status(ctx)
                else -> fail("Unknown portfolio action: $action. Use add, update, remove, list, summary, allocation, clear or status.")
            }
        } catch (t: Throwable) {
            fail("Portfolio failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun add(ctx: Context, args: JSONObject): JSONObject {
        val holdings = load(ctx)
        val qty = when {
            args.has("quantity") -> args.optDouble("quantity", Double.NaN)
            args.has("qty") -> args.optDouble("qty", Double.NaN)
            else -> Double.NaN
        }
        val avgPrice = when {
            args.has("avg_price") -> args.optDouble("avg_price", Double.NaN)
            args.has("avgPrice") -> args.optDouble("avgPrice", Double.NaN)
            args.has("buy_price") -> args.optDouble("buy_price", Double.NaN)
            args.has("price") -> args.optDouble("price", Double.NaN)
            else -> Double.NaN
        }
        val draft = PortfolioCore.Draft(
            symbol = provided(args, "symbol", "ticker", "coin"),
            name = args.optString("name").trim(),
            type = args.optString("type").trim(),
            quantity = qty,
            avgPrice = avgPrice,
            currency = args.optString("currency").trim(),
            notes = args.optString("notes").trim().ifEmpty { args.optString("note").trim() }
        )
        val now = System.currentTimeMillis()
        val res = PortfolioCore.add(holdings, draft, now)
        if (!res.ok || res.holding == null) return fail(res.error)
        save(ctx, res.holdings)
        val h = res.holding
        return ok(
            "Portfolio me add ho gaya: ${h.symbol} (${h.type}) — ${qtyText(h.quantity)} qty @ avg ${money(h.avgPrice, h.currency)} (id ${h.id}).\n" +
                "'portfolio action=summary' bolo latest price aur P&L dekhne ke liye."
        ) {
            put("id", h.id)
            put("count", res.holdings.size)
            put("holding", holdingToJson(h))
        }
    }

    private fun update(ctx: Context, args: JSONObject): JSONObject {
        val holdings = load(ctx)
        val key = keyArg(args)
        if (key.isEmpty()) return fail("Kis holding ko update karna hai? id ya symbol do.")
        val hasQty = args.has("quantity") || args.has("qty")
        val hasAvg = args.has("avg_price") || args.has("avgPrice") || args.has("buy_price") || args.has("price")
        val hasType = args.has("type")
        val hasName = args.has("name")
        val hasCurrency = args.has("currency")
        val hasNotes = args.has("notes") || args.has("note")
        if (!hasQty && !hasAvg && !hasType && !hasName && !hasCurrency && !hasNotes) {
            return fail("Kya update karna hai batao: quantity/qty, avg_price, type, name, currency ya notes.")
        }
        val quantity = if (hasQty) {
            if (args.has("quantity")) args.optDouble("quantity", Double.NaN) else args.optDouble("qty", Double.NaN)
        } else null
        val avgPrice = if (hasAvg) {
            when {
                args.has("avg_price") -> args.optDouble("avg_price", Double.NaN)
                args.has("avgPrice") -> args.optDouble("avgPrice", Double.NaN)
                args.has("buy_price") -> args.optDouble("buy_price", Double.NaN)
                else -> args.optDouble("price", Double.NaN)
            }
        } else null
        val changes = PortfolioCore.Changes(
            name = if (hasName) args.optString("name") else null,
            type = if (hasType) args.optString("type") else null,
            quantity = quantity,
            avgPrice = avgPrice,
            currency = if (hasCurrency) args.optString("currency") else null,
            notes = if (hasNotes) args.optString("notes").ifEmpty { args.optString("note") } else null
        )
        val res = PortfolioCore.update(holdings, key, changes, System.currentTimeMillis())
        if (!res.ok || res.holding == null) return fail(res.error)
        save(ctx, res.holdings)
        val h = res.holding
        val changed = listOfNotNull(
            "quantity".takeIf { hasQty }, "avg_price".takeIf { hasAvg }, "type".takeIf { hasType },
            "name".takeIf { hasName }, "currency".takeIf { hasCurrency }, "notes".takeIf { hasNotes }
        ).joinToString(", ")
        return ok(
            "Holding update ho gayi: ${h.symbol} (id ${h.id}). Changed: $changed.\n" +
                "${qtyText(h.quantity)} qty @ avg ${money(h.avgPrice, h.currency)}."
        ) {
            put("id", h.id)
            put("holding", holdingToJson(h))
        }
    }

    private fun remove(ctx: Context, args: JSONObject): JSONObject {
        val holdings = load(ctx)
        val key = keyArg(args)
        val res = PortfolioCore.remove(holdings, key)
        if (!res.ok || res.holding == null) return fail(res.error)
        save(ctx, res.holdings)
        val h = res.holding
        return ok("Portfolio se remove ho gaya: ${h.symbol} (${h.type}, ${qtyText(h.quantity)} qty, id ${h.id}).") {
            put("removed_id", h.id)
            put("count", res.holdings.size)
        }
    }

    private fun holdingLines(holdings: List<PortfolioCore.Holding>): List<String> =
        holdings.mapIndexed { i, h ->
            val inv = PortfolioCore.invested(h)
            val valNow = PortfolioCore.effectiveValue(h)
            val pnl = valNow - inv
            val pnlPct = if (inv > 0.0) pnl / inv * 100.0 else 0.0
            val sb = StringBuilder()
            sb.append("${i + 1}. ${h.symbol} (${PortfolioCore.TYPE_LABELS[h.type] ?: h.type})")
            if (!h.name.equals(h.symbol, ignoreCase = true)) sb.append(" — ${h.name}")
            sb.append("\n   ${qtyText(h.quantity)} qty @ avg ${money(h.avgPrice, h.currency)} · ")
            if (h.lastPrice > 0.0) {
                sb.append("LTP ${money(h.lastPrice, h.currency)}")
                if (!h.dayChangePct.isNaN()) sb.append(" (day ${pct(h.dayChangePct)})")
                sb.append(" · value ${money(valNow, h.currency)} · P&L ${money(pnl, h.currency)} (${pct(pnlPct)})")
            } else {
                sb.append("price update nahi (avg price par valued: ${money(valNow, h.currency)})")
            }
            sb.append(" · id ${h.id}")
            if (h.notes.isNotEmpty()) sb.append(" · note: ${h.notes}")
            sb.toString()
        }

    private fun sortedForList(holdings: List<PortfolioCore.Holding>): List<PortfolioCore.Holding> =
        holdings.sortedWith(compareBy<PortfolioCore.Holding> { it.type }.thenBy { it.symbol })

    private fun list(ctx: Context, args: JSONObject): JSONObject {
        val holdings = load(ctx)
        if (holdings.isEmpty()) {
            return ok("Portfolio khali hai. 'portfolio action=add symbol=RELIANCE type=stock qty=10 avg_price=2500' se holding add karo.") {
                put("count", 0)
                put("holdings", JSONArray())
            }
        }
        val limit = args.optInt("limit", 50).coerceIn(1, 100)
        val sorted = sortedForList(holdings)
        val shown = sorted.take(limit)
        val lines = mutableListOf("Portfolio holdings (${holdings.size} total, ${shown.size} shown, cached prices):")
        lines.addAll(holdingLines(shown))
        if (holdings.size > shown.size) lines.add("... aur ${holdings.size - shown.size} holdings hain. limit badhao.")
        val arr = JSONArray()
        shown.forEach { h ->
            arr.put(holdingToJson(h).put("effective_price", PortfolioCore.effectivePrice(h))
                .put("value", PortfolioCore.effectiveValue(h)).put("invested", PortfolioCore.invested(h)))
        }
        return ok(lines.joinToString("\n")) {
            put("count", holdings.size)
            put("shown", shown.size)
            put("holdings", arr)
        }
    }

    private fun summary(ctx: Context, args: JSONObject): JSONObject {
        var holdings = load(ctx)
        if (holdings.isEmpty()) {
            return ok("Portfolio khali hai. Pehle holding add karo: portfolio action=add symbol=... qty=... avg_price=...") {
                put("count", 0)
                put("invested", 0.0)
                put("current", 0.0)
                put("pnl", 0.0)
                put("pnl_pct", 0.0)
            }
        }
        val refresh = args.optBoolean("refresh", true)
        var priceNote = ""
        if (refresh) {
            val upd = refreshPrices(holdings, System.currentTimeMillis())
            holdings = upd.holdings
            if (upd.updated > 0) save(ctx, holdings)
            priceNote = when {
                upd.note.isNotEmpty() -> upd.note + (if (upd.failed.isNotEmpty()) " Failed: ${upd.failed.joinToString(", ")}." else "")
                upd.failed.isNotEmpty() -> "Price update fail: ${upd.failed.joinToString(", ")} (purani/avg price use ho rahi hai)."
                else -> ""
            }
        }
        val t = PortfolioCore.totals(holdings)
        val currency = holdings.first().currency
        val mixed = holdings.map { it.currency }.distinct().size > 1
        val lines = mutableListOf<String>()
        lines.add("Portfolio summary (${holdings.size} holdings · ${t.priced} priced, ${t.unpriced} unpriced):")
        lines.add("Invested: ${money(t.invested, currency)} · Current: ${money(t.current, currency)}")
        lines.add("P&L: ${money(t.pnl, currency)} (${pct(t.pnlPct)})" + (if (t.dayChangePct != null) " · Day change (weighted): ${pct(t.dayChangePct)}" else ""))
        val byType = PortfolioCore.typeAllocation(holdings)
        if (byType.isNotEmpty()) {
            lines.add("Allocation by type:")
            for (a in byType) {
                lines.add("- ${PortfolioCore.TYPE_LABELS[a.label] ?: a.label}: ${money(a.value, currency)} (${String.format(Locale.US, "%.1f", a.pct)}%)")
            }
        }
        if (mixed) lines.add("Note: holdings alag-alag currencies me hain; totals bina conversion ke jode gaye hain.")
        if (priceNote.isNotEmpty()) lines.add(priceNote)
        if (!refresh) lines.add("Cached prices use hue (refresh=false). Latest prices ke liye refresh=true ya action=summary.")
        if (t.unpriced > 0) lines.add("${t.unpriced} holding(s) ka live price nahi mila; unke liye avg price use hui.")
        return ok(lines.joinToString("\n")) {
            put("count", holdings.size)
            put("priced", t.priced)
            put("unpriced", t.unpriced)
            put("invested", t.invested)
            put("current", t.current)
            put("pnl", t.pnl)
            put("pnl_pct", t.pnlPct)
            if (t.dayChangePct != null) put("day_change_pct", t.dayChangePct)
            put("currency", currency)
        }
    }

    private fun allocation(ctx: Context): JSONObject {
        val holdings = load(ctx)
        if (holdings.isEmpty()) {
            return ok("Portfolio khali hai; allocation ke liye holdings add karo.") {
                put("count", 0)
            }
        }
        val currency = holdings.first().currency
        val bySymbol = PortfolioCore.allocation(holdings)
        val byType = PortfolioCore.typeAllocation(holdings)
        val lines = mutableListOf<String>()
        lines.add("Portfolio allocation (effective values, cached prices):")
        lines.add("By holding:")
        val symArr = JSONArray()
        for (a in bySymbol) {
            lines.add("- ${a.label}: ${money(a.value, currency)} (${String.format(Locale.US, "%.1f", a.pct)}%)")
            symArr.put(JSONObject().put("label", a.label).put("value", a.value).put("pct", a.pct))
        }
        lines.add("By type:")
        val typeArr = JSONArray()
        for (a in byType) {
            val label = PortfolioCore.TYPE_LABELS[a.label] ?: a.label
            lines.add("- $label: ${money(a.value, currency)} (${String.format(Locale.US, "%.1f", a.pct)}%)")
            typeArr.put(JSONObject().put("type", a.label).put("label", label).put("value", a.value).put("pct", a.pct))
        }
        if (holdings.map { it.currency }.distinct().size > 1) {
            lines.add("Note: mixed currencies; values bina conversion ke hain.")
        }
        return ok(lines.joinToString("\n")) {
            put("count", bySymbol.size)
            put("by_symbol", symArr)
            put("by_type", typeArr)
        }
    }

    private fun clear(ctx: Context, args: JSONObject): JSONObject {
        if (!args.optBoolean("confirm", false)) {
            return fail("Poora portfolio delete karne ke liye confirm=true bhejo. Ye wapas nahi aayega.")
        }
        val holdings = load(ctx)
        save(ctx, emptyList())
        return ok("Portfolio clear ho gaya (${holdings.size} holdings delete).") {
            put("deleted", holdings.size)
            put("count", 0)
        }
    }

    private fun status(ctx: Context): JSONObject {
        val holdings = load(ctx)
        val t = PortfolioCore.totals(holdings)
        val byType = holdings.groupingBy { it.type }.eachCount()
        val lines = mutableListOf<String>()
        lines.add("Portfolio: ${holdings.size} holdings (${t.priced} priced, ${t.unpriced} unpriced)")
        if (byType.isNotEmpty()) {
            lines.add("Types: " + byType.entries.joinToString(" · ") { "${PortfolioCore.TYPE_LABELS[it.key] ?: it.key}: ${it.value}" })
        }
        lines.add("Storage: on-device SharedPreferences (nova_portfolio)")
        lines.add("Prices: crypto CoinGecko · stocks/mutual funds Yahoo Finance (.NS/.BO fallback for INR)")
        lines.add("Actions: add, update, remove, list, summary, allocation, clear, status")
        return ok(lines.joinToString("\n")) {
            put("count", holdings.size)
            put("priced", t.priced)
            put("unpriced", t.unpriced)
        }
    }
}
