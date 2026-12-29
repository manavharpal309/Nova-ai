package com.nova.live

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object RelationshipTool {

    private const val PREFS = "nova_relationship"
    private const val KEY = "people_v1"
    private val FMT_TS = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
        .withZone(ZoneId.systemDefault())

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

    private fun personFromJson(o: JSONObject): RelationshipCore.Person {
        val interactions = mutableListOf<RelationshipCore.Interaction>()
        o.optJSONArray("interactions")?.let { arr ->
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                val id = it.optString("id")
                if (id.isEmpty()) continue
                interactions.add(
                    RelationshipCore.Interaction(
                        id = id,
                        at = it.optLong("at", 0L),
                        kind = it.optString("kind").ifEmpty { "note" },
                        note = it.optString("note")
                    )
                )
            }
        }
        val promises = mutableListOf<RelationshipCore.Promise>()
        o.optJSONArray("promises")?.let { arr ->
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                val id = it.optString("id")
                val text = it.optString("text")
                if (id.isEmpty() || text.isEmpty()) continue
                promises.add(
                    RelationshipCore.Promise(
                        id = id,
                        text = text,
                        dueDate = it.optString("due_date"),
                        done = it.optBoolean("done", false),
                        createdAt = it.optLong("created_at", 0L),
                        doneAt = it.optLong("done_at", 0L)
                    )
                )
            }
        }
        val gifts = mutableListOf<RelationshipCore.Gift>()
        o.optJSONArray("gifts")?.let { arr ->
            for (i in 0 until arr.length()) {
                val it = arr.optJSONObject(i) ?: continue
                val id = it.optString("id")
                val idea = it.optString("idea")
                if (id.isEmpty() || idea.isEmpty()) continue
                gifts.add(
                    RelationshipCore.Gift(
                        id = id,
                        idea = idea,
                        occasion = it.optString("occasion"),
                        status = it.optString("status").ifEmpty { "idea" },
                        notes = it.optString("notes"),
                        createdAt = it.optLong("created_at", 0L)
                    )
                )
            }
        }
        val tags = mutableListOf<String>()
        o.optJSONArray("tags")?.let { arr ->
            for (i in 0 until arr.length()) tags.add(arr.optString(i))
        }
        return RelationshipCore.Person(
            id = o.optString("id"),
            name = o.optString("name"),
            relation = o.optString("relation"),
            phone = o.optString("phone"),
            birthday = o.optString("birthday"),
            notes = o.optString("notes"),
            tags = tags,
            followUpDate = o.optString("follow_up_date"),
            lastContactAt = o.optLong("last_contact_at", 0L),
            createdAt = o.optLong("created_at", 0L),
            updatedAt = o.optLong("updated_at", 0L),
            interactions = interactions,
            promises = promises,
            gifts = gifts
        )
    }

    private fun personToJson(p: RelationshipCore.Person): JSONObject {
        val inter = JSONArray()
        for (i in p.interactions) {
            inter.put(JSONObject().put("id", i.id).put("at", i.at).put("kind", i.kind).put("note", i.note))
        }
        val promises = JSONArray()
        for (q in p.promises) {
            promises.put(
                JSONObject().put("id", q.id).put("text", q.text).put("due_date", q.dueDate)
                    .put("done", q.done).put("created_at", q.createdAt).put("done_at", q.doneAt)
            )
        }
        val gifts = JSONArray()
        for (g in p.gifts) {
            gifts.put(
                JSONObject().put("id", g.id).put("idea", g.idea).put("occasion", g.occasion)
                    .put("status", g.status).put("notes", g.notes).put("created_at", g.createdAt)
            )
        }
        val tags = JSONArray()
        p.tags.forEach { tags.put(it) }
        return JSONObject()
            .put("id", p.id)
            .put("name", p.name)
            .put("relation", p.relation)
            .put("phone", p.phone)
            .put("birthday", p.birthday)
            .put("notes", p.notes)
            .put("tags", tags)
            .put("follow_up_date", p.followUpDate)
            .put("last_contact_at", p.lastContactAt)
            .put("created_at", p.createdAt)
            .put("updated_at", p.updatedAt)
            .put("interactions", inter)
            .put("promises", promises)
            .put("gifts", gifts)
    }

    private fun summaryJson(p: RelationshipCore.Person): JSONObject {
        val openPromises = p.promises.count { !it.done }
        return JSONObject()
            .put("id", p.id)
            .put("name", p.name)
            .put("relation", p.relation)
            .put("phone", p.phone)
            .put("birthday", p.birthday)
            .put("follow_up_date", p.followUpDate)
            .put("last_contact_at", p.lastContactAt)
            .put("interactions", p.interactions.size)
            .put("open_promises", openPromises)
            .put("gifts", p.gifts.size)
    }

    private fun load(ctx: Context): List<RelationshipCore.Person> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            val out = mutableListOf<RelationshipCore.Person>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val p = personFromJson(o)
                if (p.id.isNotEmpty() && p.name.isNotEmpty()) out.add(p)
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun save(ctx: Context, people: List<RelationshipCore.Person>) {
        val arr = JSONArray()
        for (p in people) arr.put(personToJson(p))
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply()
    }

    fun all(ctx: Context): List<RelationshipCore.Person> = load(ctx)

    private fun resolve(people: List<RelationshipCore.Person>, args: JSONObject): Pair<RelationshipCore.Person?, JSONObject?> {
        val key = provided(args, "person", "name", "id", "contact")
        if (key.isEmpty()) {
            if (people.isEmpty()) return null to fail("Abhi CRM me koi person nahi hai. 'relationship action=add name=Rahul relation=Dost' se add karo.")
            if (people.size > 1) return null to fail("Kis person ke liye? person=<naam ya id> do. 'relationship action=list' se sab dekh sakte ho.")
            return people[0] to null
        }
        val p = RelationshipCore.findPerson(people, key)
            ?: return null to fail("Person '$key' nahi mila. 'relationship action=list' se naam aur ids dekho.")
        return p to null
    }

    private fun scheduleReminder(ctx: Context, p: RelationshipCore.Person): Triple<Long, Long, Boolean>? {
        val at = RelationshipCore.localDayStart(p.followUpDate, 9) ?: return null
        val triggerAt = maxOf(at, System.currentTimeMillis() + 60_000L)
        val open = p.promises.count { !it.done }
        val msg = "Follow-up: ${p.name}" + (if (p.relation.isNotBlank()) " (${p.relation})" else "") +
            " — " + (if (p.notes.isNotBlank()) p.notes.take(140) else "baat karni hai") +
            (if (open > 0) " · $open open promise(s)" else "")
        val item = try {
            ReminderStore.add(ctx, msg, triggerAt)
        } catch (_: Throwable) {
            return null
        }
        val scheduled = try {
            ReminderStore.schedule(ctx, item)
        } catch (_: Throwable) {
            false
        }
        return Triple(item.id, triggerAt, scheduled)
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "due" }
        return try {
            when (action) {
                "list", "all", "people" -> list(ctx, args)
                "add", "new", "create" -> add(ctx, args)
                "update", "edit", "set" -> update(ctx, args)
                "delete", "remove", "del" -> delete(ctx, args)
                "show", "get", "info", "person" -> show(ctx, args)
                "log", "interaction", "contacted" -> log(ctx, args)
                "follow_up", "followup", "remind_contact" -> followUp(ctx, args)
                "promise_add", "promise", "add_promise" -> promiseAdd(ctx, args)
                "promise_done", "promise_toggle", "toggle_promise" -> promiseToggle(ctx, args)
                "promise_remove", "remove_promise", "delete_promise" -> promiseRemove(ctx, args)
                "promises", "promise_list" -> promises(ctx, args)
                "gift_add", "add_gift", "gift" -> giftAdd(ctx, args)
                "gift_status", "update_gift" -> giftStatus(ctx, args)
                "gift_remove", "remove_gift", "delete_gift" -> giftRemove(ctx, args)
                "gifts", "gift_list" -> gifts(ctx, args)
                "due", "upcoming", "reminders" -> due(ctx, args)
                "birthdays", "birthday" -> birthdays(ctx, args)
                "remind" -> remind(ctx, args)
                "clear", "reset", "wipe" -> clear(ctx, args)
                "status", "stats" -> status(ctx)
                else -> fail("Unknown relationship action: $action. Use add, update, delete, list, show, log, follow_up, promise_add, promise_done, promise_remove, promises, gift_add, gift_status, gift_remove, gifts, due, birthdays, remind, clear or status.")
            }
        } catch (t: Throwable) {
            fail("Relationship CRM failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun list(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        if (all.isEmpty()) {
            return ok("Abhi CRM me koi person nahi hai. 'relationship action=add name=Rahul relation=Dost phone=98...' se add karo.") {
                put("count", 0)
                put("people", JSONArray())
            }
        }
        val query = args.optString("query").trim()
        val filtered = RelationshipCore.search(all, query)
        val limit = args.optInt("limit", 20).coerceIn(1, RelationshipCore.MAX_PEOPLE)
        val shown = filtered.take(limit)
        val lines = mutableListOf<String>()
        lines.add("People (${filtered.size}${if (query.isNotEmpty()) " matching '$query'" else ""}, ${shown.size} shown):")
        val arr = JSONArray()
        for ((i, p) in shown.withIndex()) {
            val bits = mutableListOf<String>()
            if (p.relation.isNotBlank()) bits.add(p.relation)
            if (p.phone.isNotBlank()) bits.add(p.phone)
            if (p.followUpDate.isNotBlank()) bits.add("follow-up ${RelationshipCore.formatDate(p.followUpDate)}")
            val open = p.promises.count { !it.done }
            if (open > 0) bits.add("$open open promise(s)")
            if (p.gifts.isNotEmpty()) bits.add("${p.gifts.size} gift idea(s)")
            if (p.lastContactAt > 0) bits.add("last contact ${FMT_TS.format(java.time.Instant.ofEpochMilli(p.lastContactAt))}")
            bits.add("id ${p.id}")
            lines.add("${i + 1}. ${p.name} — ${bits.joinToString(" · ")}")
            arr.put(summaryJson(p))
        }
        if (filtered.size > shown.size) lines.add("... aur ${filtered.size - shown.size} log hain (limit badhao).")
        return ok(lines.joinToString("\n")) {
            put("count", filtered.size)
            put("shown", shown.size)
            put("people", arr)
        }
    }

    private fun add(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val draft = RelationshipCore.Draft(
            name = provided(args, "name", "person", "title"),
            relation = provided(args, "relation", "relationship", "how"),
            phone = args.optString("phone").trim().ifEmpty { args.optString("number").trim() },
            birthday = args.optString("birthday").trim().ifEmpty { args.optString("bday").trim() },
            notes = args.optString("notes").trim().ifEmpty { args.optString("note").trim() },
            tags = RelationshipCore.normalizeTags(args.optString("tags")),
            followUp = provided(args, "follow_up", "followup", "follow_up_date", "next_contact")
        )
        val now = System.currentTimeMillis()
        val res = RelationshipCore.addPerson(all, draft, now)
        if (!res.ok || res.person == null) return fail(res.error)
        save(ctx, res.people)
        val p = res.person
        val lines = mutableListOf<String>()
        lines.add("Relationship me add ho gaya: ${p.name}${if (p.relation.isNotBlank()) " (${p.relation})" else ""} · id ${p.id}.")
        if (p.birthday.isNotBlank()) lines.add("Birthday: ${RelationshipCore.formatBirthday(p.birthday)}")
        var reminderInfo: Triple<Long, Long, Boolean>? = null
        if (p.followUpDate.isNotBlank()) {
            reminderInfo = scheduleReminder(ctx, p)
            lines.add("Follow-up: ${RelationshipCore.formatDate(p.followUpDate)}" + if (reminderInfo != null) " (reminder set)" else "")
        }
        lines.add("Ab 'relationship action=log person=${p.id} note=...' se baat/log add kar sakte ho, ya promise/gift ideas bhi.")
        return ok(lines.joinToString("\n")) {
            put("id", p.id)
            put("count", res.people.size)
            put("person", summaryJson(p))
            if (reminderInfo != null) {
                put("reminder_id", reminderInfo.first)
                put("reminder_scheduled", reminderInfo.third)
            }
        }
    }

    private fun update(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (person, errObj) = resolve(all, args)
        if (person == null) return errObj ?: fail("Person nahi mila.")
        val hasName = args.has("name")
        val hasRelation = args.has("relation")
        val hasPhone = args.has("phone")
        val hasBirthday = args.has("birthday") || args.has("bday")
        val hasNotes = args.has("notes") || args.has("note")
        val hasTags = args.has("tags")
        val hasFollow = args.has("follow_up") || args.has("followup") || args.has("follow_up_date")
        if (!hasName && !hasRelation && !hasPhone && !hasBirthday && !hasNotes && !hasTags && !hasFollow) {
            return fail("Kya update karna hai batao: name, relation, phone, birthday, notes, tags ya follow_up.")
        }
        val changes = RelationshipCore.Changes(
            name = if (hasName) args.optString("name") else null,
            relation = if (hasRelation) args.optString("relation") else null,
            phone = if (hasPhone) args.optString("phone") else null,
            birthday = if (hasBirthday) args.optString("birthday").ifEmpty { args.optString("bday") } else null,
            notes = if (hasNotes) args.optString("notes").ifEmpty { args.optString("note") } else null,
            tags = if (hasTags) RelationshipCore.normalizeTags(args.optString("tags")) else null,
            followUp = if (hasFollow) provided(args, "follow_up", "followup", "follow_up_date") else null
        )
        val now = System.currentTimeMillis()
        val res = RelationshipCore.updatePerson(all, person.id, changes, now)
        if (!res.ok || res.person == null) return fail(res.error)
        save(ctx, res.people)
        val p = res.person
        return ok("Update ho gaya: ${p.name} (${p.id})${if (p.followUpDate.isNotBlank()) " · follow-up ${RelationshipCore.formatDate(p.followUpDate)}" else ""}.") {
            put("person", summaryJson(p))
        }
    }

    private fun delete(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (person, errObj) = resolve(all, args)
        if (person == null) return errObj ?: fail("Person nahi mila.")
        val res = RelationshipCore.removePerson(all, person.id)
        if (!res.ok || res.person == null) return fail(res.error)
        save(ctx, res.people)
        return ok("CRM se delete ho gaya: ${person.name} (${person.id}) — ${person.interactions.size} interactions, ${person.promises.size} promises, ${person.gifts.size} gifts bhi hat gaye.") {
            put("deleted_id", person.id)
            put("count", res.people.size)
        }
    }

    private fun show(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (p, errObj) = resolve(all, args)
        if (p == null) return errObj ?: fail("Person nahi mila.")
        val lines = mutableListOf<String>()
        lines.add("${p.name}${if (p.relation.isNotBlank()) " (${p.relation})" else ""} · id ${p.id}")
        if (p.phone.isNotBlank()) lines.add("Phone: ${p.phone}")
        if (p.birthday.isNotBlank()) lines.add("Birthday: ${RelationshipCore.formatBirthday(p.birthday)}")
        if (p.tags.isNotEmpty()) lines.add("Tags: ${p.tags.joinToString(", ")}")
        if (p.notes.isNotBlank()) lines.add("Notes: ${p.notes}")
        lines.add("Follow-up: " + (if (p.followUpDate.isNotBlank()) RelationshipCore.formatDate(p.followUpDate) else "set nahi"))
        lines.add("Last contact: " + (if (p.lastContactAt > 0) FMT_TS.format(java.time.Instant.ofEpochMilli(p.lastContactAt)) else "record nahi"))
        lines.add("Interactions (${p.interactions.size}):")
        if (p.interactions.isEmpty()) lines.add("- Abhi koi interaction log nahi hai. 'relationship action=log person=${p.id} note=...'")
        for (i in p.interactions.take(8)) {
            lines.add("- ${FMT_TS.format(java.time.Instant.ofEpochMilli(i.at))} · ${i.kind} · ${i.note}")
        }
        if (p.interactions.size > 8) lines.add("... aur ${p.interactions.size - 8} purani interactions.")
        val openPromises = p.promises.filter { !it.done }
        lines.add("Promises (${openPromises.size} open / ${p.promises.size} total):")
        if (p.promises.isEmpty()) lines.add("- Koi promise nahi. 'relationship action=promise_add person=${p.id} text=...'")
        for (q in p.promises) {
            lines.add("- [${if (q.done) "x" else " "}] ${q.text}" +
                (if (q.dueDate.isNotBlank()) " · due ${RelationshipCore.formatDate(q.dueDate)}" else "") +
                " · id ${q.id}")
        }
        lines.add("Gift ideas (${p.gifts.size}):")
        if (p.gifts.isEmpty()) lines.add("- Koi gift idea nahi. 'relationship action=gift_add person=${p.id} idea=...'")
        for (g in p.gifts) {
            lines.add("- ${g.idea} · ${g.status}" + (if (g.occasion.isNotBlank()) " · ${g.occasion}" else "") +
                (if (g.notes.isNotBlank()) " · ${g.notes}" else "") + " · id ${g.id}")
        }
        return ok(lines.joinToString("\n")) {
            put("person", personToJson(p))
        }
    }

    private fun log(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (p, errObj) = resolve(all, args)
        if (p == null) return errObj ?: fail("Person nahi mila.")
        val note = provided(args, "note", "text", "details", "summary")
        val kind = provided(args, "kind", "type", "via")
        val dateRaw = provided(args, "date", "when")
        val at = if (dateRaw.isEmpty()) System.currentTimeMillis() else {
            val iso = RelationshipCore.normalizeDate(dateRaw)
                ?: return fail("Date samajh nahi aayi: '$dateRaw'.")
            RelationshipCore.localDayStart(iso, 12) ?: System.currentTimeMillis()
        }
        val now = System.currentTimeMillis()
        val res = RelationshipCore.logInteraction(all, p.id, kind, note, now, at)
        if (!res.ok || res.person == null) return fail(res.error)
        save(ctx, res.people)
        val updated = res.person
        val added = updated.interactions.firstOrNull { it.at == at && it.note == RelationshipCore.clean(note, 600) }
        return ok("Interaction log ho gaya: ${updated.name} · ${kind.ifEmpty { "note" }} — ${note.take(100)}\nTotal interactions: ${updated.interactions.size}.") {
            put("person_id", updated.id)
            put("last_contact_at", updated.lastContactAt)
            if (added != null) put("interaction_id", added.id)
        }
    }

    private fun followUp(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (p, errObj) = resolve(all, args)
        if (p == null) return errObj ?: fail("Person nahi mila.")
        val raw = provided(args, "date", "follow_up", "followup", "follow_up_date", "due", "when")
        val now = System.currentTimeMillis()
        val res = RelationshipCore.setFollowUp(all, p.id, raw, now)
        if (!res.ok || res.person == null) return fail(res.error)
        save(ctx, res.people)
        val updated = res.person
        if (updated.followUpDate.isBlank()) {
            return ok("${updated.name} ka follow-up date hata diya.") {
                put("person_id", updated.id)
                put("follow_up_date", "")
            }
        }
        val reminder = scheduleReminder(ctx, updated)
        val sb = StringBuilder()
        sb.append("Follow-up set: ${updated.name} — ${RelationshipCore.formatDate(updated.followUpDate)}.")
        if (reminder != null) {
            val label = FMT_TS.format(java.time.Instant.ofEpochMilli(reminder.second))
            sb.append("\nReminder set (id ${reminder.first}): $label" + if (reminder.third) "" else " (alarm schedule nahi hua, reminder saved hai)")
        }
        return ok(sb.toString()) {
            put("person_id", updated.id)
            put("follow_up_date", updated.followUpDate)
            if (reminder != null) {
                put("reminder_id", reminder.first)
                put("reminder_scheduled", reminder.third)
            }
        }
    }

    private fun promiseAdd(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (p, errObj) = resolve(all, args)
        if (p == null) return errObj ?: fail("Person nahi mila.")
        val text = provided(args, "text", "promise", "title", "note", "details")
        val due = provided(args, "due", "due_date", "when", "date")
        val now = System.currentTimeMillis()
        val res = RelationshipCore.addPromise(all, p.id, text, due, now)
        if (!res.ok || res.person == null) return fail(res.error)
        save(ctx, res.people)
        val updated = res.person
        val added = updated.promises.lastOrNull()
        val dueText = if (added != null && added.dueDate.isNotBlank()) " · due ${RelationshipCore.formatDate(added.dueDate)}" else ""
        return ok("Promise add ho gaya: ${updated.name} — ${text.take(120)}$dueText" + (if (added != null) " · id ${added.id}" else "") + ".") {
            put("person_id", updated.id)
            if (added != null) put("promise_id", added.id)
            put("open_promises", updated.promises.count { !it.done })
        }
    }

    private fun promiseToggle(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (p, errObj) = resolve(all, args)
        if (p == null) return errObj ?: fail("Person nahi mila.")
        val pid = provided(args, "promise_id", "promise", "id", "item_id")
        if (pid.isEmpty()) return fail("Kis promise ko toggle karna hai? promise_id do (relationship action=show person=${p.id} se ids dekho).")
        val now = System.currentTimeMillis()
        val res = RelationshipCore.togglePromise(all, p.id, pid, now)
        if (!res.ok || res.person == null) return fail(res.error)
        save(ctx, res.people)
        val item = res.person.promises.first { it.id.equals(pid, ignoreCase = true) }
        return ok("Promise ${if (item.done) "done mark ho gaya" else "wapas open ho gaya"}: ${item.text} (id ${item.id}).") {
            put("person_id", res.person.id)
            put("promise_id", item.id)
            put("done", item.done)
        }
    }

    private fun promiseRemove(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (p, errObj) = resolve(all, args)
        if (p == null) return errObj ?: fail("Person nahi mila.")
        val pid = provided(args, "promise_id", "promise", "id", "item_id")
        if (pid.isEmpty()) return fail("Kis promise ko delete karna hai? promise_id do.")
        val existing = p.promises.firstOrNull { it.id.equals(pid, ignoreCase = true) }
            ?: return fail("Promise '$pid' nahi mila.")
        val now = System.currentTimeMillis()
        val res = RelationshipCore.removePromise(all, p.id, pid, now)
        if (!res.ok || res.person == null) return fail(res.error)
        save(ctx, res.people)
        return ok("Promise delete ho gaya: ${existing.text} (id ${existing.id}).") {
            put("deleted_id", existing.id)
            put("person_id", res.person.id)
        }
    }

    private fun promises(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val filter = args.optString("filter").trim().lowercase(Locale.ROOT).ifEmpty { "open" }
        val key = provided(args, "person", "name", "id", "contact")
        val target = if (key.isEmpty()) all else listOfNotNull(RelationshipCore.findPerson(all, key))
        if (key.isNotEmpty() && target.isEmpty()) return fail("Person '$key' nahi mila.")
        val rows = mutableListOf<Triple<RelationshipCore.Person, RelationshipCore.Promise, Boolean>>()
        for (p in RelationshipCore.sorted(target)) {
            for (q in p.promises) {
                val include = when (filter) {
                    "all", "sab" -> true
                    "done", "completed" -> q.done
                    else -> !q.done
                }
                if (include) rows.add(Triple(p, q, q.done))
            }
        }
        if (rows.isEmpty()) {
            return ok(if (filter == "done") "Koi completed promise nahi hai." else "Koi open promise nahi hai. 'relationship action=promise_add person=... text=...' se add karo.") {
                put("count", 0)
                put("promises", JSONArray())
            }
        }
        val sorted = rows.sortedWith(compareBy({ it.second.done }, { it.second.dueDate.ifEmpty { "9999" } }, { it.first.name.lowercase(Locale.ROOT) }))
        val lines = mutableListOf<String>()
        lines.add("Promises ($filter, ${sorted.size}):")
        val arr = JSONArray()
        for ((p, q, _) in sorted) {
            lines.add("- [${if (q.done) "x" else " "}] ${p.name}: ${q.text}" +
                (if (q.dueDate.isNotBlank()) " · due ${RelationshipCore.formatDate(q.dueDate)}" else "") +
                " · id ${q.id} · person ${p.id}")
            arr.put(
                JSONObject().put("id", q.id).put("person_id", p.id).put("person", p.name)
                    .put("text", q.text).put("due_date", q.dueDate).put("done", q.done)
            )
        }
        return ok(lines.joinToString("\n")) {
            put("count", sorted.size)
            put("promises", arr)
        }
    }

    private fun giftAdd(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (p, errObj) = resolve(all, args)
        if (p == null) return errObj ?: fail("Person nahi mila.")
        val idea = provided(args, "idea", "gift", "title", "text", "name")
        val occasion = provided(args, "occasion", "event", "for")
        val notes = args.optString("notes").trim().ifEmpty { args.optString("note").trim() }
        val now = System.currentTimeMillis()
        val res = RelationshipCore.addGift(all, p.id, idea, occasion, notes, now)
        if (!res.ok || res.person == null) return fail(res.error)
        save(ctx, res.people)
        val added = res.person.gifts.lastOrNull()
        return ok("Gift idea add ho gaya: ${p.name} — ${idea.take(120)}" + (if (occasion.isNotBlank()) " ($occasion)" else "") + (if (added != null) " · id ${added.id}" else "") + ".") {
            put("person_id", res.person.id)
            if (added != null) put("gift_id", added.id)
        }
    }

    private fun giftStatus(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (p, errObj) = resolve(all, args)
        if (p == null) return errObj ?: fail("Person nahi mila.")
        val gid = provided(args, "gift_id", "gift", "id", "item_id")
        if (gid.isEmpty()) return fail("Kis gift ka status badalna hai? gift_id do.")
        val status = provided(args, "status", "state")
        if (status.isEmpty()) return fail("Status do: idea, bought ya given.")
        val now = System.currentTimeMillis()
        val res = RelationshipCore.setGiftStatus(all, p.id, gid, status, now)
        if (!res.ok || res.person == null) return fail(res.error)
        save(ctx, res.people)
        val item = res.person.gifts.first { it.id.equals(gid, ignoreCase = true) }
        val label = when (item.status) {
            "bought" -> "kharid liya"
            "given" -> "de diya"
            else -> "idea/wishlist"
        }
        return ok("Gift update: ${p.name} — ${item.idea} → $label (${item.status}, id ${item.id}).") {
            put("person_id", res.person.id)
            put("gift_id", item.id)
            put("status", item.status)
        }
    }

    private fun giftRemove(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (p, errObj) = resolve(all, args)
        if (p == null) return errObj ?: fail("Person nahi mila.")
        val gid = provided(args, "gift_id", "gift", "id", "item_id")
        if (gid.isEmpty()) return fail("Kis gift idea ko delete karna hai? gift_id do.")
        val existing = p.gifts.firstOrNull { it.id.equals(gid, ignoreCase = true) }
            ?: return fail("Gift '$gid' nahi mila.")
        val now = System.currentTimeMillis()
        val res = RelationshipCore.removeGift(all, p.id, gid, now)
        if (!res.ok || res.person == null) return fail(res.error)
        save(ctx, res.people)
        return ok("Gift idea delete ho gaya: ${existing.idea} (id ${existing.id}).") {
            put("deleted_id", existing.id)
            put("person_id", res.person.id)
        }
    }

    private fun gifts(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val key = provided(args, "person", "name", "id", "contact")
        val target = if (key.isEmpty()) all else listOfNotNull(RelationshipCore.findPerson(all, key))
        if (key.isNotEmpty() && target.isEmpty()) return fail("Person '$key' nahi mila.")
        val rows = mutableListOf<Pair<RelationshipCore.Person, RelationshipCore.Gift>>()
        for (p in RelationshipCore.sorted(target)) for (g in p.gifts) rows.add(p to g)
        if (rows.isEmpty()) {
            return ok("Koi gift idea nahi hai. 'relationship action=gift_add person=... idea=...' se add karo.") {
                put("count", 0)
                put("gifts", JSONArray())
            }
        }
        val lines = mutableListOf<String>()
        lines.add("Gift ideas (${rows.size}):")
        val arr = JSONArray()
        for ((p, g) in rows) {
            lines.add("- ${p.name}: ${g.idea} · ${g.status}" + (if (g.occasion.isNotBlank()) " · ${g.occasion}" else "") +
                (if (g.notes.isNotBlank()) " · ${g.notes}" else "") + " · id ${g.id} · person ${p.id}")
            arr.put(
                JSONObject().put("id", g.id).put("person_id", p.id).put("person", p.name)
                    .put("idea", g.idea).put("occasion", g.occasion).put("status", g.status)
            )
        }
        return ok(lines.joinToString("\n")) {
            put("count", rows.size)
            put("gifts", arr)
        }
    }

    private fun due(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val days = args.optInt("days", 7).coerceIn(0, 365)
        val items = RelationshipCore.dueItems(all, days, LocalDate.now())
        if (items.isEmpty()) {
            return ok("Agle $days din me koi follow-up ya promise due nahi hai. Birthdays ke liye 'relationship action=birthdays' use karo.") {
                put("count", 0)
                put("items", JSONArray())
            }
        }
        val lines = mutableListOf<String>()
        lines.add("Due in next $days day(s) (${items.size}):")
        val arr = JSONArray()
        for (d in items) {
            val whenText = if (d.daysAway < 0) "${-d.daysAway} din late" else if (d.daysAway == 0L) "aaj" else "${d.daysAway} din baad"
            lines.add("- ${d.personName} · ${d.kind} · ${RelationshipCore.formatDate(d.dueDate)} ($whenText) — ${d.text}")
            arr.put(
                JSONObject().put("person_id", d.personId).put("person", d.personName).put("kind", d.kind)
                    .put("text", d.text).put("due_date", d.dueDate).put("days_away", d.daysAway)
            )
        }
        return ok(lines.joinToString("\n")) {
            put("count", items.size)
            put("items", arr)
        }
    }

    private fun birthdays(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val days = args.optInt("days", 30).coerceIn(0, 366)
        val items = RelationshipCore.upcomingBirthdays(all, days, LocalDate.now())
        if (items.isEmpty()) {
            return ok("Agle $days din me kisi ka birthday nahi hai.") {
                put("count", 0)
                put("items", JSONArray())
            }
        }
        val lines = mutableListOf<String>()
        lines.add("Upcoming birthdays in $days day(s) (${items.size}):")
        val arr = JSONArray()
        for (d in items) {
            val whenText = if (d.daysAway == 0L) "Aaj" else "${d.daysAway} din baad"
            lines.add("- ${d.personName} — ${RelationshipCore.formatDate(d.dueDate)} ($whenText) · ${d.text} · id ${d.personId}")
            arr.put(
                JSONObject().put("person_id", d.personId).put("person", d.personName)
                    .put("date", d.dueDate).put("days_away", d.daysAway)
            )
        }
        return ok(lines.joinToString("\n")) {
            put("count", items.size)
            put("items", arr)
        }
    }

    private fun remind(ctx: Context, args: JSONObject): JSONObject {
        val all = load(ctx)
        val (p, errObj) = resolve(all, args)
        if (p == null) return errObj ?: fail("Person nahi mila.")
        if (p.followUpDate.isBlank()) {
            return fail("${p.name} ka follow-up date set nahi hai. Pehle 'relationship action=follow_up person=${p.id} date=tomorrow' se set karo.")
        }
        val reminder = scheduleReminder(ctx, p)
            ?: return fail("Reminder schedule nahi ho paya; follow-up date valid hai kya check karo.")
        val label = FMT_TS.format(java.time.Instant.ofEpochMilli(reminder.second))
        val past = reminder.second <= System.currentTimeMillis() + 61_000L
        return ok(
            "Follow-up reminder set (id ${reminder.first}): ${p.name} — $label." +
                if (past) "\nNote: follow-up time past/close tha, isliye reminder turant (1 min me) bajega." else
                    if (!reminder.third) "\nNote: alarm schedule nahi hua, reminder Nova Reminders me saved hai." else ""
        ) {
            put("person_id", p.id)
            put("reminder_id", reminder.first)
            put("trigger_at", reminder.second)
            put("scheduled", reminder.third)
        }
    }

    private fun clear(ctx: Context, args: JSONObject): JSONObject {
        if (!args.optBoolean("confirm", false)) {
            return fail("Saara Relationship CRM data delete karne ke liye confirm=true bhejo. Ye wapas nahi aayega.")
        }
        val count = load(ctx).size
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY).apply()
        return ok("Relationship CRM clear ho gaya ($count people delete).") {
            put("deleted", count)
        }
    }

    private fun status(ctx: Context): JSONObject {
        val all = load(ctx)
        val openPromises = all.sumOf { p -> p.promises.count { !it.done } }
        val giftIdeas = all.sumOf { p -> p.gifts.size }
        val logs = all.sumOf { it.interactions.size }
        val dueCount = RelationshipCore.dueItems(all, 7, LocalDate.now()).size
        val lines = mutableListOf<String>()
        lines.add("Relationship CRM: ${all.size} people · $openPromises open promises · $giftIdeas gift ideas · $logs interactions")
        lines.add("Due in next 7 days: $dueCount")
        lines.add("Storage: on-device SharedPreferences (nova_relationship)")
        lines.add("Actions: add, update, delete, list, show, log, follow_up, promise_add, promise_done, promise_remove, promises, gift_add, gift_status, gift_remove, gifts, due, birthdays, remind, clear, status")
        return ok(lines.joinToString("\n")) {
            put("people", all.size)
            put("open_promises", openPromises)
            put("gifts", giftIdeas)
            put("interactions", logs)
            put("due_7d", dueCount)
        }
    }
}
