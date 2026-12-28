package com.nova.live

import android.content.Context
import org.json.JSONObject
import java.util.Locale

object SmartReply {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private fun needAccess(): JSONObject =
        JSONObject()
            .put("ok", false)
            .put("needs_notification_access", true)
            .put("error", "Notification access is off. Nova Settings > Notification access me Nova ko ON karo, phir try karo.")

    private fun heuristic(e: NovaNotificationListenerService.Entry): List<String> {
        val h = (e.title + " " + e.text).lowercase(Locale.US)
        return when {
            Regex("\\b(happy birthday|janamdin|bday)\\b").containsMatchIn(h) -> listOf(
                "Thank you so much!",
                "Thanks yaar, bahut acha laga!",
                "Bahut bahut dhanyawad!"
            )
            Regex("\\b(congrat|congrats|badhai|selected|promotion|passed)\\b").containsMatchIn(h) -> listOf(
                "Thank you!",
                "Thanks, bahut khushi hui!",
                "Thank you so much, aapka support raha!"
            )
            Regex("\\b(thanks|thank you|shukriya)\\b").containsMatchIn(h) -> listOf(
                "Welcome!",
                "Anytime, bhai!",
                "Koi baat nahi!"
            )
            Regex("\\b(pay|paise|money|send|bhej|transfer|upi|amount)\\b").containsMatchIn(h) -> listOf(
                "Haan, main dekh kar batata hoon.",
                "Theek hai, thodi der me confirm karta hoon.",
                "Main check karke update deta hoon."
            )
            Regex("\\b(kab|when|kitne baje|time kya|schedule)\\b").containsMatchIn(h) -> listOf(
                "Haan, main check karke batata hoon.",
                "Shayad aaj shaam ko possible hai, confirm karta hoon.",
                "Mujhe ek baar dekhne do, phir exact time batata hoon."
            )
            Regex("\\b(aa rahe|coming|meet|milte|milna|free ho|ready ho)\\b").containsMatchIn(h) -> listOf(
                "Haan, main aa raha hoon.",
                "Haan bilkul, bas thodi der me pahunchta hoon.",
                "Theek hai, main nikalne wala hoon."
            )
            Regex("\\b(ok|okay|done|theek|thik)\\b").containsMatchIn(h) -> listOf(
                "Theek hai!",
                "Done, noted.",
                "Ok, main dekh leta hoon."
            )
            e.text.contains("?") -> listOf(
                "Haan bolo, kya hua?",
                "Haan, mujhe thoda detail me batao.",
                "Abhi thoda busy hoon, thodi der me baat karta hoon."
            )
            else -> listOf(
                "Haan bolo, kya hua?",
                "Theek hai, main dekh leta hoon.",
                "Ok noted, thodi der me reply karta hoon."
            )
        }
    }

    private fun parseLlm(raw: String): List<String> {
        val out = mutableListOf<String>()
        for (line in raw.lines()) {
            val cleaned = line.trim()
                .replace(Regex("^[0-9]+[.)]\\s*"), "")
                .trim()
                .trim('"', '\'', '-', ' ')
            if (cleaned.length in 2..300 && !cleaned.startsWith("Here", ignoreCase = true)) {
                out.add(cleaned)
            }
        }
        return out.distinct().take(3)
    }

    private fun drafts(ctx: Context, e: NovaNotificationListenerService.Entry, instructions: String): List<String> {
        if (LlmRouter.hasAnyProvider(ctx)) {
            try {
                val prompt = StringBuilder()
                prompt.append("You are drafting short replies to a message notification on the user's phone. ")
                prompt.append("Write replies in Hinglish (Hindi in Roman script mixed with English), natural and human, matching the sender's tone. ")
                prompt.append("Return exactly 3 numbered reply options, one per line, no extra text.\n")
                prompt.append("App: ").append(e.app).append('\n')
                prompt.append("From: ").append(e.title).append('\n')
                prompt.append("Message: ").append(e.text).append('\n')
                if (instructions.isNotBlank()) prompt.append("User instructions: ").append(instructions).append('\n')
                prompt.append("Make option 1 short, option 2 polite, option 3 slightly detailed/confirming.")
                val raw = LlmRouter.generateText(ctx, prompt.toString(), 350)
                val parsed = parseLlm(raw)
                if (parsed.isNotEmpty()) return parsed
            } catch (_: Throwable) {
            }
        }
        return heuristic(e)
    }

