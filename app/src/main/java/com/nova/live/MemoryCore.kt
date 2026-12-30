package com.nova.live

/**
 * Pure memory logic (no Android deps) for Memory 2.0: kinds, keyword
 * auto-recall ranking, dedupe, pruning and digests.
 */
object MemoryCore {

    const val MAX_ITEMS = 120
    const val MAX_TEXT = 300
    const val MAX_SUMMARY_TEXT = 600
    const val EPISODE_TTL_DAYS = 30L
    const val MAX_SUMMARIES = 12

    val KINDS = listOf(
        "person", "preference", "routine", "event", "feeling", "promise", "fact",
        "episode", "summary"
    )

    data class Entry(
        val text: String,
        val kind: String = "fact",
        val at: Long = 0L
    )

    private const val DAY_MS = 86_400_000L

    private val STOPWORDS = setOf(
        "hai", "hain", "ka", "ki", "ke", "ko", "se", "me", "mein", "mera", "meri", "mere",
        "mujhe", "main", "mai", "tum", "tumhe", "aap", "aapko", "hum", "humara", "humari",
        "is", "us", "ye", "yeh", "wo", "woh", "tha", "thi", "the", "ho", "hua", "hui", "kar",
        "karo", "karna", "kiya", "kaise", "kya", "kab", "kahan", "kyun", "kyu", "aur", "ya",
        "par", "bhi", "to", "toh", "na", "nahi", "nhi", "ek", "jo", "wala", "wali", "user",
        "a", "an", "are", "was", "were", "of", "and", "or", "for", "in", "on", "at", "it",
        "this", "that", "my", "i", "you", "your", "about", "with", "what", "how", "when",
        "where", "why", "do", "does", "did", "be", "been", "have", "has", "had", "from",
        "by", "as", "not", "no", "yes", "please", "nova",
        "है", "हैं", "का", "की", "के", "को", "से", "में", "मैं", "मुझे", "मेरा", "मेरी",
        "मेरे", "तुम", "आप", "यह", "वह", "और", "या", "पर", "भी", "तो", "न", "नहीं", "एक", "जो"
    )

    fun kindOf(raw: String): String {
        val k = raw.trim().lowercase()
        return if (k in KINDS) k else "fact"
    }

    fun maxTextFor(kind: String): Int =
        if (kindOf(kind) == "summary") MAX_SUMMARY_TEXT else MAX_TEXT

    fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")

    fun tokens(text: String): Set<String> {
        if (text.isBlank()) return emptySet()
        return normalize(text)
            .split(' ')
            .asSequence()
            .filter { it.length >= 2 && it !in STOPWORDS }
            .toSet()
    }

