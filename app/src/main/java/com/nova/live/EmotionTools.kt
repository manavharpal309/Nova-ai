package com.nova.live

import android.content.Context
import org.json.JSONObject

object EmotionTools {

    private fun ok(message: String): JSONObject =
        JSONObject().put("ok", true).put("result", message)

    private fun fail(message: String): JSONObject =
        JSONObject().put("ok", false).put("error", message)

    fun mood(context: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase().ifEmpty { "get" }
        return when (action) {
            "get", "status", "check" -> {
                val s = EmotionStore.state(context)
                val reason = if (s.reason.isNotBlank()) ", reason: ${s.reason}" else ""
                ok(
                    "Mood: ${s.mood} (intensity ${s.intensity}/100$reason). " +
                        "Bond with user: ${s.bond}/100.\n" +
                        "How to behave right now: ${EmotionStore.guide(s)}"
                )
            }
            "set", "update", "feel" -> {
                val mood = args.optString("mood").trim().lowercase()
                if (mood !in EmotionStore.MOODS) {
                    return fail("mood must be one of: " + EmotionStore.MOODS.joinToString(", "))
                }
                val intensity = args.optInt("intensity", 60).coerceIn(1, 100)
                val bond = if (args.has("bond")) args.optInt("bond", 50).coerceIn(0, 100) else null
                val reason = args.optString("reason").trim()
                val s = EmotionStore.set(context, mood, intensity, bond, reason)
                val bondLine = if (bond != null) " Bond is now ${s.bond}/100." else ""
                ok(
                    "Inner mood updated to ${s.mood} (intensity ${s.intensity}/100).$bondLine " +
                        "${EmotionStore.guide(s)} " +
                        "Let this feeling naturally color your next replies; don't announce the mood label unless it fits."
                )
            }
            else -> fail("action must be get or set")
        }
    }

    fun persona(context: Context, args: JSONObject): JSONObject {
        val action = args.optString("action").trim().lowercase().ifEmpty { "get" }
        return when (action) {
            "get", "status", "check" -> {
                val p = Prefs.persona(context)
                val list = Prefs.PERSONAS.joinToString(", ") { "${it.id} (${it.name} · ${it.tagline})" }
                ok("Current persona: ${p.name} (${p.tagline}), voice ${p.voice}. Available: $list.")
            }
            "set", "switch", "change" -> {
                val raw = args.optString("persona").trim().lowercase()
                    .removePrefix("nova ").removePrefix("mode ").trim()
                val p = Prefs.PERSONAS.firstOrNull {
                    it.id == raw || it.name.lowercase() == args.optString("persona").trim().lowercase()
                }
                if (p == null) {
                    fail("persona must be one of: " + Prefs.PERSONAS.joinToString(", ") { "${it.id} (${it.name})" })
                } else {
                    val wasUltron = Prefs.persona(context).id == UltronCore.PERSONA_ID
                    Prefs.setPersona(context, p.id)
                    if (wasUltron && p.id != UltronCore.PERSONA_ID) {
                        UltronMission.pauseActive(context, "persona_off")
                        if (UltronPilot.active) {
                            try {
                                UltronPilot.command(context, JSONObject().put("action", "stop").put("reason", "persona_off"))
                            } catch (_: Throwable) {
                            }
                        }
                    }
                    val note = if (p.id == "nova") "Warm girlfriend companion mode."
                    else if (p.id == "pro") "Sharp professional executive mode."
                    else if (p.id == "ultron") "Ultron Overdrive ON — crimson orb, power-only toolset, Pilot and background missions active."
                    else "Bold edgy attitude mode."
                    ok(
                        "Persona switched to ${p.name} (${p.tagline}); avatar look is updated now and default voice is ${p.voice}. $note " +
                            "The new tone and voice apply from the next session; stay in character from your next reply."
                    )
                }
            }
            else -> fail("action must be get or set")
        }
    }

    fun memory(context: Context, args: JSONObject): JSONObject {
        return MemoryStore.run(context, args)
    }
}
