package com.nova.live

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.util.concurrent.Executors

object LocalCommands {

    private data class Action(val tool: String, val args: JSONObject)

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private val TIME_RE = Regex(
        "^(?:please\\s+|nova\\s+)?(?:time|samay|date|tarikh|aaj ki tarikh|aaj ki date|aaj ka din|" +
            "today's date|current time|current date|what is the time|what's the time|what time is it|" +
            "what is the date|what's the date|time kya hai|samay kya hai|kya time hai|kya samay hai|" +
            "time batao|time bata do|time bata de|samay batao|samay bata do|date batao|date bata do|" +
            "tarikh batao|tarikh bata do|aaj kaun sa din hai|aaj kaunsi tarikh hai|aaj ki tarikh kya hai|" +
            "aaj kaunsi date hai|kitne baje hai|kitne baje hain|kitne baje|abhi kitne baje hai|" +
            "abhi kitne baje hain|abhi kitne baje)(?:\\s+please)?$"
    )

    private val BATTERY_WORDS = setOf(
        "battery", "charge", "charging", "kitni", "kitna", "percentage", "percent", "level",
        "status", "batao", "bata", "do", "de", "hai", "hain", "abhi", "ka", "ki", "what", "is",
        "the", "current", "show", "please", "chal", "rahi", "raha", "ho", "kitne", "par", "pe",
        "phone", "mobile", "me", "mein", "left", "bachi", "bacha", "how", "much", "battery"
    )

    private val VOLUME_LEVEL_RE = Regex(
        "^(?:please\\s+|nova\\s+)?(?:volume|awaz|sound|audio)\\s*(?:ko\\s*)?(\\d{1,3})\\s*" +
            "(?:%|percent|pratishat)?\\s*(?:par|pe|karo|kar do|kar|set karo|set|rakho|rakh do)?(?:\\s+please)?$"
    )

    private val BRIGHTNESS_LEVEL_RE = Regex(
        "^(?:please\\s+|nova\\s+)?(?:screen\\s+)?brightness\\s*(?:ko\\s*)?(\\d{1,3})\\s*" +
            "(?:%|percent|pratishat)?\\s*(?:par|pe|karo|kar do|kar|set karo|set|rakho|rakh do)?(?:\\s+please)?$"
    )

    private val RINGER_WORDS = setOf(
        "phone", "mobile", "mode", "ko", "on", "off", "band", "karo", "kar", "do", "kardo",
        "kar", "silent", "silence", "vibrate", "vibration", "ringer", "normal", "please", "nova",
        "set", "laga", "lagao", "mute", "sound", "awaz", "wifi", "cellular", "offline", "switch",
        "please", "krdo", "kr", "de", "dalo", "daal", "chalu", "band"
    )

    private val EXCLUDED_APP_WORDS = listOf(
        "site", "website", "web", "http", "www", ".com", ".in", ".org", ".net",
        "timer", "alarm", "reminder", "file", "folder", "note", "notes", "message",
        "sms", "call", "search", "google search", "wifi", "wi-fi", "bluetooth",
        "hotspot", "airplane", "flashlight", "torch", "brightness", "volume"
    )

    fun tryHandle(context: Context, input: String, onReply: (String) -> Unit): Boolean {
        val appCtx = context.applicationContext
        if (UltronCore.pilotPanic(input)) {
            UltronMission.pauseActive(appCtx, "panic")
            val stop = Action("pilot", JSONObject().put("action", "stop").put("reason", "panic"))
            runAction(appCtx, stop, onReply)
            return true
        }
        val personaCmd = UltronCore.personaCommand(input)
        if (personaCmd == "on" ||
            (personaCmd == "off" && Prefs.persona(appCtx).id == UltronCore.PERSONA_ID)
        ) {
            if (personaCmd == "off" && Prefs.persona(appCtx).id == UltronCore.PERSONA_ID) {
                UltronMission.pauseActive(appCtx, "persona_off")
                if (UltronPilot.active) {
                    try {
                        UltronPilot.command(appCtx, JSONObject().put("action", "stop").put("reason", "persona_off"))
                    } catch (_: Throwable) {
                    }
                }
            }
            val action = Action(
                "persona",
                JSONObject()
                    .put("action", "set")
                    .put("persona", if (personaCmd == "on") UltronCore.PERSONA_ID else "nova")
            )
            runAction(appCtx, action, onReply)
            return true
        }
        val action = parse(input) ?: return false
        runAction(appCtx, action, onReply)
        return true
    }

