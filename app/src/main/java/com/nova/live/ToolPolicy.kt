package com.nova.live

import android.content.Context
import org.json.JSONObject

object ToolPolicy {
    const val AUTO = "auto"
    const val CONFIRM = "confirm"
    const val BLOCK = "block"

    val RISKY = listOf(
        "send_sms",
        "call_contact",
        "reply_notification",
        "delete_note",
        "share_text",
        "take_photo",
        "termux_run",
        "opencode",
        "send_whatsapp",
        "send_whatsapp_file",
        "whatsapp_call"
    )

    // Powerful tools that the user asked to run freely by default; still listed in Settings so they can be set to Confirm or Block.
    private val AUTO_BY_DEFAULT = setOf("opencode")

    val POLICY_LABELS = listOf("Auto", "Confirm", "Block")

    fun labelFor(value: String): String = when (normalize(value)) {
        AUTO -> "Auto"
        BLOCK -> "Block"
        else -> "Confirm"
    }

    fun normalize(value: String): String = when (value.trim().lowercase()) {
        AUTO, "allow", "yes" -> AUTO
        BLOCK, "deny", "no" -> BLOCK
        else -> CONFIRM
    }

    fun indexOf(value: String): Int = when (normalize(value)) {
        AUTO -> 0
        CONFIRM -> 1
        else -> 2
    }

    fun policy(ctx: Context, tool: String): String {
        val raw = try {
            Prefs.get(ctx).getString(Prefs.KEY_TOOL_POLICIES, "{}") ?: "{}"
        } catch (_: Throwable) {
            "{}"
        }
        val stored = try {
            JSONObject(raw).optString(tool, "")
        } catch (_: Throwable) {
            ""
        }
        if (stored.isNotBlank()) return normalize(stored)
        if (tool in AUTO_BY_DEFAULT) return AUTO
        return if (tool in RISKY) CONFIRM else AUTO
    }

    fun saveAll(ctx: Context, values: Map<String, String>) {
        val obj = JSONObject()
        for ((tool, value) in values) obj.put(tool, normalize(value))
        Prefs.get(ctx).edit().putString(Prefs.KEY_TOOL_POLICIES, obj.toString()).apply()
    }

    fun argsSummary(args: JSONObject, max: Int = 420): String {
        if (args.length() == 0) return "(no arguments)"
        val sb = StringBuilder()
        val keys = args.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val raw = args.opt(key)
            var value = when (raw) {
                null, JSONObject.NULL -> ""
                is JSONObject -> raw.toString()
                is org.json.JSONArray -> raw.toString()
                else -> raw.toString()
            }
            value = value.replace(Regex("\\s+"), " ").trim()
            if (value.length > 180) value = value.take(180) + "…"
            if (sb.isNotEmpty()) sb.append(" · ")
            sb.append(key).append(": ").append(value)
        }
        return sb.toString().let { if (it.length > max) it.take(max) + "…" else it }
    }

    fun describe(tool: String): String = when (tool) {
        "send_sms" -> "SMS bhejna"
        "call_contact" -> "Call lagana"
        "reply_notification" -> "Notification ka reply bhejna"
        "delete_note" -> "Note delete karna"
        "share_text" -> "Text share karna"
        "take_photo" -> "Photo lena"
        "termux_run" -> "Termux me shell command chalana"
        "opencode" -> "OpenCode coding agent chalana (files edit + shell commands)"
        "send_whatsapp" -> "WhatsApp message bhejna"
        "send_whatsapp_file" -> "WhatsApp par photo/file bhejna"
        "whatsapp_call" -> "WhatsApp call lagana"
        else -> tool
    }
}

object ConfirmBus {
    @Volatile
    var handler: ((tool: String, summary: String, callback: (Boolean) -> Unit) -> Unit)? = null

    fun ask(tool: String, summary: String, callback: (Boolean) -> Unit) {
        val h = handler
        if (h == null) {
            callback(false)
            return
        }
        try {
            h(tool, summary, callback)
        } catch (_: Throwable) {
            callback(false)
        }
    }
}
