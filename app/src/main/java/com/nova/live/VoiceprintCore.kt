package com.nova.live

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * On-device voiceprint maths: adaptive VAD, 24-band log-mel features and a
 * compact mean/std embedding per voiced utterance. Pure Kotlin so it can be
 * unit tested on the JVM.
 */
object VoiceprintCore {
    const val SAMPLE_RATE = 16000
    const val FRAME_SIZE = 512
    const val HOP_SIZE = 320
    const val FFT_SIZE = 512
    const val BANDS = 24
    const val EMBED_SIZE = BANDS * 2
    const val MIN_EMBED_FRAMES = 25
    const val EMIT_FRAMES = 45
    const val STD_WEIGHT = 0.2f
    const val MIN_BASE_THRESHOLD = 0.55f
    const val MAX_BASE_THRESHOLD = 0.90f
    const val SINGLE_BASE_THRESHOLD = 0.80f

    private const val LOW_HZ = 200.0
    private const val HIGH_HZ = 7600.0

    private val hamming = FloatArray(FRAME_SIZE) { i ->
        (0.54 - 0.46 * cos(2.0 * Math.PI * i / (FRAME_SIZE - 1))).toFloat()
    }

    private val bitRev = IntArray(FFT_SIZE).also { rev ->
        val bits = Integer.numberOfTrailingZeros(FFT_SIZE)
        for (i in 0 until FFT_SIZE) rev[i] = Integer.reverse(i) ushr (32 - bits)
    }
    private val cosTable = FloatArray(FFT_SIZE / 2) { cos(-2.0 * Math.PI * it / FFT_SIZE).toFloat() }
    private val sinTable = FloatArray(FFT_SIZE / 2) { sin(-2.0 * Math.PI * it / FFT_SIZE).toFloat() }

    private val melFilters: Array<FloatArray> by lazy { buildMelFilters() }

    private fun hzToMel(hz: Double): Double = 1127.0 * ln(1.0 + hz / 700.0)
    private fun melToHz(mel: Double): Double = 700.0 * (exp(mel / 1127.0) - 1.0)

    private fun buildMelFilters(): Array<FloatArray> {
        val bins = FFT_SIZE / 2 + 1
        val melLow = hzToMel(LOW_HZ)
        val melHigh = hzToMel(HIGH_HZ)
        val points = DoubleArray(BANDS + 2) { i ->
            melToHz(melLow + (melHigh - melLow) * i / (BANDS + 1))
        }
        val filters = Array(BANDS) { FloatArray(bins) }
        for (b in 0 until BANDS) {
            val left = points[b]
            val center = points[b + 1]
            val right = points[b + 2]
            for (bin in 0 until bins) {
                val hz = bin.toDouble() * SAMPLE_RATE / FFT_SIZE
                val weight = when {
                    hz <= left || hz >= right -> 0.0
                    hz <= center -> (hz - left) / (center - left)
                    else -> (right - hz) / (right - center)
                }
                filters[b][bin] = weight.toFloat()
            }
        }
        return filters
    }

    fun pcmToShorts(bytes: ByteArray): ShortArray {
        val count = bytes.size / 2
        val out = ShortArray(count)
        var i = 0
        var j = 0
        while (j < count) {
            out[j] = ((bytes[i].toInt() and 0xFF) or (bytes[i + 1].toInt() shl 8)).toShort()
            i += 2
            j++
        }
        return out
    }

