package com.nova.live

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.DateTimeException
import java.util.Locale

object RelationshipCore {

    const val MAX_PEOPLE = 200
    const val MAX_INTERACTIONS = 80
    const val MAX_PROMISES = 60
    const val MAX_GIFTS = 60

    data class Interaction(
        val id: String,
        val at: Long,
        val kind: String,
        val note: String
    )

    data class Promise(
        val id: String,
        val text: String,
        val dueDate: String,
        val done: Boolean,
        val createdAt: Long,
        val doneAt: Long
    )

    data class Gift(
        val id: String,
        val idea: String,
        val occasion: String,
        val status: String,
        val notes: String,
        val createdAt: Long
    )

    data class Person(
        val id: String,
        val name: String,
        val relation: String,
        val phone: String,
        val birthday: String,
        val notes: String,
        val tags: List<String>,
        val followUpDate: String,
        val lastContactAt: Long,
        val createdAt: Long,
        val updatedAt: Long,
        val interactions: List<Interaction> = emptyList(),
        val promises: List<Promise> = emptyList(),
        val gifts: List<Gift> = emptyList()
    )

    data class Draft(
        val name: String,
        val relation: String = "",
        val phone: String = "",
        val birthday: String = "",
        val notes: String = "",
        val tags: List<String> = emptyList(),
        val followUp: String = ""
    )

    data class Changes(
        val name: String? = null,
        val relation: String? = null,
        val phone: String? = null,
        val birthday: String? = null,
        val notes: String? = null,
        val tags: List<String>? = null,
        val followUp: String? = null
    )

    data class Result(
        val ok: Boolean,
        val people: List<Person> = emptyList(),
        val person: Person? = null,
        val error: String = ""
    )

    data class DueItem(
        val personId: String,
        val personName: String,
        val kind: String,
        val text: String,
        val dueDate: String,
        val daysAway: Long
    )

    private val FMT_DAY = DateTimeFormatter.ofPattern("EEE, d MMM yyyy", Locale.ENGLISH)
    private val FMT_DM = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

    fun clean(raw: String?, max: Int): String =
        (raw ?: "").trim().replace(Regex("\\s+"), " ").take(max)

