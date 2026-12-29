package com.nova.live

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID

object TravelCore {

    const val MAX_TRIPS = 40
    const val MAX_ITEMS = 100
    const val MAX_DAY = 60

    data class ItinItem(
        val id: String,
        val day: Int,
        val date: String,
        val time: String,
        val title: String,
        val location: String,
        val notes: String,
        val done: Boolean,
        val cost: Double,
        val createdAt: Long
    )

    data class PackingItem(
        val id: String,
        val name: String,
        val qty: Int,
        val category: String,
        val packed: Boolean
    )

    data class Trip(
        val id: String,
        val name: String,
        val destination: String,
        val startDate: String,
        val endDate: String,
        val budget: Double,
        val currency: String,
        val notes: String,
        val createdAt: Long,
        val updatedAt: Long,
        val itinerary: List<ItinItem> = emptyList(),
        val packing: List<PackingItem> = emptyList()
    )

    data class Draft(
        val name: String,
        val destination: String,
        val startDate: String = "",
        val endDate: String = "",
        val budget: Double = 0.0,
        val currency: String = "INR",
        val notes: String = ""
    )

    data class TripChanges(
        val name: String? = null,
        val destination: String? = null,
        val startDate: String? = null,
        val endDate: String? = null,
        val budget: Double? = null,
        val currency: String? = null,
        val notes: String? = null
    )

    data class ItinInput(
        val day: Int = 0,
        val date: String = "",
        val time: String = "",
        val title: String,
        val location: String = "",
        val notes: String = "",
        val cost: Double = 0.0
    )

    data class PackInput(
        val name: String,
        val qty: Int = 1,
        val category: String = "misc"
    )

    data class Result(
        val ok: Boolean,
        val trips: List<Trip> = emptyList(),
        val trip: Trip? = null,
        val error: String = ""
    )

    data class TripResult(
        val ok: Boolean,
        val trip: Trip? = null,
        val error: String = ""
    )

    private val MONTHS = mapOf(
        "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
        "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12
    )

    private fun parseIsoDate(raw: String?): LocalDate? {
        val text = raw.orEmpty().trim()
        if (text.isEmpty()) return null
        return try {
            LocalDate.parse(text)
        } catch (_: Exception) {
            null
        }
    }

