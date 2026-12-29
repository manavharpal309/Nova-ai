package com.nova.live

import java.util.UUID

object VisualMemoryCore {

    const val MAX_ENTRIES = 300
    const val MAX_TEXT = 2000
    const val MAX_DETAILS = 4000
    const val MAX_IMAGE = 500
    const val MAX_TAGS = 8
    const val MAX_TAG_LEN = 24

    val SOURCES = listOf("screen", "camera", "manual", "share", "other")

    data class Entry(
        val id: String,
        val source: String,
        val summary: String,
        val details: String,
        val tags: List<String>,
        val imagePath: String,
        val createdAt: Long
    )

    data class Draft(
        val description: String,
        val details: String = "",
        val source: String = "manual",
        val tags: List<String> = emptyList(),
        val imagePath: String = ""
    )

    data class Result(
        val ok: Boolean,
        val entries: List<Entry> = emptyList(),
        val entry: Entry? = null,
        val error: String = ""
    )

    private val SOURCE_ALIASES = mapOf(
        "screen" to "screen", "screenshot" to "screen", "display" to "screen",
        "camera" to "camera", "photo" to "camera", "picture" to "camera", "image" to "camera",
        "manual" to "manual", "note" to "manual", "text" to "manual", "typed" to "manual",
        "share" to "share", "shared" to "share",
        "other" to "other"
    )

    fun normalizeSource(raw: String?): String {
        val key = raw.orEmpty().trim().lowercase()
        return SOURCE_ALIASES[key] ?: "other"
    }

    fun normalizeTags(raw: List<String>): List<String> =
        raw.flatMap { it.split(',', ';') }
            .map { it.trim().trimStart('#').lowercase() }
            .filter { it.isNotEmpty() }
            .map { it.replace(Regex("\\s+"), " ").take(MAX_TAG_LEN) }
            .distinct()
            .take(MAX_TAGS)

    fun normalizeTags(raw: String?): List<String> = normalizeTags(listOf(raw.orEmpty()))

    private fun clean(raw: String?, max: Int): String =
        raw.orEmpty().replace("\u0000", "").trim().take(max)

    fun newId(existing: Collection<Entry> = emptyList()): String {
        var id: String
        do {
            id = "m" + UUID.randomUUID().toString().replace("-", "").take(8)
        } while (existing.any { it.id == id })
        return id
    }

    fun add(entries: List<Entry>, draft: Draft, now: Long, id: String = newId(entries)): Result {
        val summary = clean(draft.description, MAX_TEXT)
        if (summary.isEmpty()) return Result(false, error = "Description zaroori hai: kya dekha/yaad rakhna hai batao.")
        if (entries.size >= MAX_ENTRIES) {
            return Result(false, error = "Visual memory full hai ($MAX_ENTRIES entries max). Kuch purani entries delete karo.")
        }
        if (entries.any { it.id == id }) return Result(false, error = "Ye memory id pehle se maujood hai.")
        val entry = Entry(
            id = id,
            source = normalizeSource(draft.source),
            summary = summary,
            details = clean(draft.details, MAX_DETAILS),
            tags = normalizeTags(draft.tags),
            imagePath = clean(draft.imagePath, MAX_IMAGE),
            createdAt = now
        )
        return Result(true, entries + entry, entry)
    }

    fun sorted(entries: List<Entry>): List<Entry> =
        entries.sortedWith(compareByDescending<Entry> { it.createdAt }.thenBy { it.id })

    private fun tokens(query: String): List<String> =
        query.trim().lowercase().split(Regex("[^a-z0-9@._-]+")).filter { it.isNotEmpty() }

    fun search(entries: List<Entry>, query: String): List<Entry> {
        val q = tokens(query)
        if (q.isEmpty()) return sorted(entries)
        return sorted(entries.filter { e ->
            val hay = listOf(e.id, e.source, e.summary, e.details, e.imagePath, e.tags.joinToString(" "))
                .joinToString("\n").lowercase()
            q.all { hay.contains(it) }
        })
    }

    fun delete(entries: List<Entry>, id: String): Result {
        val key = id.trim()
        if (key.isEmpty()) return Result(false, entries = entries, error = "Memory id do.")
        val target = entries.firstOrNull { it.id.equals(key, ignoreCase = true) }
            ?: return Result(false, entries = entries, error = "Memory '$key' nahi mili.")
        return Result(true, entries.filter { it.id != target.id }, target)
    }

    fun latest(entries: List<Entry>, limit: Int = 5): List<Entry> =
        sorted(entries).take(limit.coerceIn(1, 50))

    fun oneLine(e: Entry): String {
        val line = e.summary.lineSequence().firstOrNull()?.trim().orEmpty()
        return if (line.length <= 120) line else line.take(117) + "..."
    }
}
