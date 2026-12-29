package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object TravelTool {

    private const val PREFS = "nova_travel"
    private const val KEY = "trips_v1"
    private val REMIND_FMT = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH)
        .withZone(ZoneId.systemDefault())
    private val PACK_ORDER = listOf("documents", "electronics", "clothing", "toiletries", "health", "misc")

    private fun ok(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", true).put("result", message).apply(extra)

    private fun fail(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", false).put("error", message).apply(extra)

    private fun tripFromJson(o: JSONObject): TravelCore.Trip {
        val itinerary = mutableListOf<TravelCore.ItinItem>()
        o.optJSONArray("itinerary")?.let { arr ->
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                val id = it.optString("id")
                val title = it.optString("title")
                if (id.isEmpty() || title.isEmpty()) continue
                itinerary.add(
                    TravelCore.ItinItem(
                        id = id,
                        day = it.optInt("day", 1),
                        date = it.optString("date"),
                        time = it.optString("time"),
                        title = title,
                        location = it.optString("location"),
                        notes = it.optString("notes"),
                        done = it.optBoolean("done", false),
                        cost = it.optDouble("cost", 0.0),
                        createdAt = it.optLong("createdAt", 0L)
                    )
                )
            }
        }
        val packing = mutableListOf<TravelCore.PackingItem>()
        o.optJSONArray("packing")?.let { arr ->
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val id = p.optString("id")
                val name = p.optString("name")
                if (id.isEmpty() || name.isEmpty()) continue
                packing.add(
                    TravelCore.PackingItem(
                        id = id,
                        name = name,
                        qty = p.optInt("qty", 1).coerceAtLeast(1),
                        category = p.optString("category").ifEmpty { "misc" },
                        packed = p.optBoolean("packed", false)
                    )
                )
            }
        }
        return TravelCore.Trip(
            id = o.optString("id"),
            name = o.optString("name"),
            destination = o.optString("destination"),
            startDate = o.optString("startDate"),
            endDate = o.optString("endDate"),
            budget = o.optDouble("budget", 0.0),
            currency = TravelCore.normalizeCurrency(o.optString("currency")),
            notes = o.optString("notes"),
            createdAt = o.optLong("createdAt", 0L),
            updatedAt = o.optLong("updatedAt", 0L),
            itinerary = itinerary,
            packing = packing
        )
    }

    private fun tripToJson(t: TravelCore.Trip): JSONObject {
        val itin = JSONArray()
        for (i in t.itinerary) {
            itin.put(
                JSONObject()
                    .put("id", i.id).put("day", i.day).put("date", i.date).put("time", i.time)
                    .put("title", i.title).put("location", i.location).put("notes", i.notes)
                    .put("done", i.done).put("cost", i.cost).put("createdAt", i.createdAt)
            )
        }
        val pack = JSONArray()
        for (p in t.packing) {
            pack.put(
                JSONObject()
                    .put("id", p.id).put("name", p.name).put("qty", p.qty)
                    .put("category", p.category).put("packed", p.packed)
            )
        }
        return JSONObject()
            .put("id", t.id)
            .put("name", t.name)
            .put("destination", t.destination)
            .put("start_date", t.startDate)
            .put("end_date", t.endDate)
            .put("budget", t.budget)
            .put("currency", t.currency)
            .put("notes", t.notes)
            .put("created_at", t.createdAt)
            .put("updated_at", t.updatedAt)
            .put("itinerary", itin)
            .put("packing", pack)
    }

    private fun tripSummaryJson(t: TravelCore.Trip): JSONObject {
        val (packed, total) = TravelCore.packingProgress(t)
        return JSONObject()
            .put("id", t.id)
            .put("name", t.name)
            .put("destination", t.destination)
            .put("start_date", t.startDate)
            .put("end_date", t.endDate)
            .put("days", TravelCore.tripLength(t))
            .put("budget", t.budget)
            .put("currency", t.currency)
            .put("itinerary_count", t.itinerary.size)
            .put("packing_packed", packed)
            .put("packing_total", total)
    }

    private fun load(ctx: Context): List<TravelCore.Trip> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<TravelCore.Trip>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val t = tripFromJson(o)
                if (t.id.isNotEmpty() && t.name.isNotEmpty()) out.add(t)
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun save(ctx: Context, trips: List<TravelCore.Trip>) {
        val arr = JSONArray()
        for (t in trips) arr.put(tripToJson(t))
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    private fun replaceTrip(trips: List<TravelCore.Trip>, updated: TravelCore.Trip): List<TravelCore.Trip> =
        trips.map { if (it.id == updated.id) updated else it }

    private fun provided(args: JSONObject, vararg names: String): String {
        for (n in names) {
            val v = args.optString(n).trim()
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private fun tripKey(args: JSONObject): String = provided(args, "trip", "trip_id", "trip_name", "key")

    private fun itemId(args: JSONObject): String = provided(args, "item_id", "item", "id")

    private fun fmt(v: Double): String {
        if (v.isNaN() || v.isInfinite()) return "?"
        val nf = NumberFormat.getNumberInstance(Locale.US)
        nf.minimumFractionDigits = 2
        nf.maximumFractionDigits = 2
        return nf.format(v)
    }

    private fun symbolOf(currency: String): String = when (currency) {
        "INR" -> "₹"
        "USD" -> "$"
        "EUR" -> "€"
        "GBP" -> "£"
        "JPY" -> "¥"
        else -> "$currency "
    }

    private fun money(v: Double, currency: String): String = symbolOf(currency) + fmt(v)

    private fun rangeLabel(t: TravelCore.Trip): String {
        val start = t.startDate
        val end = t.endDate
        return when {
            start.isEmpty() -> "dates set nahi"
            end.isEmpty() || end == start -> TravelCore.formatDate(start)
            else -> "${TravelCore.formatDate(start)} → ${TravelCore.formatDate(end)}"
        }
    }

    private fun rangeWithDays(t: TravelCore.Trip): String {
        if (t.startDate.isEmpty()) return "dates set nahi"
        val days = TravelCore.tripLength(t)
        return rangeLabel(t) + if (days > 1) " ($days din)" else " (1 din)"
    }

    private fun resolveTrip(trips: List<TravelCore.Trip>, args: JSONObject): Pair<TravelCore.Trip?, JSONObject?> {
        val key = tripKey(args)
        if (key.isEmpty()) {
            if (trips.isEmpty()) {
                return null to fail("Abhi koi trip nahi hai. 'travel action=add_trip name=Goa Trip destination=Goa start=2026-12-28 end=2026-12-31' se trip banao.")
            }
            if (trips.size > 1) {
                return null to fail("Kis trip ko? 'trip=<trip id ya naam>' do. 'travel action=trips' se saari trips dekh sakte ho.")
            }
            return trips[0] to null
        }
        val trip = TravelCore.findTrip(trips, key)
        if (trip == null) {
            return null to fail("Trip '$key' nahi mili. 'travel action=trips' se trips aur unki ids dekho.")
        }
        return trip to null
    }

    private fun itineraryBody(trip: TravelCore.Trip): List<String> {
        val items = TravelCore.sortItinerary(trip.itinerary)
        if (items.isEmpty()) {
            return listOf("Itinerary khali hai. 'travel action=add_item trip=${trip.id} day=1 time=09:00 title=...' se item add karo.")
        }
        val dates = TravelCore.tripDates(trip)
        val lines = mutableListOf<String>()
        var lastDay = -1
        for (it in items) {
            if (it.day != lastDay) {
                lastDay = it.day
                val dateIso = it.date.ifEmpty { dates.getOrNull(it.day - 1) ?: "" }
                val dayLine = if (dateIso.isNotEmpty()) {
                    "Day ${it.day} (${TravelCore.formatDate(dateIso)}):"
                } else {
                    "Day ${it.day}:"
                }
                lines.add(dayLine)
            }
            val parts = mutableListOf<String>()
            parts.add(if (it.done) "[x]" else "[ ]")
            if (it.time.isNotEmpty()) parts.add(it.time)
            parts.add(it.title)
            if (it.location.isNotEmpty()) parts.add("— ${it.location}")
            if (it.cost > 0.0) parts.add("· ${money(it.cost, trip.currency)}")
            parts.add("· id ${it.id}")
            if (it.notes.isNotEmpty()) parts.add("· note: ${it.notes}")
            lines.add("  " + parts.joinToString(" "))
        }
        return lines
    }

    private fun packingBody(trip: TravelCore.Trip): List<String> {
        if (trip.packing.isEmpty()) {
            return listOf("Packing list khali hai. 'travel action=suggest_packing trip=${trip.id}' se destination ke hisaab se auto list banao, ya action=add_packing trip=${trip.id} name=Passport se item add karo.")
        }
        fun order(cat: String): Int = PACK_ORDER.indexOf(cat).let { if (it < 0) PACK_ORDER.size else it }
        val sorted = trip.packing.sortedWith(compareBy({ order(it.category) }, { it.name.lowercase(Locale.ROOT) }))
        return sorted.map { p ->
            "- [${if (p.packed) "x" else " "}] ${p.name} x${p.qty} (${p.category}) · id ${p.id}"
        }
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "trips" }
        return try {
            when (action) {
                "trips", "list", "list_trips", "all" -> trips(ctx, args)
                "add_trip", "add", "create", "new" -> addTrip(ctx, args)
                "update_trip", "edit_trip", "edit", "update" -> updateTrip(ctx, args)
                "delete_trip", "remove_trip", "del" -> deleteTrip(ctx, args)
                "trip", "show", "details", "summary" -> showTrip(ctx, args)
                "itinerary", "plan", "plan_list", "schedule" -> itinerary(ctx, args)
                "add_item", "add_itinerary", "add_plan" -> addItem(ctx, args)
                "toggle_item", "done_item" -> toggleItem(ctx, args)
                "remove_item", "delete_item" -> removeItem(ctx, args)
                "packing", "packing_list", "pack_list" -> packing(ctx, args)
                "suggest_packing", "suggest", "packing_suggest" -> suggestPacking(ctx, args)
                "add_packing", "pack" -> addPacking(ctx, args)
                "toggle_packed", "packed" -> togglePacked(ctx, args)
                "remove_packing", "unpack", "delete_packing" -> removePacking(ctx, args)
                "remind", "reminder", "set_reminder" -> remind(ctx, args)
                "status", "info" -> status(ctx)
                else -> fail("Unknown travel action: $action. Use trips, add_trip, update_trip, delete_trip, trip, itinerary, add_item, toggle_item, remove_item, packing, suggest_packing, add_packing, toggle_packed, remove_packing, remind or status.")
            }
        } catch (t: Throwable) {
            fail("Travel planner failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun trips(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        if (all.isEmpty()) {
            return ok("Abhi koi trip plan nahi hai. 'travel action=add_trip name=Goa Trip destination=Goa start=28 Dec 2026 end=31 Dec 2026 budget=20000' se trip banao.") {
                put("count", 0)
                put("trips", JSONArray())
            }
        }
        val limit = args.optInt("limit", 20).coerceIn(1, TravelCore.MAX_TRIPS)
        val sorted = TravelCore.sortedTrips(all)
        val shown = sorted.take(limit)
        val lines = mutableListOf<String>()
        lines.add("Trips (${all.size} total, ${shown.size} shown):")
        val arr = JSONArray()
        for ((i, t) in shown.withIndex()) {
            val (packed, total) = TravelCore.packingProgress(t)
            val budgetText = if (t.budget > 0.0) money(t.budget, t.currency) else "budget set nahi"
            lines.add(
                "${i + 1}. ${t.name} — ${t.destination} · ${rangeWithDays(t)} · $budgetText · " +
                    "itinerary ${t.itinerary.size} · packing $packed/$total · id ${t.id}"
            )
            arr.put(tripSummaryJson(t))
        }
        if (all.size > shown.size) lines.add("... aur ${all.size - shown.size} trips hain. limit badhao.")
        return ok(lines.joinToString("\n")) {
            put("count", all.size)
            put("shown", shown.size)
            put("trips", arr)
        }
    }

    private fun addTrip(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val budget = if (args.has("budget")) args.optDouble("budget", Double.NaN) else 0.0
        val draft = TravelCore.Draft(
            name = provided(args, "name", "title", "trip"),
            destination = provided(args, "destination", "place", "where", "city"),
            startDate = provided(args, "start_date", "start", "from", "date"),
            endDate = provided(args, "end_date", "end", "to"),
            budget = budget,
            currency = args.optString("currency").trim(),
            notes = args.optString("notes").trim().ifEmpty { args.optString("note").trim() }
        )
        val now = System.currentTimeMillis()
        val res = TravelCore.addTrip(all, draft, now)
        if (!res.ok || res.trip == null) return fail(res.error)
        save(ctx, res.trips)
        val t = res.trip
        val budgetText = if (t.budget > 0.0) money(t.budget, t.currency) else "budget set nahi"
        return ok(
            "Trip add ho gayi: ${t.name} (id ${t.id}) — ${t.destination} · ${rangeWithDays(t)} · $budgetText.\n" +
                "Ab itinerary add karo (travel action=add_item trip=${t.id} ...) ya packing list banao (travel action=suggest_packing trip=${t.id})."
        ) {
            put("id", t.id)
            put("count", res.trips.size)
            put("trip", tripSummaryJson(t))
        }
    }

    private fun updateTrip(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (trip, errObj) = resolveTrip(all, args)
        if (trip == null) return errObj ?: fail("Trip nahi mili.")
        val hasName = args.has("name")
        val hasDest = args.has("destination")
        val hasStart = args.has("start_date") || args.has("start") || args.has("from")
        val hasEnd = args.has("end_date") || args.has("end") || args.has("to")
        val hasBudget = args.has("budget")
        val hasCurrency = args.has("currency")
        val hasNotes = args.has("notes") || args.has("note")
        if (!hasName && !hasDest && !hasStart && !hasEnd && !hasBudget && !hasCurrency && !hasNotes) {
            return fail("Kya update karna hai batao: name, destination, start/end date, budget, currency ya notes.")
        }
        val startRaw = when {
            args.has("start_date") -> args.optString("start_date")
            args.has("start") -> args.optString("start")
            args.has("from") -> args.optString("from")
            else -> null
        }
        val endRaw = when {
            args.has("end_date") -> args.optString("end_date")
            args.has("end") -> args.optString("end")
            args.has("to") -> args.optString("to")
            else -> null
        }
        val changes = TravelCore.TripChanges(
            name = if (hasName) args.optString("name") else null,
            destination = if (hasDest) args.optString("destination") else null,
            startDate = startRaw,
            endDate = endRaw,
            budget = if (hasBudget) args.optDouble("budget", Double.NaN) else null,
            currency = if (hasCurrency) args.optString("currency") else null,
            notes = if (hasNotes) args.optString("notes").ifEmpty { args.optString("note") } else null
        )
        val now = System.currentTimeMillis()
        val res = TravelCore.updateTrip(all, trip.id, changes, now)
        if (!res.ok || res.trip == null) return fail(res.error)
        save(ctx, res.trips)
        val t = res.trip
        val changed = listOfNotNull(
            "name".takeIf { hasName }, "destination".takeIf { hasDest },
            "start_date".takeIf { hasStart }, "end_date".takeIf { hasEnd },
            "budget".takeIf { hasBudget }, "currency".takeIf { hasCurrency },
            "notes".takeIf { hasNotes }
        ).joinToString(", ")
        val budgetText = if (t.budget > 0.0) money(t.budget, t.currency) else "budget set nahi"
        return ok("Trip update ho gayi: ${t.name} (id ${t.id}). Changed: $changed.\n${t.destination} · ${rangeWithDays(t)} · $budgetText.") {
            put("id", t.id)
            put("trip", tripSummaryJson(t))
        }
    }

    private fun deleteTrip(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val key = tripKey(args)
        if (key.isEmpty() && all.size > 1) {
            return fail("Kis trip ko delete karna hai? 'trip=<trip id ya naam>' do. 'travel action=trips' se ids dekho.")
        }
        val (trip, errObj) = resolveTrip(all, args)
        if (trip == null) return errObj ?: fail("Trip nahi mili.")
        val res = TravelCore.removeTrip(all, trip.id)
        if (!res.ok || res.trip == null) return fail(res.error)
        save(ctx, res.trips)
        return ok("Trip delete ho gayi: ${trip.name} (${trip.destination}, id ${trip.id}). ${res.trips.size} trips baaki hain.") {
            put("deleted_id", trip.id)
            put("count", res.trips.size)
        }
    }

    private fun showTrip(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (trip, errObj) = resolveTrip(all, args)
        if (trip == null) return errObj ?: fail("Trip nahi mili.")
        val (packed, total) = TravelCore.packingProgress(trip)
        val lines = mutableListOf<String>()
        lines.add("Trip: ${trip.name} (id ${trip.id})")
        lines.add("Destination: ${trip.destination}")
        lines.add("Dates: ${rangeWithDays(trip)}")
        lines.add("Budget: " + (if (trip.budget > 0.0) money(trip.budget, trip.currency) else "set nahi"))
        if (trip.notes.isNotEmpty()) lines.add("Notes: ${trip.notes}")
        lines.add("Itinerary (${trip.itinerary.size} items):")
        lines.addAll(itineraryBody(trip))
        lines.add("Packing (${packed}/${total} packed):")
        lines.addAll(packingBody(trip))
        return ok(lines.joinToString("\n")) {
            put("trip", tripToJson(trip))
        }
    }

    private fun itinerary(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (trip, errObj) = resolveTrip(all, args)
        if (trip == null) return errObj ?: fail("Trip nahi mili.")
        val lines = mutableListOf<String>()
        lines.add("Itinerary — ${trip.name} (${trip.itinerary.size} items, ${rangeWithDays(trip)}):")
        lines.addAll(itineraryBody(trip))
        val arr = JSONArray()
        for (i in TravelCore.sortItinerary(trip.itinerary)) {
            arr.put(
                JSONObject().put("id", i.id).put("day", i.day).put("date", i.date).put("time", i.time)
                    .put("title", i.title).put("location", i.location).put("notes", i.notes)
                    .put("done", i.done).put("cost", i.cost)
            )
        }
        return ok(lines.joinToString("\n")) {
            put("trip_id", trip.id)
            put("count", trip.itinerary.size)
            put("items", arr)
        }
    }

    private fun addItem(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (trip, errObj) = resolveTrip(all, args)
        if (trip == null) return errObj ?: fail("Trip nahi mili.")
        val oldIds = trip.itinerary.map { it.id }.toSet()
        val input = TravelCore.ItinInput(
            day = if (args.has("day")) args.optInt("day", 0) else 0,
            date = provided(args, "date", "day_date"),
            time = args.optString("time").trim(),
            title = provided(args, "title", "activity", "item", "what"),
            location = provided(args, "location", "place"),
            notes = args.optString("notes").trim().ifEmpty { args.optString("note").trim() },
            cost = if (args.has("cost")) args.optDouble("cost", Double.NaN) else 0.0
        )
        val now = System.currentTimeMillis()
        val res = TravelCore.addItinerary(trip, input, now)
        if (!res.ok || res.trip == null) return fail(res.error)
        val updated = res.trip
        save(ctx, replaceTrip(all, updated))
        val added = updated.itinerary.firstOrNull { it.id !in oldIds }
        val item = added
        val what = if (item != null) {
            "Day ${item.day}${if (item.time.isNotEmpty()) ", ${item.time}" else ""} — ${item.title} (id ${item.id})"
        } else {
            "item add ho gaya"
        }
        return ok("Itinerary me add ho gaya: $what.") {
            put("trip_id", updated.id)
            put("count", updated.itinerary.size)
            if (item != null) put("item_id", item.id)
        }
    }

    private fun toggleItem(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (trip, errObj) = resolveTrip(all, args)
        if (trip == null) return errObj ?: fail("Trip nahi mili.")
        val id = itemId(args)
        if (id.isEmpty()) return fail("Kis itinerary item ko toggle karna hai? item_id do (travel action=itinerary trip=${trip.id} se ids dekho).")
        val now = System.currentTimeMillis()
        val res = TravelCore.toggleItinerary(trip, id, now)
        if (!res.ok || res.trip == null) return fail(res.error)
        save(ctx, replaceTrip(all, res.trip))
        val item = res.trip.itinerary.first { it.id.equals(id, ignoreCase = true) }
        return ok("Item ${if (item.done) "done mark ho gaya" else "wapas pending ho gaya"}: ${item.title} (Day ${item.day}, id ${item.id}).") {
            put("item_id", item.id)
            put("done", item.done)
        }
    }

    private fun removeItem(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (trip, errObj) = resolveTrip(all, args)
        if (trip == null) return errObj ?: fail("Trip nahi mili.")
        val id = itemId(args)
        if (id.isEmpty()) return fail("Kis itinerary item ko delete karna hai? item_id do (travel action=itinerary trip=${trip.id} se ids dekho).")
        val existing = trip.itinerary.firstOrNull { it.id.equals(id, ignoreCase = true) }
            ?: return fail("Itinerary item '$id' nahi mila.")
        val now = System.currentTimeMillis()
        val res = TravelCore.removeItinerary(trip, id, now)
        if (!res.ok || res.trip == null) return fail(res.error)
        save(ctx, replaceTrip(all, res.trip))
        return ok("Itinerary se delete ho gaya: ${existing.title} (Day ${existing.day}, id ${existing.id}).") {
            put("deleted_id", existing.id)
            put("count", res.trip.itinerary.size)
        }
    }

    private fun packing(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (trip, errObj) = resolveTrip(all, args)
        if (trip == null) return errObj ?: fail("Trip nahi mili.")
        val (packed, total) = TravelCore.packingProgress(trip)
        val lines = mutableListOf<String>()
        lines.add("Packing list — ${trip.name} ($packed/$total packed):")
        lines.addAll(packingBody(trip))
        val arr = JSONArray()
        for (p in trip.packing) {
            arr.put(JSONObject().put("id", p.id).put("name", p.name).put("qty", p.qty).put("category", p.category).put("packed", p.packed))
        }
        return ok(lines.joinToString("\n")) {
            put("trip_id", trip.id)
            put("packed", packed)
            put("total", total)
            put("items", arr)
        }
    }

    private fun suggestPacking(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (trip, errObj) = resolveTrip(all, args)
        if (trip == null) return errObj ?: fail("Trip nahi mili.")
        val days = TravelCore.tripLength(trip).let { if (it <= 0) 1 else it }
        val style = provided(args, "travel_type", "style", "tags")
        val suggestions = TravelCore.packingSuggestions(trip.destination, days, style)
        val preview = mutableListOf<String>()
        preview.add("Packing suggestions for ${trip.destination} (${days} din${if (style.isNotEmpty()) ", $style" else ""}):")
        for (s in suggestions) preview.add("- ${s.name} x${s.qty} (${s.category})")
        val apply = args.optBoolean("apply", true)
        if (!apply) {
            preview.add("Add karne ke liye apply=true ke saath dobara call karo ya action=add_packing use karo.")
            val arr = JSONArray()
            suggestions.forEach { arr.put(JSONObject().put("name", it.name).put("qty", it.qty).put("category", it.category)) }
            return ok(preview.joinToString("\n")) {
                put("trip_id", trip.id)
                put("applied", false)
                put("count", suggestions.size)
                put("suggestions", arr)
            }
        }
        val now = System.currentTimeMillis()
        val res = TravelCore.applyPackingSuggestions(trip, suggestions, now)
        if (!res.ok || res.trip == null) {
            val allPresent = suggestions.isNotEmpty() && suggestions.all { s -> trip.packing.any { it.name.equals(s.name, ignoreCase = true) } }
            if (allPresent) {
                return ok("Sab suggested items (${suggestions.size}) pehle se packing list me hain (${trip.packing.size} items total).") {
                    put("trip_id", trip.id)
                    put("applied", false)
                    put("count", 0)
                }
            }
            return fail(res.error)
        }
        val updated = res.trip
        save(ctx, replaceTrip(all, updated))
        val before = trip.packing.map { it.name.lowercase(Locale.ROOT) }.toSet()
        val added = updated.packing.filter { it.name.lowercase(Locale.ROOT) !in before }
        val (packed, total) = TravelCore.packingProgress(updated)
        val lines = mutableListOf<String>()
        lines.add("Packing list update ho gayi: ${added.size} naye items add ho gaye (total $total, packed $packed).")
        for (a in added) lines.add("- ${a.name} x${a.qty} (${a.category}) · id ${a.id}")
        if (added.size < suggestions.size) lines.add("${suggestions.size - added.size} suggested items pehle se list me the.")
        return ok(lines.joinToString("\n")) {
            put("trip_id", updated.id)
            put("applied", true)
            put("added", added.size)
            put("count", updated.packing.size)
            put("packed", packed)
        }
    }

    private fun addPacking(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (trip, errObj) = resolveTrip(all, args)
        if (trip == null) return errObj ?: fail("Trip nahi mili.")
        val oldIds = trip.packing.map { it.id }.toSet()
        val qty = when {
            args.has("qty") -> args.optInt("qty", 1)
            args.has("quantity") -> args.optInt("quantity", 1)
            else -> 1
        }
        val input = TravelCore.PackInput(
            name = provided(args, "name", "item", "pack"),
            qty = qty,
            category = args.optString("category").trim().ifEmpty { "misc" }
        )
        val res = TravelCore.addPacking(trip, input)
        if (!res.ok || res.trip == null) return fail(res.error)
        val updated = res.trip
        save(ctx, replaceTrip(all, updated))
        val item = updated.packing.firstOrNull { it.id !in oldIds }
        val (packed, total) = TravelCore.packingProgress(updated)
        return ok(
            if (item != null) "Packing list me add ho gaya: ${item.name} x${item.qty} (${item.category}) id ${item.id}. Total $total items, $packed packed."
            else "Packing list update ho gayi."
        ) {
            put("trip_id", updated.id)
            put("count", total)
            put("packed", packed)
            if (item != null) put("item_id", item.id)
        }
    }

    private fun togglePacked(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (trip, errObj) = resolveTrip(all, args)
        if (trip == null) return errObj ?: fail("Trip nahi mili.")
        val id = itemId(args)
        if (id.isEmpty()) return fail("Kis packing item ko toggle karna hai? item_id do (travel action=packing trip=${trip.id} se ids dekho).")
        val now = System.currentTimeMillis()
        val res = TravelCore.togglePacked(trip, id, now)
        if (!res.ok || res.trip == null) return fail(res.error)
        save(ctx, replaceTrip(all, res.trip))
        val item = res.trip.packing.first { it.id.equals(id, ignoreCase = true) }
        val (packed, total) = TravelCore.packingProgress(res.trip)
        return ok("${item.name} ${if (item.packed) "pack ho gaya" else "unpacked mark ho gaya"} (id ${item.id}). Packing: $packed/$total packed.") {
            put("item_id", item.id)
            put("packed", item.packed)
            put("progress", packed)
            put("total", total)
        }
    }

    private fun removePacking(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (trip, errObj) = resolveTrip(all, args)
        if (trip == null) return errObj ?: fail("Trip nahi mili.")
        val id = provided(args, "item_id", "packing_id", "id", "item")
        if (id.isEmpty()) return fail("Kis packing item ko delete karna hai? item_id do (travel action=packing trip=${trip.id} se ids dekho).")
        val existing = trip.packing.firstOrNull { it.id.equals(id, ignoreCase = true) }
            ?: return fail("Packing item '$id' nahi mila.")
        val now = System.currentTimeMillis()
        val res = TravelCore.removePacking(trip, id, now)
        if (!res.ok || res.trip == null) return fail(res.error)
        save(ctx, replaceTrip(all, res.trip))
        val (packed, total) = TravelCore.packingProgress(res.trip)
        return ok("Packing list se delete ho gaya: ${existing.name} (id ${existing.id}). Ab $packed/$total packed.") {
            put("deleted_id", existing.id)
            put("count", total)
        }
    }

    private fun remind(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (trip, errObj) = resolveTrip(all, args)
        if (trip == null) return errObj ?: fail("Trip nahi mili.")
        if (trip.startDate.isEmpty()) {
            return fail("Trip '${trip.name}' me start date set nahi hai. Pehle action=update_trip trip=${trip.id} start=2026-12-28 se date set karo.")
        }
        val daysBefore = args.optInt("days_before", 1).coerceIn(0, 30)
        val hour = args.optInt("hour", 9).coerceIn(0, 23)
        val triggerAt = TravelCore.reminderAt(trip.startDate, daysBefore, hour)
            ?: return fail("Reminder time calculate nahi hua; trip ki start date '${trip.startDate}' valid hai kya check karo.")
        val (packed, total) = TravelCore.packingProgress(trip)
        val whenText = when {
            daysBefore == 0 -> "Aaj"
            daysBefore == 1 -> "Kal"
            else -> "$daysBefore din baad"
        }
        val message = "Trip reminder: $whenText '${trip.name}' (${trip.destination}) start ho rahi hai (${TravelCore.formatDate(trip.startDate)}). " +
            "Packing: $packed/$total packed · Itinerary: ${trip.itinerary.size} items."
        val item = ReminderStore.add(ctx, message, triggerAt)
        val scheduled = try {
            ReminderStore.schedule(ctx, item)
        } catch (_: Throwable) {
            false
        }
        val timeLabel = REMIND_FMT.format(Instant.ofEpochMilli(triggerAt))
        val past = triggerAt < System.currentTimeMillis()
        val sb = StringBuilder()
        sb.append("Trip reminder set ho gaya (reminder id ${item.id}): $timeLabel.")
        sb.append("\n$message")
        if (past) sb.append("\nNote: ye time past me hai, isliye reminder turant aa sakta hai. days_before/hour badal kar future time choose karo.")
        else if (!scheduled) sb.append("\nNote: alarm schedule nahi ho paya (battery/exact alarm restriction ho sakti hai), lekin reminder Nova Reminders me save hai.")
        return ok(sb.toString()) {
            put("trip_id", trip.id)
            put("reminder_id", item.id)
            put("trigger_at", triggerAt)
            put("trigger", timeLabel)
            put("scheduled", scheduled)
        }
    }

    private fun status(ctx: Context): JSONObject {
        val all = load(ctx)
        val lines = mutableListOf<String>()
        lines.add("Travel planner: ${all.size} trips saved")
        if (all.isNotEmpty()) {
            val sorted = TravelCore.sortedTrips(all)
            val next = sorted.firstOrNull { it.startDate.isNotEmpty() }
            if (next != null) {
                lines.add("Next trip: ${next.name} — ${next.destination} · ${rangeWithDays(next)}")
            }
            val items = all.sumOf { it.itinerary.size }
            val pack = all.sumOf { it.packing.size }
            lines.add("Total itinerary items: $items · packing items: $pack")
        }
        lines.add("Storage: on-device SharedPreferences (nova_travel)")
        lines.add("Reminders: Nova Reminders (alarm) ke through trip start se pehle")
        lines.add("Actions: trips, add_trip, update_trip, delete_trip, trip, itinerary, add_item, toggle_item, remove_item, packing, suggest_packing, add_packing, toggle_packed, remove_packing, remind, status")
        return ok(lines.joinToString("\n")) {
            put("count", all.size)
        }
    }
}