    private fun describe(e: NovaNotificationListenerService.Entry): String {
        val body = if (e.title.isNotBlank() && e.text.isNotBlank()) {
            "${e.title}: ${e.text.replace('\n', ' ').take(140)}"
        } else e.title.ifBlank { e.text.replace('\n', ' ').take(140) }
        return "${e.app} — $body"
    }

    fun command(ctx: Context, args: JSONObject): JSONObject {
        try {
            val action = args.optString("action").trim().lowercase(Locale.US).ifEmpty { "draft" }
            if (!NovaNotificationListenerService.isEnabled(ctx)) return needAccess()
            val app = args.optString("app").trim()
            val sender = args.optString("sender").trim()
            val replyable = NovaNotificationListenerService.snapshot()
                .filter { it.hasReply }
                .sortedByDescending { it.time }
            return when (action) {
                "list" -> {
                    if (replyable.isEmpty()) return ok("Koi replyable notification nahi hai abhi.")
                    val lines = replyable.take(8).mapIndexed { i, e -> "${i + 1}. ${describe(e)}" }
                    ok("Replyable notifications (${replyable.size}):\n" + lines.joinToString("\n"))
                }
                "draft", "suggest", "reply" -> {
                    if (replyable.isEmpty()) {
                        return fail("Koi replyable message notification nahi mila. WhatsApp/SMS jaisi notification aane par try karo.")
                    }
                    val matches = replyable.filter { e ->
                        val appOk = app.isEmpty() || e.app.contains(app, ignoreCase = true) || e.pkg.contains(app, ignoreCase = true)
                        val senderOk = sender.isEmpty() ||
                            e.title.contains(sender, ignoreCase = true) ||
                            e.text.contains(sender, ignoreCase = true)
                        appOk && senderOk
                    }
                    if (matches.isEmpty()) {
                        return fail("Matching replyable notification nahi mila (app=\"$app\" sender=\"$sender\"). Pehle list karo.")
                    }
                    val target = matches.first()
                    val options = drafts(ctx, target, args.optString("instructions").trim())
                    val sb = StringBuilder("Smart replies for ${target.title.ifBlank { target.app }}:\n")
                    for ((i, opt) in options.withIndex()) sb.append("${i + 1}. ").append(opt).append('\n')
                    sb.append("\nBhejne ke liye bolo: 'smart reply send karo <naam> ko <reply>' ya smart_reply action=send with text.")
                    ok(sb.toString().trim())
                }
                "send" -> {
                    val text = args.optString("text").trim()
                    if (text.isEmpty()) return fail("text (reply message) chahiye.")
                    if (replyable.isEmpty()) return fail("Koi replyable notification nahi mila.")
                    if (app.isEmpty() && sender.isEmpty()) {
                        return fail("app ya sender batao kisko reply karna hai. Pehle 'smart_reply action=list' se dekho.")
                    }
                    val matches = replyable.filter { e ->
                        val appOk = app.isEmpty() || e.app.contains(app, ignoreCase = true) || e.pkg.contains(app, ignoreCase = true)
                        val senderOk = sender.isEmpty() ||
                            e.title.contains(sender, ignoreCase = true) ||
                            e.text.contains(sender, ignoreCase = true)
                        appOk && senderOk
                    }
                    if (matches.isEmpty()) {
                        return fail("Matching replyable notification nahi mila (app=\"$app\" sender=\"$sender\").")
                    }
                    if (matches.size > 1 && sender.isEmpty()) {
                        val names = matches.take(4).joinToString("; ") { describe(it) }
                        return fail("Multiple replyable notifications mile: $names. Sender ka naam do.")
                    }
                    val target = matches.first()
                    if (NovaNotificationListenerService.sendReply(ctx, target.key, text)) {
                        ok("Replied to ${target.title.ifBlank { target.app }} (${target.app}): $text")
                    } else {
                        fail("Reply bhejne me problem aayi. Notification reply action available nahi hai.")
                    }
                }
                else -> fail("Unknown smart_reply action: $action. Use draft, send or list.")
            }
        } catch (t: Throwable) {
            return fail("Smart reply failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }
}