    fun parseDate(raw: String?, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): String? {
        val text = raw.orEmpty().trim().lowercase(Locale.ENGLISH)
        if (text.isEmpty()) return null
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        when (text) {
            "today", "aaj" -> return today.toString()
            "tomorrow", "tmrw", "kal" -> return today.plusDays(1).toString()
            "day after tomorrow", "parso" -> return today.plusDays(2).toString()
            "yesterday" -> return today.minusDays(1).toString()
        }
        Regex("^(\\d{4})-(\\d{1,2})-(\\d{1,2})(?:[t ].*)?$").matchEntire(text)?.let { m ->
            return safeDate(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }
        Regex("^(\\d{1,4})[/.\\-](\\d{1,2})[/.\\-](\\d{1,4})$").matchEntire(text)?.let { m ->
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toInt()
            val c = m.groupValues[3].toInt()
            if (a >= 1000 && a <= 9999) {
                return safeDate(a, b, c)
            }
            val year = when {
                c >= 1000 -> c
                c in 70..99 -> 1900 + c
                else -> 2000 + c
            }
            return when {
                a > 12 && b <= 12 -> safeDate(year, b, a)
                b > 12 && a <= 12 -> safeDate(year, a, b)
                else -> safeDate(year, b, a)
            }
        }
        Regex("^(\\d{1,2})(?:st|nd|rd|th)?\\s+([a-z]+)\\.?,?\\s*(\\d{4})?$").matchEntire(text)?.let { m ->
            val month = MONTHS[m.groupValues[2].take(3)] ?: return null
            val year = m.groupValues[3].toIntOrNull() ?: today.year
            return safeDate(year, month, m.groupValues[1].toInt())
        }
        Regex("^([a-z]+)\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?,?\\s*(\\d{4})?$").matchEntire(text)?.let { m ->
            val month = MONTHS[m.groupValues[1].take(3)] ?: return null
            val year = m.groupValues[3].toIntOrNull() ?: today.year
            return safeDate(year, month, m.groupValues[2].toInt())
        }
        return null
    }

    private fun safeDate(year: Int, month: Int, day: Int): String? =
        try {
            if (year !in 1900..2200 || month !in 1..12 || day !in 1..31) null
            else LocalDate.of(year, month, day).toString()
        } catch (_: Exception) {
            null
        }

    fun formatDate(iso: String): String {
        val date = parseIsoDate(iso) ?: return iso
        return date.format(DateTimeFormatter.ofPattern("EEE, dd MMM yyyy", Locale.ENGLISH))
    }

    fun tripLength(trip: Trip): Int {
        val start = parseIsoDate(trip.startDate) ?: return 0
        val end = parseIsoDate(trip.endDate) ?: return 1
        if (end.isBefore(start)) return 1
        return (ChronoUnit.DAYS.between(start, end).toInt() + 1).coerceAtMost(365)
    }

    fun tripDates(trip: Trip, max: Int = 60): List<String> {
        val start = parseIsoDate(trip.startDate) ?: return emptyList()
        val end = parseIsoDate(trip.endDate) ?: start
        if (end.isBefore(start)) return emptyList()
        val count = (ChronoUnit.DAYS.between(start, end).toInt() + 1).coerceIn(1, max.coerceIn(1, 366))
        return (0 until count).map { start.plusDays(it.toLong()).toString() }
    }

    fun dayOfTrip(trip: Trip, isoDate: String): Int {
        val start = parseIsoDate(trip.startDate) ?: return 0
        val date = parseIsoDate(isoDate) ?: return 0
        if (date.isBefore(start)) return 0
        return (ChronoUnit.DAYS.between(start, date).toInt() + 1).coerceAtMost(MAX_DAY)
    }

    fun reminderAt(isoDate: String, daysBefore: Int = 1, hour: Int = 9, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val date = parseIsoDate(isoDate) ?: return null
        val day = date.minusDays(daysBefore.coerceIn(0, 30).toLong())
        val h = hour.coerceIn(0, 23)
        return day.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()
    }

    fun normalizeCurrency(raw: String?): String {
        val mapped = when (raw.orEmpty().trim().lowercase(Locale.ENGLISH)) {
            "", "inr", "rs", "₹" -> "INR"
            "usd", "$" -> "USD"
            "eur", "€" -> "EUR"
            "gbp", "£" -> "GBP"
            "aed" -> "AED"
            "jpy", "¥" -> "JPY"
            else -> raw.orEmpty().trim().uppercase(Locale.ENGLISH)
        }
        return if (Regex("^[A-Z]{3}$").matches(mapped)) mapped else "INR"
    }

    private val TIME_RE = Regex("^(\\d{1,2})[:.](\\d{2})$")

    fun normalizeTime(raw: String?): String {
        val text = raw.orEmpty().trim()
        if (text.isEmpty()) return ""
        val m = TIME_RE.matchEntire(text)
        if (m != null) {
            val h = m.groupValues[1].toInt()
            val min = m.groupValues[2].toInt()
            if (h in 0..23 && min in 0..59) return "%02d:%02d".format(h, min)
        }
        return text.replace(Regex("\\s+"), " ").take(20)
    }

    private fun clean(raw: String?, max: Int): String =
        raw.orEmpty().replace("\u0000", "").replace(Regex("\\s+"), " ").trim().take(max)

    private fun newTripId(existing: Collection<Trip>): String {
        var id: String
        do {
            id = "t" + UUID.randomUUID().toString().replace("-", "").take(8)
        } while (existing.any { it.id == id })
        return id
    }

    private fun newItemId(prefix: String, existing: Collection<String>): String {
        var id: String
        do {
            id = prefix + UUID.randomUUID().toString().replace("-", "").take(8)
        } while (existing.any { it == id })
        return id
    }

    fun sortedTrips(trips: List<Trip>): List<Trip> =
        trips.sortedWith(compareBy<Trip> { if (it.startDate.isBlank()) "9999-12-31" else it.startDate }.thenByDescending { it.createdAt })

    fun findTrip(trips: List<Trip>, key: String): Trip? {
        val k = key.trim()
        if (k.isEmpty()) return null
        trips.firstOrNull { it.id.equals(k, ignoreCase = true) }?.let { return it }
        trips.firstOrNull { it.name.equals(k, ignoreCase = true) }?.let { return it }
        val matches = trips.filter { it.name.contains(k, ignoreCase = true) || it.destination.contains(k, ignoreCase = true) }
        return if (matches.size == 1) matches[0] else null
    }

    fun addTrip(trips: List<Trip>, draft: Draft, now: Long, id: String = newTripId(trips)): Result {
        val name = clean(draft.name, 80)
        val destination = clean(draft.destination, 100)
        if (name.isEmpty()) return Result(false, trips = trips, error = "Trip ka naam zaroori hai (jaise 'Goa Trip').")
        if (destination.isEmpty()) return Result(false, trips = trips, error = "Destination zaroori hai.")
        if (trips.size >= MAX_TRIPS) {
            return Result(false, trips = trips, error = "Trips full hain ($MAX_TRIPS max). Koi purani trip delete karo.")
        }
        if (trips.any { it.id == id }) return Result(false, trips = trips, error = "Ye trip id pehle se maujood hai.")
        val startRaw = draft.startDate.trim()
        val endRaw = draft.endDate.trim()
        val start = if (startRaw.isEmpty()) "" else parseDate(startRaw, now)
            ?: return Result(false, trips = trips, error = "Start date samajh nahi aayi: '$startRaw'. Format: 2026-12-28 ya 28 Dec 2026.")
        val end = if (endRaw.isEmpty()) "" else parseDate(endRaw, now)
            ?: return Result(false, trips = trips, error = "End date samajh nahi aayi: '$endRaw'. Format: 2026-12-28 ya 28 Dec 2026.")
        if (start.isNotEmpty() && end.isNotEmpty() && end < start) {
            return Result(false, trips = trips, error = "End date start date se pehle nahi ho sakti.")
        }
        if (draft.budget.isNaN() || draft.budget < 0.0 || draft.budget.isInfinite()) {
            return Result(false, trips = trips, error = "Budget 0 ya usse zyada hona chahiye.")
        }
        val trip = Trip(
            id = id,
            name = name,
            destination = destination,
            startDate = start,
            endDate = end,
            budget = draft.budget,
            currency = normalizeCurrency(draft.currency),
            notes = clean(draft.notes, 1000),
            createdAt = now,
            updatedAt = now
        )
        return Result(true, trips + trip, trip)
    }

    fun updateTrip(trips: List<Trip>, key: String, changes: TripChanges, now: Long): Result {
        val current = findTrip(trips, key)
            ?: return Result(false, trips = trips, error = "Trip '$key' nahi mili.")
        val startIso = changes.startDate?.let { raw ->
            val t = raw.trim()
            if (t.isEmpty()) "" else parseDate(t, now)
                ?: return Result(false, trips = trips, error = "Start date samajh nahi aayi: '$t'.")
        } ?: current.startDate
        val endIso = changes.endDate?.let { raw ->
            val t = raw.trim()
            if (t.isEmpty()) "" else parseDate(t, now)
                ?: return Result(false, trips = trips, error = "End date samajh nahi aayi: '$t'.")
        } ?: current.endDate
        if (startIso.isNotEmpty() && endIso.isNotEmpty() && endIso < startIso) {
            return Result(false, trips = trips, error = "End date start date se pehle nahi ho sakti.")
        }
        changes.budget?.let { b ->
            if (b.isNaN() || b < 0.0 || b.isInfinite()) return Result(false, trips = trips, error = "Budget 0 ya usse zyada hona chahiye.")
        }
        val updated = current.copy(
            name = changes.name?.let { clean(it, 80) }?.ifEmpty { current.name } ?: current.name,
            destination = changes.destination?.let { clean(it, 100) }?.ifEmpty { current.destination } ?: current.destination,
            startDate = startIso,
            endDate = endIso,
            budget = changes.budget ?: current.budget,
            currency = changes.currency?.let { normalizeCurrency(it) } ?: current.currency,
            notes = changes.notes?.let { clean(it, 1000) } ?: current.notes,
            updatedAt = maxOf(now, current.updatedAt)
        )
        return Result(true, trips.map { if (it.id == current.id) updated else it }, updated)
    }

    fun removeTrip(trips: List<Trip>, key: String): Result {
        val current = findTrip(trips, key) ?: return Result(false, trips = trips, error = "Trip '$key' nahi mili.")
        return Result(true, trips.filter { it.id != current.id }, current)
    }

    fun sortItinerary(items: List<ItinItem>): List<ItinItem> =
        items.sortedWith(
            compareBy<ItinItem> { it.day }
                .thenBy { it.time.ifEmpty { "99:99" } }
                .thenBy { it.createdAt }
                .thenBy { it.id }
        )

    fun addItinerary(trip: Trip, input: ItinInput, now: Long): TripResult {
        val title = clean(input.title, 120)
        if (title.isEmpty()) return TripResult(false, error = "Itinerary item ka title zaroori hai.")
        if (trip.itinerary.size >= MAX_ITEMS) return TripResult(false, error = "Itinerary full hai ($MAX_ITEMS items max).")
        val dateIso = if (input.date.isBlank()) "" else parseDate(input.date, now)
            ?: return TripResult(false, error = "Date samajh nahi aayi: '${input.date}'.")
        val day = when {
            input.day > 0 -> input.day
            dateIso.isNotEmpty() -> dayOfTrip(trip, dateIso).let { if (it > 0) it else 1 }
            else -> 1
        }
        if (day > MAX_DAY) return TripResult(false, error = "Day 1 se $MAX_DAY ke beech hona chahiye.")
        if (input.cost.isNaN() || input.cost < 0.0 || input.cost.isInfinite()) {
            return TripResult(false, error = "Cost 0 ya usse zyada hona chahiye.")
        }
        val id = newItemId("i", trip.itinerary.map { it.id })
        val item = ItinItem(
            id = id,
            day = day,
            date = dateIso,
            time = normalizeTime(input.time),
            title = title,
            location = clean(input.location, 120),
            notes = clean(input.notes, 500),
            done = false,
            cost = input.cost,
            createdAt = now
        )
        return TripResult(true, trip.copy(itinerary = sortItinerary(trip.itinerary + item), updatedAt = maxOf(now, trip.updatedAt)))
    }

    fun toggleItinerary(trip: Trip, id: String, now: Long): TripResult {
        val item = trip.itinerary.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
            ?: return TripResult(false, error = "Itinerary item '$id' nahi mila.")
        val updated = trip.itinerary.map { if (it.id == item.id) it.copy(done = !it.done) else it }
        return TripResult(true, trip.copy(itinerary = updated, updatedAt = maxOf(now, trip.updatedAt)))
    }

    fun removeItinerary(trip: Trip, id: String, now: Long): TripResult {
        val item = trip.itinerary.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
            ?: return TripResult(false, error = "Itinerary item '$id' nahi mila.")
        return TripResult(true, trip.copy(itinerary = trip.itinerary.filter { it.id != item.id }, updatedAt = maxOf(now, trip.updatedAt)))
    }

    private fun slug(raw: String): String =
        raw.lowercase(Locale.ENGLISH).replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "item" }

