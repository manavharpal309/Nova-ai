package com.nova.live

import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TravelCoreTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val now = LocalDate.of(2026, 12, 29).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

    private fun trip(
        id: String = "t1",
        name: String = "Goa Trip",
        destination: String = "Goa",
        start: String = "2026-12-28",
        end: String = "2026-12-31",
        budget: Double = 20000.0,
        createdAt: Long = now,
        itinerary: List<TravelCore.ItinItem> = emptyList(),
        packing: List<TravelCore.PackingItem> = emptyList()
    ) = TravelCore.Trip(
        id = id,
        name = name,
        destination = destination,
        startDate = start,
        endDate = end,
        budget = budget,
        currency = "INR",
        notes = "",
        createdAt = createdAt,
        updatedAt = createdAt,
        itinerary = itinerary,
        packing = packing
    )

    @Test
    fun parseDateHandlesFlexibleFormats() {
        assertEquals("2026-12-28", TravelCore.parseDate("2026-12-28", now, zone))
        assertEquals("2026-12-28", TravelCore.parseDate("2026-12-28T15:30:00", now, zone))
        assertEquals("2026-12-28", TravelCore.parseDate("2026/12/28", now, zone))
        assertEquals("2026-12-28", TravelCore.parseDate("28/12/2026", now, zone))
        assertEquals("2026-12-28", TravelCore.parseDate("28-12-2026", now, zone))
        assertEquals("2026-12-28", TravelCore.parseDate("28.12.2026", now, zone))
        assertEquals("2026-12-28", TravelCore.parseDate("28/12/26", now, zone))
        assertEquals("2026-12-28", TravelCore.parseDate("12/28/2026", now, zone))
        assertEquals("2026-12-28", TravelCore.parseDate("28 Dec 2026", now, zone))
        assertEquals("2026-12-28", TravelCore.parseDate("28 December 2026", now, zone))
        assertEquals("2026-12-28", TravelCore.parseDate("28th Dec 2026", now, zone))
        assertEquals("2026-12-28", TravelCore.parseDate("Dec 28, 2026", now, zone))
        assertEquals("2026-12-28", TravelCore.parseDate("28 Dec", now, zone))
    }

    @Test
    fun parseDateHandlesRelativeAndRejectsGarbage() {
        assertEquals("2026-12-29", TravelCore.parseDate("today", now, zone))
        assertEquals("2026-12-29", TravelCore.parseDate("aaj", now, zone))
        assertEquals("2026-12-30", TravelCore.parseDate("tomorrow", now, zone))
        assertEquals("2026-12-30", TravelCore.parseDate("kal", now, zone))
        assertEquals("2026-12-31", TravelCore.parseDate("day after tomorrow", now, zone))
        assertEquals("2026-12-31", TravelCore.parseDate("parso", now, zone))
        assertEquals("2026-12-28", TravelCore.parseDate("yesterday", now, zone))

        assertNull(TravelCore.parseDate("31/02/2026", now, zone))
        assertNull(TravelCore.parseDate("32/01/2026", now, zone))
        assertNull(TravelCore.parseDate("2026-13-01", now, zone))
        assertNull(TravelCore.parseDate("not a date", now, zone))
        assertNull(TravelCore.parseDate("", now, zone))
        assertNull(TravelCore.parseDate(null, now, zone))

        assertEquals("Mon, 28 Dec 2026", TravelCore.formatDate("2026-12-28"))
        assertEquals("garbage", TravelCore.formatDate("garbage"))
    }

    @Test
    fun normalizeCurrencyAndTime() {
        assertEquals("INR", TravelCore.normalizeCurrency(""))
        assertEquals("INR", TravelCore.normalizeCurrency("₹"))
        assertEquals("INR", TravelCore.normalizeCurrency("inr"))
        assertEquals("USD", TravelCore.normalizeCurrency("usd"))
        assertEquals("USD", TravelCore.normalizeCurrency("$"))
        assertEquals("EUR", TravelCore.normalizeCurrency("eur"))
        assertEquals("AED", TravelCore.normalizeCurrency("aed"))
        assertEquals("XYZ", TravelCore.normalizeCurrency("xyz"))
        assertEquals("INR", TravelCore.normalizeCurrency("abcd"))

        assertEquals("09:05", TravelCore.normalizeTime("9:05"))
        assertEquals("21:30", TravelCore.normalizeTime("21.30"))
        assertEquals("00:00", TravelCore.normalizeTime("0:00"))
        assertEquals("25:00", TravelCore.normalizeTime("25:00"))
        assertEquals("Morning", TravelCore.normalizeTime("  Morning "))
        assertEquals("", TravelCore.normalizeTime(""))
        assertEquals("", TravelCore.normalizeTime(null))
    }

    @Test
    fun tripDurationDatesAndReminder() {
        val t = trip()
        assertEquals(4, TravelCore.tripLength(t))
        assertEquals(listOf("2026-12-28", "2026-12-29", "2026-12-30", "2026-12-31"), TravelCore.tripDates(t))
        assertEquals(1, TravelCore.dayOfTrip(t, "2026-12-28"))
        assertEquals(4, TravelCore.dayOfTrip(t, "2026-12-31"))
        assertEquals(0, TravelCore.dayOfTrip(t, "2026-12-27"))

        assertEquals(1, TravelCore.tripLength(trip(start = "2026-12-28", end = "2026-12-28")))
        assertEquals(1, TravelCore.tripLength(trip(start = "2026-12-28", end = "")))
        assertEquals(0, TravelCore.tripLength(trip(start = "", end = "")))
        assertTrue(TravelCore.tripDates(trip(start = "", end = "")).isEmpty())
        assertTrue(TravelCore.tripDates(trip(start = "2026-12-31", end = "2026-12-28")).isEmpty())
        assertEquals(1, TravelCore.tripLength(trip(start = "2026-12-31", end = "2026-12-28")))

        val expected = LocalDate.of(2026, 12, 27).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(expected, TravelCore.reminderAt("2026-12-28", 1, 9, zone))
        assertNull(TravelCore.reminderAt("bad-date", 1, 9, zone))
    }

    @Test
    fun addTripParsesDatesAndValidates() {
        val res = TravelCore.addTrip(
            emptyList(),
            TravelCore.Draft("Goa Trip", "Goa", "28 Dec 2026", "31 Dec 2026", 20000.0, "₹", " beach "),
            now,
            id = "t1"
        )
        assertTrue(res.error, res.ok)
        assertEquals(1, res.trips.size)
        val t = res.trip!!
        assertEquals("t1", t.id)
        assertEquals("Goa Trip", t.name)
        assertEquals("Goa", t.destination)
        assertEquals("2026-12-28", t.startDate)
        assertEquals("2026-12-31", t.endDate)
        assertEquals(20000.0, t.budget, 0.0001)
        assertEquals("INR", t.currency)
        assertEquals("beach", t.notes)
        assertEquals(now, t.updatedAt)

        val auto = TravelCore.addTrip(emptyList(), TravelCore.Draft("Day Trip", "Pune"), now)
        assertTrue(auto.ok)
        assertTrue(auto.trip!!.id.startsWith("t"))
        assertEquals(9, auto.trip!!.id.length)
        assertEquals("", auto.trip!!.startDate)
        assertEquals("", auto.trip!!.endDate)

        fun fails(trips: List<TravelCore.Trip>, draft: TravelCore.Draft, msg: String) {
            val r = TravelCore.addTrip(trips, draft, now)
            assertFalse(r.ok)
            assertTrue("expected '$msg' in '${r.error}'", r.error.contains(msg))
            assertEquals(trips, r.trips)
        }

        fails(emptyList(), TravelCore.Draft("  ", "Goa"), "naam")
        fails(emptyList(), TravelCore.Draft("Trip", "  "), "Destination")
        fails(emptyList(), TravelCore.Draft("Trip", "Goa", "not a date"), "Start date")
        fails(emptyList(), TravelCore.Draft("Trip", "Goa", "2026-12-28", "bad"), "End date")
        fails(emptyList(), TravelCore.Draft("Trip", "Goa", "2026-12-31", "2026-12-28"), "pehle")
        fails(emptyList(), TravelCore.Draft("Trip", "Goa", budget = -1.0), "Budget")
        fails(emptyList(), TravelCore.Draft("Trip", "Goa", budget = Double.NaN), "Budget")

        val dupId = TravelCore.addTrip(res.trips, TravelCore.Draft("Other", "Goa"), now, id = "t1")
        assertFalse(dupId.ok)
        assertTrue(dupId.error.contains("pehle se"))
        assertEquals(res.trips, dupId.trips)

        val full = List(TravelCore.MAX_TRIPS) { trip(id = "t$it", name = "Trip $it") }
        val over = TravelCore.addTrip(full, TravelCore.Draft("One more", "Goa"), now)
        assertFalse(over.ok)
        assertTrue(over.error.contains("full"))
    }

    @Test
    fun updateTripAppliesPartialChanges() {
        val trips = listOf(trip())

        val res = TravelCore.updateTrip(
            trips,
            "t1",
            TravelCore.TripChanges(
                name = "Goa 2027",
                budget = 25000.0,
                currency = "usd",
                startDate = "30/12/2026",
                endDate = "02/01/2027"
            ),
            now + 100
        )
        assertTrue(res.error, res.ok)
        val u = res.trip!!
        assertEquals("Goa 2027", u.name)
        assertEquals("Goa", u.destination)
        assertEquals("2026-12-30", u.startDate)
        assertEquals("2027-01-02", u.endDate)
        assertEquals(25000.0, u.budget, 0.0001)
        assertEquals("USD", u.currency)
        assertEquals(now + 100, u.updatedAt)
        assertEquals(now, u.createdAt)
        assertEquals(listOf(u), res.trips)

        val cleared = TravelCore.updateTrip(trips, "GOA TRIP", TravelCore.TripChanges(endDate = ""), now)
        assertTrue(cleared.ok)
        assertEquals("2026-12-28", cleared.trip!!.startDate)
        assertEquals("", cleared.trip!!.endDate)

        val renamed = TravelCore.updateTrip(trips, "t1", TravelCore.TripChanges(name = "  "), now)
        assertTrue(renamed.ok)
        assertEquals("Goa Trip", renamed.trip!!.name)

        assertFalse(TravelCore.updateTrip(trips, "t1", TravelCore.TripChanges(startDate = "bad"), now).ok)
        assertFalse(TravelCore.updateTrip(trips, "t1", TravelCore.TripChanges(startDate = "2027-01-05"), now).ok)
        assertFalse(TravelCore.updateTrip(trips, "t1", TravelCore.TripChanges(budget = -5.0), now).ok)
        val missing = TravelCore.updateTrip(trips, "nope", TravelCore.TripChanges(name = "X"), now)
        assertFalse(missing.ok)
        assertTrue(missing.error.contains("nahi mili"))
        assertEquals(trips, missing.trips)
    }

    @Test
    fun findSortAndRemoveTrips() {
        var trips = TravelCore.addTrip(emptyList(), TravelCore.Draft("Later", "Delhi", "2027-01-05", "2027-01-07"), now, id = "t1").trips
        trips = TravelCore.addTrip(trips, TravelCore.Draft("Whenever", "Goa"), now + 1, id = "t2").trips
        trips = TravelCore.addTrip(trips, TravelCore.Draft("Earlier", "Pune", "2026-12-28", "2026-12-29"), now + 2, id = "t3").trips

        assertEquals("t1", TravelCore.findTrip(trips, "T1")?.id)
        assertEquals("t1", TravelCore.findTrip(trips, "later")?.id)
        assertEquals("t3", TravelCore.findTrip(trips, "pune")?.id)
        assertEquals("t2", TravelCore.findTrip(trips, "whenever")?.id)
        assertNull(TravelCore.findTrip(trips, "a"))
        assertNull(TravelCore.findTrip(trips, ""))
        assertNull(TravelCore.findTrip(trips, "zzz"))

        assertEquals(listOf("t3", "t1", "t2"), TravelCore.sortedTrips(trips).map { it.id })

        val removed = TravelCore.removeTrip(trips, "whenever")
        assertTrue(removed.ok)
        assertEquals(listOf("t1", "t3"), removed.trips.map { it.id })
        assertEquals("t2", removed.trip!!.id)

        val missing = TravelCore.removeTrip(trips, "zzz")
        assertFalse(missing.ok)
        assertTrue(missing.error.contains("nahi mili"))
        assertEquals(trips, missing.trips)
    }

    @Test
    fun itineraryAddsSortsAndAutoDays() {
        val base = trip()

        val first = TravelCore.addItinerary(
            base,
            TravelCore.ItinInput(day = 0, date = "30/12/2026", time = "9:30", title = " Beach visit ", location = "Baga", notes = " Carry sunscreen ", cost = 500.0),
            now
        )
        assertTrue(first.error, first.ok)
        val item = first.trip!!.itinerary.single()
        assertEquals(3, item.day)
        assertEquals("2026-12-30", item.date)
        assertEquals("09:30", item.time)
        assertEquals("Beach visit", item.title)
        assertEquals("Baga", item.location)
        assertEquals("Carry sunscreen", item.notes)
        assertEquals(500.0, item.cost, 0.0001)
        assertFalse(item.done)
        assertTrue(item.id.startsWith("i"))
        assertEquals(9, item.id.length)

        var t = first.trip!!
        t = TravelCore.addItinerary(t, TravelCore.ItinInput(day = 2, time = "18:00", title = "Fort"), now + 1).trip!!
        t = TravelCore.addItinerary(t, TravelCore.ItinInput(day = 3, time = "08:00", title = "Sunrise"), now + 2).trip!!
        t = TravelCore.addItinerary(t, TravelCore.ItinInput(title = "Arrive"), now + 3).trip!!
        t = TravelCore.addItinerary(t, TravelCore.ItinInput(title = "Hotel check-in", time = "14:00", date = "28/12/2026"), now + 4).trip!!

        assertEquals(
            listOf("Hotel check-in", "Arrive", "Fort", "Sunrise", "Beach visit"),
            t.itinerary.map { it.title }
        )
        assertEquals(
            listOf("Hotel check-in", "Arrive", "Fort", "Sunrise", "Beach visit"),
            TravelCore.sortItinerary(t.itinerary.reversed()).map { it.title }
        )

        val toggled = TravelCore.toggleItinerary(t, item.id.uppercase(), now + 10)
        assertTrue(toggled.ok)
        assertTrue(toggled.trip!!.itinerary.first { it.id == item.id }.done)
        val toggledBack = TravelCore.toggleItinerary(toggled.trip!!, item.id, now + 11)
        assertFalse(toggledBack.trip!!.itinerary.first { it.id == item.id }.done)

        val removed = TravelCore.removeItinerary(t, item.id, now + 12)
        assertTrue(removed.ok)
        assertFalse(removed.trip!!.itinerary.any { it.id == item.id })
        assertFalse(TravelCore.removeItinerary(t, "nope", now).ok)
        assertFalse(TravelCore.toggleItinerary(t, "nope", now).ok)
    }

    @Test
    fun itineraryRejectsInvalidInput() {
        val base = trip()
        assertFalse(TravelCore.addItinerary(base, TravelCore.ItinInput(title = "  "), now).ok)
        assertTrue(TravelCore.addItinerary(base, TravelCore.ItinInput(title = "X", date = "bad"), now).error.contains("Date"))
        assertTrue(TravelCore.addItinerary(base, TravelCore.ItinInput(title = "X", day = 61), now).error.contains("Day"))
        assertTrue(TravelCore.addItinerary(base, TravelCore.ItinInput(title = "X", cost = -1.0), now).error.contains("Cost"))

        val fullItems = List(TravelCore.MAX_ITEMS) {
            TravelCore.ItinItem("i$it", 1, "", "", "T$it", "", "", false, 0.0, now)
        }
        val full = base.copy(itinerary = fullItems)
        val over = TravelCore.addItinerary(full, TravelCore.ItinInput(title = "One more"), now)
        assertFalse(over.ok)
        assertTrue(over.error.contains("full"))
    }

    @Test
    fun packingSuggestionsAdaptToDestination() {
        fun names(destination: String, days: Int, type: String = ""): List<String> =
            TravelCore.packingSuggestions(destination, days, type).map { it.name }

        fun qty(list: List<TravelCore.PackingItem>, name: String): Int =
            list.first { it.name == name }.qty

        val goa = TravelCore.packingSuggestions("Goa beach", 5)
        val goaNames = goa.map { it.name }
        assertTrue(goaNames.containsAll(listOf("Sunscreen", "Sunglasses", "Swimwear", "Flip-flops", "Hat / cap", "Light cotton clothes", "Laundry bag")))
        assertEquals(5, qty(goa, "Underwear"))
        assertEquals(5, qty(goa, "Socks"))
        assertEquals(6, qty(goa, "T-shirts / tops"))
        assertFalse(goaNames.contains("Passport"))
        assertFalse(goaNames.contains("First aid kit"))
        assertEquals(goa.size, goaNames.toSet().size)
        assertTrue(goa.all { it.id.startsWith("auto-") && !it.packed && it.qty >= 1 })

        val manali = TravelCore.packingSuggestions("Manali mountains", 8)
        assertTrue(manali.map { it.name }.containsAll(listOf("Jacket", "Thermals", "Gloves", "Beanie / cap", "Trekking shoes", "First aid kit", "Personal medicines")))
        assertEquals(7, qty(manali, "Underwear"))
        assertFalse(manali.any { it.name == "Passport" })

        val dubai = TravelCore.packingSuggestions("Dubai business", 3)
        assertTrue(dubai.map { it.name }.containsAll(listOf("Passport", "Visa / entry documents", "Travel insurance", "Travel adapter", "Forex / international card", "Formal shirts", "Blazer", "Laptop & charger", "Formal shoes")))
        assertEquals(3, qty(dubai, "Formal shirts"))
        assertFalse(dubai.any { it.name == "Sunscreen" })

        val paris = TravelCore.packingSuggestions("Paris", 2)
        assertTrue(paris.map { it.name }.containsAll(listOf("Passport", "Travel insurance", "Travel adapter")))
        assertEquals(3, qty(paris, "T-shirts / tops"))
        assertFalse(paris.any { it.name == "First aid kit" })
        assertFalse(paris.any { it.name == "Laundry bag" })

        val delhi = TravelCore.packingSuggestions("Delhi", 1)
        assertFalse(delhi.any { it.name == "Passport" })
        assertEquals(1, qty(delhi, "Underwear"))
        assertEquals(1, qty(delhi, "Socks"))
        assertEquals(2, qty(delhi, "T-shirts / tops"))

        val monsoon = TravelCore.packingSuggestions("Kerala monsoon", 4)
        assertTrue(monsoon.map { it.name }.containsAll(listOf("Umbrella", "Raincoat", "Laundry bag")))
        assertFalse(monsoon.any { it.name == "Jacket" })

        val typed = TravelCore.packingSuggestions("Alps", 3, "beach")
        assertTrue(typed.any { it.name == "Sunscreen" })
    }

    @Test
    fun applyPackingSuggestionsSkipsExisting() {
        val base = trip()
        val suggestions = TravelCore.packingSuggestions("Goa beach", 2)
        val applied = TravelCore.applyPackingSuggestions(base, suggestions, now)
        assertTrue(applied.error, applied.ok)
        assertEquals(suggestions.size, applied.trip!!.packing.size)
        assertEquals(now, applied.trip!!.updatedAt)

        val again = TravelCore.applyPackingSuggestions(applied.trip!!, suggestions, now + 10)
        assertFalse(again.ok)
        assertTrue(again.error.contains("pehle se"))
        assertEquals(applied.trip, again.trip)

        val existing = base.copy(packing = listOf(TravelCore.PackingItem("k1", "sunscreen", 1, "toiletries", false)))
        val partial = TravelCore.applyPackingSuggestions(existing, suggestions, now + 20)
        assertTrue(partial.ok)
        assertEquals(suggestions.size, partial.trip!!.packing.size)
        assertEquals(1, partial.trip!!.packing.count { it.name.equals("Sunscreen", ignoreCase = true) })
        assertEquals("k1", partial.trip!!.packing.first { it.name.equals("Sunscreen", ignoreCase = true) }.id)
    }

    @Test
    fun packingItemsAddToggleRemove() {
        val base = trip()

        val first = TravelCore.addPacking(base, TravelCore.PackInput("  Passport ", 2, "Documents"))
        assertTrue(first.error, first.ok)
        val item = first.trip!!.packing.single()
        assertEquals("Passport", item.name)
        assertEquals(2, item.qty)
        assertEquals("documents", item.category)
        assertFalse(item.packed)
        assertTrue(item.id.startsWith("k"))
        assertEquals(9, item.id.length)

        var t = first.trip!!
        t = TravelCore.addPacking(t, TravelCore.PackInput("Socks", 0, "")).trip!!
        assertEquals(1, t.packing.first { it.name == "Socks" }.qty)
        assertEquals("misc", t.packing.first { it.name == "Socks" }.category)
        t = TravelCore.addPacking(t, TravelCore.PackInput("Tees", 150, "clothing")).trip!!
        assertEquals(99, t.packing.first { it.name == "Tees" }.qty)

        assertFalse(TravelCore.addPacking(t, TravelCore.PackInput("  ")).ok)
        val dup = TravelCore.addPacking(t, TravelCore.PackInput("passport"))
        assertFalse(dup.ok)
        assertTrue(dup.error.contains("pehle se"))

        val toggled = TravelCore.togglePacked(t, item.id, now + 50)
        assertTrue(toggled.ok)
        assertTrue(toggled.trip!!.packing.first { it.id == item.id }.packed)
        val untoggled = TravelCore.togglePacked(toggled.trip!!, item.id, now + 51)
        assertFalse(untoggled.trip!!.packing.first { it.id == item.id }.packed)
        assertFalse(TravelCore.togglePacked(t, "nope", now).ok)

        val removed = TravelCore.removePacking(t, item.id, now + 52)
        assertTrue(removed.ok)
        assertFalse(removed.trip!!.packing.any { it.id == item.id })
        assertFalse(TravelCore.removePacking(t, "nope", now).ok)

        val progressTrip = t.copy(packing = t.packing.mapIndexed { idx, p -> if (idx == 0) p.copy(packed = true) else p })
        assertEquals(1 to t.packing.size, TravelCore.packingProgress(progressTrip))

        val fullPack = base.copy(packing = List(TravelCore.MAX_ITEMS) { TravelCore.PackingItem("k$it", "Item $it", 1, "misc", false) })
        val over = TravelCore.addPacking(fullPack, TravelCore.PackInput("Extra"))
        assertFalse(over.ok)
        assertTrue(over.error.contains("full"))
        val fullApply = TravelCore.applyPackingSuggestions(fullPack, TravelCore.packingSuggestions("Goa beach", 2), now)
        assertFalse(fullApply.ok)
        assertTrue(fullApply.error.contains("full"))
    }
}
