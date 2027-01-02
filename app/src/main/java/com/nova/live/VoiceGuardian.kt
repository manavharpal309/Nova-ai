package com.nova.live

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

/**
 * Voice Guardian glue: owner voiceprint storage, live session speaker
 * verification, tool gating and Away Mode control.
 */
object VoiceGuardian {

    const val MIN_SAMPLES = 3
    const val MAX_SAMPLES = 5
    private const val OWNER_TRUST_MS = 120_000L

    val SENSITIVE_TOOLS = setOf(
        "send_sms",
        "call_contact",
        "reply_notification",
        "delete_note",
        "share_text",
        "send_whatsapp",
        "send_whatsapp_file",
        "whatsapp_call",
        "take_photo",
        "termux_run",
        "build_apk",
        "opencode",
        "device_action",
        "set_brightness",
        "pc_control",
        "smart_home",
        "memory_sync",
        "email",
        "email_agent",
        "smart_reply",
        "telegram_discord",
        "voice_guardian",
        "clipboard_ai",
        "macro_recorder",
        "file_manager",
        "pdf_image_toolkit",
        "screen_recorder",
        "focus_automation",
        "floating_bubble",
        "share_inbox",
        "secure_vault",
        "security_recon",
        "github",
        "visual_memory",
        "plugin_store",
        "media_cast"
    )

    data class Profile(val embeddings: List<FloatArray>, val baseThreshold: Float) {
        val sampleCount: Int get() = embeddings.size
        val ready: Boolean get() = embeddings.size >= MIN_SAMPLES
    }

    data class EnrollResult(
        val ok: Boolean,
        val message: String,
        val count: Int,
        val minPair: Float
    )

    private val liveLock = Any()
    private var liveSessionActive = false
    private var liveVoiceMode = false
    private var liveGate: LiveOwnerGate? = null
    private var liveBlockListener: ((Boolean) -> Unit)? = null
    private var liveLastLabel = "none"
    private var liveLastSim = -1f
    private var liveLastAt = 0L
    private var liveLastOwnerAt = 0L
    @Volatile
    private var liveAssistantSpeaking = false
    @Volatile
    private var liveMediaActive = false
    @Volatile
    private var liveMediaNextAt = 0L