    fun packingSuggestions(destination: String, days: Int, travelType: String = ""): List<PackingItem> {
        val d = days.coerceIn(1, 30)
        val hay = "$destination $travelType".lowercase(Locale.ENGLISH)
        fun hasAny(words: List<String>): Boolean = words.any { hay.contains(it) }
        val beach = hasAny(listOf("beach", "goa", "bali", "maldives", "andaman", "pondicherry", "pondy", "phuket", "hawaii", "island", "puri", "diu", "daman", "alibaug", "krabi", "langkawi", "mauritius", "seychelles"))
        val cold = hasAny(listOf("mountain", "hill", "manali", "shimla", "leh", "ladakh", "sikkim", "darjeeling", "ooty", "munnar", "kashmir", "gulmarg", "snow", "winter", "cold", "trek", "hike", "kedarnath", "badrinath", "dharamshala", "kasol", "tawang"))
        val international = hasAny(listOf("international", "abroad", "dubai", "uae", "singapore", "malaysia", "usa", "america", "uk", "london", "paris", "france", "europe", "japan", "bali", "maldives", "thailand", "vietnam", "nepal", "sri lanka", "bhutan", "mauritius", "seychelles", "australia", "canada", "turkey", "qatar", "saudi", "oman", "bahrain", "indonesia", "philippines", "korea", "china", "hong kong", "italy", "spain", "germany", "switzerland", "netherlands"))
        val business = hasAny(listOf("business", "work", "conference", "meeting", "office", "client"))
        val rain = hasAny(listOf("rain", "monsoon", "rainy", "umbrella"))

        val out = LinkedHashMap<String, PackingItem>()
        fun add(name: String, qty: Int, category: String) {
            val key = name.lowercase(Locale.ENGLISH)
            val existing = out[key]
            if (existing == null) {
                out[key] = PackingItem("auto-" + slug(name), name, qty.coerceAtLeast(1), category, false)
            } else if (qty > existing.qty) {
                out[key] = existing.copy(qty = qty)
            }
        }

        add("Phone charger", 1, "electronics")
        add("Power bank", 1, "electronics")
        add("Toiletries kit", 1, "toiletries")
        add("Toothbrush & toothpaste", 1, "toiletries")
        add("ID proof", 1, "documents")
        add("Tickets & bookings", 1, "documents")
        add("Water bottle", 1, "misc")
        add("Underwear", d.coerceAtMost(7), "clothing")
        add("Socks", d.coerceAtMost(7), "clothing")
        add("T-shirts / tops", (d + 1).coerceAtMost(8), "clothing")
        add("Sleepwear", 1, "clothing")
        if (d >= 4) add("Laundry bag", 1, "misc")
        if (d >= 7) {
            add("First aid kit", 1, "health")
            add("Personal medicines", 1, "health")
        }
        if (international) {
            add("Passport", 1, "documents")
            add("Visa / entry documents", 1, "documents")
            add("Travel insurance", 1, "documents")
            add("Travel adapter", 1, "electronics")
            add("Forex / international card", 1, "misc")
        }
        if (beach) {
            add("Sunscreen", 1, "toiletries")
            add("Sunglasses", 1, "misc")
            add("Swimwear", 1, "clothing")
            add("Flip-flops", 1, "clothing")
            add("Hat / cap", 1, "clothing")
            add("Light cotton clothes", 1, "clothing")
        }
        if (rain) {
            add("Umbrella", 1, "misc")
            add("Raincoat", 1, "misc")
        }
        if (cold) {
            add("Jacket", 1, "clothing")
            add("Thermals", 1, "clothing")
            add("Gloves", 1, "clothing")
            add("Beanie / cap", 1, "clothing")
            add("Trekking shoes", 1, "clothing")
        }
        if (business) {
            add("Formal shirts", d.coerceIn(1, 5), "clothing")
            add("Blazer", 1, "clothing")
            add("Laptop & charger", 1, "electronics")
            add("Formal shoes", 1, "clothing")
        }
        return out.values.toList()
    }

