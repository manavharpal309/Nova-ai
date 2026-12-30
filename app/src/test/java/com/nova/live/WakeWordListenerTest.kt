package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordListenerTest {

    @Test
    fun detectsPlainWakeWord() {
        assertTrue(WakeWordListener.matchesWake("Nova"))
        assertTrue(WakeWordListener.matchesWake("nova"))
        assertTrue(WakeWordListener.matchesWake("नोवा"))
        assertEquals("", WakeWordListener.matchWake("Nova"))
    }

    @Test
    fun capturesQueryAfterWakeWord() {
        assertEquals("weather kya hai", WakeWordListener.matchWake("Nova, weather kya hai"))
        assertEquals("open youtube", WakeWordListener.matchWake("hey nova open youtube"))
        assertEquals("please", WakeWordListener.matchWake("no va please"))
        assertEquals("weather kya hai", WakeWordListener.matchWake("नोवा, weather kya hai"))
    }

    @Test
    fun detectsHinglishWakeVariants() {
        assertEquals("kya haal hai", WakeWordListener.matchWake("nowa kya haal hai"))
        assertEquals("bajao", WakeWordListener.matchWake("नोव्हा bajao"))
        assertEquals("chalo", WakeWordListener.matchWake("Hey Nauva, chalo"))
        assertEquals("sunao", WakeWordListener.matchWake("no wa sunao"))
        assertTrue(WakeWordListener.matchesWake("NOVOA"))
        assertNull(WakeWordListener.matchWake("no way please"))
    }

    @Test
    fun ignoresUnrelatedSpeech() {
        assertNull(WakeWordListener.matchWake("hello there"))
        assertNull(WakeWordListener.matchWake("November rain"))
        assertFalse(WakeWordListener.matchesWake("novel idea"))
    }

    @Test
    fun supportsCustomWakeWord() {
        assertEquals(
            "open youtube",
            WakeWordListener.matchWake("Hey Jarvis, open youtube", "jarvis")
        )
        assertNull(WakeWordListener.matchWake("Nova open youtube", "jarvis"))
        assertNull(WakeWordListener.matchWake("hey jarvis", "hey nova"))
        assertEquals("karlo", WakeWordListener.matchWake("hey jarvis karlo", "hey jarvis"))
    }

    @Test
    fun sensitivityControlsFuzzyMatching() {
        assertFalse(WakeWordListener.matchesWake("novax", "nova", 0))
        assertTrue(WakeWordListener.matchesWake("novax", "nova", 1))
        assertNull(WakeWordListener.matchWake("nava please", "nova", 1))
        assertEquals("please", WakeWordListener.matchWake("nava please", "nova", 2))
    }

    @Test
    fun languageCandidatesPreferResolvedLanguage() {
        assertEquals(
            listOf("", "en-US", "en-IN"),
            WakeWordListener.buildLanguageCandidates("en-US", "")
        )
        assertEquals(
            listOf("en-US", "en-IN", ""),
            WakeWordListener.buildLanguageCandidates("en-US")
        )
        assertEquals(
            listOf("en-US", "en-IN", ""),
            WakeWordListener.buildLanguageCandidates("en-US", "en-US")
        )
        assertEquals(
            listOf("en-US", "hi-IN", "en-IN", ""),
            WakeWordListener.buildLanguageCandidates("hi-IN", "en-US")
        )
    }
}