    fun micGranted(ctx: Context): Boolean =
        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun isMediaPlaying(ctx: Context, includeCalls: Boolean = false): Boolean {
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
                ?: return false
            if (am.isMusicActive) return true
            if (includeCalls) {
                val mode = am.mode
                if (mode == android.media.AudioManager.MODE_IN_CALL ||
                    mode == android.media.AudioManager.MODE_RINGTONE
                ) return true
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    fun sensitivityName(value: Int): String = when (value.coerceIn(0, 2)) {
        0 -> "Relaxed"
        2 -> "Strict"
        else -> "Balanced"
    }

    fun sensitivityDescription(value: Int): String = when (value.coerceIn(0, 2)) {
        0 -> "Relaxed — aasani se pehchan, par doosri milti-julti awaaz bhi pass ho sakti hai."
        2 -> "Strict — sirf bahut pakki matching owner awaaz pass hogi."
        else -> "Balanced — recommended."
    }

    fun profile(ctx: Context): Profile? {
        val raw = Prefs.voiceGuardianProfile(ctx)
        if (raw.isBlank()) return null
        return try {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray("embeddings") ?: return null
            val list = ArrayList<FloatArray>(arr.length())
            for (i in 0 until arr.length()) {
                val item = arr.optJSONArray(i) ?: continue
                if (item.length() != VoiceprintCore.EMBED_SIZE) continue
                val vec = FloatArray(item.length())
                for (j in 0 until item.length()) vec[j] = item.optDouble(j, 0.0).toFloat()
                val canon = VoiceprintCore.canonicalizeEmbedding(vec)
                if (VoiceprintCore.isUsable(canon)) list.add(canon)
            }
            if (list.isEmpty()) return null
            val base = VoiceprintCore.baseThreshold(list)
            Profile(list, base)
        } catch (_: Throwable) {
            null
        }
    }

    private fun saveProfile(ctx: Context, profile: Profile) {
        val arr = JSONArray()
        for (vec in profile.embeddings) {
            val item = JSONArray()
            for (v in vec) item.put(v.toDouble())
            arr.put(item)
        }
        val obj = JSONObject()
            .put("version", 2)
            .put("base_threshold", profile.baseThreshold.toDouble())
            .put("embeddings", arr)
        Prefs.get(ctx).edit().putString(Prefs.KEY_VOICE_GUARDIAN_PROFILE, obj.toString()).apply()
    }

    fun effectiveThreshold(ctx: Context, profile: Profile? = profile(ctx)): Float? {
        if (profile == null) return null
        return VoiceprintCore.effectiveThreshold(
            profile.baseThreshold,
            Prefs.voiceGuardianSensitivity(ctx)
        )
    }

    fun enrollSample(ctx: Context, pcm: ByteArray): EnrollResult {
        val embedding = VoiceprintCore.extractEmbedding(pcm)
            ?: return EnrollResult(
                false,
                "Awaaz clear nahi aayi. Phone ke paas 3-4 second normal awaaz me bolo aur dobara try karo.",
                profile(ctx)?.sampleCount ?: 0,
                0f
            )
        val current = profile(ctx)
        val list = ArrayList<FloatArray>()
        current?.embeddings?.let { list.addAll(it) }
        if (list.size >= MAX_SAMPLES) {
            return EnrollResult(false, "5 samples pehle se hain. Naya sample chahiye to pehle 'Voice hatao'.", list.size, 1f)
        }
        list.add(embedding)
        val minPair = if (list.size >= 2) VoiceprintCore.minPairSimilarity(list) else 1f
        val base = VoiceprintCore.baseThreshold(list)
        saveProfile(ctx, Profile(list, base))
        VoiceGuardianService.refreshProfile()
        val remaining = (MIN_SAMPLES - list.size).coerceAtLeast(0)
        val quality = if (list.size >= 2 && minPair < 0.68f) {
            " (samples thode alag lage — aur clear samples add karna behtar hoga)"
        } else {
            ""
        }
        val msg = if (remaining > 0) {
            "Sample ${list.size}/$MAX_SAMPLES save hua. $remaining aur chahiye.$quality"
        } else {
            "Sample ${list.size}/$MAX_SAMPLES save hua. Voiceprint taiyaar hai.$quality"
        }
        return EnrollResult(true, msg, list.size, minPair)
    }

    fun removeProfile(ctx: Context) {
        setEnabled(ctx, false)
        Prefs.get(ctx).edit().remove(Prefs.KEY_VOICE_GUARDIAN_PROFILE).apply()
    }

    fun enabled(ctx: Context): Boolean =
        Prefs.voiceGuardianEnabled(ctx) && (profile(ctx)?.ready == true)

    fun awayArmed(ctx: Context): Boolean =
        Prefs.voiceGuardianAway(ctx) && enabled(ctx)

    fun setEnabled(ctx: Context, value: Boolean): String? {
        if (value) {
            val p = profile(ctx)
            if (p == null || !p.ready) {
                return "Pehle apni awaaz ke ${MIN_SAMPLES} samples save karo."
            }
            if (!micGranted(ctx)) return "Mic permission chahiye."
            Prefs.get(ctx).edit().putBoolean(Prefs.KEY_VOICE_GUARDIAN_ENABLED, true).apply()
            return null
        }
        Prefs.get(ctx).edit()
            .putBoolean(Prefs.KEY_VOICE_GUARDIAN_ENABLED, false)
            .putBoolean(Prefs.KEY_VOICE_GUARDIAN_AWAY, false)
            .apply()
        VoiceGuardianService.stop(ctx)
        return null
    }

    fun setSensitivity(ctx: Context, value: Int) {
        Prefs.get(ctx).edit().putInt(Prefs.KEY_VOICE_GUARDIAN_SENSITIVITY, value.coerceIn(0, 2)).apply()
        synchronized(liveLock) {
            liveGate?.updateProfile(
                profile(ctx)?.embeddings ?: emptyList(),
                effectiveThreshold(ctx) ?: VoiceprintCore.SINGLE_BASE_THRESHOLD
            )
        }
        VoiceGuardianService.refreshProfile()
    }

    fun armAway(ctx: Context): String? {
        val p = profile(ctx)
        if (p == null || !p.ready) return "Pehle apni awaaz ke ${MIN_SAMPLES} samples save karo."
        if (!Prefs.voiceGuardianEnabled(ctx)) return "Pehle Voice Guardian ON karo."
        if (!micGranted(ctx)) return "Away Mode ke liye mic permission chahiye."
        if (!NovaAccessibilityService.isEnabled(ctx)) {
            return "Away Mode ke liye Nova Accessibility ON karo (Settings > Accessibility > Nova), warna phone lock nahi ho payega."
        }
        Prefs.get(ctx).edit().putBoolean(Prefs.KEY_VOICE_GUARDIAN_AWAY, true).apply()
        val started = VoiceGuardianService.start(ctx)
        if (!started) {
            Prefs.get(ctx).edit().putBoolean(Prefs.KEY_VOICE_GUARDIAN_AWAY, false).apply()
            return "Voice Guardian service start nahi hui (mic busy ho sakta hai)."
        }
        return null
    }

    fun disarmAway(ctx: Context) {
        Prefs.get(ctx).edit().putBoolean(Prefs.KEY_VOICE_GUARDIAN_AWAY, false).apply()
        VoiceGuardianService.stop(ctx)
    }

    // ---------- Live voice session verification ----------

    fun beginLiveSession(
        ctx: Context,
        voiceMode: Boolean,
        onBlocked: ((Boolean) -> Unit)? = null
    ) {
        liveAssistantSpeaking = false
        liveMediaActive = false
        liveMediaNextAt = 0L
        synchronized(liveLock) {
            liveSessionActive = true
            liveVoiceMode = voiceMode
            liveLastLabel = "none"
            liveLastSim = -1f
            liveLastAt = 0L
            liveLastOwnerAt = 0L
            liveBlockListener = if (voiceMode) onBlocked else null
            val p = if (voiceMode) profile(ctx) else null
            val guardianOn = voiceMode && p != null && p.ready &&
                Prefs.voiceGuardianEnabled(ctx)
            val threshold = effectiveThreshold(ctx, p)
            liveGate = if (guardianOn && p != null && threshold != null) {
                LiveOwnerGate(
                    ownerOnly = Prefs.ownerOnlyVoice(ctx),
                    enrolled = p.embeddings,
                    threshold = threshold
                ) { owner, sim -> onLiveVerdict(owner, sim) }
            } else {
                null
            }
        }
    }

    fun endLiveSession() {
        liveAssistantSpeaking = false
        synchronized(liveLock) {
            liveGate = null
            liveBlockListener = null
            liveSessionActive = false
            liveVoiceMode = false
        }
    }

    fun setAssistantSpeaking(speaking: Boolean) {
        if (liveAssistantSpeaking == speaking) return
        liveAssistantSpeaking = speaking
        synchronized(liveLock) {
            liveGate?.setAssistantSpeaking(speaking)
        }
    }

    private fun liveMediaPlaying(ctx: Context): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (now >= liveMediaNextAt) {
            liveMediaNextAt = now + 300L
            liveMediaActive = isMediaPlaying(ctx)
        }
        return liveMediaActive
    }

    /**
     * Feeds a mic chunk into the live owner gate and returns the PCM that may
     * be sent to Gemini: the original chunk, silence while blocked/media is
     * playing, or buffered owner audio once the owner starts speaking again.
     */
    fun feedLiveChunk(ctx: Context, pcm: ByteArray): ByteArray {
        if (pcm.isEmpty()) return pcm
        val media = liveMediaPlaying(ctx)
        val gate: LiveOwnerGate?
        val listener: ((Boolean) -> Unit)?
        synchronized(liveLock) {
            gate = liveGate
            listener = liveBlockListener
        }
        if (gate == null) {
            return if (media) ByteArray(pcm.size) else pcm
        }
        if (liveAssistantSpeaking && !media) {
            return if (gate.isBlocked) ByteArray(pcm.size) else pcm
        }
        val out: LiveOwnerGate.Output
        synchronized(liveLock) {
            out = gate.process(pcm, media)
        }
        if (out.blockedChanged) {
            try {
                listener?.invoke(out.blocked)
            } catch (_: Throwable) {
            }
        }
        return out.pcm
    }

    private fun onLiveVerdict(owner: Boolean, similarity: Float) {
        val now = SystemClock.elapsedRealtime()
        synchronized(liveLock) {
            liveLastLabel = if (owner) "owner" else "other"
            liveLastSim = similarity
            liveLastAt = now
            if (owner) liveLastOwnerAt = now
        }
    }

    fun lastVerdictText(): String {
        synchronized(liveLock) {
            val label = when (liveLastLabel) {
                "owner" -> "owner"
                "other" -> "owner nahi"
                else -> "koi awaaz nahi"
            }
            return if (liveLastSim >= 0f) "$label (${(liveLastSim * 100).toInt()}%)" else label
        }
    }

    /**
     * Returns a ready-to-send tool error when Voice Guardian blocks this tool,
     * or null when the tool may run.
     */
    fun gateTool(ctx: Context, tool: String): JSONObject? {
        if (tool !in SENSITIVE_TOOLS) return null
        if (!Prefs.voiceGuardianEnabled(ctx)) return null
        if (profile(ctx)?.ready != true) return null
        val now = SystemClock.elapsedRealtime()
        val label: String
        val similarity: Float
        val lastAt: Long
        val ownerAt: Long
        val gated: Boolean
        synchronized(liveLock) {
            gated = liveSessionActive && liveVoiceMode
            label = liveLastLabel
            similarity = liveLastSim
            lastAt = liveLastAt
            ownerAt = liveLastOwnerAt
        }
        if (!gated) return null
        if (label == "owner" && now - ownerAt <= OWNER_TRUST_MS) return null
        val why = if (label == "other" && now - lastAt < 90_000L) {
            "samne wali awaaz owner ki nahi lag rahi" +
                (if (similarity >= 0f) " (match ${(similarity * 100).toInt()}%)" else "")
        } else {
            "owner ki awaaz abhi verify nahi hui"
        }
        return JSONObject()
            .put("ok", false)
            .put("voice_guardian_blocked", true)
            .put(
                "error",
                "[Voice Guardian] $why — isliye '$tool' block kiya gaya. " +
                    "User se ek line me bolo: 'Voice Guardian on hai — ye sensitive kaam sirf owner ki awaaz me hoga; " +
                    "apni awaaz me dobara bolo (ya chat me likho).' Dobara khud try mat karo."
            )
    }

    // ---------- Tool ----------

    private fun okText(text: String): JSONObject = JSONObject().put("ok", true).put("result", text)
    private fun failText(message: String): JSONObject = JSONObject().put("ok", false).put("error", message)

    fun tool(ctx: Context, args: JSONObject): JSONObject {
        val action = args.optString("action", "status").trim().lowercase().ifEmpty { "status" }
        return when (action) {
            "status" -> {
                val p = profile(ctx)
                val enabled = enabled(ctx)
                val away = awayArmed(ctx)
                val access = try { NovaAccessibilityService.isEnabled(ctx) } catch (_: Throwable) { false }
                val thr = effectiveThreshold(ctx, p)
                val sb = StringBuilder()
                sb.append("Voice Guardian: ").append(if (enabled) "ON" else "OFF")
                sb.append("\nOwner voice: ").append(
                    if (p == null) "save nahi hui" else "saved (${p.sampleCount}/$MAX_SAMPLES samples)"
                )
                sb.append("\nAway Mode: ").append(if (away) "ARMED" else "OFF")
                sb.append("\nSensitivity: ").append(sensitivityName(Prefs.voiceGuardianSensitivity(ctx)))
                if (thr != null) sb.append(" (threshold ${(thr * 100).toInt()}%)")
                sb.append("\nAccessibility (lock ke liye): ").append(if (access) "ON" else "OFF")
                sb.append("\nMic permission: ").append(if (micGranted(ctx)) "ON" else "OFF")
                sb.append("\nLast voice: ").append(lastVerdictText())
                okText(sb.toString())
                    .put("enabled", enabled)
                    .put("owner_enrolled", p?.ready == true)
                    .put("samples", p?.sampleCount ?: 0)
                    .put("away_armed", away)
                    .put("accessibility", access)
                    .put("threshold", thr?.toDouble() ?: 0.0)
            }
            "on" -> {
                val err = setEnabled(ctx, true)
                if (err != null) failText(err) else okText(
                    "Voice Guardian ON hai — sensitive tools sirf owner ki verified awaaz me chalenge (voice session me)."
                )
            }
            "off" -> {
                setEnabled(ctx, false)
                okText("Voice Guardian OFF — Away Mode bhi band hai.")
            }
            "away_on" -> {
                val err = armAway(ctx)
                if (err != null) {
                    val needsAccess = err.contains("Accessibility", ignoreCase = true)
                    val res = JSONObject().put("ok", false).put("error", err)
                    if (needsAccess) res.put("needs_accessibility", true)
                    res
                } else {
                    okText(
                        "Away Mode ARMED hai — phone ke paas anjaan awaaz par warning beep hogi aur 5 second me phone lock ho jayega. " +
                            "Band karne ke liye 'away mode off' bolo ya Settings > Connectors & Sync > Voice Guardian me switch off karo."
                    )
                }
            }
            "away_off" -> {
                disarmAway(ctx)
                okText("Away Mode OFF — Voice Guardian monitoring band hai.")
            }
            else -> failText("Unknown action '$action'. Use status, on, off, away_on or away_off.")
        }
    }
}

/**
 * Single mic owner switch between Voice Guardian monitoring and a live Nova
 * voice session / enrollment recording.
 */
object GuardianAudioGate {
    private val lock = java.lang.Object()
    @Volatile
    private var sessionHold = false
    @Volatile
    private var monitorRecording = false

    fun isHeld(): Boolean = sessionHold

    fun pauseForSession() {
        synchronized(lock) {
            sessionHold = true
            val deadline = System.currentTimeMillis() + 900
            while (monitorRecording && System.currentTimeMillis() < deadline) {
                try {
                    lock.wait(40)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }
    }

    fun resumeAfterSession() {
        synchronized(lock) {
            sessionHold = false
            lock.notifyAll()
        }
    }

    internal fun setMonitorRecording(value: Boolean) {
        synchronized(lock) {
            monitorRecording = value
            if (!value) lock.notifyAll()
        }
    }
}
