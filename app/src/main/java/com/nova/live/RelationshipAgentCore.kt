package com.nova.live

import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit

object RelationshipAgentCore {

    data class Stale(
        val personId: String,
        val name: String,
        val relation: String,
        val daysSince: Long,
        val neverContacted: Boolean
    )

    data class PromiseStats(val open: Int, val overdue: Int)

    data class GiftIdea(
        val personName: String,
        val idea: String,
        val occasion: String,
        val daysToBirthday: Long
    )

    fun dueLabel(daysAway: Long): String = when {
        daysAway < 0 -> "${-daysAway} din late"
        daysAway == 0L -> "Aaj"
        daysAway == 1L -> "Kal"
        else -> "$daysAway din baad"
    }

    fun staleContacts(
        people: List<RelationshipCore.Person>,
        staleDays: Int,
        now: Long
    ): List<Stale> {
        val threshold = staleDays.coerceIn(1, 3650)
        val out = mutableListOf<Stale>()
        for (p in people) {
            val last = if (p.lastContactAt > 0) p.lastContactAt else p.createdAt
            if (last <= 0) continue
            val days = TimeUnit.MILLISECONDS.toDays((now - last).coerceAtLeast(0))
            if (days >= threshold) {
                out.add(Stale(p.id, p.name, p.relation, days, p.lastContactAt <= 0))
            }
        }
        return out.sortedWith(compareByDescending<Stale> { it.daysSince }.thenBy { it.name.lowercase(Locale.ROOT) })
    }

    fun promiseStats(people: List<RelationshipCore.Person>, today: LocalDate = LocalDate.now()): PromiseStats {
        var open = 0
        var overdue = 0
        for (p in people) {
            for (q in p.promises) {
                if (q.done) continue
                open++
                if (q.dueDate.isNotEmpty()) {
                    try {
                        if (LocalDate.parse(q.dueDate).isBefore(today)) overdue++
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        return PromiseStats(open, overdue)
    }

    fun birthdayGiftIdeas(
        people: List<RelationshipCore.Person>,
        withinDays: Int = 30,
        today: LocalDate = LocalDate.now()
    ): List<GiftIdea> {
        val birthdays = RelationshipCore.upcomingBirthdays(people, withinDays, today)
        if (birthdays.isEmpty()) return emptyList()
        val byId = people.associateBy { it.id }
        val out = mutableListOf<GiftIdea>()
        for (b in birthdays) {
            val p = byId[b.personId] ?: continue
            for (g in p.gifts) {
                if (g.status != "idea") continue
                out.add(GiftIdea(p.name, g.idea, g.occasion, b.daysAway))
            }
        }
        return out.sortedWith(compareBy({ it.daysToBirthday }, { it.personName.lowercase(Locale.ROOT) }))
    }

    fun suggestions(
        overdue: Int,
        birthdaysToday: Int,
        birthdaysSoon: Int,
        stale: Int,
        staleDays: Int,
        openPromises: Int,
        giftIdeas: Int
    ): List<String> {
        val out = mutableListOf<String>()
        if (overdue > 0) out.add("$overdue follow-up ya promise overdue hain — aaj hi nipta do.")
        if (birthdaysToday > 0) out.add("Aaj $birthdaysToday logon ka birthday hai — wish bhejo.")
        if (birthdaysSoon > 0) out.add("$birthdaysSoon birthday(s) jald hain — gift idea ready rakho.")
        if (giftIdeas > 0) out.add("$giftIdeas gift idea(s) saved hain — birthday se pehle kharido.")
        if (stale > 0) out.add("$stale logon se $staleDays+ din se baat nahi hui — ek message bhejo.")
        if (openPromises > 0) out.add("$openPromises open promise(s) hain — due date wale pehle karo.")
        if (out.isEmpty()) out.add("Sab relationships track par hain.")
        return out.take(4)
    }
}
