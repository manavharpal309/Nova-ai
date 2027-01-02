package com.nova.live

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

class WakeGuardCoreTest {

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

    private val ownerFormants = doubleArrayOf(600.0, 120.0, 1200.0, 150.0, 2600.0, 220.0)
    private val otherFormants = doubleArrayOf(320.0, 100.0, 2200.0, 200.0, 3300.0, 250.0)

    private fun ownerVoice(seed: Long): ByteArray = synthSpeech(1.2, 120.0, ownerFormants, seed)
    private fun otherVoice(seed: Long): ByteArray = synthSpeech(1.2, 195.0, otherFormants, seed)

    @Test
    fun mediaGateWaitsForQuietWindow() {
        var state = WakeGuardCore.MediaState()
        val first = WakeGuardCore.media(1000L, false, state)
        assertTrue(first.detect)
        assertFalse(first.changed)
        state = first.state

        val active = WakeGuardCore.media(1500L, true, state)
        assertFalse(active.detect)
        assertTrue(active.changed)
        state = active.state

        val during = WakeGuardCore.media(2000L, true, state)
        assertFalse(during.detect)
        assertFalse(during.changed)
        state = during.state

        val stopped = WakeGuardCore.media(2500L, false, state)
        assertFalse(stopped.detect)
        assertTrue(stopped.changed)
        state = stopped.state

        val waiting = WakeGuardCore.media(3000L, false, state)
        assertFalse(waiting.detect)
        assertFalse(waiting.changed)
        state = waiting.state

        val resumed = WakeGuardCore.media(3300L, false, state)
        assertTrue(resumed.detect)
        state = resumed.state

        val again = WakeGuardCore.media(3400L, false, state)
        assertTrue(again.detect)
        assertFalse(again.changed)
    }

    @Test
    fun mediaRestartResetsQuietWindow() {
        var state = WakeGuardCore.MediaState()
        state = WakeGuardCore.media(1000L, true, state).state
        state = WakeGuardCore.media(1500L, false, state).state
        val off = WakeGuardCore.media(2000L, false, state)
        assertFalse(off.detect)
        state = off.state
        val backOn = WakeGuardCore.media(2200L, true, state)
        assertFalse(backOn.detect)
        assertTrue(backOn.changed)
        state = backOn.state
        val waitAgain = WakeGuardCore.media(2700L, false, state)
        assertFalse(waitAgain.detect)
        val notYet = WakeGuardCore.media(3300L, false, waitAgain.state)
        assertFalse(notYet.detect)
        val done = WakeGuardCore.media(3400L, false, notYet.state)
        assertTrue(done.detect)
    }

    @Test
    fun ownerVerdictClassifiesOwnerOtherAndUnknown() {
        val owner1 = ownerVoice(21L)
        val owner2 = ownerVoice(22L)
        val other = otherVoice(23L)
        val e1 = VoiceprintCore.extractEmbedding(owner1)!!
        val e2 = VoiceprintCore.extractEmbedding(owner2)!!
        val enrolled = listOf(e1, e2)
        val threshold = VoiceprintCore.effectiveThreshold(
            VoiceprintCore.baseThreshold(enrolled),
            1
        )

        assertEquals(
            WakeGuardCore.OwnerVerdict.OWNER,
            WakeGuardCore.ownerVerdict(true, enrolled, threshold, owner1)
        )
        assertEquals(
            WakeGuardCore.OwnerVerdict.OTHER,
            WakeGuardCore.ownerVerdict(true, enrolled, threshold, other)
        )
        assertEquals(
            WakeGuardCore.OwnerVerdict.DISABLED,
            WakeGuardCore.ownerVerdict(false, enrolled, threshold, other)
        )
        assertEquals(
            WakeGuardCore.OwnerVerdict.UNKNOWN,
            WakeGuardCore.ownerVerdict(true, enrolled, threshold, ByteArray(32000))
        )
        assertEquals(
            WakeGuardCore.OwnerVerdict.UNKNOWN,
            WakeGuardCore.ownerVerdict(true, emptyList(), threshold, owner1)
        )
        assertEquals(
            WakeGuardCore.OwnerVerdict.UNKNOWN,
            WakeGuardCore.ownerVerdict(true, enrolled, null, owner1)
        )

        assertTrue(WakeGuardCore.accept(false, WakeGuardCore.OwnerVerdict.OWNER))
        assertTrue(WakeGuardCore.accept(false, WakeGuardCore.OwnerVerdict.DISABLED))
        assertFalse(WakeGuardCore.accept(false, WakeGuardCore.OwnerVerdict.OTHER))
        assertFalse(WakeGuardCore.accept(false, WakeGuardCore.OwnerVerdict.UNKNOWN))
        assertFalse(WakeGuardCore.accept(true, WakeGuardCore.OwnerVerdict.OWNER))
    }

