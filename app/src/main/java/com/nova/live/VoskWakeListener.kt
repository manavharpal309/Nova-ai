package com.nova.live

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File

class VoskWakeListener(
    private val context: Context,
    private val onWake: (String, Boolean) -> Unit,
    private val onUnavailable: (String) -> Unit,
    private val onReady: () -> Unit = {}
) {

    companion object {
        private const val SAMPLE_RATE = 16000
        private const val CHUNK_BYTES = 3200 // 100ms @ 16kHz mono 16-bit
        private const val READ_ERROR_LIMIT = 5
        private const val PEAK_WINDOW_MS = 2500L
        private const val MIN_WAKE_PEAK_RMS = 0.010f
    }

    @Volatile
    private var active = false

    @Volatile
    private var thread: Thread? = null

    @Volatile
    private var record: AudioRecord? = null

    @Volatile
    private var model: Model? = null

    @Volatile
    private var recognizer: Recognizer? = null

    val isActive: Boolean
        get() = active

    fun start(
        modelDir: File,
        wakeWord: String,
        sensitivity: Int,
        batterySaver: Boolean = true,
        ownerProfile: List<FloatArray> = emptyList(),
        ownerThreshold: Float? = null,
        ownerOnly: Boolean = false,
        mediaGuard: Boolean = true
    ) {
        if (active) return
        active = true
        val t = Thread({
            runLoop(
                modelDir,
                wakeWord.trim().ifEmpty { "nova" },
                sensitivity.coerceIn(0, 2),
                batterySaver,
                ownerProfile,
                ownerThreshold,
                ownerOnly,
                mediaGuard
            )
        }, "NovaVoskWake")
        thread = t
        t.start()
    }

    fun stop() {
        active = false
        try {
            record?.stop()
        } catch (_: Throwable) {
        }
        val t = thread
        if (t != null && t !== Thread.currentThread()) {
            t.interrupt()
            try {
                t.join(900)
            } catch (_: Throwable) {
            }
        }
        thread = null
    }

    @SuppressLint("MissingPermission")
    private fun runLoop(
        modelDir: File,
        wakeWord: String,
        sensitivity: Int,
        batterySaver: Boolean,
        ownerProfile: List<FloatArray>,
        ownerThreshold: Float?,
        ownerOnly: Boolean,
        mediaGuard: Boolean
    ) {
        var rec: AudioRecord? = null
        var mdl: Model? = null
        var recog: Recognizer? = null
        try {
            LibVosk.setLogLevel(LogLevel.WARNINGS)
            if (!active) return
            if (!modelDir.isDirectory) {
                fail("Wake model folder nahi mila")
                return
            }
            mdl = Model(modelDir.absolutePath)
            model = mdl
            if (!active) return
            val grammar = WakeGrammarCore.build(wakeWord)
            var grammarUsed = true
            recog = try {
                Recognizer(mdl, SAMPLE_RATE.toFloat(), grammar)
            } catch (_: Throwable) {
                grammarUsed = false
                Recognizer(mdl, SAMPLE_RATE.toFloat())
            }
            WakeTrace.started(grammarUsed, wakeWord)
            recognizer = recog
            if (!active) return
            rec = openRecord()
            if (rec == null) {
                fail("Mic start nahi ho paya wake ke liye")
                return
            }
            record = rec
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                fail("Mic recording state galat hai")
                return
            }
            if (!active) return
            onReady()

            val buffer = ByteArray(CHUNK_BYTES)
            val utterance = PcmRing(VoiceprintCore.SAMPLE_RATE * 2 * 6)
            var readErrors = 0
            var gate = WakeBatteryCore.State()
            var recentPeak = 0f
            var recentPeakAt = 0L
            var mediaState = WakeGuardCore.MediaState()
            var mediaBlocked = false
            var lastMediaCheck = 0L
            while (active) {
                val n = rec.read(buffer, 0, buffer.size)
                if (n < 0) {
                    if (++readErrors >= READ_ERROR_LIMIT) {
                        if (active) fail("Mic read error ($n)")
                        return
                    }
                    continue
                }
                if (n == 0) continue
                readErrors = 0
                if (!active) return
                val now = SystemClock.elapsedRealtime()
                if (mediaGuard && (lastMediaCheck == 0L || now - lastMediaCheck >= WakeGuardCore.MEDIA_POLL_MS)) {
                    lastMediaCheck = now
                    val decision = WakeGuardCore.media(
                        now,
                        VoiceGuardian.isMediaPlaying(context),
                        mediaState
                    )
                    mediaState = decision.state
                    if (!decision.detect) {
                        if (!mediaBlocked) {
                            mediaBlocked = true
                            try {
                                recog.reset()
                            } catch (_: Throwable) {
                            }
                            recentPeak = 0f
                            recentPeakAt = now
                            gate = WakeBatteryCore.State()
                            utterance.clear()
                        }
                        continue
                    }
                    mediaBlocked = false
                }
                val level = WakeBatteryCore.rms(buffer, n)
                if (now - recentPeakAt > PEAK_WINDOW_MS) {
                    recentPeak = level
                    recentPeakAt = now
                } else if (level > recentPeak) {
                    recentPeak = level
                    recentPeakAt = now
                }
                if (batterySaver) {
                    val decision = WakeBatteryCore.decide(level, now, gate)
                    gate = decision.state
                    if (decision.reset) {
                        try {
                            recog.reset()
                        } catch (_: Throwable) {
                        }
                        recentPeak = 0f
                        recentPeakAt = now
                        utterance.clear()
                    }
                    if (!decision.feed) continue
                }
                utterance.append(buffer, n)
                val endpoint = recog.acceptWaveForm(buffer, n)
                val json = if (endpoint) recog.result else recog.partialResult
                val text = extractText(json, endpoint)
                if (text.isNotBlank()) {
                    if (endpoint) WakeTrace.final(text) else WakeTrace.partial(text)
                    if (endpoint && CallRingState.isRinging(context)) {
                        val callAction = CallCommandCore.match(text)
                        if (callAction != null) {
                            val done = CallAnswerer.perform(context, callAction)
                            WakeTrace.reject(
                                if (done) "call-" + callAction.name.lowercase()
                                else "call-failed",
                                text
                            )
                            recentPeak = 0f
                            recentPeakAt = now
                            utterance.clear()
                            continue
                        }
                    }
                    val hit = WakeWordListener.matchWakeHit(text, wakeWord, sensitivity)
                    if (hit != null && recentPeak >= MIN_WAKE_PEAK_RMS &&
                        (hit.query.isNotEmpty() || endpoint)
                    ) {
                        val pcm = utterance.toByteArray()
                        val mediaNow = mediaGuard && VoiceGuardian.isMediaPlaying(context)
                        val verdict = if (ownerOnly) {
                            WakeGuardCore.ownerVerdict(true, ownerProfile, ownerThreshold, pcm)
                        } else {
                            WakeGuardCore.OwnerVerdict.DISABLED
                        }
                        if (WakeGuardCore.accept(mediaNow, verdict)) {
                            WakeTrace.hit(hit.query, hit.ultron, text)
                            fireWake(hit.query, hit.ultron)
                            return
                        }
                        val reason = when {
                            mediaNow -> "media"
                            verdict == WakeGuardCore.OwnerVerdict.OTHER -> "other-voice"
                            verdict == WakeGuardCore.OwnerVerdict.UNKNOWN -> "voice-unknown"
                            else -> "rejected"
                        }
                        WakeTrace.reject(reason, text)
                    }
                }
                if (endpoint) {
                    recentPeak = 0f
                    recentPeakAt = now
                    utterance.clear()
                }
            }
        } catch (t: Throwable) {
            if (active) {
                fail(t.message?.takeIf { it.isNotBlank() } ?: t.javaClass.simpleName)
            }
        } finally {
            try {
                rec?.stop()
            } catch (_: Throwable) {
            }
            try {
                rec?.release()
            } catch (_: Throwable) {
            }
            record = null
            try {
                recog?.close()
            } catch (_: Throwable) {
            }
            recognizer = null
            try {
                mdl?.close()
            } catch (_: Throwable) {
            }
            model = null
            active = false
            thread = null
        }
    }

    @SuppressLint("MissingPermission")
    private fun openRecord(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufSize = maxOf(minBuf, CHUNK_BYTES * 4)
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC
        )
        for (source in sources) {
            val ar = try {
                AudioRecord(
                    source,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufSize
                )
            } catch (_: Throwable) {
                null
            }
            if (ar != null && ar.state == AudioRecord.STATE_INITIALIZED) return ar
            try {
                ar?.release()
            } catch (_: Throwable) {
            }
        }
        return null
    }

    private fun extractText(json: String?, endpoint: Boolean): String {
        if (json.isNullOrBlank()) return ""
        return try {
            val obj = JSONObject(json)
            val raw = if (endpoint) obj.optString("text") else obj.optString("partial")
            raw.replace("[unk]", " ", ignoreCase = true)
                .replace(Regex("\\s+"), " ")
                .trim()
        } catch (_: Throwable) {
            ""
        }
    }

    private fun fireWake(query: String, ultron: Boolean) {
        if (!active) return
        active = false
        onWake(query, ultron)
    }

    private fun fail(message: String) {
        if (!active) return
        active = false
        onUnavailable(message)
    }
}
