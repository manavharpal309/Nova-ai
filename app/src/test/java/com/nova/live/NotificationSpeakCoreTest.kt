package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationSpeakCoreTest {

    @Test
    fun formatsAppSenderAndText() {
        assertEquals("WhatsApp, Riya: kal milte hai", NotificationSpeakCore.formatUtterance("WhatsApp", "Riya", "kal milte hai"))
        assertEquals("Gmail: Bank statement", NotificationSpeakCore.formatUtterance("Gmail", "Gmail", "Bank statement"))
        assertEquals("SMS: Hello", NotificationSpeakCore.formatUtterance("SMS", "", "Hello"))
        assertEquals("Instagram, Riya", NotificationSpeakCore.formatUtterance("Instagram", "Riya", ""))
    }

    @Test
    fun truncatesLongUtterance() {
        val long = "x".repeat(500)
        val out = NotificationSpeakCore.formatUtterance("WhatsApp", "Riya", long)
        assertEquals(NotificationSpeakCore.MAX_LEN, out.length)
        assertTrue(out.endsWith("…"))
    }

    @Test
    fun ignoresOwnAppAndDisabled() {
        val state = NotificationSpeakCore.State()
        assertFalse(
            NotificationSpeakCore.notificationDecision(
                enabled = false, lockedOnly = false, screenOn = false, keyguardLocked = true,
                app = "WhatsApp", pkg = "com.whatsapp", title = "Riya", text = "hi",
                nowMs = 1000L, state = state
            ).speak
        )
        assertFalse(
            NotificationSpeakCore.notificationDecision(
                enabled = true, lockedOnly = false, screenOn = true, keyguardLocked = false,
                app = "Nova", pkg = "com.nova.live", title = "Nova", text = "hi",
                nowMs = 1000L, state = state, selfPkg = "com.nova.live"
            ).speak
        )
    }

    @Test
    fun lockedOnlySkipsWhenScreenIsOnAndUnlocked() {
        val state = NotificationSpeakCore.State()
        val skipped = NotificationSpeakCore.notificationDecision(
            enabled = true, lockedOnly = true, screenOn = true, keyguardLocked = false,
            app = "WhatsApp", pkg = "com.whatsapp", title = "Riya", text = "hi",
            nowMs = 1000L, state = state
        )
        assertFalse(skipped.speak)
        val allowed = NotificationSpeakCore.notificationDecision(
            enabled = true, lockedOnly = true, screenOn = false, keyguardLocked = true,
            app = "WhatsApp", pkg = "com.whatsapp", title = "Riya", text = "hi",
            nowMs = 2000L, state = state
        )
        assertTrue(allowed.speak)
        assertTrue(allowed.text.contains("Riya"))
    }

    @Test
    fun dedupesSameNotificationWithinWindow() {
        val first = NotificationSpeakCore.notificationDecision(
            enabled = true, lockedOnly = false, screenOn = true, keyguardLocked = false,
            app = "WhatsApp", pkg = "com.whatsapp", title = "Riya", text = "hi",
            nowMs = 1000L, state = NotificationSpeakCore.State()
        )
        assertTrue(first.speak)
        val second = NotificationSpeakCore.notificationDecision(
            enabled = true, lockedOnly = false, screenOn = true, keyguardLocked = false,
            app = "WhatsApp", pkg = "com.whatsapp", title = "Riya", text = "hi",
            nowMs = 3000L, state = first.state
        )
        assertFalse(second.speak)
        val later = NotificationSpeakCore.notificationDecision(
            enabled = true, lockedOnly = false, screenOn = true, keyguardLocked = false,
            app = "WhatsApp", pkg = "com.whatsapp", title = "Riya", text = "hi",
            nowMs = 12000L, state = first.state
        )
        assertTrue(later.speak)
    }

    @Test
    fun callAnnouncementUsesCallerNameAndDedupes() {
        assertTrue(NotificationSpeakCore.isCallCategory("call"))
        assertTrue(NotificationSpeakCore.looksLikeIncomingCall("Mummy", "Incoming call"))
        assertTrue(NotificationSpeakCore.looksLikeIncomingCall("Riya", "WhatsApp voice call", fullScreenIntent = true))
        assertFalse(NotificationSpeakCore.looksLikeIncomingCall("Riya", "00:42"))
        assertFalse(NotificationSpeakCore.looksLikeIncomingCall("Riya", "Ongoing call"))
        assertFalse(NotificationSpeakCore.looksLikeIncomingCall("Riya", "Missed call"))
        assertEquals("Incoming call from Mummy", NotificationSpeakCore.callAnnouncement("Mummy", "Incoming call"))
        assertEquals("Incoming call from Papa", NotificationSpeakCore.callAnnouncement("Incoming call", "Papa"))
        val first = NotificationSpeakCore.callDecision(
            enabled = true, title = "Mummy", text = "Incoming call", nowMs = 1000L,
            state = NotificationSpeakCore.State(), selfPkg = "com.nova.live", pkg = "com.android.dialer"
        )
        assertTrue(first.speak)
        val second = NotificationSpeakCore.callDecision(
            enabled = true, title = "Mummy", text = "Incoming call", nowMs = 5000L,
            state = first.state, selfPkg = "com.nova.live", pkg = "com.android.dialer"
        )
        assertFalse(second.speak)
        val disabled = NotificationSpeakCore.callDecision(
            enabled = false, title = "Mummy", text = "Incoming call", nowMs = 9000L,
            state = NotificationSpeakCore.State()
        )
        assertFalse(disabled.speak)
    }

    @Test
    fun detectsHindiLanguageTag() {
        assertEquals("hi-IN", NotificationSpeakCore.languageTag("नमस्ते रिया"))
        assertEquals("en-IN", NotificationSpeakCore.languageTag("WhatsApp, Riya: hi"))
    }
}
