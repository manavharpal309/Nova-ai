package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoicePromptCoreTest {

    @Test
    fun appendsVoiceStyleOnce() {
        val once = VoicePromptCore.withVoiceStyle("Base prompt")
        assertTrue(once.startsWith("Base prompt"))
        assertTrue(once.contains(VoicePromptCore.HINGLISH_STYLE))
        assertEquals(once, VoicePromptCore.withVoiceStyle(once))
    }

    @Test
    fun emptyPromptGetsOnlyVoiceStyle() {
        assertEquals(VoicePromptCore.HINGLISH_STYLE, VoicePromptCore.withVoiceStyle("   "))
    }

    @Test
    fun voiceStyleCoversHinglishAndShortReplies() {
        val style = VoicePromptCore.HINGLISH_STYLE
        assertTrue(style.contains("Hinglish"))
        assertTrue(style.contains("short"))
        assertTrue(style.contains("no markdown"))
        assertTrue(style.contains("unclear"))
        assertTrue(style.contains("interrupts"))
    }
}
