package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object StudyTool {

    private const val PREFS = "nova_study"
    private const val KEY = "cards_v1"
    private val DUE_FMT = DateTimeFormatter.ofPattern("d MMM, h:mm a", Locale.ENGLISH)
        .withZone(ZoneId.systemDefault())
    private val DAY_FMT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        .withZone(ZoneId.systemDefault())

    private fun ok(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", true).put("result", message).apply(extra)

    private fun fail(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", false).put("error", message).apply(extra)

    private fun load(ctx: Context): List<StudyCore.Card> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<StudyCore.Card>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val tags = mutableListOf<String>()
                o.optJSONArray("tags")?.let { t ->
                    for (k in 0 until t.length()) tags.add(t.optString(k))
                }
                val card = StudyCore.Card(
                    id = o.optString("id"),
                    deck = StudyCore.normalizeDeck(o.optString("deck")),
                    front = o.optString("front"),
                    back = o.optString("back"),
                    tags = tags,
                    createdAt = o.optLong("createdAt", 0L),
                    dueAt = o.optLong("dueAt", 0L),
                    intervalDays = o.optInt("intervalDays", 0),
                    ease = o.optDouble("ease", 2.5).let { if (it.isNaN()) 2.5 else it },
                    reps = o.optInt("reps", 0),
                    lapses = o.optInt("lapses", 0),
                    lastReviewed = o.optLong("lastReviewed", 0L)
                )
                if (card.id.isNotEmpty() && card.front.isNotEmpty() && card.back.isNotEmpty()) out.add(card)
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun save(ctx: Context, cards: List<StudyCore.Card>) {
        val arr = JSONArray()
        for (c in cards) arr.put(cardToJson(c))
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    private fun cardToJson(c: StudyCore.Card): JSONObject {
        val tags = JSONArray()
        c.tags.forEach { tags.put(it) }
        return JSONObject()
            .put("id", c.id)
            .put("deck", c.deck)
            .put("front", c.front)
            .put("back", c.back)
            .put("tags", tags)
            .put("createdAt", c.createdAt)
            .put("dueAt", c.dueAt)
            .put("intervalDays", c.intervalDays)
            .put("ease", c.ease)
            .put("reps", c.reps)
            .put("lapses", c.lapses)
            .put("lastReviewed", c.lastReviewed)
    }

    private fun cardSummary(c: StudyCore.Card, now: Long): JSONObject = JSONObject()
        .put("id", c.id)
        .put("deck", c.deck)
        .put("front", c.front)
        .put("tags", JSONArray(c.tags))
        .put("due_at", c.dueAt)
        .put("due", dueLabel(c.dueAt, now))
        .put("interval_days", c.intervalDays)
        .put("ease", c.ease)
        .put("reps", c.reps)

    private fun provided(args: JSONObject, vararg names: String): String {
        for (n in names) {
            val v = args.optString(n).trim()
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private fun idArg(args: JSONObject): String =
        provided(args, "id", "card", "card_id")

    private fun frontArg(args: JSONObject): String = provided(args, "front", "question", "q")
    private fun backArg(args: JSONObject): String = provided(args, "back", "answer", "a")

    private fun dueLabel(dueAt: Long, now: Long): String =
        if (dueAt <= now) "due now" else "due " + DUE_FMT.format(Instant.ofEpochMilli(dueAt))

    private fun short(raw: String, max: Int = 90): String =
        raw.replace(Regex("\\s+"), " ").trim().let { if (it.length <= max) it else it.take(max - 3) + "..." }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "due" }
        return try {
            when (action) {
                "add", "new", "create" -> add(ctx, args)
                "add_many", "add-many", "import", "bulk" -> addMany(ctx, args)
                "list", "all", "cards" -> list(ctx, args)
                "due", "review", "today" -> due(ctx, args, quiz = false)
                "quiz", "test", "practice" -> due(ctx, args, quiz = true)
                "check", "answer", "verify" -> check(ctx, args)
                "reveal", "show", "answer_reveal" -> reveal(ctx, args)
                "grade", "rate", "review_grade" -> grade(ctx, args)
                "edit", "update" -> edit(ctx, args)
                "delete", "remove", "del" -> delete(ctx, args)
                "clear", "reset", "wipe" -> clear(ctx, args)
                "stats", "status", "progress" -> stats(ctx, args)
                "decks", "deck_list", "decks_list" -> decks(ctx)
                else -> fail("Unknown study action: $action. Use add, add_many, list, due, quiz, check, reveal, grade, edit, delete, clear, stats or decks.")
            }
        } catch (t: Throwable) {
            fail("Study failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun add(ctx: Context, args: JSONObject): JSONObject {
        val cards = load(ctx)
        val now = System.currentTimeMillis()
        val res = StudyCore.add(
            cards = cards,
            deck = args.optString("deck"),
            front = frontArg(args),
            back = backArg(args),
            tags = StudyCore.normalizeTags(args.optString("tags")),
            now = now
        )
        if (!res.ok || res.card == null) return fail(res.error)
        save(ctx, res.cards)
        val c = res.card
        return ok("Card add ho gaya (id ${c.id}, deck ${c.deck}).\nQ: ${c.front}\nA: ${c.back}") {
            put("id", c.id)
            put("deck", c.deck)
            put("count", res.cards.size)
            put("card", cardSummary(c, now).put("back", c.back))
        }
    }

    private fun addMany(ctx: Context, args: JSONObject): JSONObject {
        val text = provided(args, "notes", "text", "cards", "content")
        if (text.isEmpty()) {
            return fail("Cards ka text do (notes/text arg). Formats: 'Q: ...' + 'A: ...', 'question | answer', 'question :: answer', 'question = answer', 'question - answer', ya question line '?' ke baad next line answer.")
        }
        val drafts = StudyCore.parseCards(text, max = args.optInt("limit", 40).coerceIn(1, 100))
        if (drafts.isEmpty()) {
            return fail("Koi card parse nahi hua. Har card ke liye question aur answer dono chahiye (Q:/A:, '|', '::', '=', ' - ', ya '?' + next line).")
        }
        var cards = load(ctx)
        val now = System.currentTimeMillis()
        val deck = args.optString("deck")
        val tags = args.optString("tags")
        var added = 0
        var skipped = 0
        val ids = JSONArray()
        for (d in drafts) {
            val res = StudyCore.add(
                cards = cards,
                deck = deck,
                front = d.front,
                back = d.back,
                tags = StudyCore.normalizeTags(tags),
                now = now
            )
            if (res.ok && res.card != null) {
                cards = res.cards
                added++
                ids.put(res.card.id)
            } else {
                skipped++
            }
        }
        if (added > 0) save(ctx, cards)
        if (added == 0) {
            val reason = if (cards.size >= StudyCore.MAX_CARDS) {
                "Study deck full hai (${StudyCore.MAX_CARDS} cards max)."
            } else {
                "Sab cards skip ho gaye."
            }
            return fail("Koi card add nahi hua ($skipped skipped). $reason")
        }
        val msg = "$added cards add ho gaye deck '${StudyCore.normalizeDeck(deck)}' me." +
            if (skipped > 0) " $skipped skipped (duplicate ya limit)." else ""
        return ok(msg) {
            put("added", added)
            put("skipped", skipped)
            put("ids", ids)
            put("count", cards.size)
        }
    }

    private fun formatCardList(total: Int, shown: List<StudyCore.Card>, now: Long, header: String, showBack: Boolean, jsonKey: String): JSONObject {
        val lines = mutableListOf(header)
        val arr = JSONArray()
        for ((i, c) in shown.withIndex()) {
            val sb = StringBuilder()
            sb.append("${i + 1}. [${c.deck}] ${c.front}")
            if (showBack) sb.append(" → ${short(c.back)}")
            sb.append(" (id ${c.id} · ${dueLabel(c.dueAt, now)}")
            if (c.reps > 0) sb.append(" · reps ${c.reps}")
            if (c.tags.isNotEmpty()) sb.append(" · #${c.tags.joinToString(" #")}")
            sb.append(")")
            lines.add(sb.toString())
            arr.put(cardSummary(c, now).put("back", c.back))
        }
        if (total > shown.size) lines.add("... aur ${total - shown.size} cards hain. Filter ya limit badhao.")
        return ok(lines.joinToString("\n")) {
            put("count", total)
            put("shown", shown.size)
            put(jsonKey, arr)
        }
    }

    private fun list(ctx: Context, args: JSONObject): JSONObject {
        val cards = load(ctx)
        if (cards.isEmpty()) {
            return ok("Study me koi card nahi hai. study action=add front=... back=... ya action=add_many notes=... se cards banao.") {
                put("count", 0)
                put("shown", 0)
                put("cards", JSONArray())
            }
        }
        val now = System.currentTimeMillis()
        val deck = args.optString("deck").trim()
        val query = args.optString("query").trim().ifEmpty { frontArg(args) }
        val base = cards.filter { deck.isBlank() || it.deck.equals(deck, ignoreCase = true) }
        val matches = if (query.isNotBlank()) StudyCore.search(base, query) else StudyCore.search(base, "")
        val limit = args.optInt("limit", 30).coerceIn(1, 200)
        val shown = matches.take(limit)
        return formatCardList(
            matches.size, shown, now,
            "Study cards (${matches.size} total${if (deck.isNotBlank()) ", deck $deck" else ""}${if (query.isNotBlank()) ", query '$query'" else ""}):",
            showBack = true, jsonKey = "cards"
        )
    }

    private fun due(ctx: Context, args: JSONObject, quiz: Boolean): JSONObject {
        val cards = load(ctx)
        val now = System.currentTimeMillis()
        val deck = args.optString("deck").trim()
        if (cards.isEmpty()) {
            return ok("Study me koi card nahi hai. Pehle cards add karo: study action=add front=... back=...") {
                put("count", 0)
                put("cards", JSONArray())
            }
        }
        val limit = args.optInt("limit", 10).coerceIn(1, 50)
        val due = StudyCore.due(cards, deck, now, limit)
        if (due.isEmpty()) {
            val next = StudyCore.nextDueAt(cards, deck)
            val nextText = if (next != null && next > now) " Agla card due: ${DUE_FMT.format(Instant.ofEpochMilli(next))}." else ""
            val deckText = if (deck.isNotBlank()) " deck '$deck' me" else ""
            return ok("Abhi$deckText koi card due nahi hai. Sab revise ho chuka hai.$nextText") {
                put("count", 0)
                put("cards", JSONArray())
            }
        }
        val lines = mutableListOf<String>()
        val arr = JSONArray()
        if (quiz) {
            lines.add("Quiz time! ${due.size} card${if (due.size > 1) "s" else ""} due${if (deck.isNotBlank()) " (deck $deck)" else ""}. Answer chhupa hai.")
            lines.add("Jawab dene ke liye: study action=check id=<id> answer=<your answer> — ya study action=reveal id=<id> se answer dekho, phir action=grade.")
        } else {
            lines.add("Due cards (${due.size}${if (deck.isNotBlank()) ", deck $deck" else ""}):")
        }
        for ((i, c) in due.withIndex()) {
            lines.add("${i + 1}. [${c.deck}] Q: ${c.front} (id ${c.id} · ${dueLabel(c.dueAt, now)})")
            arr.put(cardSummary(c, now).put("back", c.back))
        }
        return ok(lines.joinToString("\n")) {
            put("count", due.size)
            put("quiz", quiz)
            put("cards", arr)
        }
    }

    private fun check(ctx: Context, args: JSONObject): JSONObject {
        val cards = load(ctx)
        val id = idArg(args)
        if (id.isEmpty()) return fail("Card id do (study action=due ya quiz se id dekho).")
        val card = StudyCore.find(cards, id) ?: return fail("Card '$id' nahi mila.")
        val answer = provided(args, "answer", "user_answer", "response", "text", "a")
        if (answer.isEmpty()) return fail("Apna answer do: study action=check id=${card.id} answer=...")
        val now = System.currentTimeMillis()
        val result = StudyCore.check(card, answer)
        val apply = args.optBoolean("apply", true)
        val updated = if (apply) StudyCore.grade(card, result.grade, now) else card
        if (apply) save(ctx, cards.map { if (it.id == card.id) updated else it })
        val pct = kotlin.math.round(result.score * 100).toInt()
        val sb = StringBuilder()
        sb.append(
            when {
                result.matched -> "Sahi jawab! Score $pct% (grade ${result.grade})."
                result.score >= 0.35 -> "Thoda adhoora jawab. Score $pct% (grade ${result.grade})."
                else -> "Galat jawab. Score $pct% (grade ${result.grade})."
            }
        )
        sb.append("\nCard: ${card.front}\nExpected answer: ${card.back}\nAapka answer: $answer")
        if (apply) sb.append("\nScheduling: ${result.grade} → next ${dueLabel(updated.dueAt, now)} (interval ${updated.intervalDays} din, ease ${updated.ease}).")
        return ok(sb.toString()) {
            put("id", card.id)
            put("score", result.score)
            put("grade", result.grade)
            put("matched", result.matched)
            put("applied", apply)
            if (apply) put("card", cardSummary(updated, now))
        }
    }

    private fun reveal(ctx: Context, args: JSONObject): JSONObject {
        val cards = load(ctx)
        val id = idArg(args)
        if (id.isEmpty()) return fail("Kis card ka answer dekhna hai? id do.")
        val c = StudyCore.find(cards, id) ?: return fail("Card '$id' nahi mila.")
        val now = System.currentTimeMillis()
        val sb = StringBuilder()
        sb.append("Q: ${c.front}\nA: ${c.back}\n")
        sb.append("Deck: ${c.deck} · id ${c.id} · ${dueLabel(c.dueAt, now)} · reps ${c.reps} · ease ${c.ease}")
        if (c.tags.isNotEmpty()) sb.append(" · tags ${c.tags.joinToString(", ")}")
        sb.append("\nGrade karne ke liye: study action=grade id=${c.id} grade=again|hard|good|easy")
        return ok(sb.toString()) {
            put("card", cardSummary(c, now).put("back", c.back).put("lapses", c.lapses))
        }
    }

    private fun grade(ctx: Context, args: JSONObject): JSONObject {
        val cards = load(ctx)
        val id = idArg(args)
        if (id.isEmpty()) return fail("Card id do.")
        val card = StudyCore.find(cards, id) ?: return fail("Card '$id' nahi mila.")
        val g = provided(args, "grade", "rating", "result", "quality").lowercase(Locale.ROOT)
        if (g.isEmpty()) return fail("Grade do: again, hard, good ya easy.")
        if (g !in StudyCore.GRADES) return fail("Grade '$g' valid nahi hai. Use again, hard, good ya easy.")
        val now = System.currentTimeMillis()
        val updated = StudyCore.grade(card, g, now)
        save(ctx, cards.map { if (it.id == card.id) updated else it })
        val nextText = DUE_FMT.format(Instant.ofEpochMilli(updated.dueAt))
        return ok(
            "Card graded '$g' (id ${updated.id}).\nNext due: $nextText (interval ${updated.intervalDays} din, ease ${updated.ease}, reps ${updated.reps})."
        ) {
            put("id", updated.id)
            put("grade", g)
            put("card", cardSummary(updated, now))
        }
    }

    private fun edit(ctx: Context, args: JSONObject): JSONObject {
        val cards = load(ctx)
        val id = idArg(args)
        if (id.isEmpty()) return fail("Kis card ko edit karna hai? id do.")
        val hasFront = args.has("front") || args.has("question") || args.has("q")
        val hasBack = args.has("back") || args.has("answer") || args.has("a")
        val hasDeck = args.has("deck")
        val hasTags = args.has("tags")
        if (!hasFront && !hasBack && !hasDeck && !hasTags) {
            return fail("Kya edit karna hai batao: front, back, deck ya tags.")
        }
        val front = if (hasFront) provided(args, "front", "question", "q") else null
        val back = if (hasBack) provided(args, "back", "answer", "a") else null
        val deck = if (hasDeck) args.optString("deck") else null
        val tags = if (hasTags) StudyCore.normalizeTags(args.optString("tags")) else null
        val res = StudyCore.update(cards, id, front, back, deck?.let { StudyCore.normalizeDeck(it) }, tags)
        if (!res.ok || res.card == null) return fail(res.error)
        save(ctx, res.cards)
        val changed = listOfNotNull(
            "front".takeIf { hasFront }, "back".takeIf { hasBack },
            "deck".takeIf { hasDeck }, "tags".takeIf { hasTags }
        ).joinToString(", ")
        val c = res.card
        return ok("Card update ho gaya (id ${c.id}). Changed: $changed.\nQ: ${c.front}\nA: ${c.back}") {
            put("id", c.id)
            put("card", cardSummary(c, System.currentTimeMillis()).put("back", c.back))
        }
    }

    private fun delete(ctx: Context, args: JSONObject): JSONObject {
        val cards = load(ctx)
        val id = idArg(args)
        val res = StudyCore.delete(cards, id)
        if (!res.ok || res.card == null) return fail(res.error)
        save(ctx, res.cards)
        return ok("Card delete ho gaya: \"${short(res.card.front)}\" (id ${res.card.id}).") {
            put("deleted_id", res.card.id)
            put("count", res.cards.size)
        }
    }

    private fun clear(ctx: Context, args: JSONObject): JSONObject {
        if (!args.optBoolean("confirm", false)) {
            return fail("Saare study cards delete karne ke liye confirm=true bhejo. Ye wapas nahi aayenge.")
        }
        val cards = load(ctx)
        val deck = args.optString("deck").trim()
        if (deck.isNotEmpty()) {
            val kept = cards.filter { !it.deck.equals(deck, ignoreCase = true) }
            save(ctx, kept)
            val removed = cards.size - kept.size
            return ok(
                if (removed > 0) "Deck '$deck' ke $removed cards delete ho gaye. ${kept.size} cards baaki hain."
                else "Deck '$deck' me koi card nahi mila; kuch delete nahi hua."
            ) {
                put("deleted", removed)
                put("count", kept.size)
            }
        }
        save(ctx, emptyList())
        return ok("Saare study cards clear ho gaye (${cards.size} delete).") {
            put("deleted", cards.size)
            put("count", 0)
        }
    }

    private fun stats(ctx: Context, args: JSONObject): JSONObject {
        val cards = load(ctx)
        val now = System.currentTimeMillis()
        val deck = args.optString("deck").trim()
        val s = StudyCore.stats(cards, deck, now)
        val lines = mutableListOf<String>()
        lines.add("Study stats${if (deck.isNotBlank()) " — deck '$deck'" else ""}:")
        lines.add("Total: ${s.total} cards · Due now: ${s.due}")
        lines.add("New: ${s.newCount} · Learning: ${s.learning} · Mature: ${s.mature} · Avg ease: ${s.avgEase}")
        val allDecks = StudyCore.decks(cards, now)
        if (deck.isBlank() && allDecks.isNotEmpty()) {
            lines.add("Decks (${allDecks.size}):")
            for (d in allDecks) lines.add("- ${d.name}: ${d.total} cards, ${d.due} due, ${d.newCount} new")
        }
        return ok(lines.joinToString("\n")) {
            put("total", s.total)
            put("due", s.due)
            put("new", s.newCount)
            put("learning", s.learning)
            put("mature", s.mature)
            put("avg_ease", s.avgEase)
        }
    }

    fun addWhiteboardCards(ctx: Context, deckRaw: String, drafts: List<Pair<String, String>>): Int {
        if (drafts.isEmpty()) return 0
        var cards = load(ctx)
        val now = System.currentTimeMillis()
        val deck = StudyCore.normalizeDeck(deckRaw)
        var added = 0
        for ((front, back) in drafts) {
            val res = StudyCore.add(
                cards = cards,
                deck = deck,
                front = front,
                back = back,
                tags = StudyCore.normalizeTags("whiteboard"),
                now = now
            )
            if (res.ok && res.card != null) {
                cards = res.cards
                added++
            }
        }
        if (added > 0) save(ctx, cards)
        return added
    }

    private fun decks(ctx: Context): JSONObject {
        val cards = load(ctx)
        val now = System.currentTimeMillis()
        val list = StudyCore.decks(cards, now)
        if (list.isEmpty()) {
            return ok("Abhi koi study deck nahi hai. study action=add deck=Math front=... back=... se deck banao.") {
                put("count", 0)
                put("decks", JSONArray())
            }
        }
        val lines = mutableListOf("Study decks (${list.size}):")
        val arr = JSONArray()
        for (d in list) {
            lines.add("- ${d.name}: ${d.total} cards · ${d.due} due · ${d.newCount} new")
            arr.put(JSONObject().put("name", d.name).put("total", d.total).put("due", d.due).put("new", d.newCount))
        }
        return ok(lines.joinToString("\n")) {
            put("count", list.size)
            put("decks", arr)
        }
    }
}
