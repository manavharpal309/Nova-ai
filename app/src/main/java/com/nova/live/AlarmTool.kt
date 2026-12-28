package com.nova.live

import android.content.Context
import android.content.Intent
import android.provider.AlarmClock
import org.json.JSONObject
import java.util.Locale

object AlarmTool {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun run(context: Context, args: JSONObject): JSONObject = try {
        val action = args.optString("action").trim().lowercase().ifEmpty { "list" }
        when (action) {
            "list", "open", "show" -> {
                val intent = Intent(AlarmClock.ACTION_SHOW_ALARMS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    context.startActivity(intent)
                    ok(
                        "Opened the alarm list in the Clock app. Android does not let apps read alarms directly, so check the list on screen."
                    )
                } catch (t: Throwable) {
                    fail("Could not open Clock app: ${t.message ?: t.javaClass.simpleName}")
                }
            }
            "cancel", "dismiss", "delete", "remove" -> dismiss(context, args)
            else -> fail("Unknown action: $action. Use list or cancel.")
        }
    } catch (t: Throwable) {
        fail("Alarm action failed: ${t.message ?: t.javaClass.simpleName}")
    }

    private fun dismiss(context: Context, args: JSONObject): JSONObject {
        val intent = Intent(AlarmClock.ACTION_DISMISS_ALARM)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val label = args.optString("label").trim()
        val hour = args.optDouble("hour", Double.NaN)
        val minute = args.optDouble("minute", Double.NaN)
        val all = args.optBoolean("all", false)
        val mode: String
        val desc: String
        when {
            all -> {
                mode = AlarmClock.ALARM_SEARCH_MODE_ALL
                desc = "all alarms"
            }
            label.isNotEmpty() -> {
                mode = AlarmClock.ALARM_SEARCH_MODE_LABEL
                intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
                desc = "alarm \"$label\""
            }
            !hour.isNaN() && !minute.isNaN() -> {
                val h = hour.toInt()
                val m = minute.toInt()
                if (h !in 0..23 || m !in 0..59) return fail("hour must be 0-23 and minute 0-59")
                mode = AlarmClock.ALARM_SEARCH_MODE_TIME
                val h12 = if (h % 12 == 0) 12 else h % 12
                intent.putExtra(AlarmClock.EXTRA_HOUR, h12)
                intent.putExtra(AlarmClock.EXTRA_MINUTES, m)
                intent.putExtra(AlarmClock.EXTRA_IS_PM, h >= 12)
                desc = "alarm at ${formatClockTime(h, m)}"
            }
            else -> {
                mode = AlarmClock.ALARM_SEARCH_MODE_NEXT
                desc = "the next alarm"
            }
        }
        intent.putExtra(AlarmClock.EXTRA_ALARM_SEARCH_MODE, mode)
        intent.putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        return try {
            context.startActivity(intent)
            ok("Asked the Clock app to dismiss $desc. Check the Clock app if it asks to choose an alarm.")
        } catch (t: Throwable) {
            fail("Could not dismiss alarm: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun formatClockTime(hour: Int, minute: Int): String {
        val ampm = if (hour < 12) "AM" else "PM"
        val h12 = if (hour % 12 == 0) 12 else hour % 12
        return String.format(Locale.US, "%d:%02d %s", h12, minute, ampm)
    }
}
