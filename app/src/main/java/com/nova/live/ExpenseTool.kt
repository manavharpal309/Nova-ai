package com.nova.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object ExpenseTool {

    private val DEBIT_WORDS = listOf(
        "debited", "debit", "spent", "paid", "purchase", "withdrawn",
        "withdrawal", "deducted", "sent", "transferred to", "payment of"
    )
    private val CREDIT_WORDS = listOf(
        "credited", "credit", "received", "deposited", "refund", "cashback", "reversal"
    )
    private val SKIP_PHRASES = listOf(
        "will be debited", "will get debited", "will be deducted", "is due",
        "due date", "due on", "minimum amount due", "mandate", "requested for",
        "bill generated", "statement", "declined", "failed", "unsuccessful", "cancelled"
    )
    private val AMOUNT_AFTER = Regex("(?:rs\\.?|inr|₹)\\s*([0-9][0-9,]*(?:\\.[0-9]{1,2})?)", RegexOption.IGNORE_CASE)
    private val AMOUNT_BEFORE = Regex("([0-9][0-9,]*(?:\\.[0-9]{1,2})?)\\s*(?:rs\\.?|inr|₹)", RegexOption.IGNORE_CASE)

    private data class RawSms(val address: String, val body: String, val date: Long)

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun hasSmsPermission(ctx: Context): Boolean = try {
        ctx.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    private fun money(value: Double): String = "Rs " + String.format(Locale.US, "%,.2f", value)

    private fun load(ctx: Context): MutableList<JSONObject> {
        val raw = Prefs.expenseData(ctx)
        val arr = try {
            JSONArray(raw)
        } catch (_: Throwable) {
            JSONArray()
        }
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    private fun save(ctx: Context, items: List<JSONObject>) {
        val arr = JSONArray()
        items.sortedByDescending { it.optLong("at", 0L) }.take(2000).forEach { arr.put(it) }
        Prefs.get(ctx).edit().putString(Prefs.KEY_EXPENSE_DATA, arr.toString()).apply()
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "summary" }
        return try {
            when (action) {
                "scan", "sync" -> {
                    if (!hasSmsPermission(ctx)) {
                        JSONObject().put("ok", false)
                            .put("needs_read_sms_permission", true)
                            .put("error", "Expenses scan ke liye SMS read permission chahiye. Nova ko SMS permission allow karo (prompt khul raha hai), phir dobara bolo.")
                    } else {
                        scan(ctx, args)
                    }
                }
                "summary", "report" -> summary(ctx, args)
                "list", "transactions" -> list(ctx, args)
                "budget" -> budget(ctx, args)
                "clear", "reset" -> clear(ctx)
                "sub_add", "subscription_add" -> SubscriptionStore.add(ctx, args)
                "sub_list", "subscriptions", "subs", "subscription_list" -> SubscriptionStore.list(ctx, args)
                "sub_summary", "subscription_summary" -> SubscriptionStore.summary(ctx, args)
                "sub_due", "sub_upcoming", "subscription_due" -> SubscriptionStore.due(ctx, args)
                "sub_paid", "subscription_paid" -> SubscriptionStore.paid(ctx, args)
                "sub_remove", "subscription_remove" -> SubscriptionStore.remove(ctx, args)
                "sub_clear", "subscription_clear" -> SubscriptionStore.clear(ctx)
                else -> fail("action must be scan, summary, list, budget, clear or sub_add, sub_list, sub_summary, sub_due, sub_paid, sub_remove, sub_clear")
            }
        } catch (t: Throwable) {
            fail("Expenses failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun periodStart(periodRaw: String): Pair<String, Long>? {
        val period = periodRaw.ifEmpty { "month" }
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val date = when (period) {
            "today" -> today
            "week" -> today.minusDays((today.dayOfWeek.value - 1).toLong())
            "month" -> today.withDayOfMonth(1)
            "year" -> today.withDayOfYear(1)
            "all" -> return "all" to 0L
            else -> return null
        }
        return period to date.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    private fun fmtDateTime(ms: Long): String =
        DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.US)
            .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))

    private fun scan(ctx: Context, args: JSONObject): JSONObject {
        val days = args.optInt("days", 45).coerceIn(1, 180)
        val since = System.currentTimeMillis() - days * 86_400_000L
        val messages = readSms(ctx, since)
        val items = load(ctx)
        val keys = items.map { it.optString("key") }.toHashSet()
        var added = 0
        for (sms in messages) {
            val parsed = parseSms(sms) ?: continue
            if (keys.add(parsed.optString("key"))) {
                items.add(parsed)
                added++
            }
        }
        if (added > 0) save(ctx, items)
        return ok(
            "Scanned ${messages.size} SMS (last $days days). $added naye transactions mile. " +
                "Total stored: ${items.size}. Ab expenses action=summary bolo."
        )
    }

    private fun readSms(ctx: Context, since: Long): List<RawSms> {
        val out = mutableListOf<RawSms>()
        val projection = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE)
        ctx.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            projection,
            "${Telephony.Sms.DATE} >= ?",
            arrayOf(since.toString()),
            "${Telephony.Sms.DATE} DESC"
        )?.use { c ->
            val iAddr = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val iBody = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val iDate = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
            while (c.moveToNext() && out.size < 1500) {
                val body = c.getString(iBody)?.trim().orEmpty()
                if (body.isEmpty()) continue
                out.add(RawSms(c.getString(iAddr).orEmpty(), body, c.getLong(iDate)))
            }
        }
        return out
    }

    private fun parseSms(sms: RawSms): JSONObject? {
        val body = sms.body
        val lower = body.lowercase(Locale.ROOT)
        if (lower.contains("otp") || lower.contains("one time password") || lower.contains("verification code") || lower.contains("password")) return null
        if (SKIP_PHRASES.any { lower.contains(it) }) return null
        if (!lower.contains("rs") && !lower.contains("inr") && !lower.contains("₹")) return null
        val amountRaw = AMOUNT_AFTER.find(body)?.groupValues?.get(1)
            ?: AMOUNT_BEFORE.find(body)?.groupValues?.get(1)
            ?: return null
        val amount = amountRaw.replace(",", "").toDoubleOrNull() ?: return null
        if (amount <= 0.0 || amount > 10_000_000.0) return null
        val hasDebit = DEBIT_WORDS.any { lower.contains(it) }
        val hasCredit = CREDIT_WORDS.any { lower.contains(it) }
        val type = when {
            lower.contains("debited") -> "debit"
            lower.contains("credited") -> "credit"
            hasDebit && !hasCredit -> "debit"
            hasCredit && !hasDebit -> "credit"
            hasDebit && hasCredit -> if (CREDIT_WORDS.any { lower.contains("received") || lower.contains("refund") || lower.contains("cashback") }) "credit" else "debit"
            else -> return null
        }
        val merchant = merchantOf(body, type)
        val category = categorize((merchant + " " + body).lowercase(Locale.ROOT))
        val key = "${sms.date}|${amount}|${type}|${body.hashCode()}"
        return JSONObject()
            .put("key", key)
            .put("amount", amount)
            .put("type", type)
            .put("merchant", merchant)
            .put("category", category)
            .put("at", sms.date)
            .put("body", body.take(200))
    }

    private fun merchantOf(body: String, type: String): String {
        val vpa = Regex("[A-Za-z0-9._%+\\-]+@[A-Za-z]{2,}").find(body)?.value.orEmpty()
        val patterns = mutableListOf(
            Regex("(?i)\\b(?:to|towards)\\s+([A-Za-z][A-Za-z0-9&*._'\\- ]{1,40})"),
            Regex("(?i)\\bat\\s+([A-Za-z][A-Za-z0-9&*._'\\- ]{1,40})")
        )
        if (type == "credit") {
            patterns.add(0, Regex("(?i)\\bfrom\\s+([A-Za-z][A-Za-z0-9&*._'\\- ]{1,40})"))
        }
        for (pattern in patterns) {
            val candidate = pattern.find(body)?.groupValues?.get(1)?.trim().orEmpty()
            if (candidate.isEmpty()) continue
            var cleaned = candidate
            val cut = Regex("(?i)\\s+(?:on|using|via|from|for|ref|txn|upi|info|not|if|to|by)\\b").find(cleaned)
            if (cut != null) cleaned = cleaned.substring(0, cut.range.first)
            cleaned = cleaned.trim().trimEnd('.', ',', '-', ':', ';', ' ').trim()
            val lower = cleaned.lowercase(Locale.ROOT)
            if (cleaned.length >= 2 && lower !in GENERIC_WORDS) return cleaned.take(40)
        }
        if (vpa.isNotEmpty()) return vpa.take(40)
        return ""
    }

    private val GENERIC_WORDS = setOf(
        "your", "a/c", "account", "the", "rs", "inr", "upi", "vpa", "bank", "card"
    )

    private fun categorize(haystack: String): String {
        val groups = listOf(
            "food" to listOf("swiggy", "zomato", "dominos", "domino", "pizza", "burger", "kfc", "mcdonald", "restaurant", "cafe", "coffee", "chai", "tea", "blinkit", "zepto", "bigbasket", "grocery", "kirana", "bakery", "food", "eat", "dairy", "instamart", "licious"),
            "travel" to listOf("uber", "ola", "rapido", "irctc", "railway", "train", "bus", "flight", "indigo", "airlines", "makemytrip", "goibibo", "redbus", "metro", "petrol", "diesel", "fuel", "hpcl", "bpcl", "iocl", "toll", "fastag", "parking", "travel"),
            "shopping" to listOf("amazon", "flipkart", "myntra", "ajio", "meesho", "nykaa", "snapdeal", "tatacliq", "store", "mart", "mall", "shop", "lifestyle", "westside", "pantaloons", "decathlon"),
            "bills" to listOf("recharge", "jio", "airtel", "vodafone", "broadband", "electricity", "water bill", "gas", "bescom", "tata power", "adani", "insurance", "emi", "loan", "rent", "postpaid", "dth", "bill"),
            "entertainment" to listOf("netflix", "prime video", "hotstar", "spotify", "youtube", "bookmyshow", "pvr", "inox", "game", "play store", "steam"),
            "health" to listOf("pharmacy", "medical", "hospital", "clinic", "apollo", "pharmeasy", "netmeds", "doctor", "lab", "diagnostic", "1mg", "health"),
            "education" to listOf("school", "college", "course", "udemy", "coursera", "tuition", "fee", "exam", "unacademy", "byju")
        )
        for ((category, words) in groups) {
            if (words.any { haystack.contains(it) }) return category
        }
        if (haystack.contains("vpa") || haystack.contains("upi")) return "transfer"
        return "other"
    }

    private fun monthSpent(items: List<JSONObject>, monthStart: Long): Double =
        items.filter { it.optString("type") == "debit" && it.optLong("at", 0L) >= monthStart }
            .sumOf { it.optDouble("amount", 0.0) }

    private fun summary(ctx: Context, args: JSONObject): JSONObject {
        val periodRaw = args.optString("period").trim().lowercase(Locale.ROOT).ifEmpty { "month" }
        val resolved = periodStart(periodRaw)
            ?: return fail("period must be today, week, month, year or all")
        val (period, start) = resolved
        val all = load(ctx)
        val items = all.filter { it.optLong("at", 0L) >= start }
        if (items.isEmpty()) {
            return ok(
                "Is period ($period) me koi transaction nahi mila. " +
                    if (all.isEmpty()) "Pehle expenses action=scan chalao (SMS permission chahiye)." else "Total saved transactions: ${all.size}."
            )
        }
        val debits = items.filter { it.optString("type") == "debit" }
        val credits = items.filter { it.optString("type") == "credit" }
        val spent = debits.sumOf { it.optDouble("amount", 0.0) }
        val received = credits.sumOf { it.optDouble("amount", 0.0) }
        val sb = StringBuilder()
        sb.append("Expenses summary (").append(period).append("):\n")
        sb.append("Spent: ").append(money(spent)).append(" (").append(debits.size).append(" transactions)\n")
        sb.append("Received/Credits: ").append(money(received)).append('\n')
        sb.append("Net: ").append(if (received - spent < 0) "-" else "").append(money(kotlin.math.abs(received - spent))).append('\n')
        val cats = debits.groupBy { it.optString("category", "other") }
            .mapValues { entry -> entry.value.sumOf { it.optDouble("amount", 0.0) } to entry.value.size }
            .entries.sortedByDescending { it.value.first }
        if (cats.isNotEmpty()) {
            sb.append("By category:\n")
            for ((cat, pair) in cats.take(8)) {
                sb.append("- ").append(cat).append(": ").append(money(pair.first)).append(" (").append(pair.second).append(")\n")
            }
        }
        val budget = Prefs.expenseBudget(ctx)
        if (budget > 0) {
            val monthStart = periodStart("month")?.second ?: 0L
            val spentThisMonth = monthSpent(all, monthStart)
            val remaining = budget - spentThisMonth
            val pct = if (budget > 0) (spentThisMonth / budget * 100).toInt() else 0
            sb.append("Monthly budget: ").append(money(budget.toDouble())).append(" · spent ")
                .append(money(spentThisMonth)).append(" (").append(pct).append("%)\n")
            if (remaining >= 0) {
                sb.append("Budget remaining: ").append(money(remaining))
            } else {
                sb.append("Budget over by: ").append(money(-remaining))
            }
        }
        val subLine = SubscriptionStore.briefLine(ctx)
        if (subLine.isNotEmpty()) sb.append('\n').append(subLine)
        return ok(sb.toString().trim())
    }

    private fun list(ctx: Context, args: JSONObject): JSONObject {
        val periodRaw = args.optString("period").trim().lowercase(Locale.ROOT).ifEmpty { "month" }
        val resolved = periodStart(periodRaw)
            ?: return fail("period must be today, week, month, year or all")
        val (period, start) = resolved
        val type = args.optString("type").trim().lowercase(Locale.ROOT)
        val category = args.optString("category").trim().lowercase(Locale.ROOT)
        val limit = args.optInt("limit", 15).coerceIn(1, 50)
        val items = load(ctx)
            .filter { it.optLong("at", 0L) >= start }
            .filter { type.isEmpty() || type == "all" || it.optString("type") == type }
            .filter { category.isEmpty() || it.optString("category") == category }
            .sortedByDescending { it.optLong("at", 0L) }
        if (items.isEmpty()) return ok("Is filter/period ($period) me koi transaction nahi mila.")
        val lines = mutableListOf<String>()
        val shown = items.take(limit)
        lines.add("Transactions ($period, ${shown.size} of ${items.size}):")
        for (item in shown) {
            val typeLabel = item.optString("type", "debit")
            val merchant = item.optString("merchant")
            lines.add(
                "${fmtDateTime(item.optLong("at", 0L))} · $typeLabel · ${money(item.optDouble("amount", 0.0))} · " +
                    "${item.optString("category", "other")}" + if (merchant.isNotEmpty()) " · $merchant" else ""
            )
        }
        return ok(lines.joinToString("\n"))
    }

    private fun budget(ctx: Context, args: JSONObject): JSONObject {
        val amount = args.optDouble("amount", Double.NaN)
        if (!amount.isNaN()) {
            val value = amount.toInt()
            if (value <= 0) {
                Prefs.get(ctx).edit().putInt(Prefs.KEY_EXPENSE_BUDGET, 0).apply()
                return ok("Monthly budget hata diya.")
            }
            if (amount > 100_000_000.0) return fail("amount bahut bada hai")
            Prefs.get(ctx).edit().putInt(Prefs.KEY_EXPENSE_BUDGET, value).apply()
        } else if (args.has("amount") && args.isNull("amount")) {
            Prefs.get(ctx).edit().putInt(Prefs.KEY_EXPENSE_BUDGET, 0).apply()
            return ok("Monthly budget hata diya.")
        }
        val budget = Prefs.expenseBudget(ctx)
        if (budget <= 0) {
            return ok("Abhi koi monthly budget set nahi hai. expenses action=budget amount=15000 bolo.")
        }
        val all = load(ctx)
        val monthStart = periodStart("month")?.second ?: 0L
        val spent = monthSpent(all, monthStart)
        val remaining = budget - spent
        val pct = (spent / budget * 100).toInt()
        val sb = StringBuilder()
        sb.append("Monthly budget: ").append(money(budget.toDouble())).append('\n')
        sb.append("Spent this month: ").append(money(spent)).append(" (").append(pct).append("%)\n")
        sb.append(if (remaining >= 0) "Remaining: ${money(remaining)}" else "Over budget by: ${money(-remaining)}")
        return ok(sb.toString())
    }

    private fun clear(ctx: Context): JSONObject {
        Prefs.get(ctx).edit().putString(Prefs.KEY_EXPENSE_DATA, "[]").apply()
        return ok("Expense history clear ho gayi (budget setting waisi hi rahegi).")
    }
}
