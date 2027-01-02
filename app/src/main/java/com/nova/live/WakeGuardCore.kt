package com.nova.live

/**
 * Pure Kotlin wake/live voice guarding:
 * - media playback pause with a short quiet window
 * - owner voiceprint verdict for wake phrases
 * - rolling PCM buffer for the current wake utterance
 * - live-session owner gate wrapper around [StreamingVoiceAnalyzer]
 */
object WakeGuardCore {
    const val MEDIA_CLEAR_MS = 1200L
    const val MEDIA_POLL_MS = 500L
    const val VOICE_UNCERTAIN_BAND = 0.05f

    enum class OwnerVerdict { OWNER, OTHER, UNKNOWN, DISABLED }

    data class MediaState(
        val mediaPlaying: Boolean = false,
        val quietSince: Long = -1L
    )

    data class MediaDecision(
        val detect: Boolean,
        val changed: Boolean,
        val state: MediaState
    )

    fun media(now: Long, mediaPlaying: Boolean, state: MediaState): MediaDecision {
        if (mediaPlaying) {
            return if (state.mediaPlaying) {
                MediaDecision(false, false, state.copy(quietSince = now))
            } else {
                MediaDecision(false, true, MediaState(true, now))
            }
        }
        if (state.mediaPlaying) {
            return MediaDecision(false, true, state.copy(mediaPlaying = false))
        }
        if (state.quietSince < 0L) {
            return MediaDecision(true, false, state)
        }
        val quiet = now - state.quietSince
        return if (quiet >= MEDIA_CLEAR_MS) {
            MediaDecision(true, false, state.copy(quietSince = -1L))
        } else {
            MediaDecision(false, false, state)
        }
    }

    fun ownerVerdict(
        ownerOnly: Boolean,
        enrolled: List<FloatArray>,
        threshold: Float?,
        pcm: ByteArray
    ): OwnerVerdict {
        if (!ownerOnly) return OwnerVerdict.DISABLED
        if (enrolled.isEmpty() || threshold == null) return OwnerVerdict.UNKNOWN
        val embedding = VoiceprintCore.extractEmbedding(pcm) ?: return OwnerVerdict.UNKNOWN
        val score = VoiceprintCore.matchScore(enrolled, embedding)
        if (score < 0f) return OwnerVerdict.UNKNOWN
        return when {
            score >= threshold -> OwnerVerdict.OWNER
            score <= threshold - VOICE_UNCERTAIN_BAND -> OwnerVerdict.OTHER
            else -> OwnerVerdict.UNKNOWN
        }
    }

    fun accept(mediaPlaying: Boolean, verdict: OwnerVerdict): Boolean {
        if (mediaPlaying) return false
        return verdict == OwnerVerdict.OWNER || verdict == OwnerVerdict.DISABLED
    }
}

/**
 * Fixed-capacity rolling PCM buffer keeping the last [capacity] bytes.
 */
class PcmRing(val capacity: Int) {
    init {
        require(capacity > 0) { "capacity must be positive" }
    }

    private val buf = ByteArray(capacity)
    private var start = 0
    private var size = 0

    val byteCount: Int
        get() = size

    fun clear() {
        start = 0
        size = 0
    }

    fun append(bytes: ByteArray) {
        append(bytes, bytes.size)
    }

    fun append(bytes: ByteArray, length: Int) {
        val n = length.coerceIn(0, bytes.size)
        if (n == 0) return
        if (n >= capacity) {
            System.arraycopy(bytes, n - capacity, buf, 0, capacity)
            start = 0
            size = capacity
            return
        }
        for (i in 0 until n) {
            val b = bytes[i]
            val pos = (start + size) % capacity
            buf[pos] = b
            if (size < capacity) {
                size++
            } else {
                start = (start + 1) % capacity
            }
        }
    }

    fun toByteArray(): ByteArray {
        if (size == 0) return ByteArray(0)
        val out = ByteArray(size)
        val first = minOf(size, capacity - start)
        System.arraycopy(buf, start, out, 0, first)
        if (first < size) {
            System.arraycopy(buf, 0, out, first, size - first)
        }
        return out
    }

    fun copyTo(out: ByteArray, outOffset: Int) {
        val n = minOf(out.size - outOffset, size)
        if (n <= 0) return
        val first = minOf(n, capacity - start)
        System.arraycopy(buf, start, out, outOffset, first)
        if (first < n) {
            System.arraycopy(buf, 0, out, outOffset + first, n - first)
        }
    }
}

/**
 * Owner-voice gate for a live voice session. Starts unblocked (the session
 * was started by the owner). When the analyzer reports a non-owner voice the
 * gate blocks the uplink to Gemini, keeps the mic audio buffered for a short
 * while and flushes it once the owner starts speaking again.
 */