    fun normalizeTags(raw: String?): List<String> =
        (raw ?: "").split(',').map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }.distinct().take(8)

    fun normalizeKind(raw: String?): String {
        val k = (raw ?: "").trim().lowercase(Locale.ROOT).replace('-', '_').replace(' ', '_')
        return when (k) {
            "", "note", "notes" -> "note"
            "call", "phone", "phone_call", "baat" -> "call"
            "meet", "meeting", "milna", "mulaqat", "in_person" -> "meeting"
            "chat", "message", "text", "whatsapp", "msg" -> "chat"
            "gift", "present" -> "gift"
            "lunch", "dinner", "coffee", "party", "outing" -> "outing"
            else -> clean(k, 20).ifEmpty { "note" }
        }.replace(' ', '_')
    }

    fun normalizeGiftStatus(raw: String?): String? = when (
        (raw ?: "").trim().lowercase(Locale.ROOT).replace('-', '_').replace(' ', '_')
    ) {
        "idea", "socha", "planned", "plan", "suggest", "wish", "wishlist" -> "idea"
        "bought", "kharida", "purchased", "ordered", "liya" -> "bought"
        "given", "gifted", "de_diya", "diya", "delivered", "done" -> "given"
        else -> null
    }

    private fun safeDate(year: Int, month: Int, day: Int): LocalDate? = try {
        LocalDate.of(year, month, day)
    } catch (_: DateTimeException) {
        null
    }

    fun normalizeDate(raw: String?, today: LocalDate = LocalDate.now()): String? {
        val text = (raw ?: "").trim().lowercase(Locale.ROOT)
        if (text.isEmpty()) return null
        when (text) {
            "today", "aaj", "now" -> return today.toString()
            "tomorrow", "kal", "tmrw" -> return today.plusDays(1).toString()
            "yesterday", "beeta", "beeta_kal" -> return today.minusDays(1).toString()
        }
        Regex("^\\+\\s*(\\d{1,3})\\s*(d|day|days|din)?$").matchEntire(text)?.let { m ->
            return today.plusDays(m.groupValues[1].toLong()).toString()
        }
        Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})$").matchEntire(text)?.let { m ->
            return safeDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())?.toString()
        }
        Regex("^(\\d{1,2})[/-](\\d{1,2})[/-](\\d{4})$").matchEntire(text)?.let { m ->
            return safeDate(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt())?.toString()
        }
        val months = mapOf(
            "jan" to 1, "january" to 1, "feb" to 2, "february" to 2, "mar" to 3, "march" to 3,
            "apr" to 4, "april" to 4, "may" to 5, "jun" to 6, "june" to 6, "jul" to 7, "july" to 7,
            "aug" to 8, "august" to 8, "sep" to 9, "sept" to 9, "september" to 9, "oct" to 10,
            "october" to 10, "nov" to 11, "november" to 11, "dec" to 12, "december" to 12
        )
        Regex("^(\\d{1,2})\\s+([a-z]+)\\.?\\s*(\\d{4})?$").matchEntire(text)?.let { m ->
            val day = m.groupValues[1].toInt()
            val month = months[m.groupValues[2]] ?: return null
            val year = m.groupValues[3].toIntOrNull() ?: today.year
            var d = safeDate(year, month, day) ?: return null
            if (m.groupValues[3].isEmpty() && d.isBefore(today)) d = d.plusYears(1)
            return d.toString()
        }
        return null
    }

    fun formatDate(iso: String): String {
        return try {
            FMT_DAY.format(LocalDate.parse(iso))
        } catch (_: Throwable) {
            if (Regex("^\\d{2}-\\d{2}$").matches(iso)) {
                val parts = iso.split('-')
                val d = safeDate(2024, parts[0].toInt(), parts[1].toInt())
                if (d != null) DateTimeFormatter.ofPattern("dd MMM", Locale.ENGLISH).format(d) else iso
            } else iso
        }
    }

    fun formatBirthday(mmdd: String): String {
        if (mmdd.length != 5) return mmdd
        val parts = mmdd.split('-')
        if (parts.size != 2) return mmdd
        val m = parts[0].toIntOrNull()
        val d = parts[1].toIntOrNull()
        if (m == null || d == null || m !in 1..12 || d !in 1..31) return mmdd
        return try {
            FMT_DM.format(LocalDate.of(2024, m, d))
        } catch (_: Throwable) {
            mmdd
        }
    }

    fun normalizeBirthday(raw: String?): String? {
        val text = (raw ?: "").trim()
        if (text.isEmpty()) return null
        val months = mapOf(
            "jan" to 1, "january" to 1, "feb" to 2, "february" to 2, "mar" to 3, "march" to 3,
            "apr" to 4, "april" to 4, "may" to 5, "jun" to 6, "june" to 6, "jul" to 7, "july" to 7,
            "aug" to 8, "august" to 8, "sep" to 9, "sept" to 9, "september" to 9, "oct" to 10,
            "october" to 10, "nov" to 11, "november" to 11, "dec" to 12, "december" to 12
        )
        val lower = text.lowercase(Locale.ROOT)
        Regex("^(\\d{1,2})[/-](\\d{1,2})$").matchEntire(lower)?.let { m ->
            val day = m.groupValues[1].toInt()
            val month = m.groupValues[2].toInt()
            return if (safeDate(2024, month, day) != null) String.format(Locale.US, "%02d-%02d", month, day) else null
        }
        Regex("^(\\d{1,2})\\s+([a-z]+)\\.?$").matchEntire(lower)?.let { m ->
            val day = m.groupValues[1].toInt()
            val month = months[m.groupValues[2]] ?: return null
            return if (safeDate(2024, month, day) != null) String.format(Locale.US, "%02d-%02d", month, day) else null
        }
        Regex("^([a-z]+)\\.?\\s+(\\d{1,2})$").matchEntire(lower)?.let { m ->
            val month = months[m.groupValues[1]] ?: return null
            val day = m.groupValues[2].toInt()
            return if (safeDate(2024, month, day) != null) String.format(Locale.US, "%02d-%02d", month, day) else null
        }
        val iso = normalizeDate(text) ?: return null
        val d = try {
            LocalDate.parse(iso)
        } catch (_: Throwable) {
            return null
        }
        return String.format(Locale.US, "%02d-%02d", d.monthValue, d.dayOfMonth)
    }

    private fun newId(prefix: String, existing: Collection<String>): String {
        var i = 1
        while (true) {
            val id = prefix + String.format(Locale.US, "%08d", i)
            if (id !in existing) return id
            i++
        }
    }

    fun sorted(people: List<Person>): List<Person> = people.sortedBy { it.name.lowercase(Locale.ROOT) }

    fun findPerson(people: List<Person>, key: String): Person? {
        val k = key.trim()
        if (k.isEmpty()) return null
        people.firstOrNull { it.id.equals(k, ignoreCase = true) }?.let { return it }
        people.firstOrNull { it.name.equals(k, ignoreCase = true) }?.let { return it }
        val partial = people.filter { it.name.contains(k, ignoreCase = true) }
        return if (partial.size == 1) partial[0] else null
    }

    fun addPerson(
        people: List<Person>,
        draft: Draft,
        now: Long,
        id: String = newId("p", people.map { it.id })
    ): Result {
        val name = clean(draft.name, 80)
        if (name.isEmpty()) return Result(false, people, error = "Naam zaroori hai (jaise 'Rahul').")
        if (people.size >= MAX_PEOPLE) {
            return Result(false, people, error = "Relationship CRM full hai ($MAX_PEOPLE log max). Kuch delete karo.")
        }
        if (people.any { it.id == id }) return Result(false, people, error = "Ye person id pehle se hai.")
        val birthday = if (draft.birthday.isBlank()) "" else {
            normalizeBirthday(draft.birthday)
                ?: return Result(false, people, error = "Birthday samajh nahi aayi: '${draft.birthday}'. Format: DD-MM ya 15 Aug ya 1995-08-15.")
        }
        val followUp = if (draft.followUp.isBlank()) "" else {
            normalizeDate(draft.followUp)
                ?: return Result(false, people, error = "Follow-up date samajh nahi aayi: '${draft.followUp}'. Format: 2026-12-30 ya 'tomorrow'.")
        }
        val person = Person(
            id = id,
            name = name,
            relation = clean(draft.relation, 40),
            phone = clean(draft.phone, 30),
            birthday = birthday,
            notes = clean(draft.notes, 1000),
            tags = draft.tags.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct().take(8),
            followUpDate = followUp,
            lastContactAt = 0L,
            createdAt = now,
            updatedAt = now
        )
        return Result(true, people + person, person)
    }

    fun updatePerson(people: List<Person>, key: String, changes: Changes, now: Long): Result {
        val current = findPerson(people, key)
            ?: return Result(false, people, error = "Person '$key' nahi mila.")
        val newBirthday = changes.birthday?.let { raw ->
            if (raw.isBlank()) "" else normalizeBirthday(raw)
                ?: return Result(false, people, error = "Birthday samajh nahi aayi: '$raw'.")
        } ?: current.birthday
        val newFollow = changes.followUp?.let { raw ->
            if (raw.isBlank()) "" else normalizeDate(raw)
                ?: return Result(false, people, error = "Follow-up date samajh nahi aayi: '$raw'.")
        } ?: current.followUpDate
        val updated = current.copy(
            name = changes.name?.let { clean(it, 80) }?.ifEmpty { current.name } ?: current.name,
            relation = changes.relation?.let { clean(it, 40) } ?: current.relation,
            phone = changes.phone?.let { clean(it, 30) } ?: current.phone,
            birthday = newBirthday,
            notes = changes.notes?.let { clean(it, 1000) } ?: current.notes,
            tags = changes.tags?.map { it.trim().lowercase(Locale.ROOT) }?.filter { it.isNotEmpty() }?.distinct()?.take(8) ?: current.tags,
            followUpDate = newFollow,
            updatedAt = maxOf(now, current.updatedAt)
        )
        return Result(true, people.map { if (it.id == current.id) updated else it }, updated)
    }

    fun removePerson(people: List<Person>, key: String): Result {
        val current = findPerson(people, key) ?: return Result(false, people, error = "Person '$key' nahi mila.")
        return Result(true, people.filter { it.id != current.id }, current)
    }

    fun logInteraction(people: List<Person>, key: String, kind: String, note: String, now: Long, at: Long = now): Result {
        val current = findPerson(people, key) ?: return Result(false, people, error = "Person '$key' nahi mila.")
        val noteClean = clean(note, 600)
        if (noteClean.isEmpty()) return Result(false, people, error = "Interaction ka note zaroori hai (kya baat hui).")
        val list = current.interactions
        val item = Interaction(
            id = newId("l", list.map { it.id }),
            at = at,
            kind = normalizeKind(kind),
            note = noteClean
        )
        val updated = current.copy(
            interactions = (list + item).sortedByDescending { it.at }.take(MAX_INTERACTIONS),
            lastContactAt = maxOf(current.lastContactAt, at),
            updatedAt = maxOf(now, current.updatedAt)
        )
        return Result(true, people.map { if (it.id == current.id) updated else it }, updated)
    }

    fun setFollowUp(people: List<Person>, key: String, rawDate: String, now: Long): Result {
        val current = findPerson(people, key) ?: return Result(false, people, error = "Person '$key' nahi mila.")
        val date = if (rawDate.isBlank()) "" else normalizeDate(rawDate)
            ?: return Result(false, people, error = "Follow-up date samajh nahi aayi: '$rawDate'.")
        val updated = current.copy(followUpDate = date, updatedAt = maxOf(now, current.updatedAt))
        return Result(true, people.map { if (it.id == current.id) updated else it }, updated)
    }

    fun addPromise(people: List<Person>, key: String, text: String, dueRaw: String, now: Long): Result {
        val current = findPerson(people, key) ?: return Result(false, people, error = "Person '$key' nahi mila.")
        val cleanText = clean(text, 300)
        if (cleanText.isEmpty()) return Result(false, people, error = "Promise kya hai batao (text zaroori hai).")
        if (current.promises.size >= MAX_PROMISES) return Result(false, people, error = "Is person ke liye promises full hain ($MAX_PROMISES max).")
        val due = if (dueRaw.isBlank()) "" else normalizeDate(dueRaw)
            ?: return Result(false, people, error = "Promise due date samajh nahi aayi: '$dueRaw'.")
        val promise = Promise(
            id = newId("q", current.promises.map { it.id }),
            text = cleanText,
            dueDate = due,
            done = false,
            createdAt = now,
            doneAt = 0L
        )
        val updated = current.copy(promises = current.promises + promise, updatedAt = maxOf(now, current.updatedAt))
        return Result(true, people.map { if (it.id == current.id) updated else it }, updated)
    }

    fun togglePromise(people: List<Person>, key: String, promiseId: String, now: Long): Result {
        val current = findPerson(people, key) ?: return Result(false, people, error = "Person '$key' nahi mila.")
        val item = current.promises.firstOrNull { it.id.equals(promiseId.trim(), ignoreCase = true) }
            ?: return Result(false, people, error = "Promise '$promiseId' nahi mila.")
        val done = !item.done
        val updated = current.copy(
            promises = current.promises.map {
                if (it.id == item.id) it.copy(done = done, doneAt = if (done) now else 0L) else it
            },
            updatedAt = maxOf(now, current.updatedAt)
        )
        return Result(true, people.map { if (it.id == current.id) updated else it }, updated)
    }

    fun removePromise(people: List<Person>, key: String, promiseId: String, now: Long): Result {
        val current = findPerson(people, key) ?: return Result(false, people, error = "Person '$key' nahi mila.")
        val item = current.promises.firstOrNull { it.id.equals(promiseId.trim(), ignoreCase = true) }
            ?: return Result(false, people, error = "Promise '$promiseId' nahi mila.")
        val remaining = current.promises.filter { it.id != item.id }
        val updated = current.copy(promises = remaining, updatedAt = maxOf(now, current.updatedAt))
        return Result(true, people.map { if (it.id == current.id) updated else it }, updated)
    }

    fun addGift(people: List<Person>, key: String, idea: String, occasion: String, notes: String, now: Long): Result {
        val current = findPerson(people, key) ?: return Result(false, people, error = "Person '$key' nahi mila.")
        val cleanIdea = clean(idea, 200)
        if (cleanIdea.isEmpty()) return Result(false, people, error = "Gift idea kya hai batao (idea zaroori hai).")
        if (current.gifts.size >= MAX_GIFTS) return Result(false, people, error = "Is person ke liye gift ideas full hain ($MAX_GIFTS max).")
        val gift = Gift(
            id = newId("g", current.gifts.map { it.id }),
            idea = cleanIdea,
            occasion = clean(occasion, 80),
            status = "idea",
            notes = clean(notes, 400),
            createdAt = now
        )
        val updated = current.copy(gifts = current.gifts + gift, updatedAt = maxOf(now, current.updatedAt))
        return Result(true, people.map { if (it.id == current.id) updated else it }, updated)
    }

    fun setGiftStatus(people: List<Person>, key: String, giftId: String, rawStatus: String, now: Long): Result {
        val current = findPerson(people, key) ?: return Result(false, people, error = "Person '$key' nahi mila.")
        val item = current.gifts.firstOrNull { it.id.equals(giftId.trim(), ignoreCase = true) }
            ?: return Result(false, people, error = "Gift '$giftId' nahi mila.")
        val status = normalizeGiftStatus(rawStatus)
            ?: return Result(false, people, error = "Status idea, bought ya given hona chahiye.")
        val updated = current.copy(
            gifts = current.gifts.map { if (it.id == item.id) it.copy(status = status) else it },
            updatedAt = maxOf(now, current.updatedAt)
        )
        return Result(true, people.map { if (it.id == current.id) updated else it }, updated)
    }

    fun removeGift(people: List<Person>, key: String, giftId: String, now: Long): Result {
        val current = findPerson(people, key) ?: return Result(false, people, error = "Person '$key' nahi mila.")
        val item = current.gifts.firstOrNull { it.id.equals(giftId.trim(), ignoreCase = true) }
            ?: return Result(false, people, error = "Gift '$giftId' nahi mila.")
        val remaining = current.gifts.filter { it.id != item.id }
        val updated = current.copy(gifts = remaining, updatedAt = maxOf(now, current.updatedAt))
        return Result(true, people.map { if (it.id == current.id) updated else it }, updated)
    }

    fun search(people: List<Person>, query: String): List<Person> {
        val tokens = query.trim().lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return sorted(people)
        return sorted(people.filter { p ->
            val hay = listOf(p.id, p.name, p.relation, p.phone, p.notes, p.tags.joinToString(" ")).joinToString("\n").lowercase(Locale.ROOT)
            tokens.all { hay.contains(it) }
        })
    }

    fun dueItems(people: List<Person>, withinDays: Int = 7, today: LocalDate = LocalDate.now()): List<DueItem> {
        val cutoff = today.plusDays(withinDays.coerceIn(0, 365).toLong())
        val out = mutableListOf<DueItem>()
        for (p in people) {
            if (p.followUpDate.isNotEmpty()) {
                try {
                    val d = LocalDate.parse(p.followUpDate)
                    if (!d.isAfter(cutoff)) {
                        out.add(
                            DueItem(
                                p.id, p.name, "follow_up",
                                if (p.notes.isNotBlank()) "Follow-up — ${p.notes.take(120)}" else "Follow-up karna hai",
                                p.followUpDate, java.time.temporal.ChronoUnit.DAYS.between(today, d)
                            )
                        )
                    }
                } catch (_: Throwable) {
                }
            }
            for (q in p.promises) {
                if (q.done || q.dueDate.isEmpty()) continue
                try {
                    val d = LocalDate.parse(q.dueDate)
                    if (!d.isAfter(cutoff)) {
                        out.add(DueItem(p.id, p.name, "promise", q.text, q.dueDate, java.time.temporal.ChronoUnit.DAYS.between(today, d)))
                    }
                } catch (_: Throwable) {
                }
            }
        }
        return out.sortedWith(compareBy({ it.dueDate }, { it.personName.lowercase(Locale.ROOT) }))
    }

    fun upcomingBirthdays(people: List<Person>, withinDays: Int = 30, today: LocalDate = LocalDate.now()): List<DueItem> {
        val window = withinDays.coerceIn(0, 366)
        val out = mutableListOf<DueItem>()
        for (p in people) {
            if (p.birthday.length != 5) continue
            val parts = p.birthday.split('-')
            val month = parts.getOrNull(0)?.toIntOrNull() ?: continue
            val day = parts.getOrNull(1)?.toIntOrNull() ?: continue
            if (month !in 1..12 || day !in 1..31) continue
            var next = try {
                LocalDate.of(today.year, month, day)
            } catch (_: Throwable) {
                continue
            }
            if (next.isBefore(today)) {
                next = try {
                    LocalDate.of(today.year + 1, month, day)
                } catch (_: Throwable) {
                    continue
                }
            }
            val days = java.time.temporal.ChronoUnit.DAYS.between(today, next)
            if (days <= window.toLong()) {
                out.add(
                    DueItem(
                        p.id, p.name, "birthday",
                        "${p.name} ka birthday${if (p.relation.isNotBlank()) " (${p.relation})" else ""}",
                        next.toString(), days
                    )
                )
            }
        }
        return out.sortedWith(compareBy({ it.dueDate }, { it.personName.lowercase(Locale.ROOT) }))
    }

    fun localDayStart(isoDate: String, hour: Int = 9, zone: ZoneId = ZoneId.systemDefault()): Long? {
        return try {
            LocalDate.parse(isoDate).atTime(hour.coerceIn(0, 23), 0).atZone(zone).toInstant().toEpochMilli()
        } catch (_: Throwable) {
            null
        }
    }
}
