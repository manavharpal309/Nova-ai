package com.nova.live

import java.util.UUID
import kotlin.random.Random

object VaultCore {

    data class Entry(
        val id: String,
        val type: String,
        val title: String,
        val username: String,
        val password: String,
        val url: String,
        val notes: String,
        val tags: List<String>,
        val createdAt: Long,
        val updatedAt: Long
    )

    data class Draft(
        val title: String,
        val type: String = "login",
        val username: String = "",
        val password: String = "",
        val url: String = "",
        val notes: String = "",
        val tags: List<String> = emptyList()
    )

    data class Changes(
        val title: String? = null,
        val type: String? = null,
        val username: String? = null,
        val password: String? = null,
        val url: String? = null,
        val notes: String? = null,
        val tags: List<String>? = null
    )

    data class Result(
        val ok: Boolean,
        val entries: List<Entry> = emptyList(),
        val entry: Entry? = null,
        val error: String = "",
        val candidates: List<Entry> = emptyList()
    )

    const val MAX_ENTRIES = 500
    const val MAX_TITLE = 80
    const val MAX_USERNAME = 120
    const val MAX_SECRET = 500
    const val MAX_URL = 500
    const val MAX_NOTES = 4000
    const val MAX_TAGS = 10
    const val MAX_TAG_LEN = 24

    val TYPES = listOf("login", "note", "card", "wifi", "api", "other")

    private val TYPE_ALIASES = mapOf(
        "login" to "login", "password" to "login", "passwords" to "login",
        "credential" to "login", "credentials" to "login", "cred" to "login",
        "account" to "login", "site" to "login", "website" to "login",
        "app" to "login", "email" to "login", "web" to "login",
        "note" to "note", "notes" to "note", "secure note" to "note",
        "text" to "note", "memo" to "note",
        "card" to "card", "cards" to "card", "credit card" to "card",
        "debit card" to "card", "bank card" to "card", "atm" to "card",
        "wifi" to "wifi", "wi-fi" to "wifi", "wi fi" to "wifi",
        "network" to "wifi", "wireless" to "wifi",
        "api" to "api", "api key" to "api", "apikey" to "api",
        "token" to "api", "key" to "api", "secret" to "api",
        "other" to "other", "misc" to "other", "miscellaneous" to "other"
    )

    fun normalizeType(raw: String?): String {
        val key = raw.orEmpty().trim().lowercase().replace(Regex("\\s+"), " ")
        if (key.isEmpty()) return "login"
        return TYPE_ALIASES[key] ?: TYPES.firstOrNull { it == key } ?: "other"
    }

    fun normalizeTags(raw: List<String>): List<String> =
        raw.flatMap { it.split(',', ';') }
            .map { it.trim().trimStart('#').lowercase() }
            .filter { it.isNotEmpty() }
            .map { it.replace(Regex("\\s+"), " ").take(MAX_TAG_LEN) }
            .distinct()
            .take(MAX_TAGS)

    fun normalizeTags(raw: String?): List<String> =
        normalizeTags(listOf(raw.orEmpty()))

    private fun clean(raw: String?, max: Int): String =
        raw.orEmpty().replace("\u0000", "").trim().take(max)

    fun newId(existing: Collection<Entry> = emptyList()): String {
        var id: String
        do {
            id = "v" + UUID.randomUUID().toString().replace("-", "").take(8)
        } while (existing.any { it.id == id })
        return id
    }

    private fun fail(message: String, candidates: List<Entry> = emptyList()): Result =
        Result(false, error = message, candidates = candidates)

    private fun ambiguous(entries: List<Entry>, matches: List<Entry>, message: String): Result =
        Result(false, entries = entries, error = message, candidates = matches.take(8))

    fun add(entries: List<Entry>, draft: Draft, now: Long, id: String = newId(entries)): Result {
        val title = clean(draft.title, MAX_TITLE)
        if (title.isEmpty()) return fail("Title ya name zaroori hai (jaise Netflix, HDFC card).")
        if (entries.size >= MAX_ENTRIES) {
            return fail("Vault full hai ($MAX_ENTRIES entries max). Pehle kuch purani entries delete karo.")
        }
        if (entries.any { it.id == id }) return fail("Ye id pehle se maujood hai.")
        val entry = Entry(
            id = id,
            type = normalizeType(draft.type),
            title = title,
            username = clean(draft.username, MAX_USERNAME),
            password = clean(draft.password, MAX_SECRET),
            url = clean(draft.url, MAX_URL),
            notes = clean(draft.notes, MAX_NOTES),
            tags = normalizeTags(draft.tags),
            createdAt = now,
            updatedAt = now
        )
        return Result(true, entries + entry, entry)
    }

