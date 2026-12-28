package com.nova.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object CallLogTool {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun hasPermission(context: Context, permission: String): Boolean = try {
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun read(context: Context, args: JSONObject): JSONObject {
        if (!hasPermission(context, Manifest.permission.READ_CALL_LOG)) {
            return JSONObject()
                .put("ok", false)
                .put(
                    "error",
                    "Call log permission is off. Ask the user to allow Phone permission on the prompt that just opened, then try again."
                )
                .put("needs_call_log_permission", true)
        }
        val count = args.optInt("count", 10).let { if (it <= 0) 10 else it.coerceIn(1, 50) }
        val type = args.optString("type").trim().lowercase().ifEmpty { "all" }
        val query = args.optString("query").trim()
        val typeCode = when (type) {
            "missed" -> CallLog.Calls.MISSED_TYPE
            "incoming", "received" -> CallLog.Calls.INCOMING_TYPE
            "outgoing", "dialed" -> CallLog.Calls.OUTGOING_TYPE
            "rejected" -> CallLog.Calls.REJECTED_TYPE
            "blocked" -> CallLog.Calls.BLOCKED_TYPE
            else -> null
        }
        val selection = if (typeCode != null) "${CallLog.Calls.TYPE} = ?" else null
        val selectionArgs = if (typeCode != null) arrayOf(typeCode.toString()) else null
        val projection = arrayOf(
            CallLog.Calls.NUMBER,
            CallLog.Calls.TYPE,
            CallLog.Calls.DATE,
            CallLog.Calls.DURATION,
            CallLog.Calls.CACHED_NAME
        )
        val lines = mutableListOf<String>()
        val fmt = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
        try {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                "${CallLog.Calls.DATE} DESC"
            )?.use { c ->
                val iNum = c.getColumnIndexOrThrow(CallLog.Calls.NUMBER)
                val iType = c.getColumnIndexOrThrow(CallLog.Calls.TYPE)
                val iDate = c.getColumnIndexOrThrow(CallLog.Calls.DATE)
                val iDur = c.getColumnIndexOrThrow(CallLog.Calls.DURATION)
                val iName = c.getColumnIndexOrThrow(CallLog.Calls.CACHED_NAME)
                var scanned = 0
                while (c.moveToNext() && lines.size < count && scanned < 300) {
                    scanned++
                    val number = c.getString(iNum)?.trim().orEmpty()
                    val name = c.getString(iName)?.trim().orEmpty()
                    val who = name.ifEmpty { number.ifEmpty { "Unknown" } }
                    if (query.isNotEmpty()) {
                        val queryDigits = digitsOnly(query)
                        val queryOk = who.contains(query, true) ||
                            number.contains(query, true) ||
                            (queryDigits.isNotEmpty() && digitsOnly(number).contains(queryDigits))
                        if (!queryOk) continue
                    }
                    val dir = when (c.getInt(iType)) {
                        CallLog.Calls.INCOMING_TYPE -> "Incoming"
                        CallLog.Calls.OUTGOING_TYPE -> "Outgoing"
                        CallLog.Calls.MISSED_TYPE -> "Missed"
                        CallLog.Calls.REJECTED_TYPE -> "Rejected"
                        CallLog.Calls.BLOCKED_TYPE -> "Blocked"
                        CallLog.Calls.VOICEMAIL_TYPE -> "Voicemail"
                        else -> "Call"
                    }
                    val dur = c.getLong(iDur)
                    val durText = if (dur > 0) " — ${formatDuration(dur)}" else ""
                    val numText = if (name.isNotEmpty() && number.isNotEmpty()) " ($number)" else ""
                    lines.add(
                        "${fmt.format(Date(c.getLong(iDate)))} — $dir — $who$numText$durText"
                    )
                }
            } ?: return fail("Call log is not available")
        } catch (t: Throwable) {
            return fail("Could not read call log: ${t.message ?: t.javaClass.simpleName}")
        }
        if (lines.isEmpty()) return ok("No matching calls found in the call log.")
        return ok("Recent calls (${lines.size}):\n" + lines.joinToString("\n"))
    }

    private fun digitsOnly(s: String): String = s.filter { it.isDigit() }

    private fun formatDuration(sec: Long): String {
        val m = sec / 60
        val s = sec % 60
        return if (m > 0) "${m}m ${s}s" else "${s}s"
    }
}
