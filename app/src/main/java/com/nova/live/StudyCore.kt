package com.nova.live

import java.util.UUID
import kotlin.math.ceil
import kotlin.math.round

object StudyCore {

    const val MAX_CARDS = 2000
    const val MAX_DECK = 40
    const val MAX_FRONT = 300
    const val MAX_BACK = 1000
    const val MAX_TAGS = 8
    const val MAX_TAG_LEN = 24
    const val DAY_MS = 86_400_000L
    const val RELEARN_MS = 10 * 60_000L

    val GRADES = listOf("again", "hard", "good", "easy")

    private val STOP_WORDS = setOf(
        "a", "an", "the", "is", "are", "was", "were", "of", "to", "in", "on",
        "at", "for", "and", "or", "ka", "ki", "ke", "hai", "hain", "ko", "se",
        "me", "mein", "ye", "yeh", "wo", "woh", "ek"
    )

    data class Card(
        val id: String,
        val deck: String,
        val front: String,
        val back: String,
        val tags: List<String>,
        val createdAt: Long,
        val dueAt: Long,
        val intervalDays: Int = 0,
        val ease: Double = 2.5,
        val reps: Int = 0,
        val lapses: Int = 0,
        val lastReviewed: Long = 0L
    )

    data class Draft(val front: String, val back: String)

    data class Result(
        val ok: Boolean,
        val cards: List<Card> = emptyList(),
        val card: Card? = null,
        val error: String = ""
    )

    data class AddResult(
        val ok: Boolean,
        val cards: List<Card> = emptyList(),
        val card: Card? = null,
        val error: String = "",
        val skipped: Int = 0
    )

    data class CheckResult(val score: Double, val grade: String, val matched: Boolean)

    data class Stats(
        val total: Int,
        val due: Int,
        val newCount: Int,
        val learning: Int,
        val mature: Int,
        val avgEase: Double
    )

    data class DeckInfo(val name: String, val total: Int, val due: Int, val newCount: Int)