class LiveOwnerGate(
    private val ownerOnly: Boolean,
    enrolled: List<FloatArray>,
    threshold: Float,
    private val onVerdict: (Boolean, Float) -> Unit = { _, _ -> }
) {
    companion object {
        const val MAX_PENDING_MS = 2000
        const val PENDING_SILENCE_RESET_MS = 400
        const val PENDING_SILENCE_RMS = 0.010f
    }

    private val analyzer: StreamingVoiceAnalyzer? = if (enrolled.isNotEmpty()) {
        StreamingVoiceAnalyzer(enrolled, threshold) { owner, similarity ->
            handleVerdict(owner, similarity)
        }
    } else {
        null
    }

    private val pending = ArrayDeque<ByteArray>()
    private var pendingBytes = 0
    private var silentBytes = 0
    private var blocked = false
    private var emittedOwner = false
    private var emittedOther = false
    private var lastMedia = false

    data class Output(
        val pcm: ByteArray,
        val blocked: Boolean,
        val blockedChanged: Boolean
    )

    val isBlocked: Boolean
        get() = blocked

    fun updateProfile(enrolled: List<FloatArray>, threshold: Float) {
        analyzer?.updateProfile(enrolled, threshold)
    }

    fun setAssistantSpeaking(speaking: Boolean) {
        analyzer?.reset()
        clearPending()
        emittedOwner = false
        emittedOther = false
        silentBytes = 0
    }

    fun process(pcm: ByteArray, mediaPlaying: Boolean): Output {
        if (mediaPlaying) {
            if (!lastMedia) {
                analyzer?.reset()
                clearPending()
                silentBytes = 0
            }
            lastMedia = true
            emittedOwner = false
            emittedOther = false
            return Output(ByteArray(pcm.size), blocked, false)
        }
        lastMedia = false
        val analyzer = this.analyzer ?: return Output(pcm, false, false)

        val wasBlocked = blocked
        emittedOwner = false
        emittedOther = false
        if (ownerOnly && blocked) {
            appendPending(pcm)
            trackPendingSilence(pcm)
        }
        analyzer.pushPcm(pcm)

        var result: ByteArray
        if (!ownerOnly) {
            result = pcm
        } else if (wasBlocked) {
            if (!blocked && emittedOwner) {
                result = flushPending(pcm.size)
            } else if (blocked) {
                result = ByteArray(pcm.size)
            } else {
                result = flushPending(pcm.size)
            }
        } else {
            if (blocked) {
                clearPending()
                result = ByteArray(pcm.size)
            } else {
                result = pcm
            }
        }
        val changed = wasBlocked != blocked
        if (!ownerOnly) {
            // Blocking is disabled; still avoid reporting change from media reset.
            return Output(result, false, false)
        }
        return Output(result, blocked, changed)
    }

    private fun handleVerdict(owner: Boolean, similarity: Float) {
        onVerdict(owner, similarity)
        if (!ownerOnly) return
        if (owner) {
            emittedOwner = true
            blocked = false
        } else {
            emittedOther = true
            blocked = true
            clearPending()
        }
    }

    private fun appendPending(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        val copy = pcm.copyOf()
        pending.addLast(copy)
        pendingBytes += copy.size
        val maxBytes = VoiceprintCore.SAMPLE_RATE * 2 * MAX_PENDING_MS / 1000
        while (pendingBytes > maxBytes && pending.isNotEmpty()) {
            pendingBytes -= pending.removeFirst().size
        }
    }

    private fun trackPendingSilence(pcm: ByteArray) {
        if (pcm.isEmpty()) return
        val rms = WakeBatteryCore.rms(pcm, pcm.size)
        if (rms < PENDING_SILENCE_RMS) {
            silentBytes += pcm.size
            val resetBytes = VoiceprintCore.SAMPLE_RATE * 2 * PENDING_SILENCE_RESET_MS / 1000
            if (silentBytes >= resetBytes) clearPending()
        } else {
            silentBytes = 0
        }
    }

    private fun clearPending() {
        pending.clear()
        pendingBytes = 0
        silentBytes = 0
    }

    private fun flushPending(minSize: Int): ByteArray {
        if (pendingBytes <= 0) return ByteArray(minSize)
        val out = ByteArray(pendingBytes)
        var off = 0
        for (chunk in pending) {
            System.arraycopy(chunk, 0, out, off, chunk.size)
            off += chunk.size
        }
        pending.clear()
        pendingBytes = 0
        silentBytes = 0
        return out
    }
}
