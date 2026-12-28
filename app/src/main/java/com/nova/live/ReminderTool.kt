package com.nova.live

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ReminderTool {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun run(context: Context, args: JSONObject): JSONObject = try {
        val action = args.optString("action").trim().lowercase().ifEmpty { "list" }
        when (action) {
            "list", "upcoming" -> list(context)
            "cancel", "delete", "remove" -> cancel(context, args)
            "edit", "update", "reschedule" -> edit(context, args)
            else -> fail("Unknown action: $action. Use list, cancel or edit.")
        }
    } catch (t: Throwable) {
        fail("Reminders failed: ${t.message ?: t.javaClass.simpleName}")
    }

    private fun list(context: Context): JSONObject {
        val now = System.currentTimeMillis()
        val items = ReminderStore.all(context).filter { it.triggerAt > now - 60_000L }
        if (items.isEmpty()) return ok("No upcoming reminders.")
        val fmt = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
        val lines = items.map { item ->
            val mins = ((item.triggerAt - now) / 60_000L).coerceAtLeast(0)
            val whenText = if (mins < 60) "in ${mins}m" else "in ${mins / 60}h ${mins % 60}m"
            "#${item.id} — ${item.message} — $whenText (${fmt.format(Date(item.triggerAt))})"
        }
        return ok("Upcoming reminders (${items.size}):\n" + lines.joinToString("\n"))
    }

    private fun findTarget(
        context: Context,
        args: JSONObject
    ): Pair<ReminderStore.Item?, JSONObject?> {
        val id = args.optLong("id", -1L)
        val query = args.optString("query").trim()
        val items = ReminderStore.all(context)
        if (id > 0) {
            val item = items.firstOrNull { it.id == id }
            return if (item != null) item to null else null to fail("Reminder #$id not found")
        }
        if (query.isEmpty()) return null to fail("Provide id or query to identify the reminder")
        val matches = items.filter { it.message.contains(query, true) }
        if (matches.isEmpty()) return null to fail("No reminder matched: $query")
        if (matches.size > 1) {
            val preview = matches.take(4).joinToString("; ") { "#${it.id}: ${it.message.take(40)}" }
            return null to fail("Multiple reminders matched: $preview. Ask which reminder id to use.")
        }
        return matches.first() to null
    }

    private fun cancel(context: Context, args: JSONObject): JSONObject {
        val (item, err) = findTarget(context, args)
        if (err != null) return err
        val target = item ?: return fail("Reminder not found")
        ReminderStore.cancel(context, target)
        ReminderStore.remove(context, target.id)
        return ok("Reminder cancelled: ${target.message}")
    }

    private fun edit(context: Context, args: JSONObject): JSONObject {
        val (item, err) = findTarget(context, args)
        if (err != null) return err
        val target = item ?: return fail("Reminder not found")
        val newMessage = args.optString("message").trim().takeIf { it.isNotEmpty() }
        val minutes = args.optDouble("minutes", Double.NaN)
        val hasMinutes = !minutes.isNaN()
        if (newMessage == null && !hasMinutes) return fail("Provide message and/or minutes to update")
        if (hasMinutes && minutes <= 0) return fail("minutes must be a positive number")
        val newTrigger = if (hasMinutes) System.currentTimeMillis() + (minutes * 60_000.0).toLong() else null
        if (hasMinutes) ReminderStore.cancel(context, target)
        val updated = ReminderStore.update(context, target.id, newMessage, newTrigger)
            ?: return fail("Could not update reminder")
        if (hasMinutes && !ReminderStore.schedule(context, updated)) {
            return fail("Reminder updated but could not reschedule")
        }
        val timeText = if (hasMinutes) " — rescheduled in ${minutes.toLong()}m" else ""
        return ok("Reminder updated: ${updated.message}$timeText")
    }
}
