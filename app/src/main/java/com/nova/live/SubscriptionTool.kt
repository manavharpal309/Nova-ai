package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

object SubscriptionStore {
    private const val MAX_SUBS = 100

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun load(ctx: Context): MutableList<JSONObject> {
        val raw = try {
            Prefs.get(ctx).getString(Prefs.KEY_SUBSCRIPTIONS, "[]")
        } catch (_: Throwable) {
            "[]"
        }
        val arr = try {
            JSONArray(raw ?: "[]")
        } catch (_: Throwable) {
            JSONArray()
        }
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    private fun save(ctx: Context, items: List<JSONObject>) {
        val arr = JSONArray()
        items.take(MAX_SUBS).forEach { arr.put(it) }
        Prefs.get(ctx).edit().putString(Prefs.KEY_SUBSCRIPTIONS, arr.toString()).apply()
    }

    private fun money(value: Double): String = "Rs " + String.format(Locale.US, "%,.2f", value)

    private fun parseAmount(raw: String): Double? {
        val cleaned = raw.trim()
            .replace(",", "")
            .replace("₹", "")
            .replace("rs.", "", ignoreCase = true)
            .replace("rs", "", ignoreCase = true)
            .replace("inr", "", ignoreCase = true)
            .trim()
        return cleaned.toDoubleOrNull()
    }

    private fun amountOf(args: JSONObject): Double? {
        if (args.has("amount")) {
            val d = args.optDouble("amount", Double.NaN)
            if (!d.isNaN()) return d
            parseAmount(args.optString("amount"))?.let { return it }
        }
        return null
    }

    private fun findIndex(items: List<JSONObject>, args: JSONObject): Int {
        val id = args.optString("id").trim()
        val name = args.optString("name").trim().ifEmpty { args.optString("service").trim() }
        if (id.isNotEmpty()) {
            val byId = items.indexOfFirst { it.optString("id").trim().equals(id, ignoreCase = true) }
            if (byId >= 0) return byId
        }
        if (name.isNotEmpty()) {
            val exact = items.indexOfFirst { it.optString("name").trim().equals(name, ignoreCase = true) }
            if (exact >= 0) return exact
            return items.indexOfFirst { it.optString("name").trim().contains(name, ignoreCase = true) }
        }
        return -1
    }

    private fun totals(items: List<JSONObject>): Pair<Double, Double> {
        var monthly = 0.0
        var yearly = 0.0
        for (item in items) {
            val amount = item.optDouble("amount", 0.0)
            val cycle = item.optString("cycle", "monthly")
            monthly += SubscriptionCore.monthlyEquivalent(amount, cycle)
            yearly += SubscriptionCore.yearlyEquivalent(amount, cycle)
        }
        return monthly to yearly
    }

    private fun itemLine(item: JSONObject, now: Long): String {
        val cycle = SubscriptionCore.normalizeCycle(item.optString("cycle", "monthly")) ?: "monthly"
        val due = item.optLong("next_due", 0L)
        val dueText = if (due > 0L) {
            val days = SubscriptionCore.daysUntil(due, now)
            "next ${SubscriptionCore.formatDate(due)} (${SubscriptionCore.dueLabel(days)})"
        } else {
            "due date set nahi"
        }
        val id = item.optString("id").trim()
        return "${item.optString("name")}: ${money(item.optDouble("amount", 0.0))} · $cycle · $dueText" +
            if (id.isNotEmpty()) " [${id}]" else ""
    }

    fun briefLine(ctx: Context): String {
        val items = load(ctx)
        if (items.isEmpty()) return ""
        val (monthly, yearly) = totals(items)
        return "Subscriptions: ${items.size} active · ${money(monthly)}/month · ${money(yearly)}/year"
    }

    fun add(ctx: Context, args: JSONObject): JSONObject {
        val name = args.optString("name").trim().ifEmpty { args.optString("service").trim() }
        if (name.isEmpty()) {
            return fail("Subscription ka naam chahiye. Example: expenses action=sub_add name=Netflix amount=649 cycle=monthly next_due=2027-01-05")
        }
        val amount = amountOf(args)
            ?: return fail("amount chahiye (0 se bada). Example: expenses action=sub_add name=Netflix amount=649 cycle=monthly")
        if (amount <= 0.0 || amount > 100_000_000.0) {
            return fail("amount 0 se bada aur 10 crore se kam hona chahiye.")
        }
        val cycleRaw = args.optString("cycle").trim().ifEmpty { args.optString("billing_cycle").trim() }
        val cycle = SubscriptionCore.normalizeCycle(cycleRaw)
            ?: return fail("cycle weekly, monthly, quarterly, halfyearly ya yearly hona chahiye.")
        val now = System.currentTimeMillis()
        val dueRaw = args.optString("next_due").trim().ifEmpty { args.optString("due").trim() }
        val nextDue = if (dueRaw.isEmpty()) {
            SubscriptionCore.addCycle(now, cycle)
        } else {
            SubscriptionCore.parseDue(dueRaw, cycle, now)
                ?: return fail("next_due samajh nahi aaya. Format: 2027-01-05, din 1-31, today ya tomorrow.")
        }
        val reminderDays = args.optInt("reminder_days", 3).coerceIn(0, 30)
        val category = args.optString("category").trim().lowercase(Locale.ROOT).ifEmpty { "subscription" }
        val items = load(ctx)
        val existing = items.firstOrNull { it.optString("name").trim().equals(name, ignoreCase = true) }
        if (existing == null && items.size >= MAX_SUBS) {
            return fail("Max $MAX_SUBS subscriptions. Pehle kuch remove karo: expenses action=sub_remove name=...")
        }
        val item = existing ?: JSONObject()
            .put("id", "sub" + UUID.randomUUID().toString().replace("-", "").take(8))
            .put("created_at", now)
        item.put("name", name.take(60))
        item.put("amount", amount)
        item.put("cycle", cycle)
        item.put("next_due", nextDue)
        item.put("reminder_days", reminderDays)
        item.put("category", category)
        item.put("updated_at", now)
        if (existing == null) items.add(item)
        save(ctx, items)
        val verb = if (existing == null) "add" else "update"
        val days = SubscriptionCore.daysUntil(nextDue, now)
        return ok("Subscription $verb ho gaya: $name ${money(amount)} · $cycle · next due ${SubscriptionCore.formatDate(nextDue)} (${SubscriptionCore.dueLabel(days)}).")
    }

    fun list(ctx: Context, args: JSONObject): JSONObject {
        val items = load(ctx).sortedBy { it.optLong("next_due", Long.MAX_VALUE) }
        if (items.isEmpty()) {
            return ok("Koi subscription track nahi ho raha. Add karne ke liye bolo: \"Netflix 649 monthly subscription add karo\" (expenses action=sub_add name=Netflix amount=649 cycle=monthly).")
        }
        val now = System.currentTimeMillis()
        val limit = args.optInt("limit", 30).coerceIn(1, 100)
        val sb = StringBuilder("Subscriptions (${items.size}):\n")
        for (item in items.take(limit)) sb.append("- ").append(itemLine(item, now)).append('\n')
        if (items.size > limit) sb.append("... +").append(items.size - limit).append(" more\n")
        val (monthly, yearly) = totals(items)
        sb.append("Total: ").append(money(monthly)).append("/month · ").append(money(yearly)).append("/year")
        return ok(sb.toString())
    }

    fun addOrListFallback(ctx: Context, args: JSONObject): JSONObject =
        if (args.has("name") || args.has("service") || args.has("amount")) add(ctx, args) else list(ctx, args)

    fun summary(ctx: Context, args: JSONObject): JSONObject {
        val items = load(ctx)
        if (items.isEmpty()) {
            return ok("Koi subscription track nahi ho raha. Add karne ke liye bolo: \"Netflix 649 monthly subscription add karo\".")
        }
        val now = System.currentTimeMillis()
        val (monthly, yearly) = totals(items)
        val overdue = items.count { it.optLong("next_due", 0L) > 0L && SubscriptionCore.daysUntil(it.optLong("next_due", 0L), now) < 0L }
        val week = items.count {
            val due = it.optLong("next_due", 0L)
            due > 0L && SubscriptionCore.daysUntil(due, now) in 0L..7L
        }
        val top = items.sortedByDescending { SubscriptionCore.monthlyEquivalent(it.optDouble("amount", 0.0), it.optString("cycle", "monthly")) }
            .first()
        val sb = StringBuilder()
        sb.append("Subscriptions summary:\n")
        sb.append("Active: ").append(items.size).append('\n')
        sb.append("Monthly total: ").append(money(monthly)).append(" (yearly ").append(money(yearly)).append(")\n")
        sb.append("Due in next 7 days: ").append(week)
        if (overdue > 0) sb.append(" · Overdue: ").append(overdue)
        sb.append('\n')
        sb.append("Biggest: ").append(itemLine(top, now))
        return ok(sb.toString())
    }

    fun due(ctx: Context, args: JSONObject): JSONObject {
        val days = args.optInt("days", 7).coerceIn(0, 365)
        val now = System.currentTimeMillis()
        val cutoff = now + days * 86_400_000L
        val items = load(ctx)
            .filter { it.optLong("next_due", Long.MAX_VALUE) <= cutoff }
            .sortedBy { it.optLong("next_due", Long.MAX_VALUE) }
        if (items.isEmpty()) {
            return ok("Agle $days din me koi subscription due nahi hai.")
        }
        val sb = StringBuilder("Subscriptions due in next $days days (${items.size}):\n")
        var total = 0.0
        for (item in items) {
            sb.append("- ").append(itemLine(item, now)).append('\n')
            total += item.optDouble("amount", 0.0)
        }
        sb.append("Total due amount: ").append(money(total))
        return ok(sb.toString())
    }

    fun paid(ctx: Context, args: JSONObject): JSONObject {
        val items = load(ctx)
        val idx = findIndex(items, args)
        if (idx < 0) return fail("Subscription nahi mila. expenses action=sub_list se list dekho.")
        val item = items[idx]
        val cycle = SubscriptionCore.normalizeCycle(item.optString("cycle", "monthly")) ?: "monthly"
        val now = System.currentTimeMillis()
        var due = item.optLong("next_due", 0L).takeIf { it > 0L } ?: now
        if (due <= now) {
            var guard = 0
            while (due <= now && guard < 400) {
                due = SubscriptionCore.addCycle(due, cycle)
                guard++
            }
        } else {
            due = SubscriptionCore.addCycle(due, cycle)
        }
        item.put("next_due", due).put("updated_at", now)
        save(ctx, items)
        val days = SubscriptionCore.daysUntil(due, now)
        return ok("${item.optString("name")} paid mark ho gaya. New due: ${SubscriptionCore.formatDate(due)} (${SubscriptionCore.dueLabel(days)}).")
    }

    fun remove(ctx: Context, args: JSONObject): JSONObject {
        val items = load(ctx)
        val idx = findIndex(items, args)
        if (idx < 0) return fail("Subscription nahi mila. expenses action=sub_list se list dekho.")
        val removed = items.removeAt(idx)
        save(ctx, items)
        return ok("Subscription remove ho gaya: ${removed.optString("name")} [${removed.optString("id")}].")
    }

    fun clear(ctx: Context): JSONObject {
        save(ctx, emptyList())
        return ok("Saare subscriptions clear ho gaye (transactions aur budget waisi hi rahengi).")
    }
}
