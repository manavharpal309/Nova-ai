package com.nova.live

import android.content.Context
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

object HabitTool {

    private const val DEFAULT_WATER_ADD = 250
    private val DATE_LABEL = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun amountArg(args: JSONObject, key: String): Int? {
        val raw = when {
            args.has(key) -> args.optDouble(key, Double.NaN)
            args.has("ml") -> args.optDouble("ml", Double.NaN)
            else -> Double.NaN
        }
        if (raw.isNaN() || raw.isInfinite()) return null
        return raw.toInt()
    }

    private fun findHabit(data: HabitStore.Data, raw: String): HabitStore.Habit? {
        val q = raw.trim()
        if (q.isEmpty()) return null
        data.habits.firstOrNull { it.id == q }?.let { return it }
        val lower = q.lowercase()
        return data.habits.firstOrNull { it.name.lowercase() == lower }
            ?: data.habits.firstOrNull { it.name.lowercase().contains(lower) }
    }

    private fun waterLine(total: Int, goal: Int): String {
        val pct = if (goal > 0) (total * 100 / goal).coerceAtLeast(0) else 0
        val remaining = (goal - total).coerceAtLeast(0)
        return if (remaining > 0) {
            "Paani: $total/$goal ml ($pct%) — $remaining ml baaki"
        } else {
            "Paani: $total/$goal ml ($pct%) — goal poora ho gaya"
        }
    }

    private fun waterJson(total: Int, goal: Int): JSONObject = JSONObject()
        .put("water_ml", total)
        .put("water_goal_ml", goal)
        .put("water_percent", if (goal > 0) total * 100 / goal else 0)
        .put("water_remaining_ml", (goal - total).coerceAtLeast(0))

    private fun habitsTodayLine(data: HabitStore.Data, today: LocalDate): String {
        if (data.habits.isEmpty()) return "Habits: abhi koi habit add nahi hai."
        val done = data.logs[today.toString()].orEmpty()
        val lines = data.habits.map { h ->
            val isDone = h.id in done
            val streak = HabitStore.streak(data.logs, h.id, today)
            val status = if (isDone) "ho gaya" else "baaki"
            val streakText = if (streak > 0) ", streak $streak din" else ""
            "• ${h.name}: $status$streakText"
        }
        val doneCount = data.habits.count { it.id in done }
        return "Habits ($doneCount/${data.habits.size} done):\n" + lines.joinToString("\n")
    }