    fun normalizeDeck(raw: String?): String {
        val text = raw.orEmpty().replace(Regex("\\s+"), " ").trim().take(MAX_DECK)
        return text.ifEmpty { "General" }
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
        raw.orEmpty().replace("\u0000", "").replace(Regex("\\s+"), " ").trim().take(max)

    fun newId(existing: Collection<Card> = emptyList()): String {
        var id: String
        do {
            id = "s" + UUID.randomUUID().toString().replace("-", "").take(8)
        } while (existing.any { it.id == id })
        return id
    }

    fun add(
        cards: List<Card>,
        deck: String,
        front: String,
        back: String,
        tags: List<String>,
        now: Long,
        id: String = newId(cards)
    ): AddResult {
        val f = clean(front, MAX_FRONT)
        val b = clean(back, MAX_BACK)
        if (f.isEmpty()) return AddResult(false, error = "Card ka front (question) khali nahi ho sakta.")
        if (b.isEmpty()) return AddResult(false, error = "Card ka back (answer) khali nahi ho sakta.")
        if (cards.size >= MAX_CARDS) {
            return AddResult(false, error = "Study deck full hai ($MAX_CARDS cards max). Kuch cards delete karo.")
        }
        if (cards.any { it.id == id }) return AddResult(false, error = "Ye card id pehle se maujood hai.")
        val card = Card(
            id = id,
            deck = normalizeDeck(deck),
            front = f,
            back = b,
            tags = normalizeTags(tags),
            createdAt = now,
            dueAt = now
        )
        return AddResult(true, cards + card, card)
    }

    fun find(cards: List<Card>, id: String): Card? {
        val key = id.trim()
        if (key.isEmpty()) return null
        return cards.firstOrNull { it.id.equals(key, ignoreCase = true) }
    }

    fun grade(card: Card, rawGrade: String, now: Long): Card {
        val g = rawGrade.trim().lowercase().takeIf { it in GRADES } ?: "good"
        var ease = card.ease
        var interval = card.intervalDays
        var lapses = card.lapses
        val dueAt: Long
        when (g) {
            "again" -> {
                lapses += 1
                ease = maxOf(1.3, ease - 0.2)
                interval = 0
                dueAt = now + RELEARN_MS
            }
            "hard" -> {
                ease = maxOf(1.3, ease - 0.05)
                interval = maxOf(1, ceil(interval * 1.2).toInt())
                dueAt = now + interval * DAY_MS
            }
            "easy" -> {
                ease = minOf(3.5, ease + 0.15)
                interval = if (card.reps == 0) 4 else maxOf(1, round(interval * ease).toInt() + 1)
                dueAt = now + interval * DAY_MS
            }
            else -> {
                interval = when {
                    card.reps == 0 -> 1
                    card.reps == 1 -> 3
                    interval <= 0 -> 1
                    else -> maxOf(1, round(interval * ease).toInt())
                }
                dueAt = now + interval * DAY_MS
            }
        }
        ease = round(ease * 100.0) / 100.0
        return card.copy(
            intervalDays = interval,
            ease = ease,
            reps = card.reps + 1,
            lapses = lapses,
            dueAt = dueAt,
            lastReviewed = now
        )
    }

    private fun answerTokens(raw: String): List<String> =
        raw.lowercase()
            .replace(Regex("[^a-z0-9\\u0900-\\u097F]+"), " ")
            .split(' ')
            .map { it.trim() }
            .filter { it.isNotEmpty() && it !in STOP_WORDS }

    fun scoreAnswer(back: String, answer: String): Double {
        val expected = answerTokens(back)
        val given = answerTokens(answer)
        if (expected.isEmpty() || given.isEmpty()) return 0.0
        val e = expected.joinToString(" ")
        val g = given.joinToString(" ")
        if (e == g) return 1.0
        if (g.length >= 3 && e.contains(g)) return 0.95
        if (e.length >= 3 && g.contains(e)) return 0.9
        val expSet = expected.toSet()
        val givenSet = given.toSet()
        val matched = expSet.count { it in givenSet }
        if (matched == 0) return 0.0
        val precision = matched.toDouble() / givenSet.size
        val recall = matched.toDouble() / expSet.size
        return round((0.5 * precision + 0.5 * recall) * 100.0) / 100.0
    }

    fun check(card: Card, answer: String): CheckResult {
        val score = scoreAnswer(card.back, answer)
        val grade = when {
            score >= 0.99 -> "easy"
            score >= 0.65 -> "good"
            score >= 0.35 -> "hard"
            else -> "again"
        }
        return CheckResult(score, grade, grade == "good" || grade == "easy")
    }

    private fun deckMatch(card: Card, deck: String): Boolean =
        deck.isBlank() || card.deck.equals(deck.trim(), ignoreCase = true)

    fun due(cards: List<Card>, deck: String, now: Long, limit: Int = 10): List<Card> =
        cards.filter { deckMatch(it, deck) && it.dueAt <= now }
            .sortedWith(compareBy<Card> { it.dueAt }.thenBy { it.createdAt }.thenBy { it.id })
            .take(limit.coerceIn(1, 100))

    fun nextDueAt(cards: List<Card>, deck: String): Long? =
        cards.filter { deckMatch(it, deck) }.minOfOrNull { it.dueAt }

    fun search(cards: List<Card>, query: String): List<Card> {
        val tokens = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        val base = if (tokens.isEmpty()) cards else cards.filter { c ->
            val hay = listOf(c.id, c.deck, c.front, c.back, c.tags.joinToString(" "))
                .joinToString("\n").lowercase()
            tokens.all { hay.contains(it) }
        }
        return base.sortedWith(compareBy<Card> { it.deck.lowercase() }.thenBy { it.front.lowercase() }.thenBy { it.id })
    }

    fun decks(cards: List<Card>, now: Long): List<DeckInfo> =
        cards.groupBy { it.deck }
            .map { (name, list) ->
                DeckInfo(
                    name = name,
                    total = list.size,
                    due = list.count { it.dueAt <= now },
                    newCount = list.count { it.reps == 0 }
                )
            }
            .sortedBy { it.name.lowercase() }

    fun stats(cards: List<Card>, deck: String, now: Long): Stats {
        val list = cards.filter { deckMatch(it, deck) }
        val avg = if (list.isEmpty()) 0.0 else round(list.map { it.ease }.average() * 100.0) / 100.0
        return Stats(
            total = list.size,
            due = list.count { it.dueAt <= now },
            newCount = list.count { it.reps == 0 },
            learning = list.count { it.reps > 0 && it.intervalDays < 21 },
            mature = list.count { it.reps > 0 && it.intervalDays >= 21 },
            avgEase = avg
        )
    }

    fun update(cards: List<Card>, id: String, front: String?, back: String?, deck: String?, tags: List<String>?): Result {
        val current = find(cards, id) ?: return Result(false, cards = cards, error = "Card '$id' nahi mila.")
        val f = front?.let { clean(it, MAX_FRONT) }
        if (f != null && f.isEmpty()) return Result(false, cards = cards, error = "Front khali nahi ho sakta.")
        val b = back?.let { clean(it, MAX_BACK) }
        if (b != null && b.isEmpty()) return Result(false, cards = cards, error = "Back khali nahi ho sakta.")
        val updated = current.copy(
            front = f ?: current.front,
            back = b ?: current.back,
            deck = deck?.let { normalizeDeck(it) } ?: current.deck,
            tags = tags?.let { normalizeTags(it) } ?: current.tags
        )
        return Result(true, cards.map { if (it.id == current.id) updated else it }, updated)
    }

    fun delete(cards: List<Card>, id: String): Result {
        val current = find(cards, id) ?: return Result(false, cards = cards, error = "Card '$id' nahi mila.")
        return Result(true, cards.filter { it.id != current.id }, current)
    }

    fun parseCards(text: String, max: Int = 40): List<Draft> {
        val limit = max.coerceIn(1, 100)
        val lines = text.replace("\r\n", "\n").split('\n').map { it.trim() }
        val out = mutableListOf<Draft>()
        val seen = mutableSetOf<String>()
        val labelRe = Regex("(?i)^(q|a)(?:uestion|nswer)?\\s*[:.)-]")
        val questionRe = Regex("(?i)^q(?:uestion)?\\s*[:.)-]\\s*(.+)$")
        val answerRe = Regex("(?i)^a(?:nswer)?\\s*[:.)-]\\s*(.*)$")
        val inlineRe = Regex("(?i)^q(?:uestion)?\\s*[:.)-]\\s*(.+?)\\s+a(?:nswer)?\\s*[:.)-]\\s*(.+)$")
        val sepRe = Regex("\\s\\|\\s|\\s::\\s|\\s=\\s|\\s-\\s|\\||::")

        fun push(frontRaw: String, backRaw: String) {
            if (out.size >= limit) return
            val f = frontRaw
                .replace(Regex("^[-*•]\\s+"), "")
                .replace(Regex("^\\d+[.)]\\s+"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
                .trim('"')
                .take(MAX_FRONT)
            val b = backRaw.replace(Regex("\\s+"), " ").trim().trim('"').take(MAX_BACK)
            if (f.isEmpty() || b.isEmpty() || f.equals(b, ignoreCase = true)) return
            val key = f.lowercase() + "\u0000" + b.lowercase()
            if (seen.add(key)) out.add(Draft(f, b))
        }

        var i = 0
        while (i < lines.size && out.size < limit) {
            val line = lines[i]
            if (line.isEmpty()) {
                i++
                continue
            }
            val inline = inlineRe.matchEntire(line)
            if (inline != null) {
                push(inline.groupValues[1], inline.groupValues[2])
                i++
                continue
            }
            val q = questionRe.matchEntire(line)
            if (q != null) {
                var j = i + 1
                while (j < lines.size && lines[j].isEmpty()) j++
                if (j < lines.size) {
                    val ans = answerRe.matchEntire(lines[j])
                    if (ans != null) {
                        val sb = StringBuilder(ans.groupValues[1])
                        j++
                        while (j < lines.size && lines[j].isNotEmpty() &&
                            !labelRe.containsMatchIn(lines[j])
                        ) {
                            sb.append(' ').append(lines[j])
                            j++
                        }
                        push(q.groupValues[1], sb.toString())
                        i = j
                        continue
                    }
                }
                i++
                continue
            }
            if (answerRe.matchEntire(line) != null) {
                i++
                continue
            }
            if (line.endsWith("?")) {
                var j = i + 1
                while (j < lines.size && lines[j].isEmpty()) j++
                if (j < lines.size) {
                    val next = lines[j]
                    val structured = next.endsWith("?") || sepRe.containsMatchIn(next) || labelRe.containsMatchIn(next)
                    if (!structured) {
                        push(line, next)
                        i = j + 1
                        continue
                    }
                }
            }
            for (sep in listOf(" | ", " :: ", " = ", " - ", "|", "::")) {
                val idx = line.indexOf(sep)
                if (idx > 0) {
                    val f = line.substring(0, idx).trim()
                    val b = line.substring(idx + sep.length).trim()
                    val maxFront = if (sep == " - ") 80 else 160
                    if (f.isNotEmpty() && b.isNotEmpty() && f.length <= maxFront) {
                        push(f, b)
                        break
                    }
                }
            }
            i++
        }
        return out
    }
}