    fun find(entries: List<Entry>, key: String): Result {
        val k = key.trim()
        if (k.isEmpty()) return fail("Entry ka id ya title do.")
        entries.firstOrNull { it.id.equals(k, ignoreCase = true) }?.let {
            return Result(true, entries, it)
        }
        val exact = entries.filter { it.title.equals(k, ignoreCase = true) }
        if (exact.size == 1) return Result(true, entries, exact[0])
        if (exact.size > 1) {
            return ambiguous(entries, exact, "Ek se zyada entries ka title '$k' hai. list se id dekhkar id use karo.")
        }
        val partial = entries.filter {
            it.title.contains(k, ignoreCase = true) || it.username.contains(k, ignoreCase = true)
        }
        if (partial.size == 1) return Result(true, entries, partial[0])
        if (partial.size > 1) {
            return ambiguous(entries, partial, "'$k' se kai entries match hui. Poora title ya id use karo.")
        }
        return fail("Vault me '$k' nahi mila.")
    }

    fun update(entries: List<Entry>, key: String, changes: Changes, now: Long): Result {
        val found = find(entries, key)
        if (!found.ok || found.entry == null) return found
        val current = found.entry
        val newTitle = changes.title?.let { clean(it, MAX_TITLE) }
        if (newTitle != null && newTitle.isEmpty()) return fail("Title khali nahi ho sakta.")
        val updated = current.copy(
            title = newTitle ?: current.title,
            type = changes.type?.let { normalizeType(it) } ?: current.type,
            username = changes.username?.let { clean(it, MAX_USERNAME) } ?: current.username,
            password = changes.password?.let { clean(it, MAX_SECRET) } ?: current.password,
            url = changes.url?.let { clean(it, MAX_URL) } ?: current.url,
            notes = changes.notes?.let { clean(it, MAX_NOTES) } ?: current.notes,
            tags = changes.tags?.let { normalizeTags(it) } ?: current.tags,
            updatedAt = maxOf(now, current.updatedAt)
        )
        val out = entries.map { if (it.id == current.id) updated else it }
        return Result(true, out, updated)
    }

    fun delete(entries: List<Entry>, key: String): Result {
        val found = find(entries, key)
        if (!found.ok || found.entry == null) return found
        val target = found.entry
        return Result(true, entries.filter { it.id != target.id }, target)
    }

    fun search(entries: List<Entry>, query: String): List<Entry> {
        val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return sorted(entries)
        return sorted(entries.filter { e ->
            val hay = listOf(e.id, e.title, e.username, e.url, e.notes, e.type, e.tags.joinToString(" "))
                .joinToString("\n").lowercase()
            tokens.all { hay.contains(it) }
        })
    }

    fun sorted(entries: List<Entry>): List<Entry> =
        entries.sortedWith(compareByDescending<Entry> { it.updatedAt }.thenBy { it.title.lowercase() })

    fun mask(value: String): String = if (value.isEmpty()) "" else "••••••"

    fun generatePassword(
        length: Int = 16,
        symbols: Boolean = true,
        digits: Boolean = true,
        uppercase: Boolean = true,
        random: Random = Random.Default
    ): String {
        val n = length.coerceIn(6, 64)
        val lower = "abcdefghijkmnopqrstuvwxyz"
        val upper = "ABCDEFGHJKLMNPQRSTUVWXYZ"
        val nums = "23456789"
        val syms = "!@#$%^&*-_=+"
        val chosen = mutableListOf<Char>()
        chosen.add(lower[random.nextInt(lower.length)])
        if (uppercase) chosen.add(upper[random.nextInt(upper.length)])
        if (digits) chosen.add(nums[random.nextInt(nums.length)])
        if (symbols && n > chosen.size) chosen.add(syms[random.nextInt(syms.length)])
        val pool = buildString {
            append(lower)
            if (uppercase) append(upper)
            if (digits) append(nums)
            if (symbols) append(syms)
        }
        while (chosen.size < n) chosen.add(pool[random.nextInt(pool.length)])
        for (i in chosen.indices.reversed()) {
            val j = random.nextInt(i + 1)
            val tmp = chosen[i]
            chosen[i] = chosen[j]
            chosen[j] = tmp
        }
        return chosen.joinToString("")
    }

    fun strength(password: String): String {
        val classes = listOf(
            Regex("[a-z]"), Regex("[A-Z]"), Regex("[0-9]"), Regex("[^A-Za-z0-9]")
        ).count { it.containsMatchIn(password) }
        return when {
            password.length >= 12 && classes >= 3 -> "strong"
            password.length >= 8 && (classes >= 2 || password.length >= 12) -> "medium"
            else -> "weak"
        }
    }
}