    fun similarity(a: String, b: String): Double {
        val na = normalize(a)
        val nb = normalize(b)
        if (na.isEmpty() || nb.isEmpty()) return 0.0
        if (na == nb) return 1.0
        val ta = tokens(a)
        val tb = tokens(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val inter = ta.count { it in tb }
        val union = ta.size + tb.size - inter
        return if (union == 0) 0.0 else inter.toDouble() / union.toDouble()
    }

    fun isDuplicate(
        existingTexts: Collection<String>,
        text: String,
        threshold: Double = 0.85
    ): Boolean {
        val n = normalize(text)
        if (n.isEmpty()) return false
        for (e in existingTexts) {
            if (normalize(e) == n) return true
            if (similarity(e, text) >= threshold) return true
        }
        return false
    }

    fun score(query: String, entry: Entry, now: Long): Double {
        val qt = tokens(query)
        if (qt.isEmpty()) return 0.0
        val en = normalize(entry.text)
        val et = tokens(entry.text)
        var score = 0.0
        for (t in qt) {
            if (t in et) {
                score += 2.5
            } else if (t.length >= 4 && (en.contains(t) || et.any { it.startsWith(t) })) {
                score += 1.2
            }
        }
        if (score <= 0.0) return 0.0
        val kind = kindOf(entry.kind)
        if (normalize(query).contains(kind)) score += 1.0
        score += when (kind) {
            "preference", "fact", "person", "promise", "routine" -> 0.3
            "summary", "episode", "event" -> 0.2
            else -> 0.1
        }
        if (entry.at > 0L && now > 0L) {
            val ageDays = (now - entry.at).coerceAtLeast(0L) / DAY_MS.toDouble()
            score += (1.0 - ageDays / 120.0).coerceIn(0.0, 1.0) * 0.6
            if (ageDays > 60.0) score -= (ageDays - 60.0) / 300.0
        }
        return score
    }

    fun rank(entries: List<Entry>, query: String?, limit: Int, now: Long): List<Entry> {
        if (entries.isEmpty() || limit <= 0) return emptyList()
        val q = query?.trim().orEmpty()
        if (q.isEmpty() || tokens(q).isEmpty()) return recent(entries, limit)
        val scored = entries.map { it to score(q, it, now) }
            .filter { it.second > 0.0 }
            .sortedWith(
                compareByDescending<Pair<Entry, Double>> { it.second }
                    .thenByDescending { it.first.at }
            )
        if (scored.isEmpty()) return recent(entries, limit)
        return scored.take(limit).map { it.first }
    }

    private fun recent(entries: List<Entry>, limit: Int): List<Entry> =
        entries.sortedWith(
            compareByDescending<Entry> { it.at }
                .thenByDescending { kindPriority(it.kind) }
        ).take(limit)

    private fun kindPriority(kindRaw: String): Int = when (kindOf(kindRaw)) {
        "preference", "fact", "person", "promise", "routine" -> 3
        "episode", "summary", "event" -> 2
        else -> 1
    }

    fun prune(
        entries: List<Entry>,
        now: Long,
        maxItems: Int = MAX_ITEMS,
        episodeTtlDays: Long = EPISODE_TTL_DAYS
    ): List<Entry> {
        val clean = entries.filter { it.text.isNotBlank() }
        val ttlMs = episodeTtlDays.coerceAtLeast(0L) * DAY_MS
        val afterTtl = if (ttlMs > 0L && now > 0L) {
            clean.filter { e ->
                val kind = kindOf(e.kind)
                !(kind == "episode" && e.at > 0L && now - e.at > ttlMs)
            }
        } else {
            clean
        }
        val oldSummaryIdx = afterTtl.withIndex()
            .filter { kindOf(it.value.kind) == "summary" }
            .sortedByDescending { it.value.at }
            .drop(MAX_SUMMARIES)
            .map { it.index }
            .toSet()
        var kept = afterTtl.filterIndexed { i, _ -> i !in oldSummaryIdx }.toMutableList()
        val cap = maxItems.coerceAtLeast(1)
        if (kept.size > cap) {
            val drop = kept.withIndex()
                .sortedWith(
                    compareBy<IndexedValue<Entry>> { kindPriority(it.value.kind) }
                        .thenBy { it.value.at }
                )
                .take(kept.size - cap)
                .map { it.index }
                .toSet()
            kept = kept.filterIndexed { i, _ -> i !in drop }.toMutableList()
        }
        return kept
    }

    fun merge(
        existing: List<Entry>,
        incoming: List<Entry>,
        threshold: Double = 0.85
    ): Pair<List<Entry>, Int> {
        val out = existing.toMutableList()
        var added = 0
        for (raw in incoming) {
            val kind = kindOf(raw.kind)
            val text = raw.text.trim().take(maxTextFor(kind))
            if (text.isEmpty()) continue
            if (isDuplicate(out.map { it.text }, text, threshold)) continue
            out.add(Entry(text, kind, if (raw.at > 0L) raw.at else 0L))
            added++
        }
        return out to added
    }

    fun digest(
        entries: List<Entry>,
        fromMs: Long,
        toMs: Long,
        maxLines: Int = 12
    ): String {
        val picked = entries
            .filter { it.text.isNotBlank() && (it.at == 0L || (it.at in fromMs..toMs)) }
            .sortedByDescending { it.at }
            .take(maxLines.coerceAtLeast(1))
        if (picked.isEmpty()) return ""
        return picked.joinToString("\n") { "- [${kindOf(it.kind)}] ${it.text.trim()}" }
    }
}
