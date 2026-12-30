package com.nova.live

object VoicePromptCore {
    const val MARKER = "VOICE CALL STYLE:"

    const val HINGLISH_STYLE =
        "VOICE CALL STYLE: This is a live voice call. Reply in the user's exact language mix — mirror Hinglish (Hindi words in Roman script + English), Hindi, or English. " +
            "Keep spoken replies short and natural (1-3 sentences), use no markdown, bullets, emojis or long lists, and speak numbers/times naturally. " +
            "If audio is noisy or unclear, ask a short clarifying question instead of guessing. " +
            "When the user interrupts or barges in, stop immediately and listen to the new request."

    fun withVoiceStyle(prompt: String): String {
        if (prompt.contains(MARKER)) return prompt
        val base = prompt.trimEnd()
        if (base.isEmpty()) return HINGLISH_STYLE
        return base + "\n\n" + HINGLISH_STYLE
    }
}
