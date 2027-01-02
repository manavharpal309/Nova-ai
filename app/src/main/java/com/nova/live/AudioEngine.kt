package com.nova.live

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.os.SystemClock
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.sqrt

class AudioEngine(
    private val onMicChunk: (ByteArray) -> Unit,
    private val onMicLevel: (Float) -> Unit,
    private val onPlayLevel: (Float) -> Unit,
    private val onPlayingChanged: (Boolean) -> Unit,
    private val onProblem: (String) -> Unit = {},
    private val onMicState: (Boolean) -> Unit = {}
) {

    companion object {
        const val IN_RATE = 16000
        const val OUT_RATE = 24000
        private const val MIC_CHUNK_BYTES = 640 // 20ms @ 16kHz mono 16-bit
        private const val OUT_BUF_BYTES = 48000 // 1s @ 24kHz mono 16-bit

        @Volatile
        var lastCushionMs: Int = LatencyCore.cushionMs(LatencyCore.START_PREBUFFER_BYTES)
            private set
        private const val ECHO_TAIL_MS = 500L
        private const val INTERRUPT_TAIL_MS = 80L
        private const val PLAY_IDLE_MS = 1400L
        private const val BARGE_IN_LEVEL = 0.14f
        private const val BARGE_IN_MARGIN = 0.08f
        private const val BARGE_IN_RATIO = 2.5f
        private const val BARGE_IN_FRAMES = 5
        private const val BARGE_IN_WARMUP_MS = 350L
        private const val BARGE_HOLD_MS = 350L
    }

    private val running = AtomicBoolean(false)
    private val speaking = AtomicBoolean(false)
    private val muted = AtomicBoolean(false)
    private val bargeIn = AtomicBoolean(false)
    private val micActive = AtomicBoolean(false)
    @Volatile
    private var boost = 1f
    @Volatile
    private var gateUntil = 0L
    @Volatile
    private var playLevel = 0f
    @Volatile
    private var speakingSince = 0L
    @Volatile
    private var bargeFrames = 0
    @Volatile
    private var bargeActive = false
    @Volatile
    private var bargeHoldUntil = 0L
    @Volatile
    private var flushEpoch = 0
    @Volatile
    private var noiseGuard = true
    @Volatile
    private var outputBlocked = false
    @Volatile
    private var suppressor: NoiseSuppressor? = null
    private var gate = VoiceGateCore.State()
    private var recordThread: Thread? = null
    private var playThread: Thread? = null
    @Volatile private var record: AudioRecord? = null
    @Volatile private var track: AudioTrack? = null
    private val playQueue = LinkedBlockingQueue<ByteArray>()
    private val silentChunk = ByteArray(MIC_CHUNK_BYTES)

    val isMicActive: Boolean
        get() = micActive.get()

    fun start() {
        if (!running.compareAndSet(false, true)) return
        outputBlocked = false
        gateUntil = 0L
        bargeHoldUntil = 0L
        gate = VoiceGateCore.State()
        startRecording()
        startPlayback()
    }

    fun stop() {
        if (!running.compareAndSet(true, false)) return
        outputBlocked = false
        gateUntil = 0L
        bargeHoldUntil = 0L
        flushEpoch++
        playQueue.clear()
        try {
            record?.stop()
        } catch (_: Exception) {
        }
        recordThread?.interrupt()
        playThread?.interrupt()
        try {
            recordThread?.join(900)
        } catch (_: Exception) {
        }
        try {
            playThread?.join(900)
        } catch (_: Exception) {
        }
        recordThread = null
        playThread = null
        record = null
        track = null
        markSpeakingEnded(0L)
        playLevel = 0f
        bargeFrames = 0
        bargeActive = false
        micActive.set(false)
        onMicState(false)
        onMicLevel(0f)
        onPlayLevel(0f)
    }

    fun queuePcm(pcm: ByteArray) {
        if (pcm.size < 2) return
        if (outputBlocked) return
        if (speaking.compareAndSet(false, true)) {
            speakingSince = SystemClock.elapsedRealtime()
            bargeFrames = 0
            bargeActive = false
            bargeHoldUntil = 0L
            onPlayingChanged(true)
        }
        var sum = 0.0
        var i = 0
        val samples = pcm.size / 2
        while (i + 1 < pcm.size) {
            val s = ((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)).toShort().toInt()
            sum += s.toDouble() * s
            i += 2
        }
        if (samples > 0) {
            val rms = (sqrt(sum / samples) / 32768.0).toFloat().coerceIn(0f, 1f)
            playLevel = max(rms, playLevel * 0.94f)
            onPlayLevel(rms)
        }
        playQueue.offer(pcm)
    }

    val isSpeaking: Boolean
        get() = speaking.get()

    fun setMuted(value: Boolean) {
        muted.set(value)
        if (value) onMicLevel(0f)
    }

    fun setBargeInEnabled(value: Boolean) {
        bargeIn.set(value)
        if (!value) {
            bargeFrames = 0
            bargeActive = false
        }
    }

    fun setNoiseGuard(enabled: Boolean) {
        noiseGuard = enabled
        try {
            suppressor?.enabled = enabled
        } catch (_: Exception) {
        }
        if (!enabled) gate = VoiceGateCore.State()
    }

    fun setBoost(value: Float) {
        boost = value.coerceIn(0.5f, 2.5f)
    }

    fun interruptPlayback() {
        flushEpoch++
        playQueue.clear()
        markSpeakingEnded(INTERRUPT_TAIL_MS)
        flushTrack()
    }

    fun setOutputBlocked(value: Boolean) {
        if (outputBlocked == value) return
        outputBlocked = value
        if (value) {
            flushEpoch++
            playQueue.clear()
            markSpeakingEnded(0L)
            flushTrack()
        }
    }

    private fun markSpeakingEnded(tailMs: Long = ECHO_TAIL_MS) {
        if (speaking.compareAndSet(true, false)) {
            gateUntil = if (tailMs > 0) SystemClock.elapsedRealtime() + tailMs else 0L
            playLevel = 0f
            bargeFrames = 0
            bargeActive = false
            bargeHoldUntil = 0L
            onPlayingChanged(false)
        }
    }

    private fun flushTrack() {
        track?.let {
            try {
                it.pause()
                it.flush()
                it.play()
            } catch (_: Exception) {
            }
        }
    }

    private fun amplified(data: ByteArray, gain: Float): ByteArray {
        val out = ByteArray(data.size)
        var i = 0
        while (i + 1 < data.size) {
            val sample = ((data[i].toInt() and 0xFF) or (data[i + 1].toInt() shl 8))
                .toShort().toInt()
            var scaled = (sample * gain).toInt()
            if (scaled > 32767) scaled = 32767
            if (scaled < -32768) scaled = -32768
            out[i] = (scaled and 0xFF).toByte()
            out[i + 1] = ((scaled shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    private fun sleepQuietly(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
        }
    }

    private fun setMicActive(value: Boolean) {
        if (micActive.getAndSet(value) != value) onMicState(value)
    }

    @SuppressLint("MissingPermission")
    private fun startRecording() {
        recordThread = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            var attempts = 0
            while (running.get()) {
                val minBuf = AudioRecord.getMinBufferSize(
                    IN_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                val bufSize = max(minBuf, MIC_CHUNK_BYTES * 4) * 2
                var rec: AudioRecord? = null
                var fail: String? = null
                try {
                    rec = AudioRecord(
                        MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                        IN_RATE,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufSize
                    )
                } catch (t: Throwable) {
                    fail = t.message ?: t.javaClass.simpleName
                }
                if (rec != null && rec.state != AudioRecord.STATE_INITIALIZED) {
                    try {
                        rec.release()
                    } catch (_: Exception) {
                    }
                    rec = null
                    fail = fail ?: "AudioRecord initialize nahi hua"
                }
                if (rec == null) {
                    attempts++
                    setMicActive(false)
                    onProblem("Mic start fail: ${fail ?: "mic busy ya permission nahi"}")
                    if (!running.get()) break
                    sleepQuietly(if (attempts < 3) 400L else 1800L)
                    continue
                }
                var started = false
                try {
                    rec.startRecording()
                    started = rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
                } catch (t: Throwable) {
                    fail = t.message ?: t.javaClass.simpleName
                }
                if (!started) {
                    try {
                        rec.release()
                    } catch (_: Exception) {
                    }
                    attempts++
                    setMicActive(false)
                    onProblem("Mic recording start fail: ${fail ?: "start nahi hua"}")
                    if (!running.get()) break
                    sleepQuietly(if (attempts < 3) 500L else 1800L)
                    continue
                }
                record = rec

                var aec: AcousticEchoCanceler? = null
                var ns: NoiseSuppressor? = null
                try {
                    if (AcousticEchoCanceler.isAvailable()) {
                        aec = AcousticEchoCanceler.create(rec.audioSessionId)
                        aec?.enabled = true
                    }
                } catch (_: Exception) {
                }
                try {
                    if (noiseGuard && NoiseSuppressor.isAvailable()) {
                        ns = NoiseSuppressor.create(rec.audioSessionId)
                        ns?.enabled = true
                        suppressor = ns
                    }
                } catch (_: Exception) {
                }

                attempts = 0
                var readErrors = 0
                var micAnnounced = false
                val buf = ByteArray(MIC_CHUNK_BYTES)

                while (running.get()) {
                    val n = try {
                        rec.read(buf, 0, buf.size)
                    } catch (t: Throwable) {
                        onProblem("Mic read fail: ${t.message ?: t.javaClass.simpleName}")
                        -1
                    }
                    if (n > 0) {
                        readErrors = 0
                        if (!micAnnounced) {
                            micAnnounced = true
                            setMicActive(true)
                        }
                        val chunk = if (n == buf.size) buf.copyOf() else buf.copyOf(n)
                        var sum = 0.0
                        var i = 0
                        while (i + 1 < n) {
                            val s = ((chunk[i].toInt() and 0xFF) or (chunk[i + 1].toInt() shl 8)).toShort().toInt()
                            sum += s.toDouble() * s
                            i += 2
                        }
                        val level = if (n >= 2) {
                            (sqrt(sum / (n / 2)) / 32768.0).toFloat().coerceIn(0f, 1f)
                        } else {
                            0f
                        }
                        val now = SystemClock.elapsedRealtime()
                        val modelSpeaking = speaking.get()
                        val inEchoTail = now < gateUntil
                        val silent = if (n == silentChunk.size) silentChunk else ByteArray(n)
                        if (muted.get()) {
                            onMicLevel(0f)
                            onMicChunk(silent)
                        } else if (modelSpeaking) {
                            val echoGate = max(
                                BARGE_IN_LEVEL,
                                playLevel * BARGE_IN_RATIO + BARGE_IN_MARGIN
                            )
                            val warmup = now - speakingSince < BARGE_IN_WARMUP_MS
                            var forward = false
                            if (bargeIn.get() && !warmup) {
                                if (!bargeActive) {
                                    if (level >= echoGate) {
                                        bargeFrames++
                                        if (bargeFrames >= BARGE_IN_FRAMES) {
                                            bargeActive = true
                                            bargeHoldUntil = now + BARGE_HOLD_MS
                                        }
                                    } else {
                                        bargeFrames = 0
                                    }
                                } else if (level >= echoGate * 0.6f) {
                                    bargeHoldUntil = now + BARGE_HOLD_MS
                                }
                                if (bargeActive && now > bargeHoldUntil) {
                                    bargeActive = false
                                    bargeFrames = 0
                                }
                                forward = bargeActive
                            } else {
                                bargeFrames = 0
                                bargeActive = false
                                bargeHoldUntil = 0L
                            }
                            if (forward) {
                                onMicLevel(level)
                                onMicChunk(chunk)
                            } else {
                                onMicLevel(0f)
                                onMicChunk(silent)
                            }
                        } else if (inEchoTail) {
                            onMicLevel(0f)
                            onMicChunk(silent)
                        } else if (noiseGuard) {
                            val decision = VoiceGateCore.decide(level, now, gate)
                            gate = decision.state
                            if (decision.forward) {
                                onMicLevel(level)
                                onMicChunk(chunk)
                            } else {
                                onMicLevel(0f)
                                onMicChunk(silent)
                            }
                        } else {
                            onMicLevel(level)
                            onMicChunk(chunk)
                        }
                    } else {
                        if (!running.get()) break
                        readErrors++
                        if (readErrors == 8) {
                            setMicActive(false)
                            onProblem("Mic se audio nahi aa raha (error $n)")
                        }
                        if (readErrors > 40) break
                        sleepQuietly(20L)
                    }
                }

                setMicActive(false)
                try {
                    rec.stop()
                } catch (_: Exception) {
                }
                try {
                    rec.release()
                } catch (_: Exception) {
                }
                try {
                    aec?.release()
                } catch (_: Exception) {
                }
                try {
                    ns?.release()
                } catch (_: Exception) {
                }
                if (suppressor === ns) suppressor = null
                record = null
                if (running.get()) sleepQuietly(300L)
            }
            setMicActive(false)
            onMicLevel(0f)
        }.apply {
            name = "nova-mic"
            start()
        }
    }

    private fun writeChunk(tr: AudioTrack, chunk: ByteArray, carry: Byte?, epoch: Int): Byte? {
        var data = chunk
        var odd = carry
        odd?.let {
            data = byteArrayOf(it) + data
            odd = null
        }
        if (data.size % 2 != 0) {
            odd = data.last()
            data = data.copyOf(data.size - 1)
        }
        if (data.isNotEmpty()) {
            val gain = boost
            if (gain != 1f) data = amplified(data, gain)
            var off = 0
            while (off < data.size && running.get() && epoch == flushEpoch) {
                val written = try {
                    tr.write(data, off, data.size - off)
                } catch (_: Exception) {
                    -1
                }
                if (written <= 0) break
                off += written
            }
        }
        return odd
    }

    private fun startPlayback() {
        playThread = Thread {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val outMin = AudioTrack.getMinBufferSize(
                OUT_RATE,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val tr = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(OUT_RATE)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(max(outMin * 2, OUT_BUF_BYTES))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } catch (_: Exception) {
                null
            }
            if (tr == null) {
                running.set(false)
                micActive.set(false)
                onMicState(false)
                onProblem("Audio output start fail (AudioTrack init nahi hua)")
                onPlayingChanged(false)
                return@Thread
            }
            track = tr
            try {
                tr.play()
            } catch (_: Exception) {
            }

            var odd: Byte? = null
            var primed = false
            var cushion = LatencyCore.State()
            lastCushionMs = LatencyCore.cushionMs(cushion.bytes)
            val prebuf = ArrayList<ByteArray>()
            try {
                while (running.get()) {
                    val epoch = flushEpoch
                    if (!primed) {
                        val first = try {
                            playQueue.poll(PLAY_IDLE_MS, TimeUnit.MILLISECONDS)
                        } catch (_: InterruptedException) {
                            break
                        }
                        if (first == null) {
                            markSpeakingEnded()
                            continue
                        }
                        if (epoch != flushEpoch) continue
                        prebuf.clear()
                        prebuf.add(first)
                        var bytes = first.size
                        val primeStart = SystemClock.elapsedRealtime()
                        while (running.get() && epoch == flushEpoch && bytes < cushion.bytes &&
                            SystemClock.elapsedRealtime() - primeStart < LatencyCore.MAX_WAIT_MS
                        ) {
                            val more = try {
                                playQueue.poll(15, TimeUnit.MILLISECONDS)
                            } catch (_: InterruptedException) {
                                null
                            }
                            if (more != null) {
                                prebuf.add(more)
                                bytes += more.size
                            }
                        }
                        for (part in prebuf) {
                            if (epoch != flushEpoch) break
                            odd = writeChunk(tr, part, odd, epoch)
                        }
                        prebuf.clear()
                        if (epoch != flushEpoch) {
                            odd = null
                            primed = false
                            continue
                        }
                        primed = true
                        continue
                    }
                    val waitStart = SystemClock.elapsedRealtime()
                    val chunk = try {
                        playQueue.poll(PLAY_IDLE_MS, TimeUnit.MILLISECONDS)
                    } catch (_: InterruptedException) {
                        break
                    }
                    val waitedMs = SystemClock.elapsedRealtime() - waitStart
                    if (chunk == null) {
                        primed = false
                        cushion = LatencyCore.onTurnEnd(cushion)
                        lastCushionMs = LatencyCore.cushionMs(cushion.bytes)
                        markSpeakingEnded()
                        continue
                    }
                    if (waitedMs >= LatencyCore.LATE_CHUNK_MS) {
                        cushion = LatencyCore.onLateChunk(cushion)
                        lastCushionMs = LatencyCore.cushionMs(cushion.bytes)
                    }
                    if (epoch != flushEpoch) {
                        primed = false
                        odd = null
                        continue
                    }
                    odd = writeChunk(tr, chunk, odd, epoch)
                    if (epoch != flushEpoch) {
                        primed = false
                        odd = null
                    }
                }
            } finally {
                markSpeakingEnded()
                try {
                    tr.pause()
                } catch (_: Exception) {
                }
                try {
                    tr.flush()
                } catch (_: Exception) {
                }
                try {
                    tr.release()
                } catch (_: Exception) {
                }
                track = null
            }
        }.apply {
            name = "nova-audio"
            start()
        }
    }
}
