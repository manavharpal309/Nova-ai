package com.nova.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object SmsTool {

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
        if (!hasPermission(context, Manifest.permission.READ_SMS)) {
            return JSONObject()
                .put("ok", false)
                .put(
                    "error",
                    "SMS read permission is off. Ask the user to allow SMS permission on the prompt that just opened, then try again."
                )
                .put("needs_read_sms_permission", true)
        }
        val count = args.optInt("count", 10).let { if (it <= 0) 10 else it.coerceIn(1, 50) }
        val sender = args.optString("sender").trim()
        val keyword = args.optString("keyword").trim()
        val unreadOnly = args.optBoolean("unread_only", false)
        val days = args.optInt("days", 30).let { if (it <= 0) 30 else it.coerceIn(1, 365) }
        val since = System.currentTimeMillis() - days * 86_400_000L
        val projection = arrayOf(
            Telephony.Sms._ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.READ
        )
        val selectionParts = mutableListOf("${Telephony.Sms.DATE} >= ?")
        val selectionArgs = mutableListOf(since.toString())
        if (unreadOnly) selectionParts.add("${Telephony.Sms.READ} = 0")
        val cursor = try {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                selectionParts.joinToString(" AND "),
                selectionArgs.toTypedArray(),
                "${Telephony.Sms.DATE} DESC"
            )
        } catch (t: Throwable) {
            return fail("Could not read SMS: ${t.message ?: t.javaClass.simpleName}")
        } ?: return fail("SMS inbox is not available")
        val nameCache = HashMap<String, String>()
        val lines = mutableListOf<String>()
        val fmt = SimpleDateFormat("d MMM, h:mm a", Locale.getDefault())
        cursor.use { c ->
            val iAddr = c.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val iBody = c.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val iDate = c.getColumnIndexOrThrow(Telephony.Sms.DATE)
            val iRead = c.getColumnIndexOrThrow(Telephony.Sms.READ)
            var scanned = 0
            while (c.moveToNext() && lines.size < count && scanned < 300) {
                scanned++
                val address = c.getString(iAddr)?.trim().orEmpty()
                val body = c.getString(iBody)?.trim().orEmpty()
                val date = c.getLong(iDate)
                val unread = c.getInt(iRead) == 0
                if (sender.isNotEmpty()) {
                    val name = resolveName(context, address, nameCache)
                    val senderDigits = digitsOnly(sender)
                    val senderOk = address.contains(sender, true) ||
                        name.contains(sender, true) ||
                        (senderDigits.isNotEmpty() && digitsOnly(address).contains(senderDigits))
                    if (!senderOk) continue
                }
                if (keyword.isNotEmpty() && !body.contains(keyword, true)) continue
                val who = resolveName(context, address, nameCache).ifEmpty { address.ifEmpty { "Unknown" } }
                val preview = if (body.length > 300) body.take(300) + "…" else body
                lines.add(
                    "${fmt.format(Date(date))} — $who${if (unread) " (unread)" else ""}: " +
                        preview.replace("\n", " ")
                )
            }
        }
        if (lines.isEmpty()) {
            return ok("No matching SMS found in the last $days day(s).")
        }
        return ok("Recent SMS (${lines.size}):\n" + lines.joinToString("\n"))
    }

    private fun digitsOnly(s: String): String = s.filter { it.isDigit() }

    private fun resolveName(context: Context, address: String, cache: MutableMap<String, String>): String {
        if (address.isEmpty()) return ""
        cache[address]?.let { return it }
        var name = ""
        if (hasPermission(context, Manifest.permission.READ_CONTACTS)) {
            try {
                val uri = Uri.withAppendedPath(
                    ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(address)
                )
                context.contentResolver.query(
                    uri,
                    arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { c ->
                    if (c.moveToFirst()) name = c.getString(0)?.trim().orEmpty()
                }
            } catch (_: Throwable) {
            }
        }
        cache[address] = name
        return name
    }
}
