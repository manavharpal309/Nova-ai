package com.nova.live

import java.util.Locale

object WhatsAppCore {

    const val PKG_WHATSAPP = "com.whatsapp"
    const val PKG_BUSINESS = "com.whatsapp.w4b"

    fun normalizeNumber(raw: String): String? {
        val digits = raw.filter { it.isDigit() }
        if (digits.isEmpty()) return null
        val full = if (digits.length == 10) "91$digits" else digits
        return if (full.length in 8..15) full else null
    }

    fun isWhatsAppPackage(pkg: String): Boolean =
        pkg == PKG_WHATSAPP || pkg == PKG_BUSINESS

    fun preferredPackage(
        normalInstalled: Boolean,
        businessInstalled: Boolean,
        wantBusiness: Boolean
    ): String? = when {
        wantBusiness && businessInstalled -> PKG_BUSINESS
        normalInstalled -> PKG_WHATSAPP
        businessInstalled -> PKG_BUSINESS
        else -> null
    }

    fun wantsBusiness(args: org.json.JSONObject): Boolean {
        if (args.optBoolean("business", false)) return true
        val app = args.optString("app").trim().lowercase(Locale.ROOT)
        return app == "business" || app == "w4b" || app == PKG_BUSINESS
    }

    fun mimeForFile(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return when (ext) {
            "jpg", "jpeg" -> "image/jpeg"
            "png" -> "image/png"
            "webp" -> "image/webp"
            "gif" -> "image/gif"
            "heic", "heif" -> "image/heic"
            "pdf" -> "application/pdf"
            "doc" -> "application/msword"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "xls" -> "application/vnd.ms-excel"
            "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            "ppt" -> "application/vnd.ms-powerpoint"
            "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation"
            "txt", "csv", "md" -> if (ext == "csv") "text/csv" else "text/plain"
            "mp4" -> "video/mp4"
            "mp3" -> "audio/mpeg"
            "zip" -> "application/zip"
            else -> "application/octet-stream"
        }
    }

    fun cleanChatTranscript(raw: String, maxChars: Int = 1200): String {
        val noise = setOf(
            "type a message", "message", "send", "search", "more options", "back",
            "attach", "camera", "emoji", "voice message", "new chat", "chats", "calls",
            "updates", "communities", "status", "settings", "you", "online",
            "typing…", "typing...", "menu", "done", "close", "delete"
        )
        val seen = LinkedHashSet<String>()
        for (line in raw.lines()) {
            val t = line.trim()
            if (t.isEmpty()) continue
            if (t.startsWith("[") && t.endsWith("]")) continue
            val low = t.lowercase(Locale.ROOT)
            if (low in noise) continue
            if (Regex("^\\d{1,2}[:.]\\d{2}(\\s?(am|pm))?$").matches(low)) continue
            if (Regex("^[\\d\\s:+\\-()]{1,15}$").matches(t)) continue
            seen.add(t)
        }
        val out = seen.joinToString("\n")
        return if (out.length > maxChars) out.take(maxChars - 1) + "…" else out
    }

    fun forSpeech(transcript: String): String {
        val parts = transcript.lines()
            .map { it.trim().trimEnd('.', '!', '?') }
            .filter { it.isNotEmpty() }
        return parts.joinToString(". ").take(600)
    }
}
