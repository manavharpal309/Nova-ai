package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class RelationshipCoreTest {

    private val today = LocalDate.of(2026, 12, 29)

    @Test
    fun normalizeDateHandlesKeywordsAndFormats() {
        assertEquals("2026-12-29", RelationshipCore.normalizeDate("today", today))
        assertEquals("2026-12-30", RelationshipCore.normalizeDate("Kal", today))
        assertEquals("2026-12-28", RelationshipCore.normalizeDate("yesterday", today))
        assertEquals("2027-01-05", RelationshipCore.normalizeDate("+7", today))
        assertEquals("2027-01-03", RelationshipCore.normalizeDate("+5 din", today))
        assertEquals("2027-01-10", RelationshipCore.normalizeDate("2027-1-10", today))
        assertEquals("2027-01-10", RelationshipCore.normalizeDate("10/01/2027", today))
        assertEquals("2027-01-10", RelationshipCore.normalizeDate("10-01-2027", today))
        assertEquals("2027-01-10", RelationshipCore.normalizeDate("10 Jan 2027", today))
        assertEquals("2027-01-10", RelationshipCore.normalizeDate("10 jan", today))
        assertEquals("2026-12-30", RelationshipCore.normalizeDate("30 Dec", today))
        assertNull(RelationshipCore.normalizeDate("", today))
        assertNull(RelationshipCore.normalizeDate("not a date", today))
        assertNull(RelationshipCore.normalizeDate("31/02/2027", today))
    }

    @Test
    fun normalizeBirthdayHandlesDayMonthAndYear() {
        assertEquals("08-15", RelationshipCore.normalizeBirthday("15-08"))
        assertEquals("08-15", RelationshipCore.normalizeBirthday("15/8"))
        assertEquals("08-15", RelationshipCore.normalizeBirthday("15 Aug"))
        assertEquals("08-15", RelationshipCore.normalizeBirthday("August 15"))
        assertEquals("08-15", RelationshipCore.normalizeBirthday("1995-08-15"))
        assertEquals("08-15", RelationshipCore.normalizeBirthday("15 August 1995"))
        assertNull(RelationshipCore.normalizeBirthday("31-02"))
        assertNull(RelationshipCore.normalizeBirthday("15 Foo"))
        assertNull(RelationshipCore.normalizeBirthday(""))
        assertEquals("15 Aug", RelationshipCore.formatBirthday("08-15"))
        assertEquals("bad", RelationshipCore.formatBirthday("bad"))
    }

    @Test
    fun normalizeTagsKindStatusAndClean() {
        assertEquals(listOf("family", "close"), RelationshipCore.normalizeTags(" Family, close ,family,, "))
        assertEquals(emptyList<String>(), RelationshipCore.normalizeTags(""))
        assertEquals("note", RelationshipCore.normalizeKind(""))
        assertEquals("call", RelationshipCore.normalizeKind("Phone Call"))
        assertEquals("meeting", RelationshipCore.normalizeKind("mulaqat"))
        assertEquals("chat", RelationshipCore.normalizeKind("whatsapp"))
        assertEquals("gift", RelationshipCore.normalizeKind("Present"))
        assertEquals("outing", RelationshipCore.normalizeKind("dinner"))
        assertEquals("custom_thing", RelationshipCore.normalizeKind("custom thing"))
        assertEquals("idea", RelationshipCore.normalizeGiftStatus("wishlist"))
        assertEquals("bought", RelationshipCore.normalizeGiftStatus("Ordered"))
        assertEquals("given", RelationshipCore.normalizeGiftStatus("de diya"))
        assertNull(RelationshipCore.normalizeGiftStatus("random"))
        assertEquals("hello world", RelationshipCore.clean("  hello   world  ", 50))
        assertEquals("hello", RelationshipCore.clean("hello", 5))
    }

    @Test
    fun addPersonValidatesAndStores() {
        val res = RelationshipCore.addPerson(
            emptyList(),
            RelationshipCore.Draft(
                name = "  Rahul  Sharma ",
                relation = "Dost",
                phone = "9876543210",
                birthday = "15 Aug",
                notes = "IIT me saath tha",
                tags = listOf("friends", "college"),
                followUp = "tomorrow"
            ),
            1000L,
            id = "p00000001"
        )
        assertTrue(res.error, res.ok)
        assertEquals(1, res.people.size)
        val p = res.person!!
        assertEquals("p00000001", p.id)
        assertEquals("Rahul Sharma", p.name)
        assertEquals("Dost", p.relation)
        assertEquals("08-15", p.birthday)
        assertEquals(listOf("friends", "college"), p.tags)
        assertEquals(LocalDate.now().plusDays(1).toString(), p.followUpDate)
        assertEquals(1000L, p.createdAt)

        val blank = RelationshipCore.addPerson(emptyList(), RelationshipCore.Draft(name = "   "), 1000L)
        assertFalse(blank.ok)
        assertTrue(blank.error.contains("Naam"))

        val badBday = RelationshipCore.addPerson(emptyList(), RelationshipCore.Draft(name = "A", birthday = "99-99"), 1000L)
        assertFalse(badBday.ok)

        val badFollow = RelationshipCore.addPerson(emptyList(), RelationshipCore.Draft(name = "A", followUp = "whenever"), 1000L)
        assertFalse(badFollow.ok)

        val dupId = RelationshipCore.addPerson(res.people, RelationshipCore.Draft(name = "B"), 2000L, id = "p00000001")
        assertFalse(dupId.ok)
    }

    @Test
    fun addPersonRespectsMaxPeople() {
        var people = emptyList<RelationshipCore.Person>()
        for (i in 0 until RelationshipCore.MAX_PEOPLE) {
            val r = RelationshipCore.addPerson(people, RelationshipCore.Draft(name = "P$i"), 1L)
            assertTrue(r.error, r.ok)
            people = r.people
        }
        val full = RelationshipCore.addPerson(people, RelationshipCore.Draft(name = "Extra"), 1L)
        assertFalse(full.ok)
        assertTrue(full.error.contains("full"))
    }

    @Test
    fun findPersonMatchesIdNameAndUniquePartial() {
        var people = RelationshipCore.addPerson(emptyList(), RelationshipCore.Draft(name = "Rahul Sharma"), 1L, id = "p00000001").people
        people = RelationshipCore.addPerson(people, RelationshipCore.Draft(name = "Rohit Verma"), 1L, id = "p00000002").people
        people = RelationshipCore.addPerson(people, RelationshipCore.Draft(name = "Rahul Mehta"), 1L, id = "p00000003").people
        assertEquals("p00000001", RelationshipCore.findPerson(people, "p00000001")?.id)
        assertEquals("p00000001", RelationshipCore.findPerson(people, "rahul sharma")?.id)
        assertNull(RelationshipCore.findPerson(people, "Rahul"))
        assertNull(RelationshipCore.findPerson(people, "zzz"))
        assertEquals("p00000002", RelationshipCore.findPerson(people, "Rohit")?.id)
        assertNull(RelationshipCore.findPerson(people, "  "))
    }

    @Test
    fun updatePersonAppliesChangesAndValidates() {
        val base = RelationshipCore.addPerson(
            emptyList(),
            RelationshipCore.Draft(name = "Rahul", relation = "Dost", phone = "111", birthday = "15-08", notes = "old", tags = listOf("a"), followUp = "2027-01-01"),
            10L,
            id = "p00000001"
        ).people
        val upd = RelationshipCore.updatePerson(
            base,
            "p00000001",
            RelationshipCore.Changes(
                name = "Rahul K",
                relation = "",
                phone = "222",
                birthday = "02-03",
                notes = "new",
                tags = listOf("b", "B"),
                followUp = "2027-02-01"
            ),
            20L
        )
        assertTrue(upd.error, upd.ok)
        val p = upd.person!!
        assertEquals("Rahul K", p.name)
        assertEquals("", p.relation)
        assertEquals("222", p.phone)
        assertEquals("03-02", p.birthday)
        assertEquals("new", p.notes)
        assertEquals(listOf("b"), p.tags)
        assertEquals("2027-02-01", p.followUpDate)
        assertEquals(20L, p.updatedAt)

        val blankName = RelationshipCore.updatePerson(base, "p00000001", RelationshipCore.Changes(name = "   "), 21L)
        assertTrue(blankName.ok)
        assertEquals("Rahul", blankName.person!!.name)

        val bad = RelationshipCore.updatePerson(base, "p00000001", RelationshipCore.Changes(followUp = "??"), 22L)
        assertFalse(bad.ok)

        val missing = RelationshipCore.updatePerson(base, "nope", RelationshipCore.Changes(name = "X"), 22L)
        assertFalse(missing.ok)
    }

    @Test
    fun removePersonDeletesOnlyTarget() {
        var people = RelationshipCore.addPerson(emptyList(), RelationshipCore.Draft(name = "A"), 1L, id = "p00000001").people
        people = RelationshipCore.addPerson(people, RelationshipCore.Draft(name = "B"), 1L, id = "p00000002").people
        val removed = RelationshipCore.removePerson(people, "p00000001")
        assertTrue(removed.ok)
        assertEquals(1, removed.people.size)
        assertEquals("p00000002", removed.people[0].id)
        assertFalse(RelationshipCore.removePerson(people, "p99999999").ok)
    }

    @Test
    fun logInteractionNormalizesKindUpdatesLastContactAndCaps() {
        val base = RelationshipCore.addPerson(emptyList(), RelationshipCore.Draft(name = "Rahul"), 1L, id = "p00000001").people
        val first = RelationshipCore.logInteraction(base, "p00000001", "Phone Call", "  Baat   hui  ", 100L, 500L)
        assertTrue(first.error, first.ok)
        val p = first.person!!
        assertEquals(1, p.interactions.size)
        assertEquals("call", p.interactions[0].kind)
        assertEquals("Baat hui", p.interactions[0].note)
        assertEquals(500L, p.interactions[0].at)
        assertEquals(500L, p.lastContactAt)
        assertEquals(100L, p.updatedAt)

        val blankNote = RelationshipCore.logInteraction(base, "p00000001", "note", "   ", 100L)
        assertFalse(blankNote.ok)

        var people = base
        for (i in 0 until RelationshipCore.MAX_INTERACTIONS + 5) {
            val r = RelationshipCore.logInteraction(people, "p00000001", "note", "entry $i", 1000L + i, 1000L + i)
            assertTrue(r.error, r.ok)
            people = r.people
        }
        val full = RelationshipCore.findPerson(people, "p00000001")!!
        assertEquals(RelationshipCore.MAX_INTERACTIONS, full.interactions.size)
        assertEquals("entry 84", full.interactions.first().note)
        assertEquals("entry 5", full.interactions.last().note)
        assertEquals(1084L, full.lastContactAt)
        assertEquals(RelationshipCore.MAX_INTERACTIONS, full.interactions.map { it.id }.distinct().size)
    }

    @Test
    fun setFollowUpNormalizesAndClears() {
        val base = RelationshipCore.addPerson(emptyList(), RelationshipCore.Draft(name = "Rahul"), 1L, id = "p00000001").people
        val set = RelationshipCore.setFollowUp(base, "p00000001", "tomorrow", 50L)
        assertTrue(set.ok)
        assertEquals(LocalDate.now().plusDays(1).toString(), set.person!!.followUpDate)

        val cleared = RelationshipCore.setFollowUp(set.people, "p00000001", "  ", 60L)
        assertTrue(cleared.ok)
        assertEquals("", cleared.person!!.followUpDate)

        val bad = RelationshipCore.setFollowUp(base, "p00000001", "someday", 70L)
        assertFalse(bad.ok)
    }

    @Test
    fun promisesAddToggleRemoveAndIds() {
        val base = RelationshipCore.addPerson(emptyList(), RelationshipCore.Draft(name = "Rahul"), 1L, id = "p00000001").people
        val added = RelationshipCore.addPromise(base, "p00000001", "  Book   gift ", "2027-01-05", 100L)
        assertTrue(added.error, added.ok)
        val p = added.person!!
        assertEquals(1, p.promises.size)
        val q = p.promises[0]
        assertEquals("q00000001", q.id)
        assertEquals("Book gift", q.text)
        assertEquals("2027-01-05", q.dueDate)
        assertFalse(q.done)

        val noDue = RelationshipCore.addPromise(added.people, "p00000001", "Call mom", "", 110L)
        assertTrue(noDue.ok)
        assertEquals("", noDue.person!!.promises[1].dueDate)
        assertEquals("q00000002", noDue.person!!.promises[1].id)

        val toggled = RelationshipCore.togglePromise(noDue.people, "p00000001", "q00000001", 120L)
        assertTrue(toggled.ok)
        assertTrue(toggled.person!!.promises[0].done)
        assertEquals(120L, toggled.person!!.promises[0].doneAt)

        val untoggled = RelationshipCore.togglePromise(toggled.people, "p00000001", "q00000001", 130L)
        assertFalse(untoggled.person!!.promises[0].done)
        assertEquals(0L, untoggled.person!!.promises[0].doneAt)

        val removed = RelationshipCore.removePromise(untoggled.people, "p00000001", "q00000001", 140L)
        assertTrue(removed.ok)
        assertEquals(1, removed.person!!.promises.size)
        assertEquals("q00000002", removed.person!!.promises[0].id)

        assertFalse(RelationshipCore.addPromise(base, "p00000001", " ", "", 1L).ok)
        assertFalse(RelationshipCore.addPromise(base, "p00000001", "x", "bad-date", 1L).ok)
        assertFalse(RelationshipCore.togglePromise(base, "p00000001", "q99", 1L).ok)
        assertFalse(RelationshipCore.removePromise(base, "p00000001", "q99", 1L).ok)
    }

    @Test
    fun giftsAddStatusAndRemove() {
        val base = RelationshipCore.addPerson(emptyList(), RelationshipCore.Draft(name = "Rahul"), 1L, id = "p00000001").people
        val added = RelationshipCore.addGift(base, "p00000001", "  Watch ", "Birthday", "Black dial", 100L)
        assertTrue(added.error, added.ok)
        val g = added.person!!.gifts[0]
        assertEquals("g00000001", g.id)
        assertEquals("Watch", g.idea)
        assertEquals("Birthday", g.occasion)
        assertEquals("idea", g.status)
        assertEquals("Black dial", g.notes)

        val bought = RelationshipCore.setGiftStatus(added.people, "p00000001", "g00000001", "bought", 110L)
        assertTrue(bought.ok)
        assertEquals("bought", bought.person!!.gifts[0].status)

        val given = RelationshipCore.setGiftStatus(bought.people, "p00000001", "g00000001", "de diya", 120L)
        assertTrue(given.ok)
        assertEquals("given", given.person!!.gifts[0].status)

        val bad = RelationshipCore.setGiftStatus(given.people, "p00000001", "g00000001", "lost", 130L)
        assertFalse(bad.ok)

        val removed = RelationshipCore.removeGift(given.people, "p00000001", "g00000001", 140L)
        assertTrue(removed.ok)
        assertTrue(removed.person!!.gifts.isEmpty())

        assertFalse(RelationshipCore.addGift(base, "p00000001", " ", "", "", 1L).ok)
        assertFalse(RelationshipCore.setGiftStatus(base, "p00000001", "g99", "idea", 1L).ok)
        assertFalse(RelationshipCore.removeGift(base, "p00000001", "g99", 1L).ok)
    }

    @Test
    fun searchSortsAndMatchesTokens() {
        var people = RelationshipCore.addPerson(emptyList(), RelationshipCore.Draft(name = "Rahul", relation = "Dost", tags = listOf("college")), 1L, id = "p00000001").people
        people = RelationshipCore.addPerson(people, RelationshipCore.Draft(name = "Amit", relation = "Bhai", notes = "Rahul ka cousin"), 1L, id = "p00000002").people
        val sorted = RelationshipCore.sorted(people)
        assertEquals(listOf("Amit", "Rahul"), sorted.map { it.name })
        assertEquals(listOf("Amit", "Rahul"), RelationshipCore.search(people, "").map { it.name })
        assertEquals(listOf("Amit"), RelationshipCore.search(people, "rahul cousin").map { it.name })
        assertEquals(listOf("Rahul"), RelationshipCore.search(people, "college").map { it.name })
        assertEquals(listOf("Rahul"), RelationshipCore.search(people, "p00000001").map { it.name })
        assertTrue(RelationshipCore.search(people, "zzz").isEmpty())
    }

    @Test
    fun dueItemsIncludesOverdueFollowUpsAndOpenPromises() {
        var people = RelationshipCore.addPerson(
            emptyList(),
            RelationshipCore.Draft(name = "Rahul", notes = "gift dena", followUp = "2026-12-28"),
            1L,
            id = "p00000001"
        ).people
        people = RelationshipCore.addPromise(people, "p00000001", "Call", "2026-12-30", 10L).people
        people = RelationshipCore.addPromise(people, "p00000001", "Far", "2027-03-01", 10L).people
        people = RelationshipCore.addPromise(people, "p00000001", "Done", "2026-12-29", 10L).people
        people = RelationshipCore.togglePromise(people, "p00000001", "q00000003", 20L).people
        people = RelationshipCore.addPerson(people, RelationshipCore.Draft(name = "Amit", followUp = "2027-01-02"), 1L, id = "p00000002").people
        people = RelationshipCore.addPerson(people, RelationshipCore.Draft(name = "Nina", followUp = "2026-12-31"), 1L, id = "p00000003").people

        val due = RelationshipCore.dueItems(people, 7, today)
        assertEquals(4, due.size)
        assertEquals(listOf("2026-12-28", "2026-12-30", "2026-12-31", "2027-01-02"), due.map { it.dueDate })
        assertEquals("follow_up", due[0].kind)
        assertEquals(-1L, due[0].daysAway)
        assertTrue(due[0].text.contains("gift dena"))
        assertEquals("promise", due[1].kind)
        assertEquals("Call", due[1].text)
        assertEquals("Nina", due[2].personName)
        assertEquals("Amit", due[3].personName)

        val oneDay = RelationshipCore.dueItems(people, 1, today)
        assertEquals(listOf("2026-12-28", "2026-12-30"), oneDay.map { it.dueDate })
        val none = RelationshipCore.dueItems(emptyList(), 7, today)
        assertTrue(none.isEmpty())
    }

    @Test
    fun upcomingBirthdaysWrapsYearAndRespectsWindow() {
        var people = RelationshipCore.addPerson(emptyList(), RelationshipCore.Draft(name = "Rahul", birthday = "30-12", relation = "Dost"), 1L, id = "p00000001").people
        people = RelationshipCore.addPerson(people, RelationshipCore.Draft(name = "Amit", birthday = "29-12"), 1L, id = "p00000002").people
        people = RelationshipCore.addPerson(people, RelationshipCore.Draft(name = "Nina", birthday = "05-01"), 1L, id = "p00000003").people
        people = RelationshipCore.addPerson(people, RelationshipCore.Draft(name = "NoBday"), 1L, id = "p00000004").people

        val b = RelationshipCore.upcomingBirthdays(people, 7, today)
        assertEquals(3, b.size)
        assertEquals(listOf("Amit", "Rahul", "Nina"), b.map { it.personName })
        assertEquals(listOf(0L, 1L, 7L), b.map { it.daysAway })
        assertEquals("2026-12-29", b[0].dueDate)
        assertEquals("2026-12-30", b[1].dueDate)
        assertEquals("2027-01-05", b[2].dueDate)
        assertEquals("birthday", b[0].kind)
        assertTrue(b[1].text.contains("Dost"))

        val none = RelationshipCore.upcomingBirthdays(emptyList(), 30, today)
        assertTrue(none.isEmpty())
        val todayOnly = RelationshipCore.upcomingBirthdays(people, 0, today)
        assertEquals(listOf("Amit"), todayOnly.map { it.personName })
    }

    @Test
    fun localDayStartUsesHourAndZone() {
        val ms = RelationshipCore.localDayStart("2027-01-10", 9)
        assertNotNull(ms)
        assertEquals("2027-01-10T09:00", java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")
            .format(java.time.Instant.ofEpochMilli(ms!!).atZone(java.time.ZoneId.systemDefault())))
        assertNull(RelationshipCore.localDayStart("bad", 9))
        val clamped = RelationshipCore.localDayStart("2027-01-10", 99)
        assertNotNull(clamped)
    }

    @Test
    fun formatDateAndIds() {
        assertEquals("Tue, 29 Dec 2026", RelationshipCore.formatDate("2026-12-29"))
        assertEquals("garbage", RelationshipCore.formatDate("garbage"))
        assertEquals("01 Jan", RelationshipCore.formatDate("01-01"))
        assertEquals("1 Jan", RelationshipCore.formatBirthday("01-01"))
    }
}