    fun applyPackingSuggestions(trip: Trip, suggestions: List<PackingItem>, now: Long): TripResult {
        val existing = trip.packing.map { it.name.lowercase(Locale.ENGLISH) }.toMutableSet()
        val ids = trip.packing.map { it.id }.toMutableSet()
        val added = mutableListOf<PackingItem>()
        var hitLimit = false
        for (s in suggestions) {
            if (trip.packing.size + added.size >= MAX_ITEMS) {
                hitLimit = true
                break
            }
            val key = s.name.lowercase(Locale.ENGLISH)
            if (!existing.add(key)) continue
            var id = s.id
            while (id in ids) id = newItemId("k", ids)
            ids.add(id)
            added.add(s.copy(id = id))
        }
        if (added.isEmpty()) {
            val msg = if (hitLimit) "Packing list full hai ($MAX_ITEMS items max)."
            else "Packing list me ye items pehle se hain."
            return TripResult(false, trip, msg)
        }
        return TripResult(true, trip.copy(packing = trip.packing + added, updatedAt = maxOf(now, trip.updatedAt)))
    }

    fun addPacking(trip: Trip, input: PackInput): TripResult {
        val name = clean(input.name, 80)
        if (name.isEmpty()) return TripResult(false, error = "Item ka naam zaroori hai.")
        if (trip.packing.size >= MAX_ITEMS) return TripResult(false, error = "Packing list full hai ($MAX_ITEMS items max).")
        if (trip.packing.any { it.name.equals(name, ignoreCase = true) }) {
            return TripResult(false, error = "'$name' packing list me pehle se hai.")
        }
        val id = newItemId("k", trip.packing.map { it.id })
        val item = PackingItem(
            id = id,
            name = name,
            qty = input.qty.coerceIn(1, 99),
            category = clean(input.category, 24).lowercase(Locale.ENGLISH).ifEmpty { "misc" },
            packed = false
        )
        return TripResult(true, trip.copy(packing = trip.packing + item, updatedAt = maxOf(trip.updatedAt, trip.createdAt)))
    }

    fun togglePacked(trip: Trip, id: String, now: Long): TripResult {
        val item = trip.packing.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
            ?: return TripResult(false, error = "Packing item '$id' nahi mila.")
        val updated = trip.packing.map { if (it.id == item.id) it.copy(packed = !it.packed) else it }
        return TripResult(true, trip.copy(packing = updated, updatedAt = maxOf(now, trip.updatedAt)))
    }

    fun removePacking(trip: Trip, id: String, now: Long): TripResult {
        val item = trip.packing.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) }
            ?: return TripResult(false, error = "Packing item '$id' nahi mila.")
        return TripResult(true, trip.copy(packing = trip.packing.filter { it.id != item.id }, updatedAt = maxOf(now, trip.updatedAt)))
    }

    fun packingProgress(trip: Trip): Pair<Int, Int> =
        trip.packing.count { it.packed } to trip.packing.size
}
