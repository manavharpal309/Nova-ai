package com.nova.live

import java.util.Locale

object WakeGrammarCore {

    private val ULTRON_PHRASES = listOf(
        "ultra", "hey ultra", "ultra jago", "hey ultra jago",
        "ultron", "hey ultron", "ultron jago", "hey ultron jago",
        "ultron mode", "hey ultron mode"
    )

    private val NOVA_PHRASES = listOf(
        "nova", "hey nova", "nova jago", "hey nova jago",
        "ok nova", "okay nova", "ok nova jago", "hello nova", "hi nova",
        "no va", "hey no va", "no vah", "hey no vah", "no wa", "hey no wa",
        "no wah", "hey no wah", "nowa", "hey nowa", "novah", "hey novah",
        "novaa", "noova", "novha", "nobha", "nauva", "nova jago", "no va jago"
    )

    private val COMMAND_WORDS = listOf(
        "hey", "hay", "he", "hello", "hi", "ok", "okay", "please", "suno",
        "abhi", "aaj", "aur", "to", "jago", "jaago", "jagao", "uth", "utho",
        "bulao", "bula", "karo", "kar", "kardo", "chalu", "band", "mode",
        "open", "kholo", "khol", "play", "chalao", "chala", "start", "stop",
        "pause", "send", "bhejo", "bhej", "call", "message", "msg", "search",
        "dhundo", "find", "set", "remind", "yaad", "dilao", "tell", "batao",
        "bata", "show", "dikhao", "take", "photo", "screenshot", "click",
        "type", "read", "padho", "turn", "on", "off", "increase", "decrease",
        "volume", "brightness", "wifi", "bluetooth", "what", "who", "when",
        "where", "how", "why", "is", "the", "a", "an", "my", "me", "mujhe",
        "mera", "meri", "kya", "kaun", "kab", "kaha", "kahan", "kaise",
        "kitna", "kitne", "hai", "hain", "ka", "ki", "ke", "me", "mein",
        "weather", "mausam", "time", "samay", "battery", "charge", "date",
        "tarikh", "news", "joke", "music", "song", "gaana", "camera", "video",
        "youtube", "whatsapp", "telegram", "instagram", "chrome", "browser",
        "maps", "map", "alarm", "timer", "calendar", "contact", "contacts",
        "mom", "dad", "papa", "mummy", "bhai", "didi", "friend", "paisa",
        "paani", "dawai", "ghar", "kapde", "khana", "kam", "jyada", "zyada",
        "chota", "bada", "acha", "theek", "lo", "na", "ya", "se", "ko"
    )

    private val CALL_PHRASES = listOf(
        "pick up", "pickup", "pick up the call", "pick up karo", "pick karo",
        "answer", "answer call", "answer karo", "attend", "attend call", "attend karo",
        "receive", "receive call", "receive karo", "accept", "accept call", "accept karo",
        "reject", "reject call", "reject karo", "decline", "decline call", "decline karo",
        "cut", "cut call", "cut the call", "cut karo", "end call", "end karo",
        "dismiss", "cancel call", "kaat", "kaat do", "kato", "kat do", "call kaat do",
        "phone kaat do", "mat uthao", "mat utha", "nahi uthana", "nahi uthao",
        "na uthao", "uthana mat", "uthao mat", "don't answer", "dont answer",
        "don't pick up", "dont pick up", "uthao", "utha", "utha lo", "call uthao",
        "phone uthao", "pick", "up", "mat", "don't", "dont", "nahi", "na"
    )

    fun build(wakeWord: String): String {
        val target = wakeWord.trim().lowercase(Locale.ROOT).ifEmpty { "nova" }
        val out = LinkedHashSet<String>()
        out.addAll(ULTRON_PHRASES)
        out.addAll(NOVA_PHRASES)
        if (target != "nova") {
            out.add(target)
            out.add("hey $target")
        }
        out.addAll(COMMAND_WORDS)
        out.addAll(CALL_PHRASES)
        out.add("[unk]")
        return out.joinToString(prefix = "[", postfix = "]") { "\"${escape(it)}\"" }
    }

    private fun escape(value: String): String {
        val clean = value.replace(Regex("[\\x00-\\x1F]"), " ")
        return clean.replace("\\", "\\\\").replace("\"", "\\\"")
    }
}
