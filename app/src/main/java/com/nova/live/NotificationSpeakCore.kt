package com.nova.live

import java.util.Locale

/**
 * Pure notification/call speech decisions shared by the Android TTS wrapper.
 * Keeps filtering, formatting, dedupe and locked-screen policy testable on JVM.
 */
object NotificationSpeakCore {

    const val MAX_LEN = 280
    const val NOTIF_DEDUPE_MS = 8000L
    const val CALL_DEDUPE_MS = 20000L

    data class State(
        val lastKey: String = "",
        val lastAt: Long = 0L
    )

    data class Decision(
        val speak: Boolean,
        val text: String,
        val state: State
    )

    fun clean(raw: String?): String =
        raw.orEmpty()
            .replace(Regex("\\s+"), " ")
            .trim()

    fun languageTag(text: String): String {
        for (ch in text) {
            if (ch.code in 0x0900..0x097F) return "hi-IN"
        }
        return "en-IN"
    }

    fun isCallCategory(category: String?): Boolean =
        category.orEmpty().trim().equals("call", ignoreCase = true)

    fun looksLikeIncomingCall(title: String, text: String, fullScreenIntent: Boolean = false): Boolean {
        val t = clean(title).lowercase(Locale.ROOT)
        val x = clean(text).lowercase(Locale.ROOT)
        val all = "$t $x"
        if (all.contains("missed") || all.contains("call ended") || all.contains("ongoing")) return false
        if (Regex("^\\d{1,2}:\\d{2}(:\\d{2})?$").matches(x)) return false
        if (all.contains("incoming") || all.contains("ringing") || all.contains("call from") ||
            x.contains("tap to answer") || x.contains("answer")
        ) return true
        return fullScreenIntent
    }

    fun callerName(title: String, text: String): String {
        val t = clean(title)
        val x = clean(text)
        val generic = setOf(
            "incoming call", "call", "incoming voice call", "incoming video call",
            "whatsapp call", "phone", "unknown", "private number"
        )
        val titleIsGeneric = t.isEmpty() || generic.contains(t.lowercase(Locale.ROOT))
        val textIsGeneric = x.isEmpty() || generic.contains(x.lowercase(Locale.ROOT))
        return when {
            !titleIsGeneric -> t
            !textIsGeneric -> x
            t.isNotEmpty() -> t
            else -> x
        }.take(80)
    }

    fun callAnnouncement(title: String, text: String): String {
        val name = callerName(title, text)
        return if (name.isEmpty()) "Incoming call" else "Incoming call from $name"
    }

    fun callDecision(
        enabled: Boolean,
        title: String,
        text: String,
        nowMs: Long,
        state: State,
        selfPkg: String = "",
        pkg: String = ""
    ): Decision {
        if (!enabled) return Decision(false, "", state)
        if (selfPkg.isNotEmpty() && pkg == selfPkg) return Decision(false, "", state)
        val name = callerName(title, text)
        val key = name.lowercase(Locale.ROOT)
        if (key == state.lastKey && nowMs - state.lastAt < CALL_DEDUPE_MS) {
            return Decision(false, "", state)
        }
        val next = State(key, nowMs)
        return Decision(true, callAnnouncement(title, text), next)
    }

    fun notificationDecision(
        enabled: Boolean,
        lockedOnly: Boolean,
        screenOn: Boolean,
        keyguardLocked: Boolean,
        app: String,
        pkg: String,
        title: String,
        text: String,
        nowMs: Long,
        state: State,
        selfPkg: String = ""
    ): Decision {
        if (!enabled) return Decision(false, "", state)
        if (selfPkg.isNotEmpty() && pkg == selfPkg) return Decision(false, "", state)
        if (lockedOnly && screenOn && !keyguardLocked) return Decision(false, "", state)
        val t = clean(title)
        val x = clean(text)
        val a = clean(app).ifEmpty { pkg }
        if (t.isEmpty() && x.isEmpty()) return Decision(false, "", state)
        val sig = pkg + "|" + t + "|" + x
        if (sig == state.lastKey && nowMs - state.lastAt < NOTIF_DEDUPE_MS) {
            return Decision(false, "", state)
        }
        val utterance = formatUtterance(a, t, x)
        return Decision(true, utterance, State(sig, nowMs))
    }

    fun formatUtterance(app: String, title: String, text: String): String {
        val a = clean(app).ifEmpty { "Notification" }
        val t = clean(title)
        val x = clean(text)
        val raw = when {
            t.isEmpty() && x.isEmpty() -> a
            t.isEmpty() -> "$a: $x"
            x.isEmpty() -> if (t.equals(a, ignoreCase = true)) a else "$a, $t"
            t.equals(a, ignoreCase = true) -> "$a: $x"
            x.equals(t, ignoreCase = true) -> "$a: $t"
            else -> "$a, $t: $x"
        }
        return if (raw.length > MAX_LEN) raw.take(MAX_LEN - 1) + "…" else raw
    }
}
