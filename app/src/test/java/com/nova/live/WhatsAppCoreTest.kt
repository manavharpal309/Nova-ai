package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppCoreTest {

    @Test
    fun normalizesNumbers() {
        assertEquals("919876543210", WhatsAppCore.normalizeNumber("98765 43210"))
        assertEquals("919876543210", WhatsAppCore.normalizeNumber("+91 98765-43210"))
        assertEquals("14155552671", WhatsAppCore.normalizeNumber("14155552671"))
        assertNull(WhatsAppCore.normalizeNumber("12345"))
        assertNull(WhatsAppCore.normalizeNumber("abc"))
        assertNull(WhatsAppCore.normalizeNumber("12345678901234567890"))
    }

    @Test
    fun detectsPackagesAndPrefersBusiness() {
        assertTrue(WhatsAppCore.isWhatsAppPackage("com.whatsapp"))
        assertTrue(WhatsAppCore.isWhatsAppPackage("com.whatsapp.w4b"))
        assertFalse(WhatsAppCore.isWhatsAppPackage("com.whatsapp.w4b.extra"))
        assertEquals("com.whatsapp", WhatsAppCore.preferredPackage(true, true, false))
        assertEquals("com.whatsapp.w4b", WhatsAppCore.preferredPackage(true, true, true))
        assertEquals("com.whatsapp.w4b", WhatsAppCore.preferredPackage(false, true, false))
        assertEquals("com.whatsapp", WhatsAppCore.preferredPackage(true, false, true))
        assertNull(WhatsAppCore.preferredPackage(false, false, true))
    }

    @Test
    fun mapsMimeTypes() {
        assertEquals("image/jpeg", WhatsAppCore.mimeForFile("IMG_2027.JPG"))
        assertEquals("image/webp", WhatsAppCore.mimeForFile("sticker.webp"))
        assertEquals("application/pdf", WhatsAppCore.mimeForFile("resume.pdf"))
        assertEquals(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            WhatsAppCore.mimeForFile("letter.docx")
        )
        assertEquals("video/mp4", WhatsAppCore.mimeForFile("clip.mp4"))
        assertEquals("application/octet-stream", WhatsAppCore.mimeForFile("data.bin"))
    }

    @Test
    fun cleansChatScreenText() {
        val raw = listOf(
            "Riya", "Type a message", "[Voice call]", "12:42", "kal milte hai",
            "Send", "12:42", "theek hai", "Sunday", "kal milte hai"
        ).joinToString("\n")
        val cleaned = WhatsAppCore.cleanChatTranscript(raw)
        assertEquals("Riya\nkal milte hai\ntheek hai\nSunday", cleaned)
        assertEquals("Riya. kal milte hai. theek hai. Sunday", WhatsAppCore.forSpeech(cleaned))
    }

    @Test
    fun truncatesLongTranscript() {
        val raw = (1..300).joinToString("\n") { "message number $it" }
        val cleaned = WhatsAppCore.cleanChatTranscript(raw, maxChars = 80)
        assertEquals(80, cleaned.length)
        assertTrue(cleaned.endsWith("…"))
    }
}
