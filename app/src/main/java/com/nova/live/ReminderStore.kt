package com.nova.live

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

object ReminderStore {

    private const val PREFS = "nova_reminders"
    private const val KEY = "items_v1"

    data class Item(val id: Long, val message: String, val triggerAt: Long, val requestCode: Int)

    private fun read(context: Context): MutableList<Item> {
        val raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        val out = mutableListOf<Item>()
        if (raw.isBlank()) return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optLong("id", 0L)
                val message = o.optString("message", "Reminder")
                val triggerAt = o.optLong("triggerAt", 0L)
                val requestCode = o.optInt("requestCode", (id and 0x7FFFFFFF).toInt())
                if (id > 0 && triggerAt > 0) out.add(Item(id, message, triggerAt, requestCode))
            }
        } catch (_: Throwable) {
        }
        return out
    }

    private fun write(context: Context, items: List<Item>) {
        val arr = JSONArray()
        for (it in items) {
            arr.put(
                JSONObject()
                    .put("id", it.id)
                    .put("message", it.message)
                    .put("triggerAt", it.triggerAt)
                    .put("requestCode", it.requestCode)
            )
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, arr.toString())
            .apply()
    }

    fun all(context: Context): List<Item> = read(context).sortedBy { it.triggerAt }

    fun add(context: Context, message: String, triggerAt: Long): Item {
        val items = read(context)
        var id = System.currentTimeMillis()
        while (items.any { it.id == id }) id++
        var requestCode = (id and 0x7FFFFFFF).toInt()
        while (items.any { it.requestCode == requestCode }) {
            requestCode = (requestCode + 1) and 0x7FFFFFFF
        }
        val item = Item(id, message, triggerAt, requestCode)
        items.add(item)
        write(context, items)
        return item
    }

    fun remove(context: Context, id: Long): Item? {
        val items = read(context)
        val target = items.firstOrNull { it.id == id } ?: return null
        items.removeAll { it.id == id }
        write(context, items)
        return target
    }

    fun update(context: Context, id: Long, message: String?, triggerAt: Long?): Item? {
        val items = read(context)
        val idx = items.indexOfFirst { it.id == id }
        if (idx < 0) return null
        val old = items[idx]
        val updated = old.copy(
            message = message?.takeIf { it.isNotBlank() } ?: old.message,
            triggerAt = triggerAt ?: old.triggerAt
        )
        items[idx] = updated
        write(context, items)
        return updated
    }

    fun schedule(context: Context, item: Item): Boolean {
        val alarm = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        val intent = Intent(context, ReminderReceiver::class.java)
            .putExtra(ReminderReceiver.EXTRA_MESSAGE, item.message)
            .putExtra(ReminderReceiver.EXTRA_ID, item.id)
        val pending = PendingIntent.getBroadcast(
            context,
            item.requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarm.canScheduleExactAlarms()) {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.triggerAt, pending)
            } else {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.triggerAt, pending)
            }
            true
        } catch (_: SecurityException) {
            try {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.triggerAt, pending)
                true
            } catch (_: Throwable) {
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    fun cancel(context: Context, item: Item) {
        try {
            val alarm = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, ReminderReceiver::class.java)
                .putExtra(ReminderReceiver.EXTRA_MESSAGE, item.message)
                .putExtra(ReminderReceiver.EXTRA_ID, item.id)
            val pending = PendingIntent.getBroadcast(
                context,
                item.requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarm.cancel(pending)
            pending.cancel()
        } catch (_: Throwable) {
        }
    }
}
