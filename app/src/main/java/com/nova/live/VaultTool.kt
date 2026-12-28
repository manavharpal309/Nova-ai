package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object VaultTool {
    private const val STORE_NAME = "vault_v1"

    private fun ok(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", true).put("result", message).apply(extra)

    private fun fail(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", false).put("error", message).apply(extra)

    private fun fmt(ms: Long): String =
        DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.US)
            .withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(ms))

    private fun load(ctx: Context): Pair<List<VaultCore.Entry>?, String?> {
        val raw = SecureStore.get(ctx, STORE_NAME)
        if (raw == null) {
            if (SecureStore.has(ctx, STORE_NAME)) {
                return null to "Vault data decrypt nahi hui (keystore key badal gayi hogi). Purana data wapas nahi aayega; reset karna ho to secure_vault action=clear confirm=true bolo."
            }
            return emptyList<VaultCore.Entry>() to null
        }
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<VaultCore.Entry>()
            for (i in 0 until arr.length()) out.add(entryFromJson(arr.getJSONObject(i)))
            out to null
        } catch (t: Throwable) {
            null to "Vault data corrupt lag raha hai: ${t.message ?: t.javaClass.simpleName}. Reset karna ho to secure_vault action=clear confirm=true bolo."
        }
    }

    private fun entryFromJson(o: JSONObject): VaultCore.Entry {
        val tags = mutableListOf<String>()
        val arr = o.optJSONArray("tags")
        if (arr != null) for (i in 0 until arr.length()) tags.add(arr.optString(i))
        val created = o.optLong("createdAt", o.optLong("updatedAt", 0L))
        return VaultCore.Entry(
            id = o.optString("id"),
            type = VaultCore.normalizeType(o.optString("type")),
            title = o.optString("title"),
            username = o.optString("username"),
            password = o.optString("password"),
            url = o.optString("url"),
            notes = o.optString("notes"),
            tags = tags,
            createdAt = created,
            updatedAt = o.optLong("updatedAt", created)
        )
    }

    private fun entryToJsonFull(e: VaultCore.Entry): JSONObject =
        entryToJsonSummary(e).put("password", e.password).put("notes", e.notes)

    private fun entryToJsonSummary(e: VaultCore.Entry): JSONObject {
        val tags = JSONArray()
        e.tags.forEach { tags.put(it) }
        return JSONObject()
            .put("id", e.id)
            .put("type", e.type)
            .put("title", e.title)
            .put("username", e.username)
            .put("url", e.url)
            .put("tags", tags)
            .put("has_password", e.password.isNotEmpty())
            .put("has_notes", e.notes.isNotEmpty())
            .put("password_masked", VaultCore.mask(e.password))
            .put("created_at", e.createdAt)
            .put("updated_at", e.updatedAt)
            .put("updated", fmt(e.updatedAt))
    }

    private fun save(ctx: Context, entries: List<VaultCore.Entry>): Boolean {
        val arr = JSONArray()
        for (e in entries) arr.put(entryToJsonFull(e))
        return SecureStore.put(ctx, STORE_NAME, arr.toString())
    }

    private fun titleArg(args: JSONObject): String =
        args.optString("title").trim().ifEmpty { args.optString("name").trim() }

    private fun idArg(args: JSONObject): String = args.optString("id").trim()

    private fun keyArg(args: JSONObject, allowQuery: Boolean = false): String {
        val base = idArg(args).ifEmpty { titleArg(args) }
        return if (base.isNotEmpty() || !allowQuery) base else args.optString("query").trim()
    }

    private fun provided(args: JSONObject, name: String): String? {
        if (!args.has(name) || args.isNull(name)) return null
        return args.optString(name).trim().takeIf { it.isNotEmpty() }
    }

    private fun candidatesSuffix(candidates: List<VaultCore.Entry>): String =
        if (candidates.isEmpty()) "" else "\nCandidates:\n" + candidates.joinToString("\n") { e ->
            "- ${e.title} (id ${e.id}, type ${e.type}${if (e.username.isNotEmpty()) ", ${e.username}" else ""})"
        }

    private fun JSONObject.putCandidates(candidates: List<VaultCore.Entry>) {
        if (candidates.isEmpty()) return
        val arr = JSONArray()
        candidates.forEach { arr.put(entryToJsonSummary(it)) }
        put("candidates", arr)
    }

    private fun formatList(total: Int, shown: List<VaultCore.Entry>, header: String): JSONObject {
        val lines = mutableListOf(header)
        for ((i, e) in shown.withIndex()) {
            val parts = mutableListOf(e.title, "id ${e.id}", e.type)
            if (e.username.isNotEmpty()) parts.add(e.username)
            if (e.password.isNotEmpty()) parts.add("password saved")
            else if (e.notes.isNotEmpty()) parts.add("note")
            if (e.tags.isNotEmpty()) parts.add("#" + e.tags.joinToString(" #"))
            lines.add("${i + 1}. " + parts.joinToString(" · "))
        }
        if (total > shown.size) {
            lines.add("... aur ${total - shown.size} entries hain. Search karo ya list limit badhao.")
        }
        val arr = JSONArray()
        shown.forEach { arr.put(entryToJsonSummary(it)) }
        return ok(lines.joinToString("\n")) {
            put("count", total)
            put("shown", shown.size)
            put("entries", arr)
        }
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "list" }
        return try {
            when (action) {
                "add", "save", "set" -> add(ctx, args)
                "get", "show", "reveal", "view" -> get(ctx, args)
                "list", "all", "entries" -> list(ctx, args)
                "search", "find" -> search(ctx, args)
                "update", "edit" -> update(ctx, args)
                "delete", "remove", "del" -> delete(ctx, args)
                "clear", "reset", "wipe" -> clear(ctx, args)
                "generate", "gen", "password", "generate_password" -> generate(args)
                "status", "info" -> status(ctx)
                else -> fail("action must be add, get, list, search, update, delete, clear, generate or status")
            }
        } catch (t: Throwable) {
            fail("Vault failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun add(ctx: Context, args: JSONObject): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Vault load nahi hua.")
        val draft = VaultCore.Draft(
            title = titleArg(args),
            type = args.optString("type"),
            username = args.optString("username").ifEmpty { args.optString("user") },
            password = args.optString("password").ifEmpty { args.optString("pass") },
            url = args.optString("url").ifEmpty { args.optString("link") },
            notes = args.optString("notes").ifEmpty { args.optString("note") },
            tags = VaultCore.normalizeTags(args.optString("tags"))
        )
        val now = System.currentTimeMillis()
        val res = VaultCore.add(entries, draft, now)
        if (!res.ok || res.entry == null) return fail(res.error)
        if (!save(ctx, res.entries)) {
            return fail("Vault encrypt karke save nahi hua. Android Keystore issue ho sakta hai; dobara try karo.")
        }
        val e = res.entry
        val savedWhat = listOfNotNull(
            "username".takeIf { e.username.isNotEmpty() },
            "password".takeIf { e.password.isNotEmpty() },
            "url".takeIf { e.url.isNotEmpty() },
            "notes".takeIf { e.notes.isNotEmpty() },
            "tags".takeIf { e.tags.isNotEmpty() }
        ).joinToString(", ")
        return ok(
            "Vault me save ho gaya: ${e.title} (id ${e.id}, type ${e.type}). " +
                "AES-256-GCM se encrypted; full details ke liye 'vault get ${e.title}' bolo." +
                if (savedWhat.isNotEmpty()) " Saved: $savedWhat." else "",
            {
                put("id", e.id)
                put("entry", entryToJsonSummary(e))
            }
        )
    }

    private fun get(ctx: Context, args: JSONObject): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Vault load nahi hua.")
        val res = VaultCore.find(entries, keyArg(args, allowQuery = true))
        if (!res.ok || res.entry == null) {
            return fail(res.error + candidatesSuffix(res.candidates)) { putCandidates(res.candidates) }
        }
        val e = res.entry
        val sb = StringBuilder()
        sb.append("Title: ${e.title}\nType: ${e.type}\n")
        if (e.username.isNotEmpty()) sb.append("Username: ${e.username}\n")
        if (e.password.isNotEmpty()) sb.append("Password: ${e.password}\n")
        if (e.url.isNotEmpty()) sb.append("URL: ${e.url}\n")
        if (e.notes.isNotEmpty()) sb.append("Notes: ${e.notes}\n")
        if (e.tags.isNotEmpty()) sb.append("Tags: ${e.tags.joinToString(", ")}\n")
        sb.append("ID: ${e.id}\nUpdated: ${fmt(e.updatedAt)}")
        return ok(sb.toString()) {
            put("entry", entryToJsonFull(e))
        }
    }

    private fun list(ctx: Context, args: JSONObject): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Vault load nahi hua.")
        if (entries.isEmpty()) {
            return ok("Vault khali hai. secure_vault action=add title=... se password ya note save karo.") {
                put("count", 0)
                put("entries", JSONArray())
            }
        }
        val limit = args.optInt("limit", 50).coerceIn(1, 200)
        val sorted = VaultCore.sorted(entries)
        val shown = sorted.take(limit)
        return formatList(
            entries.size,
            shown,
            "Vault entries (${entries.size} total, ${shown.size} shown, passwords hidden):"
        )
    }

    private fun search(ctx: Context, args: JSONObject): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Vault load nahi hua.")
        val query = args.optString("query").trim().ifEmpty { titleArg(args) }
        if (query.isEmpty()) return fail("Search ke liye query do (jaise Netflix, bank, wifi).")
        val matches = VaultCore.search(entries, query)
        if (matches.isEmpty()) {
            return ok("Vault me '$query' se kuch nahi mila. 'vault list' se saari entries dekh sakte ho.") {
                put("count", 0)
                put("entries", JSONArray())
            }
        }
        val limit = args.optInt("limit", 20).coerceIn(1, 100)
        val shown = matches.take(limit)
        return formatList(matches.size, shown, "Vault search '$query' (${matches.size} matches, passwords hidden):")
    }

    private fun update(ctx: Context, args: JSONObject): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Vault load nahi hua.")
        val key = keyArg(args)
        if (key.isEmpty()) return fail("Kis entry ko update karna hai? id ya current title do.")
        val clear = args.optString("clear_fields").lowercase(Locale.ROOT)
            .split(Regex("[,;\\s]+")).filter { it.isNotEmpty() }
            .map {
                when (it) {
                    "user" -> "username"
                    "note" -> "notes"
                    "tag" -> "tags"
                    "pass" -> "password"
                    "link" -> "url"
                    else -> it
                }
            }.toSet()
        if ("title" in clear) return fail("Title clear nahi kar sakte. Rename ke liye new_title use karo.")
        val newTitle = provided(args, "new_title") ?: provided(args, "new_name")
        val type = provided(args, "type")
        val username = if ("username" in clear) "" else provided(args, "username") ?: provided(args, "user")
        val password = if ("password" in clear) "" else provided(args, "password") ?: provided(args, "pass")
        val url = if ("url" in clear) "" else provided(args, "url") ?: provided(args, "link")
        val notes = if ("notes" in clear) "" else provided(args, "notes") ?: provided(args, "note")
        val tags: List<String>? = if ("tags" in clear) emptyList() else provided(args, "tags")?.let { VaultCore.normalizeTags(it) }
        val changes = VaultCore.Changes(
            title = newTitle, type = type, username = username, password = password,
            url = url, notes = notes, tags = tags
        )
        val changed = mutableListOf<String>()
        if (newTitle != null) changed.add("title")
        if (type != null) changed.add("type")
        if (username != null) changed.add("username")
        if (password != null) changed.add("password")
        if (url != null) changed.add("url")
        if (notes != null) changed.add("notes")
        if (tags != null) changed.add("tags")
        if (changed.isEmpty()) {
            return fail("Kya update karna hai batao (username, password, url, notes, tags, type, new_title, ya clear_fields).")
        }
        val now = System.currentTimeMillis()
        val res = VaultCore.update(entries, key, changes, now)
        if (!res.ok || res.entry == null) {
            return fail(res.error + candidatesSuffix(res.candidates)) { putCandidates(res.candidates) }
        }
        if (!save(ctx, res.entries)) return fail("Vault update encrypt karke save nahi hua; dobara try karo.")
        val e = res.entry
        return ok("Vault entry update ho gayi: ${e.title} (id ${e.id}). Changed: ${changed.joinToString(", ")}.") {
            put("id", e.id)
            put("entry", entryToJsonSummary(e))
        }
    }

    private fun delete(ctx: Context, args: JSONObject): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Vault load nahi hua.")
        val key = keyArg(args, allowQuery = true)
        val res = VaultCore.delete(entries, key)
        if (!res.ok || res.entry == null) {
            return fail(res.error + candidatesSuffix(res.candidates)) { putCandidates(res.candidates) }
        }
        if (!save(ctx, res.entries)) return fail("Vault se delete encrypt karke save nahi hua; dobara try karo.")
        val e = res.entry
        return ok("Vault se '${e.title}' delete ho gaya (id ${e.id}, type ${e.type}).") {
            put("deleted_id", e.id)
            put("count", res.entries.size)
        }
    }

    private fun clear(ctx: Context, args: JSONObject): JSONObject {
        if (!args.optBoolean("confirm", false)) {
            return fail("Saari vault entries delete karne ke liye confirm=true bhejo. Ye wapas nahi aa sakenge.")
        }
        val (entries, loadErr) = load(ctx)
        val count = entries?.size ?: -1
        if (!save(ctx, emptyList())) return fail("Vault clear nahi hua (encrypt/save failed); dobara try karo.")
        val msg = when {
            count > 0 -> "Vault khali ho gaya ($count entries delete)."
            count == 0 -> "Vault pehle se khali tha."
            else -> "Vault reset ho gaya (purana data decrypt nahi ho raha tha: ${loadErr ?: "unknown error"})."
        }
        return ok(msg) {
            put("deleted", maxOf(count, 0))
            put("count", 0)
        }
    }

    private fun generate(args: JSONObject): JSONObject {
        val length = args.optInt("length", 16).coerceIn(6, 64)
        val symbols = args.optBoolean("symbols", true)
        val digits = args.optBoolean("digits", true)
        val uppercase = args.optBoolean("uppercase", true)
        val password = VaultCore.generatePassword(length, symbols, digits, uppercase)
        val strength = VaultCore.strength(password)
        return ok(
            "Generated password ($length chars, $strength): $password\n" +
                "Ye save nahi hua. Save karna ho to secure_vault action=add title=... password=... bolo."
        ) {
            put("password", password)
            put("strength", strength)
            put("length", password.length)
        }
    }

    private fun status(ctx: Context): JSONObject {
        val (entries, err) = load(ctx)
        if (entries == null) return fail(err ?: "Vault load nahi hua.")
        val byType = entries.groupingBy { it.type }.eachCount()
        val byTypeJson = JSONObject()
        byType.forEach { (k, v) -> byTypeJson.put(k, v) }
        val typeText = byType.entries.sortedByDescending { it.value }.joinToString(", ") { "${it.key}: ${it.value}" }
        val sb = StringBuilder()
        sb.append("Secure Vault: ${entries.size} entries")
        if (typeText.isNotEmpty()) sb.append(" ($typeText)")
        sb.append(". Encryption: Android Keystore AES-256-GCM (device-bound). Storage: encrypted app-private prefs.")
        if (entries.isEmpty()) sb.append(" Vault khali hai.")
        return ok(sb.toString()) {
            put("count", entries.size)
            put("encrypted", true)
            put("by_type", byTypeJson)
        }
    }
}
