package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import java.util.Random

class VoiceprintCoreTest {

    private fun synthSpeech(
        seconds: Double,
        pitch: Double,
        formants: DoubleArray,
        seed: Long,
        noise: Double = 0.015
    ): ByteArray {
        val rate = VoiceprintCore.SAMPLE_RATE
        val n = (seconds * rate).toInt()
        val rnd = Random(seed)
        val out = ByteArray(n * 2)
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            var v = 0.0
            var k = 1
            while (k * pitch < 7600.0) {
                val f = k * pitch
                var env = 0.0
                var j = 0
                while (j + 1 < formants.size) {
                    val center = formants[j]
                    val bw = formants[j + 1]
                    val d = (f - center) / bw
                    env += exp(-0.5 * d * d)
                    j += 2
                }
                val amp = (0.25 + env) / sqrt(k.toDouble())
                v += amp * sin(2.0 * PI * f * t)
                k++
            }
            v += (rnd.nextDouble() - 0.5) * noise * 2.0
            v *= 0.7 + 0.3 * sin(2.0 * PI * 2.5 * t + seed)
            val sample = (v * 0.25 * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
            out[2 * i] = (sample.toInt() and 0xFF).toByte()
            out[2 * i + 1] = ((sample.toInt() shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun silenceGivesNoEmbedding() {
        assertNull(VoiceprintCore.extractEmbedding(ByteArray(16000 * 2)))
    }

    @Test
    fun speakerFeaturesSeparateSpeakers() {
        val a1 = synthSpeech(1.2, 120.0, doubleArrayOf(600.0, 120.0, 1200.0, 150.0, 2600.0, 220.0), 1L)
        val a2 = synthSpeech(1.2, 124.0, doubleArrayOf(615.0, 125.0, 1235.0, 150.0, 2650.0, 220.0), 2L)
        val b = synthSpeech(1.2, 195.0, doubleArrayOf(320.0, 100.0, 2200.0, 200.0, 3300.0, 250.0), 3L)
        val ea1 = VoiceprintCore.extractEmbedding(a1)
        val ea2 = VoiceprintCore.extractEmbedding(a2)
        val eb = VoiceprintCore.extractEmbedding(b)
        assertNotNull(ea1)
        assertNotNull(ea2)
        assertNotNull(eb)
        val same = VoiceprintCore.cosine(ea1!!, ea2!!)
        val diff = VoiceprintCore.cosine(ea1, eb!!)
        println("same=$same diff=$diff base=${VoiceprintCore.baseThreshold(listOf(ea1, ea2))}")
        assertTrue("same speaker similarity $same should beat different speaker $diff", same > diff)
        assertTrue("same speaker similarity $same should be positive", same > 0.2f)
    }

    @Test
    fun streamingAnalyzerEmitsVerdict() {
        val a1 = synthSpeech(1.2, 120.0, doubleArrayOf(600.0, 120.0, 1200.0, 150.0, 2600.0, 220.0), 4L)
        val a2 = synthSpeech(1.2, 120.0, doubleArrayOf(600.0, 120.0, 1200.0, 150.0, 2600.0, 220.0), 5L)
        val e1 = VoiceprintCore.extractEmbedding(a1)!!
        val e2 = VoiceprintCore.extractEmbedding(a2)!!
        val base = VoiceprintCore.baseThreshold(listOf(e1, e2))
        var verdicts = 0
        var lastOwner = false
        val analyzer = StreamingVoiceAnalyzer(
            listOf(e1, e2),
            VoiceprintCore.effectiveThreshold(base, 0)
        ) { owner, sim ->
            verdicts++
            lastOwner = owner
            println("stream verdict owner=$owner sim=$sim threshold=${VoiceprintCore.effectiveThreshold(base, 0)}")
        }
        var off = 0
        while (off < a1.size) {
            val n = minOf(640, a1.size - off)
            analyzer.pushPcm(a1.copyOfRange(off, off + n))
            off += n
        }
        analyzer.pushPcm(ByteArray(640 * 40))
        assertTrue("expected at least one verdict", verdicts >= 1)
        assertTrue("expected owner match", lastOwner)
    }

    private fun synthSteadyTone(seconds: Double, hz: Double = 440.0): ByteArray {
        val rate = VoiceprintCore.SAMPLE_RATE
        val n = (seconds * rate).toInt()
        val out = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = sin(2.0 * PI * hz * i / rate) * 0.25
            val sample = (v * 32767.0).toInt().coerceIn(-32768, 32767).toShort()
            out[2 * i] = (sample.toInt() and 0xFF).toByte()
            out[2 * i + 1] = ((sample.toInt() shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun speechGateRejectsSteadyTone() {
        val tone = synthSteadyTone(1.5)
        assertNull(VoiceprintCore.extractEmbedding(tone))

        val samples = VoiceprintCore.pcmToShorts(tone)
        val acc = FrameAccumulator()
        var off = 0
        while (off + VoiceprintCore.FRAME_SIZE <= samples.size) {
            acc.add(VoiceprintCore.logMel(samples, off), VoiceprintCore.frameRms(samples, off))
            off += VoiceprintCore.HOP_SIZE
        }
        assertTrue(acc.frames >= VoiceprintCore.MIN_EMBED_FRAMES)
        assertNotNull(acc.buildEmbedding(VoiceprintCore.MIN_EMBED_FRAMES))
        assertFalse(acc.isSpeechLike(VoiceprintCore.MIN_EMBED_FRAMES))
    }

    @Test
    fun matchScoreAveragesTopTwoSimilarities() {
        val dim = VoiceprintCore.EMBED_SIZE
        fun axis(i: Int) = FloatArray(dim) { if (it == i) 1f else 0f }
        val e1 = axis(0)
        val e2 = axis(1)
        val e3 = axis(2)
        val probe = axis(0)
        assertEquals(1f, VoiceprintCore.bestSimilarity(listOf(e1, e2, e3), probe), 1e-4f)
        assertEquals(0.5f, VoiceprintCore.matchScore(listOf(e1, e2, e3), probe), 1e-4f)
        assertEquals(1f, VoiceprintCore.matchScore(listOf(e1), probe), 1e-4f)
        assertEquals(-1f, VoiceprintCore.matchScore(emptyList(), probe), 1e-4f)

        val mixed = FloatArray(dim)
        mixed[0] = 0.6f
        mixed[1] = 0.8f
        assertEquals(0.7f, VoiceprintCore.matchScore(listOf(e1, e2), mixed), 1e-4f)
        assertEquals(0.8f, VoiceprintCore.bestSimilarity(listOf(e1, e2), mixed), 1e-4f)
    }

    @Test
    fun effectiveThresholdRespondsToSensitivity() {
        val base = 0.60f
        assertEquals(0.54f, VoiceprintCore.effectiveThreshold(base, 0), 1e-5f)
        assertEquals(0.60f, VoiceprintCore.effectiveThreshold(base, 1), 1e-5f)
        assertEquals(0.66f, VoiceprintCore.effectiveThreshold(base, 2), 1e-5f)
        assertEquals(0.90f, VoiceprintCore.effectiveThreshold(0.84f, 2), 1e-5f)
        assertEquals(0.95f, VoiceprintCore.effectiveThreshold(0.92f, 2), 1e-5f)
        assertEquals(0.45f, VoiceprintCore.effectiveThreshold(0.48f, 0), 1e-5f)
    }

    @Test
    fun baseThresholdBoundsForEnrolledPrints() {
        val dim = VoiceprintCore.EMBED_SIZE
        val unit = FloatArray(dim) { if (it == 0) 1f else 0f }
        assertEquals(0.80f, VoiceprintCore.baseThreshold(listOf(unit)), 1e-5f)
        assertEquals(0.90f, VoiceprintCore.baseThreshold(listOf(unit, unit)), 1e-5f)
    }

    @Test
    fun canonicalizeIsIdempotentAndUpgradesLegacyV1() {
        val dim = VoiceprintCore.EMBED_SIZE
        val bands = VoiceprintCore.BANDS
        val raw = FloatArray(dim) { i ->
            if (i < bands) (-4.0 + 0.3 * i + 0.05 * i * i).toFloat()
            else (0.2 + 0.07 * (i - bands)).toFloat()
        }
        val v2 = VoiceprintCore.canonicalizeEmbedding(raw)
        val twice = VoiceprintCore.canonicalizeEmbedding(v2)
        for (i in 0 until dim) {
            assertEquals("v2 idempotent at $i", v2[i], twice[i], 1e-5f)
        }
        // Legacy V1 was a single global center + L2 normalize over both halves.
        val v1 = VoiceprintCore.normalize(raw.copyOf())
        val fromLegacy = VoiceprintCore.canonicalizeEmbedding(v1)
        for (i in 0 until dim) {
            assertEquals("legacy upgrade at $i", v2[i], fromLegacy[i], 1e-4f)
        }
        val meanNorm = sqrt(v2.take(bands).sumOf { (it * it).toDouble() }).toFloat()
        val stdNorm = sqrt(v2.drop(bands).sumOf { (it * it).toDouble() }).toFloat()
        assertEquals(1f / sqrt(1f + VoiceprintCore.STD_WEIGHT * VoiceprintCore.STD_WEIGHT), meanNorm, 1e-4f)
        assertEquals(
            VoiceprintCore.STD_WEIGHT / sqrt(1f + VoiceprintCore.STD_WEIGHT * VoiceprintCore.STD_WEIGHT),
            stdNorm,
            1e-4f
        )
    }

    private fun runStreaming(
        enrolled: List<FloatArray>,
        threshold: Float,
        pcm: ByteArray,
        onVerdict: (Boolean, Float) -> Unit
    ) {
        val analyzer = StreamingVoiceAnalyzer(enrolled, threshold, onVerdict)
        var off = 0
        while (off < pcm.size) {
            val n = minOf(640, pcm.size - off)
            analyzer.pushPcm(pcm.copyOfRange(off, off + n))
            off += n
        }
        analyzer.pushPcm(ByteArray(640 * 40))
    }

    @Test
    fun streamingAnalyzerIgnoresUncertainBand() {
        val owner1 = synthSpeech(1.2, 120.0, doubleArrayOf(600.0, 120.0, 1200.0, 150.0, 2600.0, 220.0), 11L)
        val owner2 = synthSpeech(1.2, 122.0, doubleArrayOf(605.0, 122.0, 1210.0, 150.0, 2620.0, 220.0), 12L)
        val other = synthSpeech(1.2, 195.0, doubleArrayOf(320.0, 100.0, 2200.0, 200.0, 3300.0, 250.0), 13L)
        val e1 = VoiceprintCore.extractEmbedding(owner1)!!
        val e2 = VoiceprintCore.extractEmbedding(owner2)!!
        val enrolled = listOf(e1, e2)

        val base = VoiceprintCore.baseThreshold(enrolled)
        val allScores = ArrayList<Float>()
        runStreaming(enrolled, 1.5f, other) { _, sim -> allScores.add(sim) }
        assertEquals("expected one verdict for non-owner probe", 1, allScores.size)
        val measured = allScores[0]
        assertTrue(
            "non-owner score $measured should stay clearly below base $base",
            measured <= base - 0.05f
        )

        var uncertainVerdicts = 0
        runStreaming(enrolled, measured + 0.025f, other) { _, _ -> uncertainVerdicts++ }
        assertEquals("score in uncertain band should be ignored", 0, uncertainVerdicts)

        var ownerVerdicts = 0
        runStreaming(enrolled, measured - 0.01f, other) { owner, _ -> if (owner) ownerVerdicts++ }
        assertTrue("score at/above threshold should emit owner verdict", ownerVerdicts >= 1)

        var otherVerdicts = 0
        runStreaming(enrolled, measured + 0.10f, other) { owner, _ -> if (!owner) otherVerdicts++ }
        assertTrue("score below uncertain band should emit non-owner verdict", otherVerdicts >= 1)
    }
}
