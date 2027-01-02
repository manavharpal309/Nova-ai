package com.nova.live

import java.util.Locale

object CallCommandCore {

    enum class Action { ANSWER, REJECT }

    private val REJECT_PHRASES = listOf(
        "reject", "reject call", "reject karo", "decline", "decline call", "decline karo",
        "cut", "cut call", "cut the call", "cut karo", "end call", "end karo",
        "dismiss", "dismiss call", "cancel call", "band karo",
        "kaat", "kaat do", "kato", "kat do", "call kaat", "call kaat do", "call kato",
        "phone kaat", "phone kaat do", "phone kato",
        "mat uthao", "mat utha", "nahi uthana", "nahi uthao", "na uthao", "na utha",
        "uthana mat", "uthao mat", "mat uthana",
        "don't answer", "dont answer", "do not answer",
        "don't pick up", "dont pick up", "do not pick up", "pick mat karo"
    ).map(::normalize)

    private val ANSWER_PHRASES = listOf(
        "pick up", "pickup", "pick up the call", "pick up karo", "pick karo",
        "answer", "answer call", "answer karo", "attend", "attend call", "attend karo",
        "receive", "receive call", "receive karo", "accept", "accept call", "accept karo",
        "uthao", "utha", "utha lo", "uthao call", "call uthao", "phone uthao",
        "call utha lo", "phone utha lo"
    ).map(::normalize)

    fun normalize(text: String): String =
        text.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9]+"), " ").trim()

    fun match(text: String): Action? {
        val t = normalize(text)
        if (t.isEmpty()) return null
        if (REJECT_PHRASES.any { hasPhrase(t, it) }) return Action.REJECT
        if (ANSWER_PHRASES.any { hasPhrase(t, it) }) return Action.ANSWER
        return null
    }

    private fun hasPhrase(text: String, phrase: String): Boolean =
        text == phrase || text.startsWith("$phrase ") || text.endsWith(" $phrase") ||
            text.contains(" $phrase ")
}