    private fun runAction(appCtx: Context, action: Action, onReply: (String) -> Unit) {
        worker.execute {
            val result = try {
                ToolRunner.execute(appCtx, action.tool, action.args)
            } catch (t: Throwable) {
                JSONObject().put("ok", false).put("error", t.message ?: t.javaClass.simpleName)
            }
            val reply = if (result.optBoolean("ok", false)) {
                result.optString("result").ifBlank { "Ho gaya." }
            } else {
                result.optString("error").ifBlank { "Ye kaam nahi ho paya." }
            }
            main.post { onReply(reply) }
        }
    }

    private fun parse(rawInput: String): Action? {
        val raw = rawInput.trim()
        if (raw.isEmpty() || raw.length > 140) return null
        val lower = raw.lowercase()
            .replace(Regex("[?!।,:;]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (lower.isEmpty()) return null
        val words = lower.split(' ')

        // Time / date
        if (words.size <= 8 && TIME_RE.matches(lower)) {
            return Action("device_info", JSONObject().put("type", "time"))
        }

        // Battery status
        if ((lower.contains("battery") || lower.contains("charge")) &&
            words.size <= 7 && words.all { it in BATTERY_WORDS }
        ) {
            return Action("device_info", JSONObject().put("type", "battery"))
        }

        // Wi-Fi / Bluetooth settings
        if (words.size <= 6 && words.all {
                it in setOf("wifi", "wi", "fi", "-fi", "bluetooth", "settings", "setting", "kholo", "khol", "do", "de", "open", "karo", "kar", "please", "nova", "ki", "ka")
            }
        ) {
            if (lower.contains("wifi") || lower.contains("wi-fi") || lower.contains("wi fi")) {
                return Action("device_action", JSONObject().put("action", "wifi_settings"))
            }
            if (lower.contains("bluetooth")) {
                return Action("device_action", JSONObject().put("action", "bluetooth_settings"))
            }
        }

        // Open app
        extractAppName(raw)?.let { app ->
            return Action("open_app", JSONObject().put("app_name", app))
        }

        // Torch
        if (words.size <= 6 && (lower.contains("torch") || lower.contains("flashlight") || lower.contains("flash light"))) {
            val asking = words.any { it in setOf("status", "kitna", "kitni", "battery", "percent", "percentage", "level", "kya", "kaisa") }
            if (!asking) {
                val offWords = setOf("off", "band", "bujha", "bujhao", "bujhado", "bujhade", "bujhana")
                val onWords = setOf("on", "chalu", "jalao", "jala", "jalado", "jalade", "start")
                val action = when {
                    words.any { it in offWords } || lower.contains("band karo") || lower.contains("bujha do") -> "torch_off"
                    words.any { it in onWords } || lower.contains("on karo") || lower.contains("chalu karo") -> "torch_on"
                    else -> "torch_toggle"
                }
                return Action("device_action", JSONObject().put("action", action))
            }
        }

        // Ringer / silent / vibrate
        if (words.size <= 7 && words.all { it in RINGER_WORDS }) {
            if (lower.contains("silent") || lower.contains("vibrate") || lower.contains("ringer") || lower.contains("normal") ||
                (lower.contains("phone") && lower.contains("mute"))
            ) {
                val turningOff = words.any { it in setOf("off", "band", "normal", "hat") }
                return when {
                    turningOff && (lower.contains("silent") || lower.contains("vibrate") || lower.contains("normal") || lower.contains("ringer")) ->
                        Action("volume_exact", JSONObject().put("ringer", "normal"))
                    lower.contains("vibrate") || lower.contains("vibration") ->
                        Action("volume_exact", JSONObject().put("ringer", "vibrate"))
                    lower.contains("silent") || lower.contains("silence") || lower.contains("mute") ->
                        Action("volume_exact", JSONObject().put("ringer", "silent"))
                    else -> null
                }
            }
        }

        // Volume controls
        VOLUME_LEVEL_RE.find(lower)?.let { m ->
            val pct = m.groupValues[1].toIntOrNull()
            if (pct != null && pct in 0..100) {
                return Action("volume_exact", JSONObject().put("percent", pct).put("stream", "media"))
            }
        }
        if (words.size <= 5 && words.any { it in setOf("volume", "awaz", "sound", "audio") }) {
            val upWords = setOf("up", "badhao", "badha", "increase", "tez", "zyada", "full")
            val downWords = setOf("down", "kam", "ghatao", "ghata", "decrease", "dhima", "slow", "kum")
            if (words.any { it in upWords }) {
                return Action("device_action", JSONObject().put("action", "volume_up"))
            }
            if (words.any { it in downWords }) {
                return Action("device_action", JSONObject().put("action", "volume_down"))
            }
        }
        if (words.size <= 4 && (lower.contains("unmute"))) {
            return Action("device_action", JSONObject().put("action", "unmute"))
        }
        if (words.size <= 5 && Regex("^(?:please )?(?:mute|mute karo|mute kar do|volume mute|volume mute karo|awaz band karo|sound off karo)$").matches(lower)) {
            return Action("device_action", JSONObject().put("action", "mute"))
        }

        // Brightness
        BRIGHTNESS_LEVEL_RE.find(lower)?.let { m ->
            val pct = m.groupValues[1].toIntOrNull()
            if (pct != null && pct in 0..100) {
                return Action("set_brightness", JSONObject().put("percent", pct))
            }
        }
        if (words.size <= 6 && lower.contains("brightness")) {
            val maxWords = setOf("max", "maximum", "full", "poori", "puri")
            val minWords = setOf("min", "minimum", "lowest", "kam", "low")
            val upWords = setOf("up", "badhao", "badha", "increase", "tez", "zyada")
            val downWords = setOf("down", "ghatao", "ghata", "decrease", "dhima", "slow")
            return when {
                words.any { it in maxWords } -> Action("device_action", JSONObject().put("action", "brightness_max"))
                words.any { it in minWords } && !words.any { it in upWords } -> Action("device_action", JSONObject().put("action", "brightness_min"))
                words.any { it in upWords } -> Action("device_action", JSONObject().put("action", "brightness_up"))
                words.any { it in downWords } -> Action("device_action", JSONObject().put("action", "brightness_down"))
                else -> null
            }
        }

        return null
    }

    private fun extractAppName(raw: String): String? {
        val trimmed = raw.trim().trimEnd('.', '!', '?')
        val en = Regex("^(?:please\\s+|nova\\s+)?(?:open|launch)\\s+(.+)$", RegexOption.IGNORE_CASE).find(trimmed)
        if (en != null) {
            var name = en.groupValues[1].trim()
            name = name.replace(Regex("^(?:the\\s+|app\\s+)+", RegexOption.IGNORE_CASE), "")
            name = name.replace(Regex("\\s+(?:app|please)$", RegexOption.IGNORE_CASE), "").trim()
            if (isValidAppName(name)) return name
        }
        val hi = Regex(
            "^(?:please\\s+|nova\\s+)?(.+?)\\s+(?:ko\\s+)?(?:kholo|khol\\s+do|khol\\s+de|" +
                "open\\s+karo|open\\s+kar\\s+do|open\\s+kar|chalu\\s+karo|chala\\s+do|chalao|" +
                "start\\s+karo)(?:\\s+please)?$",
            RegexOption.IGNORE_CASE
        ).find(trimmed)
        if (hi != null) {
            var name = hi.groupValues[1].trim()
            name = name.replace(Regex("^(?:please\\s+|nova\\s+|app\\s+|the\\s+)+", RegexOption.IGNORE_CASE), "")
            name = name.replace(Regex("\\s+(?:app|ko)$", RegexOption.IGNORE_CASE), "").trim()
            if (isValidAppName(name)) return name
        }
        return null
    }

    private fun isValidAppName(name: String): Boolean {
        if (name.isBlank() || name.length > 40) return false
        if (name.split(' ').size > 4) return false
        val lower = name.lowercase()
        if (EXCLUDED_APP_WORDS.any { lower.contains(it) }) return false
        if (lower.split(' ').any { it in setOf("kya", "kaise", "why", "how", "what", "where", "kab", "kaun") }) return false
        return true
    }
}
