package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlin.math.abs

object MedicationTool {

    private const val PREFS = "nova_meds"
    private const val MEDS = "meds_v1"
    private const val LOG = "log_v1"

    private fun ok(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", true).put("result", message).apply(extra)

    private fun fail(message: String, extra: JSONObject.() -> Unit = {}): JSONObject =
        JSONObject().put("ok", false).put("error", message).apply(extra)

    private fun provided(args: JSONObject, vararg names: String): String {
        for (n in names) {
            val v = args.optString(n).trim()
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private fun loadArray(ctx: Context, key: String): JSONArray {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(key, "") ?: ""
        if (raw.isBlank()) return JSONArray()
        return try {
            JSONArray(raw)
        } catch (_: Throwable) {
            JSONArray()
        }
    }

    private fun loadMeds(ctx: Context): MutableList<JSONObject> {
        val arr = loadArray(ctx, MEDS)
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("id").isNotBlank() && o.optString("name").isNotBlank()) out.add(o)
        }
        return out
    }

    private fun loadLog(ctx: Context): MutableList<JSONObject> {
        val arr = loadArray(ctx, LOG)
        val out = mutableListOf<JSONObject>()
        for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { out.add(it) }
        return out
    }

    private fun saveMeds(ctx: Context, meds: List<JSONObject>) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(MEDS, JSONArray().also { a -> meds.forEach { a.put(it) } }.toString()).apply()
    }

    private fun saveLog(ctx: Context, log: List<JSONObject>) {
        val arr = JSONArray()
        for (e in log.take(MedicationCore.MAX_LOG)) arr.put(e)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(LOG, arr.toString()).apply()
    }