    fun frameRms(samples: ShortArray, offset: Int = 0): Float {
        var sum = 0.0
        for (i in 0 until FRAME_SIZE) {
            val idx = offset + i
            if (idx >= samples.size) break
            val s = samples[idx] / 32768.0
            sum += s * s
        }
        return sqrt(sum / FRAME_SIZE).toFloat()
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        for (i in 0 until FFT_SIZE) {
            val j = bitRev[i]
            if (j > i) {
                val tr = re[i]
                re[i] = re[j]
                re[j] = tr
                val ti = im[i]
                im[i] = im[j]
                im[j] = ti
            }
        }
        var len = 2
        while (len <= FFT_SIZE) {
            val half = len / 2
            val step = FFT_SIZE / len
            var base = 0
            while (base < FFT_SIZE) {
                var k = 0
                var tw = 0
                while (k < half) {
                    val wr = cosTable[tw]
                    val wi = sinTable[tw]
                    val ar = re[base + k + half]
                    val ai = im[base + k + half]
                    val tr = ar * wr - ai * wi
                    val ti = ar * wi + ai * wr
                    re[base + k + half] = re[base + k] - tr
                    im[base + k + half] = im[base + k] - ti
                    re[base + k] += tr
                    im[base + k] += ti
                    k++
                    tw += step
                }
                base += len
            }
            len = len shl 1
        }
    }

    fun logMel(frame: ShortArray, offset: Int = 0): FloatArray {
        val re = FloatArray(FFT_SIZE)
        val im = FloatArray(FFT_SIZE)
        for (i in 0 until FRAME_SIZE) {
            val idx = offset + i
            val sample = if (idx < frame.size) frame[idx] / 32768f else 0f
            re[i] = sample * hamming[i]
        }
        fft(re, im)
        val power = FloatArray(FFT_SIZE / 2 + 1)
        for (bin in power.indices) {
            val r = re[bin]
            val i2 = im[bin]
            power[bin] = r * r + i2 * i2
        }
        val out = FloatArray(BANDS)
        for (b in 0 until BANDS) {
            val filt = melFilters[b]
            var energy = 0.0
            for (bin in filt.indices) energy += power[bin] * filt[bin]
            out[b] = ln(energy + 1e-10).toFloat()
        }
        return out
    }

    fun normalize(vector: FloatArray): FloatArray {
        var mean = 0f
        for (v in vector) mean += v
        mean /= vector.size
        var norm = 0.0
        for (i in vector.indices) {
            val x = vector[i] - mean
            vector[i] = x
            norm += x * x
        }
        if (norm < 1e-12) return FloatArray(vector.size)
        val inv = (1.0 / sqrt(norm)).toFloat()
        for (i in vector.indices) vector[i] *= inv
        return vector
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size || a.isEmpty()) return 0f
        var dot = 0.0
        for (i in a.indices) dot += a[i] * b[i]
        return dot.toFloat().coerceIn(-1f, 1f)
    }

    fun isUsable(embedding: FloatArray?): Boolean {
        if (embedding == null || embedding.isEmpty()) return false
        var energy = 0.0
        for (v in embedding) energy += v * v
        return energy > 1e-6
    }

    fun minPairSimilarity(enrolled: List<FloatArray>): Float {
        if (enrolled.size < 2) return 1f
        var minPair = 1f
        for (i in enrolled.indices) {
            for (j in i + 1 until enrolled.size) {
                minPair = min(minPair, cosine(enrolled[i], enrolled[j]))
            }
        }
        return minPair
    }

    /**
     * Rewrites an embedding into the canonical V2 layout: the mean and std
     * halves are each centered and L2-normalized, then combined with
     * [STD_WEIGHT] and normalized again. This works for raw feature vectors,
     * legacy V1 embeddings (where the halves were only globally centered) and
     * already-canonical V2 embeddings (idempotent).
     */
    fun canonicalizeEmbedding(vector: FloatArray): FloatArray {
        if (vector.size != EMBED_SIZE) return vector
        val meanPart = FloatArray(BANDS) { vector[it] }
        val stdPart = FloatArray(BANDS) { vector[BANDS + it] }
        normalize(meanPart)
        normalize(stdPart)
        val out = FloatArray(EMBED_SIZE)
        for (b in 0 until BANDS) {
            out[b] = meanPart[b]
            out[BANDS + b] = stdPart[b] * STD_WEIGHT
        }
        return normalize(out)
    }

    fun baseThreshold(enrolled: List<FloatArray>): Float {
        if (enrolled.size < 2) return SINGLE_BASE_THRESHOLD
        val minPair = minPairSimilarity(enrolled)
        return (minPair - 0.10f).coerceIn(MIN_BASE_THRESHOLD, MAX_BASE_THRESHOLD)
    }

    fun effectiveThreshold(base: Float, sensitivity: Int): Float =
        (base + when (sensitivity) {
            0 -> -0.06f
            2 -> 0.06f
            else -> 0f
        }).coerceIn(0.45f, 0.95f)

    fun bestSimilarity(enrolled: List<FloatArray>, probe: FloatArray): Float {
        var best = -1f
        for (e in enrolled) best = max(best, cosine(e, probe))
        return best
    }

    fun matchScore(enrolled: List<FloatArray>, probe: FloatArray): Float {
        if (enrolled.isEmpty()) return -1f
        var best1 = -1f
        var best2 = -1f
        for (e in enrolled) {
            val s = cosine(e, probe)
            if (s > best1) {
                best2 = best1
                best1 = s
            } else if (s > best2) {
                best2 = s
            }
        }
        return if (enrolled.size >= 2 && best2 > -1f) (best1 + best2) / 2f else best1
    }

    fun extractEmbedding(pcm: ByteArray): FloatArray? {
        val samples = pcmToShorts(pcm)
        if (samples.size < FRAME_SIZE) return null
        val totalFrames = (samples.size - FRAME_SIZE) / HOP_SIZE + 1
        if (totalFrames <= 0) return null
        val energies = FloatArray(totalFrames) { f -> frameRms(samples, f * HOP_SIZE) }
        val sorted = energies.sortedArray()
        val noise = sorted[(totalFrames * 0.20).toInt().coerceIn(0, totalFrames - 1)]
        val threshold = max(0.012f, noise * 2.4f).coerceAtMost(0.12f)
        val acc = FrameAccumulator()
        for (f in 0 until totalFrames) {
            if (energies[f] >= threshold) {
                acc.add(logMel(samples, f * HOP_SIZE), energies[f])
            }
        }
        val embedding = acc.buildEmbedding(MIN_EMBED_FRAMES) ?: return null
        if (!acc.isSpeechLike(MIN_EMBED_FRAMES)) return null
        return if (isUsable(embedding)) embedding else null
    }
}

