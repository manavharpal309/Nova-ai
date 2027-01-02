package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        assertEquals("open youtube", WakeWordListener.matchWake("Nova open youtube", "jarvis"))
        assertEquals("open youtube", WakeWordListener.matchWake("hey nova open youtube", "jarvis"))
        assertNull(WakeWordListener.matchWake("hey jarvis", "hey nova"))
        assertEquals("karlo", WakeWordListener.matchWake("hey jarvis karlo", "hey jarvis"))
        val novaWithCustom = WakeWordListener.matchWakeHit("hey nova open youtube", "jarvis")
        assertNotNull(novaWithCustom)
        assertFalse(novaWithCustom!!.ultron)
        assertEquals("open youtube", novaWithCustom.query)
        val novaWithUltronTarget = WakeWordListener.matchWakeHit("hey nova open youtube", "ultron")
        assertNotNull(novaWithUltronTarget)
        assertFalse(novaWithUltronTarget!!.ultron)
        assertEquals("open youtube", novaWithUltronTarget.query)
    }

    @Test
    fun sensitivityControlsFuzzyMatching() {
        assertFalse(WakeWordListener.matchesWake("novax", "nova", 0))
        assertTrue(WakeWordListener.matchesWake("novax", "nova", 1))
        assertNull(WakeWordListener.matchWake("nava please", "nova", 1))
        assertEquals("please", WakeWordListener.matchWake("nava please", "nova", 2))
    }

    @Test
    fun detectsUltronWakePhrase() {
        val plain = WakeWordListener.matchWakeHit("Ultron jago")
        assertNotNull(plain)
        assertTrue(plain!!.ultron)
        assertEquals("", plain.query)

        val withQuery = WakeWordListener.matchWakeHit("ultron jago weather kya hai")
        assertNotNull(withQuery)
        assertTrue(withQuery!!.ultron)
        assertEquals("weather kya hai", withQuery.query)

        val summon = WakeWordListener.matchWakeHit("hey ultron ko bulao")
        assertNotNull(summon)
        assertTrue(summon!!.ultron)
        assertEquals("", summon.query)

        val devanagari = WakeWordListener.matchWakeHit("अल्ट्रॉन जागो स्क्रीनशॉट लो")
        assertNotNull(devanagari)
        assertTrue(devanagari!!.ultron)
        assertEquals("स्क्रीनशॉट लो", devanagari.query)

        val nova = WakeWordListener.matchWakeHit("Nova weather batao")
        assertNotNull(nova)
        assertFalse(nova!!.ultron)
        assertEquals("weather batao", nova.query)

        assertNull(WakeWordListener.matchWakeHit("ultra fast phone"))
        assertNull(WakeWordListener.matchWakeHit("hello there"))
    }

    @Test
    fun ultronWakeWorksWithCustomWakeWord() {
        val custom = WakeWordListener.matchWakeHit("Ultron jago screenshot lo", "jarvis")
        assertNotNull(custom)
        assertTrue(custom!!.ultron)
        assertEquals("screenshot lo", custom.query)

        val jarvis = WakeWordListener.matchWakeHit("hey jarvis open youtube", "jarvis")
        assertNotNull(jarvis)
        assertFalse(jarvis!!.ultron)
        assertEquals("open youtube", jarvis.query)

        val configured = WakeWordListener.matchWakeHit("ultron jago karlo", "ultron jago")
        assertNotNull(configured)
        assertTrue(configured!!.ultron)
        assertEquals("karlo", configured.query)

        val altron = WakeWordListener.matchWakeHit("altron jago camera kholo", "nova", 2)
        assertNotNull(altron)
        assertTrue(altron!!.ultron)
        assertEquals("camera kholo", altron.query)
    }

    @Test
    fun detectsHeyNovaAndHeyUltronLocalModelVariants() {
        val nova = WakeWordListener.matchWakeHit("hey nova open youtube")
        assertNotNull(nova)
        assertFalse(nova!!.ultron)
        assertEquals("open youtube", nova.query)

        val plain = WakeWordListener.matchWakeHit("hey nova")
        assertNotNull(plain)
        assertFalse(plain!!.ultron)
        assertEquals("", plain.query)

        val ultra = WakeWordListener.matchWakeHit("hey ultra weather batao")
        assertNotNull(ultra)
        assertTrue(ultra!!.ultron)
        assertEquals("weather batao", ultra.query)

        val summon = WakeWordListener.matchWakeHit("ultra jago")
        assertNotNull(summon)
        assertTrue(summon!!.ultron)
        assertEquals("", summon.query)

        val pair = WakeWordListener.matchWakeHit("hey ultra tron screenshot lo")
        assertNotNull(pair)
        assertTrue(pair!!.ultron)
        assertEquals("screenshot lo", pair.query)

        assertNull(WakeWordListener.matchWakeHit("ultra fast phone"))
        assertNull(WakeWordListener.matchWakeHit("hello there"))
    }

    @Test
    fun matchesGrammarModelOutput() {
        val nova = WakeWordListener.matchWakeHit("hey nova [unk]")
        assertNotNull(nova)
        assertFalse(nova!!.ultron)
        assertEquals("", nova.query)

        val ultron = WakeWordListener.matchWakeHit("hey ultra [unk]")
        assertNotNull(ultron)
        assertTrue(ultron!!.ultron)
        assertEquals("", ultron.query)

        val solo = WakeWordListener.matchWakeHit("ultra [unk]")
        assertNotNull(solo)
        assertTrue(solo!!.ultron)
        assertEquals("", solo.query)

        val query = WakeWordListener.matchWakeHit("hey ultra weather batao")
        assertNotNull(query)
        assertTrue(query!!.ultron)
        assertEquals("weather batao", query.query)

        val leading = WakeWordListener.matchWakeHit("ultra weather batao")
        assertNotNull(leading)
        assertTrue(leading!!.ultron)
        assertEquals("weather batao", leading.query)

        assertNull(WakeWordListener.matchWakeHit("ultra fast phone"))
    }

    @Test
    fun matchesPhoneticNovaGrammarVariants() {
        val split = WakeWordListener.matchWakeHit("hey no va")
        assertNotNull(split)
        assertFalse(split!!.ultron)
        assertEquals("", split.query)

        val query = WakeWordListener.matchWakeHit("hey novah open youtube")
        assertNotNull(query)
        assertFalse(query!!.ultron)
        assertEquals("open youtube", query.query)

        val nobha = WakeWordListener.matchWakeHit("nobha weather batao")
        assertNotNull(nobha)
        assertFalse(nobha!!.ultron)
        assertEquals("weather batao", nobha.query)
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
