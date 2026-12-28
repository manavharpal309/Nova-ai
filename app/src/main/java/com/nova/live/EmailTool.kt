package com.nova.live

import android.content.Context
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

object EmailTool {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    private const val IMAP_PORT = 993
    private const val SMTP_PORT = 465

    private class Imap(host: String, port: Int = IMAP_PORT) : Closeable {
        private val sock: SSLSocket
        private val input: BufferedInputStream
        private val output: java.io.OutputStream
        private var seq = 0

        init {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            sock = factory.createSocket(host, port) as SSLSocket
            sock.soTimeout = 25000
            sock.startHandshake()
            input = BufferedInputStream(sock.inputStream)
            output = sock.outputStream
            val greeting = readLine()
            if (!greeting.startsWith("* OK")) throw IllegalStateException("IMAP greeting failed: $greeting")
        }

        private fun readLine(): String {
            val buf = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) break
                if (b == '\n'.code) break
                if (b != '\r'.code) buf.write(b)
            }
            return String(buf.toByteArray(), Charsets.ISO_8859_1)
        }

        private fun readResponse(tag: String): Pair<String, String> {
            val sb = StringBuilder()
            var tagged = ""
            while (true) {
                val line = readLine()
                val lit = Regex("\\{(\\d+)\\}$").find(line)
                if (lit != null) {
                    sb.append(line).append('\n')
                    val n = lit.groupValues[1].toInt()
                    val data = ByteArray(n)
                    var read = 0
                    while (read < n) {
                        val r = input.read(data, read, n - read)
                        if (r < 0) break
                        read += r
                    }
                    sb.append(String(data, 0, read, Charsets.ISO_8859_1))
                    val rest = readLine()
                    sb.append(rest).append('\n')
                    if (rest.startsWith("$tag ")) { tagged = rest; break }
                    continue
                }
                sb.append(line).append('\n')
                if (line.startsWith("$tag ")) { tagged = line; break }
            }
            return sb.toString() to tagged
        }

        private fun cmd(command: String): Pair<String, String> {
            val tag = "N${++seq}"
            output.write("$tag $command\r\n".toByteArray(Charsets.ISO_8859_1))
            output.flush()
            return readResponse(tag)
        }

        private fun status(line: String): String = line.split(" ").getOrNull(1).orEmpty()

        fun login(user: String, pass: String) {
            val r = cmd("LOGIN ${quote(user)} ${quote(pass)}")
            if (status(r.second) != "OK") throw IllegalStateException("IMAP login failed (app password use karo): ${r.second}")
        }

        fun selectInbox() {
            val r = cmd("SELECT \"INBOX\"")
            if (status(r.second) != "OK") throw IllegalStateException("IMAP SELECT failed: ${r.second}")
        }

        fun searchUids(criteria: String): List<Long> {
            val r = cmd("UID SEARCH $criteria")
            val line = r.first.lineSequence().firstOrNull { it.startsWith("* SEARCH") } ?: return emptyList()
            return line.removePrefix("* SEARCH").trim().split(" ")
                .mapNotNull { it.trim().toLongOrNull() }
        }

        fun fetchHeader(uid: Long): String {
            val r = cmd("UID FETCH $uid (BODY.PEEK[HEADER.FIELDS (FROM TO SUBJECT DATE MESSAGE-ID REFERENCES REPLY-TO)])")
            return firstLiteral(r.first).orEmpty()
        }

        fun fetchMessage(uid: Long): String {
            val r = cmd("UID FETCH $uid (BODY.PEEK[])")
            return firstLiteral(r.first).orEmpty()
        }

        private fun firstLiteral(resp: String): String? {
            val m = Regex("\\{(\\d+)\\}\\n").find(resp) ?: return null
            val n = m.groupValues[1].toInt().coerceAtMost(4 * 1024 * 1024)
            val start = m.range.last + 1
            if (start >= resp.length) return null
            return resp.substring(start, minOf(resp.length, start + n))
        }

        private fun quote(value: String): String =
            "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

        override fun close() {
            try { cmd("LOGOUT") } catch (_: Throwable) {}
            try { sock.close() } catch (_: Throwable) {}
        }
    }

    private data class ParsedMail(
        val uid: Long,
        val from: String,
        val to: String,
        val subject: String,
        val date: String,
        val messageId: String,
        val references: String,
        val replyTo: String,
        val body: String
    )

    private fun parseHeaders(raw: String): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        val lines = raw.replace("\r\n", "\n").split('\n')
        var lastKey: String? = null
        for (line in lines) {
            if (line.isEmpty()) continue
            if ((line.startsWith(" ") || line.startsWith("\t")) && lastKey != null) {
                map[lastKey] = (map[lastKey] ?: "") + " " + line.trim()
            } else {
                val idx = line.indexOf(':')
                if (idx > 0) {
                    val key = line.substring(0, idx).trim().lowercase(Locale.ROOT)
                    lastKey = key
                    map[key] = line.substring(idx + 1).trim()
                }
            }
        }
        return map
    }

    private fun splitMessage(raw: String): Pair<String, String> {
        val normalized = raw.replace("\r\n", "\n")
        val idx = normalized.indexOf("\n\n")
        return if (idx < 0) normalized to "" else normalized.substring(0, idx) to normalized.substring(idx + 2)
    }

    private fun decodeEncodedWords(input: String): String {
        val regex = Regex("=\\?([^?]+)\\?([bBqQ])\\?([^?]*)\\?=")
        return regex.replace(input) { m ->
            val charset = m.groupValues[1].substringBefore('*')
            val enc = m.groupValues[2].uppercase(Locale.ROOT)
            val raw = m.groupValues[3]
            try {
                val bytes = if (enc == "B") {
                    Base64.getDecoder().decode(raw)
                } else {
                    decodeQuotedPrintable(raw.replace('_', ' '))
                }
                val cs = try { Charset.forName(charset) } catch (_: Throwable) { Charsets.UTF_8 }
                String(bytes, cs)
            } catch (_: Throwable) {
                m.value
            }
        }
    }

    private fun decodeQuotedPrintable(s: String): ByteArray {
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '=') {
                if (i + 1 < s.length && (s[i + 1] == '\n' || s[i + 1] == '\r')) {
                    i += 2
                    if (i < s.length && s[i] == '\n') i++
                    continue
                }
                if (i + 2 < s.length) {
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (v != null) {
                        out.write(v)
                        i += 3
                        continue
                    }
                }
            }
            if (c.code < 256) out.write(c.code)
            else out.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return out.toByteArray()
    }

    private fun decodeTransfer(headers: Map<String, String>, body: String): String {
        val enc = headers["content-transfer-encoding"]?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val bytes = when (enc) {
            "base64" -> try {
                Base64.getMimeDecoder().decode(body)
            } catch (_: Throwable) {
                body.toByteArray(Charsets.ISO_8859_1)
            }
            "quoted-printable" -> decodeQuotedPrintable(body)
            else -> body.toByteArray(Charsets.ISO_8859_1)
        }
        val ctype = headers["content-type"].orEmpty()
        val charset = Regex("charset=\"?([^\";\\s]+)\"?", RegexOption.IGNORE_CASE)
            .find(ctype)?.groupValues?.get(1)?.trim()
        val cs = try {
            if (charset.isNullOrEmpty()) Charsets.UTF_8 else Charset.forName(charset)
        } catch (_: Throwable) {
            Charsets.UTF_8
        }
        return String(bytes, cs)
    }

    private fun stripHtml(s: String): String {
        val noBlocks = s
            .replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</(p|div|li|tr|h[1-6])>"), "\n")
        val noTags = noBlocks.replace(Regex("(?s)<[^>]+>"), " ")
        return decodeEntities(noTags)
            .replace(Regex("[ \\t]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }

    private fun decodeEntities(s: String): String = s
        .replace("&nbsp;", " ")
        .replace("&amp;", "&")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace(Regex("&#x([0-9a-fA-F]+);")) { m ->
            try { String(Character.toChars(m.groupValues[1].toInt(16))) } catch (_: Throwable) { "" }
        }
        .replace(Regex("&#(\\d+);")) { m ->
            try { String(Character.toChars(m.groupValues[1].toInt())) } catch (_: Throwable) { "" }
        }

    private fun extractBody(headers: Map<String, String>, body: String, depth: Int = 0): String {
        if (depth > 4) return ""
        val ctype = headers["content-type"].orEmpty()
        val lower = ctype.lowercase(Locale.ROOT)
        if (lower.startsWith("multipart/")) {
            val boundary = Regex("boundary=\"?([^\";]+)\"?", RegexOption.IGNORE_CASE)
                .find(ctype)?.groupValues?.get(1) ?: return decodeTransfer(headers, body)
            val chunks = body.split("--$boundary")
            var plain = ""
            var html = ""
            for (chunk in chunks) {
                val part = chunk.trimStart('\n', '\r')
                if (part.startsWith("--") || part.isEmpty()) continue
                val (h, b) = splitMessage(part)
                if (h.isBlank()) continue
                val ph = parseHeaders(h)
                val sub = extractBody(ph, b, depth + 1)
                val type = ph["content-type"].orEmpty().lowercase(Locale.ROOT)
                if (type.startsWith("text/plain") || type.isEmpty()) {
                    if (plain.isBlank()) plain = sub
                } else if (type.startsWith("text/html")) {
                    if (html.isBlank()) html = sub
                }
            }
            return if (plain.isNotBlank()) plain.trim() else html.trim()
        }
        val text = decodeTransfer(headers, body)
        return if (lower.startsWith("text/html")) stripHtml(text) else text.trim()
    }

    private fun normalizeText(s: String): String =
        s.replace("\r\n", "\n").replace(Regex("[ \\t]+"), " ").replace(Regex("\\n{3,}"), "\n\n").trim()

    private fun parseFull(uid: Long, raw: String): ParsedMail {
        val (h, b) = splitMessage(raw)
        val headers = parseHeaders(h)
        val body = extractBody(headers, b)
        return ParsedMail(
            uid = uid,
            from = decodeEncodedWords(headers["from"].orEmpty()),
            to = decodeEncodedWords(headers["to"].orEmpty()),
            subject = decodeEncodedWords(headers["subject"].orEmpty()),
            date = headers["date"].orEmpty(),
            messageId = headers["message-id"].orEmpty().trim(),
            references = headers["references"].orEmpty().trim(),
            replyTo = decodeEncodedWords(headers["reply-to"].orEmpty()),
            body = normalizeText(body)
        )
    }

    private fun formatPreview(body: String, max: Int = 220): String =
        if (body.length <= max) body else body.take(max).trimEnd() + "…"

    private fun snippet(mail: ParsedMail): String {
        val subj = mail.subject.ifBlank { "(no subject)" }
        val from = mail.from.ifBlank { "(unknown sender)" }
        val date = shortDate(mail.date)
        return "uid ${mail.uid} · $date · $from\n   $subj\n   ${formatPreview(mail.body).replace("\n", " ")}"
    }

    private fun shortDate(raw: String): String {
        val parser = SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", Locale.US)
        val fallback = SimpleDateFormat("d MMM yyyy HH:mm", Locale.US)
        return try {
            val d = parser.parse(raw)
            if (d != null) fallback.format(d) else raw.ifBlank { "?" }
        } catch (_: Throwable) {
            raw.take(24).ifBlank { "?" }
        }
    }

    private fun addressOnly(raw: String): String {
        val m = Regex("<([^>]+)>").find(raw)
        return (m?.groupValues?.get(1) ?: raw).trim()
    }

    private fun smtpSend(
        host: String,
        user: String,
        pass: String,
        from: String,
        to: String,
        subject: String,
        body: String,
        inReplyTo: String?,
        references: String?
    ): JSONObject {
        val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
        val sock = factory.createSocket(host, SMTP_PORT) as SSLSocket
        sock.soTimeout = 25000
        sock.startHandshake()
        val reader = BufferedReader(InputStreamReader(sock.inputStream, Charsets.ISO_8859_1))
        val writer = BufferedWriter(OutputStreamWriter(sock.outputStream, Charsets.ISO_8859_1))
        fun send(line: String) {
            writer.write(line)
            writer.write("\r\n")
            writer.flush()
        }
        fun readReply(): Pair<Int, String> {
            val lines = mutableListOf<String>()
            var code = -1
            while (true) {
                val line = reader.readLine() ?: break
                lines.add(line)
                if (line.length >= 3) code = line.substring(0, 3).toIntOrNull() ?: -1
                if (line.length < 4 || line[3] == ' ') break
            }
            return code to lines.joinToString("\n")
        }
        fun expect(expected: Int, label: String): Pair<Int, String> {
            val (code, text) = readReply()
            if (code != expected) throw IllegalStateException("SMTP $label failed ($code): $text")
            return code to text
        }
        try {
            expect(220, "greeting")
            send("EHLO nova.local")
            expect(250, "EHLO")
            send("AUTH LOGIN")
            expect(334, "AUTH")
            send(Base64.getEncoder().encodeToString(user.toByteArray(Charsets.UTF_8)))
            expect(334, "username")
            send(Base64.getEncoder().encodeToString(pass.toByteArray(Charsets.UTF_8)))
            expect(235, "login")
            send("MAIL FROM:<${addressOnly(from)}>")
            expect(250, "MAIL FROM")
            send("RCPT TO:<${addressOnly(to)}>")
            expect(250, "RCPT TO")
            send("DATA")
            expect(354, "DATA")
            val date = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss Z", Locale.US).format(Date())
            val encodedSubject = "=?UTF-8?B?" +
                Base64.getEncoder().encodeToString(subject.toByteArray(Charsets.UTF_8)) + "?="
            val bodyB64 = Base64.getMimeEncoder(76, "\r\n".toByteArray()).encodeToString(body.toByteArray(Charsets.UTF_8))
            val msg = buildString {
                append("From: Nova <").append(addressOnly(from)).append(">\r\n")
                append("To: ").append(addressOnly(to)).append("\r\n")
                append("Subject: ").append(encodedSubject).append("\r\n")
                append("Date: ").append(date).append("\r\n")
                if (!inReplyTo.isNullOrEmpty()) {
                    append("In-Reply-To: ").append(inReplyTo.trim()).append("\r\n")
                    val refs = (references.orEmpty().trim() + " " + inReplyTo.trim()).trim()
                    append("References: ").append(refs).append("\r\n")
                }
                append("MIME-Version: 1.0\r\n")
                append("Content-Type: text/plain; charset=UTF-8\r\n")
                append("Content-Transfer-Encoding: base64\r\n")
                append("\r\n")
                append(bodyB64)
            }
            send(msg)
            send(".")
            expect(250, "send message")
            send("QUIT")
            return ok("Email sent to ${addressOnly(to)}")
        } finally {
            try { sock.close() } catch (_: Throwable) {}
        }
    }

    fun run(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase(Locale.ROOT).ifEmpty { "list" }
        val addr = Prefs.emailAddress(ctx)
        val pass = Prefs.emailPassword(ctx)
        val imapHost = Prefs.emailImapHost(ctx)
        val smtpHost = Prefs.emailSmtpHost(ctx)
        if (action == "status") {
            if (addr.isEmpty() || pass.isEmpty()) {
                return JSONObject().put("ok", false)
                    .put("needs_email_config", true)
                    .put("error", "Email set nahi hai. Nova Settings > Connectors & Sync > Email Inbox me Gmail address aur App Password save karo.")
            }
            return try {
                Imap(imapHost).use { imap ->
                    imap.login(addr, pass)
                    imap.selectInbox()
                }
                ok("Email configured: $addr · IMAP $imapHost OK · SMTP $smtpHost · password saved")
            } catch (t: Throwable) {
                fail("Email configured ($addr, $imapHost) par login fail: ${t.message ?: t.javaClass.simpleName}")
            }
        }
        if (addr.isEmpty() || pass.isEmpty()) {
            return JSONObject().put("ok", false)
                .put("needs_email_config", true)
                .put("error", "Email set nahi hai. Nova Settings > Connectors & Sync > Email Inbox me Gmail address aur App Password save karo.")
        }
        return try {
            when (action) {
                "list", "inbox" -> list(ctx, args, addr, pass, imapHost)
                "read" -> readMail(args, addr, pass, imapHost)
                "search" -> search(args, addr, pass, imapHost)
                "send" -> send(ctx, args, addr, pass, smtpHost)
                "reply" -> reply(args, addr, pass, imapHost, smtpHost)
                else -> fail("action must be list, read, search, send, reply or status")
            }
        } catch (t: Throwable) {
            fail("Email failed: ${t.message ?: t.javaClass.simpleName}")
        }
    }

    private fun list(ctx: Context, args: JSONObject, addr: String, pass: String, imapHost: String): JSONObject {
        val count = args.optInt("count", 5).let { if (it <= 0) 5 else it.coerceIn(1, 10) }
        val days = args.optInt("days", 30).let { if (it <= 0) 30 else it.coerceIn(1, 365) }
        val unread = args.optBoolean("unread_only", false)
        val sender = args.optString("sender").trim().lowercase(Locale.ROOT)
        val keyword = args.optString("keyword").trim().ifEmpty { args.optString("query").trim() }
            .lowercase(Locale.ROOT)
        val since = SimpleDateFormat("dd-MMM-yyyy", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(System.currentTimeMillis() - days * 86_400_000L))
        val criteria = (if (unread) "UNSEEN " else "ALL ") + "SINCE $since"
        return Imap(imapHost).use { imap ->
            imap.login(addr, pass)
            imap.selectInbox()
            val uids = imap.searchUids(criteria).sortedDescending()
            if (uids.isEmpty()) return ok("Inbox me last $days din ka koi mail nahi mila.")
            val entries = mutableListOf<String>()
            var fetchedBodies = 0
            for (uid in uids.take(40)) {
                if (entries.size >= count || fetchedBodies >= count * 2) break
                val headerRaw = imap.fetchHeader(uid)
                val header = parseHeaders(headerRaw)
                val from = decodeEncodedWords(header["from"].orEmpty())
                val subject = decodeEncodedWords(header["subject"].orEmpty())
                if (sender.isNotEmpty() && !from.lowercase(Locale.ROOT).contains(sender)) continue
                if (keyword.isNotEmpty() && !from.lowercase(Locale.ROOT).contains(keyword) &&
                    !subject.lowercase(Locale.ROOT).contains(keyword)
                ) {
                    val full = imap.fetchMessage(uid)
                    fetchedBodies++
                    val mail = parseFull(uid, full)
                    if (!mail.body.lowercase(Locale.ROOT).contains(keyword)) continue
                    entries.add(snippet(mail))
                    continue
                }
                val full = if (keyword.isNotEmpty()) imap.fetchMessage(uid) else null
                if (full != null) fetchedBodies++
                val mail = if (full != null) parseFull(uid, full) else parseFull(
                    uid,
                    headerRaw + "\n\n"
                )
                entries.add(snippet(mail))
            }
            if (entries.isEmpty()) return ok("No matching emails found in the last $days day(s).")
            ok("Emails (${entries.size}):\n\n" + entries.joinToString("\n\n"))
        }
    }

    private fun readMail(args: JSONObject, addr: String, pass: String, imapHost: String): JSONObject {
        val uid = args.optLong("uid", args.optLong("id", 0L))
        if (uid <= 0L) return fail("uid is required (pehle email action=list se uid lo)")
        val maxChars = args.optInt("max_chars", 4000).coerceIn(500, 10000)
        Imap(imapHost).use { imap ->
            imap.login(addr, pass)
            imap.selectInbox()
            val raw = imap.fetchMessage(uid)
            if (raw.isBlank()) return fail("Email uid $uid nahi mila")
            val mail = parseFull(uid, raw)
            val sb = StringBuilder()
            sb.append("From: ").append(mail.from).append('\n')
            if (mail.replyTo.isNotBlank()) sb.append("Reply-To: ").append(mail.replyTo).append('\n')
            sb.append("To: ").append(mail.to).append('\n')
            sb.append("Date: ").append(mail.date).append('\n')
            sb.append("Subject: ").append(mail.subject).append('\n')
            sb.append("\n")
            val body = if (mail.body.length > maxChars) mail.body.take(maxChars) + "\n…(truncated)" else mail.body
            sb.append(body.ifBlank { "(no text body)" })
            return ok(sb.toString().trim())
        }
    }

    private fun search(args: JSONObject, addr: String, pass: String, imapHost: String): JSONObject {
        val query = args.optString("query").trim()
        if (query.isEmpty()) return fail("query is required")
        val count = args.optInt("count", 5).let { if (it <= 0) 5 else it.coerceIn(1, 10) }
        val days = args.optInt("days", 60).let { if (it <= 0) 60 else it.coerceIn(1, 365) }
        val since = SimpleDateFormat("dd-MMM-yyyy", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date(System.currentTimeMillis() - days * 86_400_000L))
        val q = query.lowercase(Locale.ROOT)
        return Imap(imapHost).use { imap ->
            imap.login(addr, pass)
            imap.selectInbox()
            val uids = imap.searchUids("ALL SINCE $since").sortedDescending().take(25)
            if (uids.isEmpty()) return ok("Inbox me last $days din ka koi mail nahi mila.")
            val entries = mutableListOf<String>()
            for (uid in uids) {
                if (entries.size >= count) break
                val full = imap.fetchMessage(uid)
                if (full.isBlank()) continue
                val mail = parseFull(uid, full)
                val haystack = (mail.from + " " + mail.subject + " " + mail.body).lowercase(Locale.ROOT)
                if (haystack.contains(q)) entries.add(snippet(mail))
            }
            if (entries.isEmpty()) return ok("No emails matching \"$query\" in the last $days day(s).")
            ok("Search results for \"$query\" (${entries.size}):\n\n" + entries.joinToString("\n\n"))
        }
    }

    private fun send(ctx: Context, args: JSONObject, addr: String, pass: String, smtpHost: String): JSONObject {
        val to = args.optString("to").trim()
        val subject = args.optString("subject").trim()
        val body = args.optString("body").trim()
        if (to.isEmpty() || !to.contains("@")) return fail("Valid 'to' email address is required")
        if (body.isEmpty()) return fail("body is required")
        return smtpSend(smtpHost, addr, pass, addr, to, subject, body, null, null)
    }

    private fun reply(args: JSONObject, addr: String, pass: String, imapHost: String, smtpHost: String): JSONObject {
        val uid = args.optLong("uid", args.optLong("id", 0L))
        val body = args.optString("body").trim()
        if (uid <= 0L) return fail("uid is required for reply")
        if (body.isEmpty()) return fail("body is required for reply")
        val mail = Imap(imapHost).use { imap ->
            imap.login(addr, pass)
            imap.selectInbox()
            val raw = imap.fetchMessage(uid)
            if (raw.isBlank()) return fail("Email uid $uid nahi mila")
            parseFull(uid, raw)
        }
        val target = if (mail.replyTo.isNotBlank()) mail.replyTo else mail.from
        val to = addressOnly(target)
        if (to.isEmpty() || !to.contains("@")) return fail("Original sender address nahi mila")
        val subject = if (mail.subject.lowercase(Locale.ROOT).startsWith("re:")) mail.subject else "Re: ${mail.subject}"
        return smtpSend(smtpHost, addr, pass, addr, to, subject, body, mail.messageId.ifBlank { null }, mail.references.ifBlank { null })
    }
}