    private fun timesOf(m: JSONObject): List<String> {
        val arr = m.optJSONArray("times") ?: JSONArray()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val t = arr.optString(i).trim()
            if (t.isNotEmpty()) out.add(t)
        }
        return MedicationCore.sortTimes(out)
    }

    private fun medJson(m: JSONObject): JSONObject = JSONObject()
        .put("id", m.optString("id"))
        .put("name", m.optString("name"))
        .put("dose", m.optString("dose"))
        .put("times", m.optJSONArray("times") ?: JSONArray())
        .put("notes", m.optString("notes"))

    private fun newId(meds: List<JSONObject>): String {
        val used = meds.map { it.optString("id") }.toSet()
        var i = 1
        while (true) {
            val id = MedicationCore.idFor(i)
            if (id !in used) return id
            i++
        }
    }

    private fun resolveMed(meds: List<JSONObject>, args: JSONObject): Pair<JSONObject?, JSONObject?> {
        val key = provided(args, "name", "medicine", "med", "id")
        if (key.isEmpty()) {
            if (meds.isEmpty()) return null to fail("Abhi koi medicine add nahi hai. 'medication action=add name=Metformin dose=500mg times=08:00,20:00' se add karo.")
            if (meds.size > 1) return null to fail("Kaunsi medicine? name=<naam ya id> do. 'medication action=list' se sab dekho.")
            return meds[0] to null
        }
        val k = key.trim()
        meds.firstOrNull { it.optString("id").equals(k, ignoreCase = true) }?.let { return it to null }
        val exact = meds.filter { it.optString("name").equals(k, ignoreCase = true) }
        if (exact.size == 1) return exact[0] to null
        val partial = meds.filter { it.optString("name").contains(k, ignoreCase = true) }
        if (partial.size == 1) return partial[0] to null
        return null to fail("Medicine '$key' nahi mili. 'medication action=list' se naam aur ids dekho.")
    }

    private fun doneToday(medId: String, log: List<JSONObject>, today: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (e in log) {
            if (e.optString("medId") != medId || e.optString("date") != today) continue
            val t = e.optString("time")
            if (t.isNotEmpty()) out.putIfAbsent(t, e.optString("status"))
        }
        return out
    }

    private fun routineAliveIds(ctx: Context): Set<String> = try {
        AgentStore.schedules(ctx).filter { it.optString("kind") == "routine" }.map { it.optString("id") }.toSet()
    } catch (_: Throwable) {
        emptySet()
    }

    private fun closestPending(pending: List<String>, nowMinutes: Int): String =
        pending.minBy { abs((MedicationCore.timeMinutes(it) ?: 0) - nowMinutes) }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "today" }
        return try {
            when (action) {
                "add", "new", "create" -> add(ctx, args)
                "list", "all", "meds", "medicines" -> list(ctx)
                "today", "schedule", "due", "status_today" -> today(ctx)
                "taken", "took", "mark_taken", "liya", "le_liya" -> mark(ctx, args, "taken")
                "skip", "skipped", "mark_skip", "nahi" -> mark(ctx, args, "skipped")
                "remove", "delete", "del" -> remove(ctx, args)
                "log", "history", "entries" -> history(ctx, args)
                "adherence", "stats", "report" -> adherence(ctx, args)
                "status", "summary" -> status(ctx)
                "clear", "reset", "wipe" -> clear(ctx, args)
                else -> fail("Unknown medication action: $action. Use add, list, today, taken, skip, remove, log, adherence, status or clear.")
            }
        } catch (t: Throwable) {
            fail("Medication tool failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun add(ctx: Context, args: JSONObject): JSONObject {
        val meds = loadMeds(ctx)
        val name = MedicationCore.clean(provided(args, "name", "medicine", "med", "drug"), 60)
        if (name.isEmpty()) return fail("Medicine ka naam do: medication action=add name=Metformin dose=500mg times=08:00,20:00")
        val dose = MedicationCore.normalizeDose(provided(args, "dose", "dosage"))
        val timesRaw = provided(args, "times", "time", "schedule", "slots")
        val times = MedicationCore.parseTimes(timesRaw)
            ?: return fail("Times samajh nahi aaye: '$timesRaw'. Format: 08:00,20:00 ya 8am, 8pm.")
        if (times.isEmpty()) return fail("Dose ka time do: times=08:00,20:00 (ya 8am, 8pm).")
        if (meds.size >= MedicationCore.MAX_MEDS) return fail("Max ${MedicationCore.MAX_MEDS} medicines add kar sakte ho. Pehle koi remove karo.")
        if (meds.any { it.optString("name").equals(name, ignoreCase = true) }) {
            return fail("'$name' already add hai. Dose/times badalne ke liye pehle remove karo ('medication action=remove name=$name') phir dobara add karo.")
        }
        val id = newId(meds)
        val notes = MedicationCore.clean(args.optString("notes").trim().ifEmpty { args.optString("note").trim() }, 300)
        val routineIds = JSONObject()
        val created = mutableListOf<String>()
        for (t in times) {
            val res = Routine.command(
                ctx,
                JSONObject()
                    .put("action", "add")
                    .put("name", MedicationCore.routineName(name, dose))
                    .put("time", t)
                    .put("repeat", "daily")
                    .put("steps", MedicationCore.routineStep(name, dose))
            )
            if (!res.optBoolean("ok")) {
                for (rid in created) Routine.command(ctx, JSONObject().put("action", "remove").put("id", rid))
                val err = res.optString("error").ifBlank { "unknown error" }
                return fail("Daily reminder routine set nahi hui ($t): $err\nMedicine add nahi hui. Agar routines full hain (max 20) to kuch purani routines remove karo.")
            }
            val rid = MedicationCore.parseRoutineId(res.optString("result"))
            if (rid == null) {
                for (x in created) Routine.command(ctx, JSONObject().put("action", "remove").put("id", x))
                return fail("Reminder routine bani par uska id nahi mila ($t). Medicine add nahi ki.")
            }
            created.add(rid)
            routineIds.put(t, rid)
        }
        val med = JSONObject()
            .put("id", id)
            .put("name", name)
            .put("dose", dose)
            .put("times", JSONArray().also { a -> times.forEach { a.put(it) } })
            .put("notes", notes)
            .put("routineIds", routineIds)
            .put("createdAt", System.currentTimeMillis())
        meds.add(med)
        saveMeds(ctx, meds)
        val lines = mutableListOf<String>()
        lines.add("Medicine add ho gayi: $name ($dose) · id $id")
        lines.add("Times (daily): " + times.joinToString(", ") { MedicationCore.displayTime(it) })
        if (notes.isNotEmpty()) lines.add("Notes: $notes")
        lines.add("Daily reminder routines set: ${times.size} (${created.joinToString(", ") { "#$it" }}) — notification ke saath yaad aayega.")
        lines.add("Dose lene ke baad: medication action=taken name=$id (ya name=$name). 'medication action=today' se aaj ka status dekho.")
        return ok(lines.joinToString("\n")) {
            put("id", id)
            put("name", name)
            put("dose", dose)
            put("times", JSONArray().also { a -> times.forEach { a.put(it) } })
            put("routines", routineIds)
        }
    }

    private fun list(ctx: Context): JSONObject {
        val meds = loadMeds(ctx)
        if (meds.isEmpty()) {
            return ok("Abhi koi medicine add nahi hai. Bolo: 'medication action=add name=Metformin dose=500mg times=08:00,20:00'.") {
                put("count", 0)
                put("medicines", JSONArray())
            }
        }
        val alive = routineAliveIds(ctx)
        val lines = mutableListOf<String>()
        lines.add("Medicines (${meds.size}):")
        val arr = JSONArray()
        for ((i, m) in meds.withIndex()) {
            val times = timesOf(m)
            val rIds = m.optJSONObject("routineIds") ?: JSONObject()
            val totalR = rIds.length()
            val aliveR = rIds.keys().asSequence().count { rIds.optString(it) in alive }
            val bits = mutableListOf<String>()
            bits.add(times.joinToString(", ") { MedicationCore.displayTime(it) })
            if (m.optString("notes").isNotBlank()) bits.add("notes: ${m.optString("notes").take(80)}")
            bits.add("reminders $aliveR/$totalR")
            lines.add("${i + 1}. [${m.optString("id")}] ${m.optString("name")} — ${m.optString("dose")} · ${bits.joinToString(" · ")}")
            arr.put(medJson(m))
        }
        lines.add("Aaj ka status: medication action=today · Dose mark: medication action=taken name=<id> [time=08:00] · Skip: action=skip")
        return ok(lines.joinToString("\n")) {
            put("count", meds.size)
            put("medicines", arr)
        }
    }

    private fun today(ctx: Context): JSONObject {
        val meds = loadMeds(ctx)
        if (meds.isEmpty()) {
            return ok("Abhi koi medicine add nahi hai. 'medication action=add name=... times=08:00,20:00' se add karo.") {
                put("taken", 0); put("pending", 0); put("skipped", 0); put("doses", JSONArray())
            }
        }
        val today = LocalDate.now().toString()
        val log = loadLog(ctx)
        val rows = mutableListOf<JSONObject>()
        for (m in meds) {
            val done = doneToday(m.optString("id"), log, today)
            for (t in timesOf(m)) {
                rows.add(
                    JSONObject()
                        .put("med_id", m.optString("id"))
                        .put("name", m.optString("name"))
                        .put("dose", m.optString("dose"))
                        .put("time", t)
                        .put("status", done[t] ?: "pending")
                )
            }
        }
        rows.sortWith(compareBy({ MedicationCore.timeMinutes(it.optString("time")) ?: 0 }, { it.optString("name").lowercase(Locale.ROOT) }))
        var taken = 0
        var skipped = 0
        var pending = 0
        val lines = mutableListOf<String>()
        lines.add("Aaj (${MedicationCore.dateHeader(today)}) ka medicine schedule:")
        val doses = JSONArray()
        for (r in rows) {
            when (r.optString("status")) {
                "taken" -> taken++
                "skipped" -> skipped++
                else -> pending++
            }
            lines.add("- ${MedicationCore.displayTime(r.optString("time"))} — ${r.optString("name")} (${r.optString("dose")}): [${r.optString("status")}]")
            doses.put(r)
        }
        lines.add("Summary: $taken taken · $skipped skipped · $pending pending")
        if (pending > 0) lines.add("Pending dose mark karne ke liye: medication action=taken name=<med_id> [time=HH:MM]")
        else lines.add("Aaj ke saare doses mark ho chuke hain.")
        return ok(lines.joinToString("\n")) {
            put("date", today)
            put("taken", taken)
            put("skipped", skipped)
            put("pending", pending)
            put("doses", doses)
        }
    }

    private fun mark(ctx: Context, args: JSONObject, status: String): JSONObject {
        val meds = loadMeds(ctx)
        val (med, errObj) = resolveMed(meds, args)
        if (med == null) return errObj ?: fail("Medicine nahi mili.")
        val medId = med.optString("id")
        val medName = med.optString("name")
        val times = timesOf(med)
        val today = LocalDate.now().toString()
        val log = loadLog(ctx)
        val done = doneToday(medId, log, today)
        val rawTime = provided(args, "time", "at", "slot")
        val time: String
        if (rawTime.isNotEmpty()) {
            val nt = MedicationCore.normalizeTime(rawTime)
                ?: return fail("Time samajh nahi aaya: '$rawTime'. Jaise time=08:00 ya time=8pm.")
            if (nt !in times) {
                return fail("${medName} ka ${MedicationCore.displayTime(nt)} time set nahi hai. Set times: ${times.joinToString(", ") { MedicationCore.displayTime(it) }}.")
            }
            time = nt
        } else {
            val pending = MedicationCore.pendingTimes(times, done.keys)
            if (pending.isEmpty()) {
                val summary = times.joinToString(", ") { "${MedicationCore.displayTime(it)} [${done[it]}]" }
                return ok("${medName} ke aaj ke saare doses mark ho chuke hain: $summary.\nKisi dose ka status badalna ho to time= ke saath dobara bhejo (jaise time=08:00).") {
                    put("med_id", medId)
                    put("no_pending", true)
                }
            }
            val nowMin = LocalTime.now().let { it.hour * 60 + it.minute }
            time = closestPending(pending, nowMin)
        }
        val updated = log.filterNot {
            it.optString("medId") == medId && it.optString("date") == today && it.optString("time") == time
        }.toMutableList()
        val entry = JSONObject()
            .put("medId", medId)
            .put("name", medName)
            .put("date", today)
            .put("time", time)
            .put("status", status)
            .put("at", System.currentTimeMillis())
        updated.add(0, entry)
        saveLog(ctx, updated)
        val doneAfter = doneToday(medId, updated, today)
        val pendingAfter = MedicationCore.pendingTimes(times, doneAfter.keys)
        val takenCount = times.count { doneAfter[it] == "taken" }
        val skippedCount = times.count { doneAfter[it] == "skipped" }
        val sb = StringBuilder()
        sb.append(if (status == "taken") "Taken mark ho gaya" else "Skip mark ho gaya")
            .append(": ${MedicationCore.displayTime(time)} — $medName (${med.optString("dose")}).")
        sb.append("\nAaj: $takenCount taken, $skippedCount skipped, ${pendingAfter.size} pending.")
        if (pendingAfter.isNotEmpty()) sb.append(" Agla pending: ${MedicationCore.displayTime(pendingAfter.first())}.")
        return ok(sb.toString()) {
            put("med_id", medId)
            put("time", time)
            put("status", status)
            put("taken_today", takenCount)
            put("skipped_today", skippedCount)
            put("pending", JSONArray().also { a -> pendingAfter.forEach { a.put(it) } })
        }
    }

    private fun remove(ctx: Context, args: JSONObject): JSONObject {
        val meds = loadMeds(ctx)
        val (med, errObj) = resolveMed(meds, args)
        if (med == null) return errObj ?: fail("Medicine nahi mili.")
        val medId = med.optString("id")
        val medName = med.optString("name")
        val rIds = med.optJSONObject("routineIds") ?: JSONObject()
        val removedRoutines = mutableListOf<String>()
        val keys = rIds.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val rid = rIds.optString(k)
            if (rid.isBlank()) continue
            try {
                val res = Routine.command(ctx, JSONObject().put("action", "remove").put("id", rid))
                if (res.optBoolean("ok")) removedRoutines.add(rid)
            } catch (_: Throwable) {
            }
        }
        meds.removeAll { it.optString("id") == medId }
        saveMeds(ctx, meds)
        return ok("Medicine remove ho gayi: $medName ($medId) — ${removedRoutines.size}/${rIds.length()} reminder routines bhi hata diye.") {
            put("deleted_id", medId)
            put("routines_removed", removedRoutines.size)
        }
    }

    private fun history(ctx: Context, args: JSONObject): JSONObject {
        val log = loadLog(ctx)
        val days = args.optInt("days", 7).coerceIn(1, 366)
        val limit = args.optInt("limit", 15).coerceIn(1, 100)
        val cutoff = LocalDate.now().minusDays((days - 1).toLong()).toString()
        val key = provided(args, "name", "medicine", "med", "id")
        val filtered = log.filter { e ->
            e.optString("date") >= cutoff && (key.isEmpty() || e.optString("medId").equals(key, true) || e.optString("name").equals(key, true))
        }
        if (filtered.isEmpty()) {
            return ok("Last $days day(s) me koi dose log nahi hai" + (if (key.isNotEmpty()) " ('$key' ke liye)" else "") + ".") {
                put("count", 0)
                put("entries", JSONArray())
            }
        }
        val shown = filtered.take(limit)
        val lines = mutableListOf<String>()
        lines.add("Medicine log (last $days day(s), ${shown.size} of ${filtered.size}):")
        val arr = JSONArray()
        for (e in shown) {
            lines.add("- ${MedicationCore.dateLabel(e.optString("date"))} ${MedicationCore.displayTime(e.optString("time"))} — ${e.optString("name")}: ${e.optString("status")}")
            arr.put(
                JSONObject().put("med_id", e.optString("medId")).put("name", e.optString("name"))
                    .put("date", e.optString("date")).put("time", e.optString("time")).put("status", e.optString("status"))
            )
        }
        return ok(lines.joinToString("\n")) {
            put("count", filtered.size)
            put("entries", arr)
        }
    }

    private fun adherence(ctx: Context, args: JSONObject): JSONObject {
        val log = loadLog(ctx)
        val days = args.optInt("days", 7).coerceIn(1, 366)
        val cutoff = LocalDate.now().minusDays((days - 1).toLong()).toString()
        val rows = log.filter { it.optString("date") >= cutoff }
        val taken = rows.count { it.optString("status") == "taken" }
        val skipped = rows.count { it.optString("status") == "skipped" }
        val total = rows.size
        val pct = MedicationCore.percent(taken, total)
        val lines = mutableListOf<String>()
        lines.add("Adherence (last $days day(s)): $taken taken · $skipped skipped · $total logged dose(s)")
        lines.add("Taken rate: ${String.format(Locale.US, "%.1f", pct)}%" + if (total == 0) " (abhi koi dose log nahi hua — doses mark karte raho)" else "")
        if (total > 0) {
            val byMed = LinkedHashMap<String, IntArray>()
            for (e in rows) {
                val name = e.optString("name").ifEmpty { e.optString("medId") }
                val c = byMed.getOrPut(name) { IntArray(2) }
                c[0]++
                if (e.optString("status") == "taken") c[1]++
            }
            for ((name, c) in byMed) {
                lines.add("- $name: ${c[1]}/${c[0]} taken (${String.format(Locale.US, "%.1f", MedicationCore.percent(c[1], c[0]))}%)")
            }
        }
        return ok(lines.joinToString("\n")) {
            put("days", days)
            put("taken", taken)
            put("skipped", skipped)
            put("total", total)
            put("percent", pct)
        }
    }

    private fun status(ctx: Context): JSONObject {
        val meds = loadMeds(ctx)
        val log = loadLog(ctx)
        val today = LocalDate.now().toString()
        var perDay = 0
        var takenToday = 0
        var skippedToday = 0
        var pendingToday = 0
        val alive = routineAliveIds(ctx)
        var routinesAlive = 0
        for (m in meds) {
            val times = timesOf(m)
            perDay += times.size
            val done = doneToday(m.optString("id"), log, today)
            for (t in times) {
                when (done[t] ?: "pending") {
                    "taken" -> takenToday++
                    "skipped" -> skippedToday++
                    else -> pendingToday++
                }
            }
            val rIds = m.optJSONObject("routineIds") ?: JSONObject()
            routinesAlive += rIds.keys().asSequence().count { rIds.optString(it) in alive }
        }
        val lines = mutableListOf<String>()
        lines.add("Medication: ${meds.size} medicine(s) · $perDay dose(s)/day · $routinesAlive reminder routine(s) active")
        lines.add("Aaj: $takenToday taken · $skippedToday skipped · $pendingToday pending")
        lines.add("Log entries: ${log.size} (max ${MedicationCore.MAX_LOG})")
        lines.add("Actions: add, list, today, taken, skip, remove, log, adherence, status, clear")
        return ok(lines.joinToString("\n")) {
            put("medicines", meds.size)
            put("doses_per_day", perDay)
            put("taken_today", takenToday)
            put("skipped_today", skippedToday)
            put("pending_today", pendingToday)
            put("log_entries", log.size)
        }
    }

    private fun clear(ctx: Context, args: JSONObject): JSONObject {
        if (!args.optBoolean("confirm", false)) {
            return fail("Saari medicines aur unke reminder routines hatane ke liye confirm=true bhejo.")
        }
        val meds = loadMeds(ctx)
        var removedRoutines = 0
        for (m in meds) {
            val rIds = m.optJSONObject("routineIds") ?: JSONObject()
            val keys = rIds.keys()
            while (keys.hasNext()) {
                val rid = rIds.optString(keys.next())
                if (rid.isBlank()) continue
                try {
                    if (Routine.command(ctx, JSONObject().put("action", "remove").put("id", rid)).optBoolean("ok")) removedRoutines++
                } catch (_: Throwable) {
                }
            }
        }
        val logCount = loadLog(ctx).size
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(MEDS).remove(LOG).apply()
        return ok("Medication data clear: ${meds.size} medicine(s), $removedRoutines routine(s), $logCount log entry(ies) delete.") {
            put("medicines", meds.size)
            put("routines_removed", removedRoutines)
            put("log_entries", logCount)
        }
    }
}