class FrameAccumulator {
    private val sum = DoubleArray(VoiceprintCore.BANDS)
    private val sumSq = DoubleArray(VoiceprintCore.BANDS)
    private var prevMel: FloatArray? = null
    private var rmsSum = 0.0
    private var rmsSumSq = 0.0
    private var rmsCount = 0
    private var fluxSum = 0.0
    private var fluxCount = 0
    var frames: Int = 0
        private set

    fun add(logMel: FloatArray, rms: Float = -1f) {
        frames++
        for (b in 0 until VoiceprintCore.BANDS) {
            val v = logMel[b].toDouble()
            sum[b] += v
            sumSq[b] += v * v
        }
        val prev = prevMel
        if (prev != null) {
            var delta = 0.0
            for (b in 0 until VoiceprintCore.BANDS) delta += kotlin.math.abs(logMel[b] - prev[b])
            fluxSum += delta / VoiceprintCore.BANDS
            fluxCount++
        }
        prevMel = logMel.copyOf()
        if (rms >= 0f) {
            rmsSum += rms
            rmsSumSq += rms.toDouble() * rms
            rmsCount++
        }
    }

    fun isSpeechLike(minFrames: Int = VoiceprintCore.MIN_EMBED_FRAMES): Boolean {
        if (frames < minFrames || rmsCount < 8) return false
        val mean = rmsSum / rmsCount
        if (mean <= 1e-5) return false
        val variance = max(0.0, rmsSumSq / rmsCount - mean * mean)
        val cv = sqrt(variance) / mean
        val flux = if (fluxCount > 0) fluxSum / fluxCount else 0.0
        return cv >= 0.09 && flux >= 0.025
    }