    fun summaryText(ctx: Context, data: HabitStore.Data = HabitStore.load(ctx)): String {
        val today = LocalDate.now()
        val total = data.water[today.toString()] ?: 0
        val goal = Prefs.waterGoal(ctx)
        val sb = StringBuilder()
        sb.append(waterLine(total, goal))
        sb.append("\n").append(habitsTodayLine(data, today))
        return sb.toString()
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        return try {
        val action = args.optString("action").trim().lowercase().ifEmpty { "status" }
        val today = LocalDate.now()
        val todayKey = today.toString()
        when (action) {
            "water_add", "drink", "water_drink" -> {
                val amount = amountArg(args, "amount") ?: DEFAULT_WATER_ADD
                if (amount <= 0) return fail("amount ml me positive hona chahiye")
                if (amount > 5000) return fail("Ek baar me 5000 ml se zyada add nahi kar sakte")
                val data = HabitStore.load(ctx)
                val total = (data.water[todayKey] ?: 0) + amount
                data.water[todayKey] = total
                HabitStore.save(ctx, data)
                val goal = Prefs.waterGoal(ctx)
                val msg = "Paani add ho gaya: +$amount ml. " + waterLine(total, goal)
                waterJson(total, goal).put("ok", true).put("result", msg).put("added_ml", amount)
            }
            "water_set" -> {
                val amount = amountArg(args, "amount") ?: return fail("amount ml me do, e.g. 1500")
                if (amount < 0 || amount > 20000) return fail("amount 0 se 20000 ml ke beech hona chahiye")
                val data = HabitStore.load(ctx)
                if (amount == 0) data.water.remove(todayKey) else data.water[todayKey] = amount
                HabitStore.save(ctx, data)
                val goal = Prefs.waterGoal(ctx)
                waterJson(amount, goal).put("ok", true).put("result", "Aaj ka paani set ho gaya. " + waterLine(amount, goal))
            }
            "water_status", "water" -> {
                val data = HabitStore.load(ctx)
                val total = data.water[todayKey] ?: 0
                val goal = Prefs.waterGoal(ctx)
                waterJson(total, goal).put("ok", true).put("result", waterLine(total, goal))
            }
            "water_reset" -> {
                val data = HabitStore.load(ctx)
                data.water.remove(todayKey)
                HabitStore.save(ctx, data)
                val goal = Prefs.waterGoal(ctx)
                waterJson(0, goal).put("ok", true).put("result", "Aaj ka paani reset ho gaya. " + waterLine(0, goal))
            }
            "water_goal" -> {
                val amount = amountArg(args, "amount") ?: return fail("amount ml me do, e.g. 2500")
                if (amount !in 500..10000) return fail("Water goal 500 se 10000 ml ke beech rakho")
                Prefs.get(ctx).edit().putInt(Prefs.KEY_WATER_GOAL, amount).apply()
                val data = HabitStore.load(ctx)
                val total = data.water[todayKey] ?: 0
                waterJson(total, amount).put("ok", true).put("result", "Water goal $amount ml set ho gaya. " + waterLine(total, amount))
            }
            "water_history" -> {
                val days = args.optInt("days", 7).coerceIn(1, 60)
                val data = HabitStore.load(ctx)
                val goal = Prefs.waterGoal(ctx)
                val lines = (0 until days).map { offset ->
                    val day = today.minusDays(offset.toLong())
                    val total = data.water[day.toString()] ?: 0
                    val pct = if (goal > 0) total * 100 / goal else 0
                    "${if (offset == 0) "Aaj" else DATE_LABEL.format(day)}: $total/$goal ml ($pct%)"
                }
                ok("Water history (aakhri $days din):\n" + lines.joinToString("\n"))
            }
            "add", "add_habit", "habit_add" -> {
                val name = args.optString("name").trim()
                if (name.isEmpty()) return fail("Habit ka naam do, e.g. 'Exercise'")
                if (name.length > 60) return fail("Habit ka naam 60 characters se chhota rakho")
                val data = HabitStore.load(ctx)
                if (data.habits.any { it.name.equals(name, ignoreCase = true) }) {
                    return fail("Ye habit pehle se hai: $name")
                }
                var id = "h" + System.currentTimeMillis().toString(36)
                while (data.habits.any { it.id == id }) id += "x"
                data.habits.add(HabitStore.Habit(id, name, System.currentTimeMillis()))
                HabitStore.save(ctx, data)
                ok("Habit add ho gaya: $name. Aaj ka progress dekhne ke liye 'habits status' bolo.")
                    .put("habit_id", id)
            }
            "remove", "remove_habit", "habit_remove", "delete" -> {
                val query = args.optString("name").trim().ifEmpty { args.optString("id").trim() }
                if (query.isEmpty()) return fail("Habit ka naam ya id do")
                val data = HabitStore.load(ctx)
                val target = findHabit(data, query) ?: return fail("Habit nahi mili: $query")
                data.habits.removeAll { it.id == target.id }
                for (set in data.logs.values) set.remove(target.id)
                HabitStore.save(ctx, data)
                ok("Habit remove ho gaya: ${target.name}")
            }
            "list", "habits" -> {
                val data = HabitStore.load(ctx)
                if (data.habits.isEmpty()) {
                    ok("Abhi koi habit add nahi hai. Nova se bolo: 'habit add karo Exercise'.")
                } else {
                    val done = data.logs[todayKey].orEmpty()
                    val lines = data.habits.map { h ->
                        val isDone = h.id in done
                        val streak = HabitStore.streak(data.logs, h.id, today)
                        "• ${h.name}: ${if (isDone) "aaj ho gaya" else "aaj baaki"} (streak $streak din)"
                    }
                    ok("Habits (${data.habits.size}):\n" + lines.joinToString("\n"))
                }
            }
            "done", "mark", "complete", "done_habit" -> {
                val query = args.optString("name").trim().ifEmpty { args.optString("id").trim() }
                if (query.isEmpty()) return fail("Kaunsi habit done mark karni hai? name do")
                val data = HabitStore.load(ctx)
                val target = findHabit(data, query) ?: return fail("Habit nahi mili: $query")
                val set = data.logs.getOrPut(todayKey) { mutableSetOf() }
                val already = target.id in set
                if (!already) {
                    set.add(target.id)
                    HabitStore.save(ctx, data)
                }
                val streak = HabitStore.streak(data.logs, target.id, today)
                val msg = if (already) {
                    "${target.name} aaj pehle se done hai (streak $streak din)."
                } else {
                    "Shabash! ${target.name} aaj done ho gaya (streak $streak din)."
                }
                ok(msg).put("done", true).put("streak", streak)
            }
            "undo", "unmark", "undo_habit" -> {
                val query = args.optString("name").trim().ifEmpty { args.optString("id").trim() }
                if (query.isEmpty()) return fail("Kaunsi habit undo karni hai? name do")
                val data = HabitStore.load(ctx)
                val target = findHabit(data, query) ?: return fail("Habit nahi mili: $query")
                val set = data.logs[todayKey]
                val removed = set?.remove(target.id) == true
                if (removed) {
                    if (set.isEmpty()) data.logs.remove(todayKey)
                    HabitStore.save(ctx, data)
                }
                ok(if (removed) "${target.name} aaj ke liye undo ho gaya." else "${target.name} aaj done nahi tha.")
                    .put("done", false)
            }
            "status", "summary", "today", "progress", "checkin" -> {
                val data = HabitStore.load(ctx)
                val total = data.water[todayKey] ?: 0
                val goal = Prefs.waterGoal(ctx)
                val msg = summaryText(ctx, data)
                waterJson(total, goal).put("ok", true).put("result", msg)
            }
            "history" -> {
                val days = args.optInt("days", 7).coerceIn(1, 60)
                val data = HabitStore.load(ctx)
                val goal = Prefs.waterGoal(ctx)
                val lines = (0 until days).map { offset ->
                    val day = today.minusDays(offset.toLong())
                    val key = day.toString()
                    val total = data.water[key] ?: 0
                    val done = data.logs[key].orEmpty()
                    val doneCount = data.habits.count { it.id in done }
                    val label = if (offset == 0) "Aaj" else DATE_LABEL.format(day)
                    "$label: paani $total/$goal ml, habits $doneCount/${data.habits.size}"
                }
                ok("Habit history (aakhri $days din):\n" + lines.joinToString("\n"))
            }
            "remind", "remind_on", "reminder_on", "set_reminder" -> {
                val existing = Prefs.habitReminderTime(ctx)
                val time = args.optString("time").trim().ifEmpty { existing.ifEmpty { "21:00" } }
                val match = Regex("^(\\d{1,2}):(\\d{2})$").matchEntire(time)
                    ?: return fail("time HH:mm format me do, e.g. 21:00")
                val hour = match.groupValues[1].toIntOrNull() ?: -1
                val minute = match.groupValues[2].toIntOrNull() ?: -1
                if (hour !in 0..23 || minute !in 0..59) return fail("time valid HH:mm hona chahiye, e.g. 21:00")
                val normalized = String.format(Locale.US, "%02d:%02d", hour, minute)
                Prefs.get(ctx).edit().putString(Prefs.KEY_HABIT_REMINDER_TIME, normalized).apply()
                HabitReminderReceiver.schedule(ctx)
                ok("Daily habit & water reminder ON — roz $normalized baje check-in notification aayega (notification permission zaroori hai).")
                    .put("reminder_time", normalized)
            }
            "remind_off", "reminder_off", "disable_reminder" -> {
                Prefs.get(ctx).edit().putString(Prefs.KEY_HABIT_REMINDER_TIME, "").apply()
                HabitReminderReceiver.cancel(ctx)
                ok("Daily habit & water reminder OFF ho gaya.")
            }
            else -> fail("Unknown action: $action. Use status, water_add, water_status, water_goal, add, remove, list, done, undo, history, remind or remind_off.")
        }
        } catch (t: Throwable) {
            fail("Habits failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
