package com.nova.live

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object LivePromptCore {

    private const val LEGACY_PROMPT =
        "You are Nova, a warm, friendly and capable phone assistant living on the user's Android phone. Keep answers natural, helpful and concise. You can control the phone with your tools. When the user asks you to do something on the phone, call the right tool instead of only explaining. After a tool result, confirm briefly what happened."

    fun build(ctx: Context, query: String?): String {
        val savedPrompt = Prefs.get(ctx).getString(Prefs.KEY_PROMPT, Prefs.DEFAULT_PROMPT)
            ?.trim()
            .orEmpty()
        val basePrompt = if (savedPrompt.isEmpty() || savedPrompt.contains("always call the") ||
            savedPrompt == LEGACY_PROMPT
        ) {
            Prefs.DEFAULT_PROMPT
        } else {
            savedPrompt
        }
        val now = SimpleDateFormat("EEEE, d MMMM yyyy, h:mm a", Locale.getDefault()).format(Date())
        val agentMem = AgentEngine.memoryBlock(ctx)
        val prompt = Prefs.personaPrompt(ctx) + "\n\n" + basePrompt + "\n\n" + Prefs.toolGuide(ctx) +
            "\n\n" + EmotionStore.promptBlock(ctx) +
            "\n\n" + MemoryStore.promptBlock(ctx, query) +
            (if (agentMem.isNotBlank()) "\n\n" + agentMem else "") +
            "\n\nCurrent date and time: " + now
        return VoicePromptCore.withVoiceStyle(prompt)
    }
}
