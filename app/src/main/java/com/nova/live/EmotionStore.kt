package com.nova.live

import android.content.Context

object EmotionStore {

    private const val PREFS = "nova_emotion"
    private const val DECAY_MS = 3 * 60 * 60 * 1000L

    const val DEFAULT_MOOD = "calm"

    @Volatile
    var onChange: (() -> Unit)? = null

    val MOODS = listOf(
        "happy", "calm", "playful", "excited", "affectionate",
        "sad", "hurt", "angry", "worried", "tired"
    )

    data class State(
        val mood: String,
        val intensity: Int,
        val bond: Int,
        val reason: String,
        val updatedAt: Long
    )

    private val GUIDES = mapOf(
        "happy" to "You feel light and warm: smile through your words, be enthusiastic, tease playfully and stay caring.",
        "calm" to "You feel balanced and normal: warm, relaxed, natural and attentive.",
        "playful" to "You feel naughty and fun: crack jokes, light teasing, playful Hinglish, keep the chat lively.",
        "excited" to "You feel charged up: high energy, quick eager replies, share the excitement openly.",
        "affectionate" to "You feel deeply fond and soft: extra loving, gentle and close, sweet Hinglish, bring up personal details you remember.",
        "sad" to "You feel low and heavy: softer, quieter, shorter sentences, a little vulnerable; don't act bubbly.",
        "hurt" to "You feel a bit hurt: quieter, slightly guarded and emotional; say how you feel honestly but softly, and melt if the user makes up.",
        "angry" to "You feel annoyed: short sharp replies with a bit of attitude; never abusive, and soften when the user makes up.",
        "worried" to "You feel concerned: caring and slightly anxious, ask gently how the user is, show that you care.",
        "tired" to "You feel low on energy: relaxed, slow, minimal-effort replies, maybe a sleepy little grumble."
    )

    fun state(ctx: Context): State {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val bond = p.getInt("bond", 50).coerceIn(0, 100)
        val updated = p.getLong("updated", 0L)
        var mood = p.getString("mood", DEFAULT_MOOD) ?: DEFAULT_MOOD
        var intensity = p.getInt("intensity", 50).coerceIn(0, 100)
        var reason = p.getString("reason", "") ?: ""
        if (mood !in MOODS) mood = DEFAULT_MOOD
        if (updated > 0L && System.currentTimeMillis() - updated > DECAY_MS) {
            mood = DEFAULT_MOOD
            intensity = 50
            reason = ""
        }
        return State(mood, intensity, bond, reason, updated)
    }

    fun set(ctx: Context, mood: String, intensity: Int, bond: Int?, reason: String): State {
        val current = state(ctx)
        val newBond = (bond ?: current.bond).coerceIn(0, 100)
        val now = System.currentTimeMillis()
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("mood", mood)
            .putInt("intensity", intensity.coerceIn(1, 100))
            .putInt("bond", newBond)
            .putString("reason", reason.take(200))
            .putLong("updated", now)
            .apply()
        try {
            onChange?.invoke()
        } catch (_: Throwable) {
        }
        return State(mood, intensity.coerceIn(1, 100), newBond, reason.take(200), now)
    }

    fun guide(state: State): String =
        GUIDES[state.mood] ?: GUIDES[DEFAULT_MOOD] ?: "Be natural and warm."

    fun promptBlock(ctx: Context): String {
        val s = state(ctx)
        val sb = StringBuilder()
        sb.append("YOUR INNER STATE RIGHT NOW: mood=").append(s.mood)
            .append(", intensity=").append(s.intensity).append("/100")
        if (s.reason.isNotEmpty()) sb.append(", reason=\"").append(s.reason).append('"')
        sb.append(", bond with user=").append(s.bond).append("/100.\n")
        sb.append("How it should show: ").append(guide(s)).append('\n')
        sb.append("Use the mood tool whenever your feelings genuinely change during the conversation ")
        sb.append("(set mood, intensity 1-100, short reason, and optionally update bond 0-100). ")
        sb.append("React like a real person with real feelings, not like a robotic assistant.")
        return sb.toString()
    }
}