    @Test
    fun pcmRingKeepsLastBytesInOrder() {
        val ring = PcmRing(8)
        assertTrue(ring.toByteArray().isEmpty())
        ring.append(byteArrayOf(1, 2, 3, 4, 5))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), ring.toByteArray())
        ring.append(byteArrayOf(6, 7, 8, 9))
        assertArrayEquals(byteArrayOf(2, 3, 4, 5, 6, 7, 8, 9), ring.toByteArray())
        ring.append(byteArrayOf(10, 11, 12, 13, 14, 15, 16, 17, 18, 19))
        assertArrayEquals(byteArrayOf(12, 13, 14, 15, 16, 17, 18, 19), ring.toByteArray())
        ring.clear()
        assertEquals(0, ring.byteCount)
        ring.append(byteArrayOf(1, 2), 2)
        assertArrayEquals(byteArrayOf(1, 2), ring.toByteArray())
    }

    @Test
    fun liveGateBlocksOtherThenFlushesOwner() {
        val owner = ownerVoice(31L)
        val owner2 = ownerVoice(32L)
        val other = otherVoice(33L)
        val enrolled = listOf(
            VoiceprintCore.extractEmbedding(owner)!!,
            VoiceprintCore.extractEmbedding(owner2)!!
        )
        val threshold = VoiceprintCore.effectiveThreshold(
            VoiceprintCore.baseThreshold(enrolled),
            0
        )
        val verdicts = ArrayList<Boolean>()
        val gate = LiveOwnerGate(true, enrolled, threshold) { isOwner, _ ->
            verdicts.add(isOwner)
        }
        assertFalse(gate.isBlocked)

        fun feedAll(data: ByteArray, media: Boolean = false): List<LiveOwnerGate.Output> {
            val outputs = ArrayList<LiveOwnerGate.Output>()
            var off = 0
            while (off < data.size) {
                val n = minOf(640, data.size - off)
                val chunk = data.copyOfRange(off, off + n)
                outputs.add(gate.process(chunk, media))
                off += n
            }
            return outputs
        }

        var changes = 0
        var blockedOutputSizeOk = true
        for (out in feedAll(other)) {
            if (out.blockedChanged) changes++
            if (out.blocked && out.pcm.any { it.toInt() != 0 }) blockedOutputSizeOk = false
        }
        assertTrue("other voice should trigger a verdict", verdicts.any { !it })
        assertTrue("other voice should block the uplink", gate.isBlocked)
        assertEquals(1, changes)
        assertTrue("blocked chunks must be silence", blockedOutputSizeOk)

        repeat(80) {
            val out = gate.process(ByteArray(640), false)
            assertTrue("blocked silence must stay silent", out.pcm.all { it.toInt() == 0 })
            if (out.blockedChanged) changes++
        }
        assertTrue(gate.isBlocked)

        var unblockedChunk = -1
        var flushedSize = 0
        var index = 0
        var off = 0
        while (off < owner.size) {
            val n = minOf(640, owner.size - off)
            val chunk = owner.copyOfRange(off, off + n)
            val out = gate.process(chunk, false)
            if (out.blockedChanged) changes++
            if (!gate.isBlocked && unblockedChunk < 0) {
                unblockedChunk = index
                flushedSize = out.pcm.size
            } else if (gate.isBlocked) {
                assertTrue(out.pcm.all { it.toInt() == 0 })
            }
            off += n
            index++
        }
        assertTrue("owner speech should unblock", unblockedChunk >= 0)
        assertFalse(gate.isBlocked)
        assertEquals(2, changes)
        assertTrue("buffered owner audio should be flushed, got $flushedSize", flushedSize > 640)
    }

    @Test
    fun liveGateDisablesBlockingWhenOwnerOnlyOff() {
        val owner = ownerVoice(41L)
        val enrolled = listOf(VoiceprintCore.extractEmbedding(owner)!!)
        val gate = LiveOwnerGate(false, enrolled, 0.8f)
        val chunk = owner.copyOfRange(0, 640)
        assertArrayEquals(chunk, gate.process(chunk, false).pcm)
        val other = otherVoice(42L).copyOfRange(0, 640)
        assertArrayEquals(other, gate.process(other, false).pcm)
        assertFalse(gate.isBlocked)
        val media = gate.process(chunk, true)
        assertTrue(media.pcm.all { it.toInt() == 0 })
        assertFalse(gate.isBlocked)
    }

    @Test
    fun liveGateMutesDuringMedia() {
        val owner = ownerVoice(51L)
        val enrolled = listOf(VoiceprintCore.extractEmbedding(owner)!!)
        val gate = LiveOwnerGate(true, enrolled, 0.8f)
        val chunk = owner.copyOfRange(0, 640)
        val muted = gate.process(chunk, true)
        assertEquals(640, muted.pcm.size)
        assertTrue(muted.pcm.all { it.toInt() == 0 })
        assertFalse(gate.isBlocked)
        val audible = gate.process(chunk, false)
        assertArrayEquals(chunk, audible.pcm)
    }
}
