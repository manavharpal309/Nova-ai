package com.nova.live

import android.Manifest
import android.content.ContentProviderOperation
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import org.json.JSONObject

object ContactsTool {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun hasPermission(context: Context, permission: String): Boolean = try {
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    fun findNumber(context: Context, name: String): String? {
        val query = name.trim()
        if (query.isEmpty()) return null
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        fun scan(selection: String?, selectionArgs: Array<String>?): String? {
            return try {
                context.contentResolver.query(uri, projection, selection, selectionArgs, null)?.use { c ->
                    val q = query.lowercase()
                    var exact: String? = null
                    var starts: String? = null
                    var partial: String? = null
                    while (c.moveToNext()) {
                        val display = c.getString(0)?.trim().orEmpty()
                        val number = c.getString(1)?.trim().orEmpty()
                        if (display.isEmpty() || number.isEmpty()) continue
                        val d = display.lowercase()
                        when {
                            d == q -> {
                                exact = number
                                break
                            }
                            starts == null && d.startsWith(q) -> starts = number
                            partial == null && d.contains(q) -> partial = number
                        }
                    }
                    exact ?: starts ?: partial
                }
            } catch (_: Throwable) {
                null
            }
        }
        return scan(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
            arrayOf("%$query%")
        ) ?: scan(null, null)
    }

    private class Entry(val name: String) {
        val numbers = mutableListOf<String>()
        val emails = mutableListOf<String>()
    }

    fun search(context: Context, args: JSONObject): JSONObject {
        if (!hasPermission(context, Manifest.permission.READ_CONTACTS)) {
            return JSONObject()
                .put("ok", false)
                .put(
                    "error",
                    "Contacts permission is off. Ask the user to allow Contacts permission on the prompt that just opened, then try again."
                )
                .put("needs_contacts_permission", true)
        }
        val query = args.optString("query").trim()
        val limit = args.optInt("limit", 10).let { if (it <= 0) 10 else it.coerceIn(1, 30) }
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE
        )
        val selection: String?
        val selectionArgs: Array<String>?
        if (query.isEmpty()) {
            selection = null
            selectionArgs = null
        } else {
            selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ? OR " +
                "${ContactsContract.CommonDataKinds.Phone.NUMBER} LIKE ?"
            selectionArgs = arrayOf("%$query%", "%$query%")
        }
        val entries = LinkedHashMap<Long, Entry>()
        try {
            context.contentResolver.query(
                uri,
                projection,
                selection,
                selectionArgs,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
            )?.use { c ->
                val iId = c.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val iName = c.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                val iNum = c.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val iType = c.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.TYPE)
                while (c.moveToNext() && entries.size < limit) {
                    val id = c.getLong(iId)
                    val name = c.getString(iName)?.trim().orEmpty().ifEmpty { "(No name)" }
                    val number = c.getString(iNum)?.trim().orEmpty()
                    val type = try {
                        ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                            context.resources,
                            c.getInt(iType),
                            ""
                        ).toString()
                    } catch (_: Throwable) {
                        ""
                    }
                    val entry = entries.getOrPut(id) { Entry(name) }
                    if (number.isNotEmpty()) {
                        val label = if (type.isNotBlank()) "$number ($type)" else number
                        if (label !in entry.numbers) entry.numbers.add(label)
                    }
                }
            } ?: return fail("Contacts are not available")
        } catch (t: Throwable) {
            return fail("Could not read contacts: ${t.message ?: t.javaClass.simpleName}")
        }
        if (entries.isEmpty()) {
            return ok(if (query.isEmpty()) "No contacts found" else "No contacts matched \"$query\"")
        }
        for ((id, entry) in entries) {
            try {
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Email.ADDRESS,
                        ContactsContract.CommonDataKinds.Email.TYPE
                    ),
                    "${ContactsContract.CommonDataKinds.Email.CONTACT_ID} = ?",
                    arrayOf(id.toString()),
                    null
                )?.use { c ->
                    while (c.moveToNext()) {
                        val addr = c.getString(0)?.trim().orEmpty()
                        if (addr.isNotEmpty() && addr !in entry.emails) entry.emails.add(addr)
                    }
                }
            } catch (_: Throwable) {
            }
        }
        val text = entries.values.joinToString("\n") { e ->
            val parts = mutableListOf<String>()
            if (e.numbers.isNotEmpty()) parts.add(e.numbers.joinToString(", "))
            if (e.emails.isNotEmpty()) parts.add(e.emails.joinToString(", "))
            "• ${e.name}" + if (parts.isNotEmpty()) " — " + parts.joinToString(" · ") else ""
        }
        return ok("Contacts (${entries.size}):\n$text")
    }

    fun add(context: Context, args: JSONObject): JSONObject {
        if (!hasPermission(context, Manifest.permission.WRITE_CONTACTS)) {
            return JSONObject()
                .put("ok", false)
                .put(
                    "error",
                    "Contacts write permission is off. Ask the user to allow Contacts permission on the prompt that just opened, then try again."
                )
                .put("needs_write_contacts_permission", true)
        }
        val name = args.optString("name").trim()
        val phone = args.optString("phone").trim()
        val email = args.optString("email").trim()
        val company = args.optString("company").trim()
        val note = args.optString("note").trim()
        if (name.isEmpty()) return fail("name is required")
        if (phone.isEmpty() && email.isEmpty()) return fail("Provide at least a phone number or email")
        val ops = ArrayList<ContentProviderOperation>()
        ops.add(
            ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                .build()
        )
        ops.add(
            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                .withValue(
                    ContactsContract.Data.MIMETYPE,
                    ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE
                )
                .withValue(
                    ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME,
                    name
                )
                .build()
        )
        if (phone.isNotEmpty()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, phone)
                    .withValue(
                        ContactsContract.CommonDataKinds.Phone.TYPE,
                        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                    )
                    .build()
            )
        }
        if (email.isNotEmpty()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, email)
                    .withValue(
                        ContactsContract.CommonDataKinds.Email.TYPE,
                        ContactsContract.CommonDataKinds.Email.TYPE_HOME
                    )
                    .build()
            )
        }
        if (company.isNotEmpty()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Organization.COMPANY, company)
                    .build()
            )
        }
        if (note.isNotEmpty()) {
            ops.add(
                ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                    .withValue(
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE
                    )
                    .withValue(ContactsContract.CommonDataKinds.Note.NOTE, note)
                    .build()
            )
        }
        return try {
            context.contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
            val details = listOf(phone, email).filter { it.isNotEmpty() }.joinToString(", ")
            ok("Contact saved: $name" + if (details.isNotEmpty()) " ($details)" else "")
        } catch (t: Throwable) {
            fail("Could not save contact: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
