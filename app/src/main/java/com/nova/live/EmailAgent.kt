package com.nova.live

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object EmailAgent {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun delegate(ctx: Context, args: JSONObject, action: String): JSONObject {
        val copy = try {
            JSONObject(args.toString())
        } catch (_: Throwable) {
            JSONObject()
        }
        copy.put("action", action)
        return EmailTool.run(ctx, copy)
    }

    private fun header(original: String, key: String): String =
        original.lines().firstOrNull { it.startsWith("$key:", ignoreCase = true) }
            ?.substringAfter(":", "")
            ?.trim()
            .orEmpty()

    private fun digest(ctx: Context, args: JSONObject): JSONObject {
        val listArgs = JSONObject()
            .put("action", "list")
            .put("unread_only", if (args.has("unread_only")) args.optBoolean("unread_only", true) else true)
            .put("count", args.optInt("count", 8).coerceIn(1, 10))
            .put("days", args.optInt("days", 3).coerceIn(1, 30))
        if (args.has("sender")) listArgs.put("sender", args.optString("sender").trim())
        if (args.has("keyword")) listArgs.put("keyword", args.optString("keyword").trim())
        val res = EmailTool.run(ctx, listArgs)
        if (!res.optBoolean("ok")) return res
        val body = res.optString("result").trim()
        if (body.isEmpty()) return ok(body)
        var ai = ""
        if (LlmRouter.hasAnyProvider(ctx) && body.length > 20) {
            try {
                val prompt = StringBuilder()
                prompt.append("Yeh user ke inbox ki email list hai (sender, subject, body snippet). ")
                prompt.append("Hinglish me ek chhota Email Agent digest banao:\n")
                prompt.append("1) Priority / action chahiye wali emails (sender — kaam kya hai)\n")
                prompt.append("2) Baaki emails ka one-line summary (sender — subject gist)\n")
                prompt.append("3) Suggested follow-ups (agar koi ho)\n")
                prompt.append("Concise rakho, zyada se zyada 12 lines. Source:\n")
                prompt.append(body.take(5000))
                ai = LlmRouter.generateText(ctx, prompt.toString(), 450).trim()
            } catch (_: Throwable) {
                ai = ""
            }
        }
        val sb = StringBuilder()
        if (ai.isNotEmpty()) {
            sb.append("Email Agent Digest (AI):\n").append(ai).append("\n\n--- Source ---\n")
            sb.append(body.take(2200))
        } else {
            sb.append("Email Agent Digest:\n").append(body)
        }
        sb.append("\n\nDraft reply: email_agent action=draft_reply uid=<uid> instructions=\"...\"")
        sb.append("\nFollow-up reminder: email_agent action=followup uid=<uid> time=09:00")
        return ok(sb.toString().trim())
    }

    private fun readMail(ctx: Context, uid: Long): JSONObject {
        if (uid <= 0L) return fail("uid chahiye. Pehle email_agent action=list se uid lo.")
        return EmailTool.run(ctx, JSONObject().put("action", "read").put("uid", uid).put("max_chars", 3500))
    }

    private fun draftReply(ctx: Context, args: JSONObject): JSONObject {
        val uid = args.optLong("uid", args.optLong("id", 0L))
        val read = readMail(ctx, uid)
        if (!read.optBoolean("ok")) return read
        val original = read.optString("result")
        val instructions = args.optString("instructions").trim()
        val tone = args.optString("tone").trim().ifEmpty { "polite and clear" }
        var draft = ""
        if (LlmRouter.hasAnyProvider(ctx)) {
            try {
                val prompt = StringBuilder()
                prompt.append("Neeche ek email hai. Iska reply draft banao. ")
                prompt.append("Tone: ").append(tone).append(". ")
                prompt.append("Instructions: ").append(instructions.ifEmpty { "short, polite, clear reply" }).append(". ")
                prompt.append("Sirf email ka body likho — subject line, markdown ya explanation nahi. ")
                prompt.append("User ki taraf se natural tone rakho.\n\nEmail:\n")
                prompt.append(original.take(4500))
                draft = LlmRouter.generateText(ctx, prompt.toString(), 550).trim()
            } catch (_: Throwable) {
                draft = ""
            }
        }
        if (draft.isEmpty()) {
            val hasQuestion = original.contains("?")
            val lower = (instructions + " " + original).lowercase(Locale.US)
            draft = when {
                Regex("\\b(confirm|yes|haan|approve|accept)\\b").containsMatchIn(lower) ->
                    "Hi,\n\nThanks for your email. I confirm and will proceed accordingly.\n\nRegards"
                Regex("\\b(decline|no|cancel|not possible)\\b").containsMatchIn(lower) ->
                    "Hi,\n\nThanks for your email. Unfortunately this is not possible for me right now. I will get back to you if anything changes.\n\nRegards"
                hasQuestion ->
                    "Hi,\n\nThanks for your email. I will check this and get back to you shortly.\n\nRegards"
                else ->
                    "Hi,\n\nThanks for your email. Noted. I will review and get back to you if needed.\n\nRegards"
            }
        }
        val sb = StringBuilder("Draft reply for uid $uid:\n\n")
        sb.append(draft.take(2500))
        sb.append("\n\nBhejne ke liye: email_agent action=reply uid=$uid body=<draft>")
        return ok(sb.toString().trim())
    }

    private fun dueAt(args: JSONObject): Long? {
        val now = System.currentTimeMillis()
        val minutes = args.optDouble("minutes", Double.NaN)
        if (!minutes.isNaN() && minutes > 0) return now + (minutes * 60_000L).toLong()
        val hours = args.optDouble("hours", Double.NaN)
        if (!hours.isNaN() && hours > 0) return now + (hours * 3_600_000L).toLong()
        val raw = args.optString("time").trim()
        if (raw.isNotEmpty()) {
            val parts = raw.split(":")
            val h = parts.getOrNull(0)?.toIntOrNull() ?: return null
            val m = parts.getOrNull(1)?.toIntOrNull() ?: return null
            if (h !in 0..23 || m !in 0..59) return null
            val cal = Calendar.getInstance()
            cal.timeInMillis = now
            cal.set(Calendar.HOUR_OF_DAY, h)
            cal.set(Calendar.MINUTE, m)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            if (cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_YEAR, 1)
            return cal.timeInMillis
        }
        return now + 24 * 3_600_000L
    }

    private fun followup(ctx: Context, args: JSONObject): JSONObject {
        val uid = args.optLong("uid", args.optLong("id", 0L))
        if (uid <= 0L) return fail("follow-up ke liye uid chahiye (email_agent action=list se lo).")
        val at = dueAt(args) ?: return fail("time HH:MM (24-hour) ya minutes/hours sahi do.")
        if (at <= System.currentTimeMillis()) return fail("Reminder time future me hona chahiye.")
        val read = readMail(ctx, uid)
        if (!read.optBoolean("ok")) return read
        val original = read.optString("result")
        val from = header(original, "From")
        val subject = header(original, "Subject")
        val note = args.optString("note").trim()
        val message = buildString {
            append("Email follow-up: ")
            if (subject.isNotBlank()) append(subject.take(120)) else append("uid $uid")
            if (from.isNotBlank()) append(" (").append(from.take(80)).append(")")
            if (note.isNotBlank()) append(" — ").append(note.take(120))
        }
        val item = ReminderStore.add(ctx, message, at)
        val scheduled = ReminderStore.schedule(ctx, item)
        val fmt = SimpleDateFormat("EEE dd MMM, h:mm a", Locale.US).format(Date(at))
        return if (scheduled) {
            ok("Email follow-up reminder set (#${item.id}) for $fmt.\n$message")
        } else {
            ok("Reminder saved (#${item.id}) for $fmt, par alarm schedule nahi hua (exact alarm permission check karo).")
        }
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        return try {
            val action = args.optString("action").trim().lowercase(Locale.US).ifEmpty { "digest" }
            when (action) {
                "digest", "summary", "inbox_summary" -> digest(ctx, args)
                "draft_reply", "draft", "reply_draft" -> draftReply(ctx, args)
                "followup", "follow_up", "remind" -> followup(ctx, args)
                "inbox" -> delegate(ctx, args, "list")
                "list", "read", "search", "send", "reply", "status" -> delegate(ctx, args, action)
                else -> fail("Unknown email_agent action: $action. Use digest, draft_reply, followup, list, read, search, send, reply or status.")
            }
        } catch (t: Throwable) {
            fail("Email agent failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
