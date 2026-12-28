package com.nova.live

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object AutoReplyTool {

    private fun fail(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", false).put("error", message).apply(extra)

    private fun statusJson(ctx: Context, note: String = ""): JSONObject {
        val mode = Prefs.autoReplyMode(ctx)
        val access = try {
            NovaNotificationListenerService.isEnabled(ctx)
        } catch (_: Throwable) {
            false
        }
        val last = Prefs.autoReplyLast(ctx)
        val sb = StringBuilder("Auto-Reply: ")
        sb.append(
            when (mode) {
                "always" -> "ON — har WhatsApp/SMS notification par reply"
                "dnd" -> "DND only — sirf Do Not Disturb me reply"
                else -> "OFF"
            }
        )
        sb.append("\nMessage: ").append(Prefs.autoReplyMessage(ctx))
        sb.append("\nNotification access: ").append(if (access) "on" else "OFF — Settings > Permissions & Kaam > Notification access")
        if (last.isNotBlank()) {
            try {
                val o = JSONObject(last)
                val time = try {
                    SimpleDateFormat("d MMM, h:mm a", Locale.getDefault()).format(Date(o.optLong("at", 0L)))
                } catch (_: Throwable) {
                    ""
                }
                sb.append("\nLast auto-reply: ").append(o.optString("from", "?"))
                    .append(" (").append(o.optString("app", "?")).append(")")
                    .append(" at ").append(time)
            } catch (_: Throwable) {
            }
        }
        if (note.isNotBlank()) sb.append("\n").append(note)
        return JSONObject()
            .put("ok", true)
            .put("result", sb.toString())
            .put("mode", mode)
            .put("message", Prefs.autoReplyMessage(ctx))
            .put("notification_access", access)
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        return try {
        val action = args.optString("action").trim().lowercase().ifEmpty { "status" }
        when (action) {
            "status", "get", "show" -> statusJson(ctx)
            "on", "always", "enable", "set_on" -> {
                Prefs.get(ctx).edit().putString(Prefs.KEY_AUTO_REPLY_MODE, "always").apply()
                statusJson(ctx, "Auto-reply ON ho gaya — WhatsApp/SMS par busy reply jayega.")
            }
            "dnd", "busy", "dnd_only", "set_dnd" -> {
                Prefs.get(ctx).edit().putString(Prefs.KEY_AUTO_REPLY_MODE, "dnd").apply()
                statusJson(ctx, "Auto-reply DND mode me ho gaya — Do Not Disturb on hone par hi reply jayega.")
            }
            "off", "disable", "set_off" -> {
                Prefs.get(ctx).edit().putString(Prefs.KEY_AUTO_REPLY_MODE, "off").apply()
                statusJson(ctx, "Auto-reply OFF ho gaya.")
            }
            "message", "set_message", "text" -> {
                val msg = args.optString("message").trim()
                if (msg.isEmpty()) return fail("message is required, e.g. 'Main abhi busy hoon, baad me baat karte hain.'")
                Prefs.get(ctx).edit().putString(Prefs.KEY_AUTO_REPLY_MESSAGE, msg.take(300)).apply()
                statusJson(ctx, "Auto-reply message save ho gaya.")
            }
            else -> fail("Unknown action: $action. Use status, on, dnd, off or message.")
        }
        } catch (t: Throwable) {
            fail("Auto-reply failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
