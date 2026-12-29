package com.nova.live

import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

object LiveRatesTool {

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun run(args: JSONObject): JSONObject {
        val type = args.optString("type").trim().lowercase()
        return when (type) {
            "currency", "forex", "exchange", "exchange_rate", "exchange_rates" -> currency(args)
            "crypto", "coin", "coins", "cryptocurrency" -> crypto(args)
            "stock", "stocks", "share", "shares", "index", "indices" -> stock(args)
            "" -> fail("type is required: currency, crypto or stock")
            else -> fail("Unknown type: $type. Use currency, crypto or stock.")
        }
    }

    private fun getJson(url: String): JSONObject {
        val request = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
                    "(KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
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

    private fun fmt(value: Double): String {
        if (value.isNaN() || value.isInfinite()) return "?"
        return when {
            abs(value) >= 1000 -> {
                val nf = NumberFormat.getNumberInstance(Locale.US)
                nf.minimumFractionDigits = 2
                nf.maximumFractionDigits = 2
                nf.format(value)
            }
            abs(value) >= 1 -> String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
            abs(value) == 0.0 -> "0"
            else -> String.format(Locale.US, "%.8f", value).trimEnd('0').trimEnd('.')
        }
    }

    private fun currency(args: JSONObject): JSONObject {
        return try {
            val amount = args.optDouble("amount", 1.0).let {
                if (it.isNaN() || it.isInfinite() || it <= 0.0) 1.0 else it
            }
            val from = args.optString("from").trim().uppercase().ifEmpty { "USD" }
            if (!Regex("^[A-Z]{3}$").matches(from)) {
                return fail("Invalid source currency: $from. Use a 3-letter code like USD, INR, EUR.")
            }
            val defaultTo = if (from == "INR") "USD" else "INR"
            val toRaw = args.optString("to").trim().ifEmpty { defaultTo }
            val targets = toRaw.uppercase()
                .split(Regex("[,\\s]+"))
                .filter { it.isNotEmpty() }
                .distinct()
                .take(10)
            if (targets.isEmpty()) return fail("No target currency provided")
            for (t in targets) {
                if (!Regex("^[A-Z]{3}$").matches(t)) {
                    return fail("Invalid target currency: $t. Use 3-letter codes like INR, USD, EUR.")
                }
            }
            val json = getJson("https://open.er-api.com/v6/latest/$from")
            if (json.optString("result") != "success") {
                val err = json.optString("error-type")
                return fail(
                    "Exchange rates unavailable for $from" +
                        if (err.isNotBlank()) " ($err)" else ""
                )
            }
            val rates = json.optJSONObject("rates") ?: return fail("Exchange rate data missing")
            val lines = mutableListOf<String>()
            for (t in targets) {
                if (t == from) {
                    lines.add("${fmt(amount)} $from = ${fmt(amount)} $t")
                    continue
                }
                val rate = rates.optDouble(t, Double.NaN)
                if (rate.isNaN()) {
                    lines.add("$t: rate not available")
                    continue
                }
                lines.add("${fmt(amount)} $from = ${fmt(amount * rate)} $t (1 $from = ${fmt(rate)} $t)")
            }
            val updated = json.optString("time_last_update_utc").trim()
            val sb = StringBuilder()
            sb.append("Exchange rates")
            if (updated.isNotEmpty()) sb.append(" (").append(updated).append(")")
            sb.append(":\n").append(lines.joinToString("\n"))
            ok(sb.toString())
        } catch (t: Throwable) {
            fail("Currency rates failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    internal val COIN_IDS = mapOf(
        "btc" to "bitcoin", "bitcoin" to "bitcoin",
        "eth" to "ethereum", "ethereum" to "ethereum",
        "sol" to "solana", "solana" to "solana",
        "doge" to "dogecoin", "dogecoin" to "dogecoin",
        "xrp" to "ripple", "ripple" to "ripple",
        "ada" to "cardano", "cardano" to "cardano",
        "bnb" to "binancecoin", "binancecoin" to "binancecoin", "binance" to "binancecoin",
        "usdt" to "tether", "tether" to "tether",
        "trx" to "tron", "tron" to "tron",
        "dot" to "polkadot", "polkadot" to "polkadot",
        "ltc" to "litecoin", "litecoin" to "litecoin",
        "shib" to "shiba-inu", "shiba" to "shiba-inu",
        "matic" to "matic-network", "polygon" to "matic-network",
        "avax" to "avalanche-2", "avalanche" to "avalanche-2",
        "link" to "chainlink", "chainlink" to "chainlink",
        "atom" to "cosmos", "cosmos" to "cosmos",
        "xlm" to "stellar", "stellar" to "stellar",
        "uni" to "uniswap", "uniswap" to "uniswap"
    )

    private fun crypto(args: JSONObject): JSONObject {
        return try {
            val rawCoins = args.optString("coins").trim().ifEmpty { "bitcoin, ethereum" }
            val vs = args.optString("currency").trim().lowercase().ifEmpty { "inr,usd" }
                .split(Regex("[,\\s]+"))
                .filter { it.isNotEmpty() }
                .distinct()
                .take(5)
            if (vs.isEmpty()) return fail("No target currency provided")
            val tokens = rawCoins.lowercase()
                .split(Regex("[,\\s]+"))
                .filter { it.isNotEmpty() }
                .take(10)
            val idMap = LinkedHashMap<String, String>()
            for (token in tokens) {
                val id = COIN_IDS[token] ?: token
                idMap.putIfAbsent(id, token)
            }
            if (idMap.isEmpty()) return fail("Provide coin names, e.g. bitcoin, ethereum, solana")
            val ids = idMap.keys.joinToString(",")
            val url = "https://api.coingecko.com/api/v3/simple/price" +
                "?ids=${Uri.encode(ids)}" +
                "&vs_currencies=${Uri.encode(vs.joinToString(","))}" +
                "&include_24hr_change=true"
            val json = getJson(url)
            val lines = mutableListOf<String>()
            for ((id, token) in idMap) {
                val o = json.optJSONObject(id)
                if (o == null) {
                    lines.add("$token: not found on CoinGecko")
                    continue
                }
                val priceParts = mutableListOf<String>()
                for (c in vs) {
                    val price = o.optDouble(c, Double.NaN)
                    if (price.isNaN()) continue
                    val change = o.optDouble("${c}_24h_change", Double.NaN)
                    val changeText = if (!change.isNaN()) {
                        val sign = if (change >= 0) "+" else ""
                        " (${sign}${String.format(Locale.US, "%.2f", change)}% 24h)"
                    } else {
                        ""
                    }
                    priceParts.add("${fmt(price)} ${c.uppercase()}$changeText")
                }
                if (priceParts.isEmpty()) {
                    lines.add("$token: price not available in ${vs.joinToString(",").uppercase()}")
                } else {
                    val label = id.replaceFirstChar { it.uppercase() }
                    lines.add("$label: ${priceParts.joinToString(" | ")}")
                }
            }
            ok("Crypto prices:\n" + lines.joinToString("\n"))
        } catch (t: Throwable) {
            fail("Crypto prices failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    internal val SYMBOL_ALIASES = mapOf(
        "nifty" to "^NSEI", "nifty50" to "^NSEI", "nifty 50" to "^NSEI",
        "sensex" to "^BSESN",
        "banknifty" to "^NSEBANK", "bank nifty" to "^NSEBANK",
        "dow" to "^DJI", "dowjones" to "^DJI", "dow jones" to "^DJI",
        "nasdaq" to "^IXIC",
        "s&p500" to "^GSPC", "sp500" to "^GSPC", "s&p 500" to "^GSPC"
    )

    private fun stock(args: JSONObject): JSONObject {
        return try {
            val raw = args.optString("symbols").trim()
            if (raw.isEmpty()) {
                return fail("Provide stock symbols, for example RELIANCE.NS, TCS.NS, AAPL or ^NSEI")
            }
            val entries = raw.split(",").map { it.trim() }.filter { it.isNotEmpty() }.take(8)
            val lines = mutableListOf<String>()
            for (entry in entries) {
                val sym = SYMBOL_ALIASES[entry.lowercase()] ?: entry.uppercase().replace(" ", "")
                try {
                    val url = "https://query1.finance.yahoo.com/v8/finance/chart/" +
                        Uri.encode(sym) + "?interval=1d&range=1d"
                    val json = getJson(url)
                    val chart = json.optJSONObject("chart")
                    if (chart == null || chart.optJSONObject("error") != null) {
                        lines.add("$entry: not found")
                        continue
                    }
                    val meta = chart.optJSONArray("result")?.optJSONObject(0)?.optJSONObject("meta")
                    if (meta == null) {
                        lines.add("$entry: no data")
                        continue
                    }
                    val price = meta.optDouble("regularMarketPrice", Double.NaN)
                    if (price.isNaN()) {
                        lines.add("$entry: price unavailable")
                        continue
                    }
                    val prev = listOf("chartPreviousClose", "previousClose")
                        .map { meta.optDouble(it, Double.NaN) }
                        .firstOrNull { !it.isNaN() } ?: Double.NaN
                    val currency = meta.optString("currency").trim()
                    val name = meta.optString("shortName").ifBlank { meta.optString("longName") }.trim()
                    val sb = StringBuilder()
                    sb.append(if (name.isNotEmpty()) "$name ($sym)" else sym)
                        .append(": ").append(fmt(price))
                    if (currency.isNotEmpty()) sb.append(" ").append(currency)
                    if (!prev.isNaN() && prev > 0.0) {
                        val diff = price - prev
                        val pct = diff / prev * 100.0
                        val sign = if (diff >= 0) "+" else ""
                        sb.append(" (").append(sign).append(fmt(diff))
                            .append(", ").append(sign)
                            .append(String.format(Locale.US, "%.2f", pct)).append("%)")
                    }
                    lines.add(sb.toString())
                } catch (t: Throwable) {
                    lines.add("$entry: failed (${t.message ?: t.javaClass.simpleName})")
                }
            }
            ok("Stock prices:\n" + lines.joinToString("\n"))
        } catch (t: Throwable) {
            fail("Stock prices failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