    fun buildEmbedding(minFrames: Int = VoiceprintCore.MIN_EMBED_FRAMES): FloatArray? {
        if (frames < minFrames) return null
        val n = frames.toDouble()
        val vec = FloatArray(VoiceprintCore.EMBED_SIZE)
        for (b in 0 until VoiceprintCore.BANDS) {
            val mean = sum[b] / n
            val variance = max(0.0, sumSq[b] / n - mean * mean)
            vec[b] = mean.toFloat()
            vec[VoiceprintCore.BANDS + b] = sqrt(variance).toFloat()
        }
        return VoiceprintCore.canonicalizeEmbedding(vec)
    }
}

class StreamingVoiceAnalyzer(
    enrolled: List<FloatArray>,
    threshold: Float,
    private val onVerdict: (owner: Boolean, similarity: Float) -> Unit
) {
    @Volatile
    private var enrolledPrints: List<FloatArray> = enrolled
    @Volatile
    private var thresholdValue: Float = threshold
    private val pending = ShortArray(VoiceprintCore.FRAME_SIZE * 4)
    private var pendingLen = 0
    private var noiseFloor = 0.012f
    private var acc: FrameAccumulator? = null
    private var silentFrames = 0

    fun updateProfile(enrolled: List<FloatArray>, threshold: Float) {
        enrolledPrints = enrolled
        thresholdValue = threshold
    }

    fun reset() {
        pendingLen = 0
        acc = null
        silentFrames = 0
        noiseFloor = 0.012f
    }

    fun pushPcm(bytes: ByteArray) {
        if (bytes.size < 2) return
        val shorts = VoiceprintCore.pcmToShorts(bytes)
        var off = 0
        while (off < shorts.size) {
            val space = pending.size - pendingLen
            if (space <= 0) break
            val n = min(space, shorts.size - off)
            System.arraycopy(shorts, off, pending, pendingLen, n)
            pendingLen += n
            off += n
            while (pendingLen >= VoiceprintCore.FRAME_SIZE) {
                processFrame(pending, 0)
                System.arraycopy(
                    pending,
                    VoiceprintCore.HOP_SIZE,
                    pending,
                    0,
                    pendingLen - VoiceprintCore.HOP_SIZE
                )
                pendingLen -= VoiceprintCore.HOP_SIZE
            }
        }
    }

    private fun processFrame(frame: ShortArray, offset: Int) {
        val rms = VoiceprintCore.frameRms(frame, offset)
        if (rms < 0.03f) noiseFloor = 0.97f * noiseFloor + 0.03f * rms
        val voicedThreshold = max(0.018f, noiseFloor * 2.8f)
        val voiced = rms >= voicedThreshold
        if (voiced) {
            silentFrames = 0
            val a = acc ?: FrameAccumulator().also { acc = it }
            a.add(VoiceprintCore.logMel(frame, offset), rms)
            if (a.frames >= VoiceprintCore.EMIT_FRAMES) emit()
        } else {
            silentFrames++
            val a = acc
            if (a != null) {
                if (a.frames >= VoiceprintCore.MIN_EMBED_FRAMES && silentFrames >= 20) {
                    emit()
                } else if (silentFrames >= 70) {
                    acc = null
                    silentFrames = 0
                }
            }
        }
    }

    private fun emit() {
        val a = acc ?: return
        acc = null
        silentFrames = 0
        if (enrolledPrints.isEmpty()) return
        if (!a.isSpeechLike(VoiceprintCore.MIN_EMBED_FRAMES)) return
        val embedding = a.buildEmbedding(VoiceprintCore.MIN_EMBED_FRAMES) ?: return
        if (!VoiceprintCore.isUsable(embedding)) return
        val score = VoiceprintCore.matchScore(enrolledPrints, embedding)
        if (score <= -1f) return
        val thr = thresholdValue
        if (score >= thr) {
            onVerdict(true, score)
        } else if (score <= thr - UNCERTAIN_BAND) {
            onVerdict(false, score)
        }
    }

    companion object {
        private const val UNCERTAIN_BAND = 0.05f
    }
}
