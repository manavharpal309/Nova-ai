package com.nova.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UltronPilotPolicyTest {

    @Test
    fun normalizesModes() {
        assertEquals("ask", UltronPilotPolicy.normalizeMode("ask"))
        assertEquals("ask", UltronPilotPolicy.normalizeMode("CONFIRM"))
        assertEquals("ask", UltronPilotPolicy.normalizeMode(" manual "))
        assertEquals("observe", UltronPilotPolicy.normalizeMode("read_only"))
        assertEquals("observe", UltronPilotPolicy.normalizeMode("watch"))
        assertEquals("auto", UltronPilotPolicy.normalizeMode("auto"))
        assertEquals("auto", UltronPilotPolicy.normalizeMode(""))
        assertEquals("auto", UltronPilotPolicy.normalizeMode("kuch bhi"))
    }

    @Test
    fun observeModeOnlyAllowsReadOnlyAndControl() {
        for (a in listOf("read", "status", "audit", "plan", "wait", "vision_read", "clipboard_get")) {
            assertTrue("observe should allow $a", UltronPilotPolicy.actionAllowed("observe", a))
        }
        for (a in listOf("start", "stop", "mode", "allow", "clear_audit")) {
            assertTrue("observe should allow control $a", UltronPilotPolicy.actionAllowed("observe", a))
        }
        for (a in listOf("tap", "type", "swipe", "launch", "deep_link", "clipboard_set", "vision_tap", "run", "key", "long_press", "scroll_find")) {
            assertFalse("observe must block $a", UltronPilotPolicy.actionAllowed("observe", a))
        }
        assertTrue(UltronPilotPolicy.actionAllowed("auto", "tap"))
        assertTrue(UltronPilotPolicy.actionAllowed("ask", "tap"))
    }

    @Test
    fun confirmationDependsOnModeAndRisk() {
        assertTrue(UltronPilotPolicy.needsConfirm("auto", "tap", true))
        assertFalse(UltronPilotPolicy.needsConfirm("auto", "tap", false))
        assertTrue(UltronPilotPolicy.needsConfirm("ask", "tap", false))
        assertTrue(UltronPilotPolicy.needsConfirm("ask", "type", false))
        assertTrue(UltronPilotPolicy.needsConfirm("ask", "tap", true))
        assertFalse(UltronPilotPolicy.needsConfirm("ask", "read", false))
        assertFalse(UltronPilotPolicy.needsConfirm("ask", "status", false))
        assertFalse(UltronPilotPolicy.needsConfirm("ask", "plan", false))
        assertFalse(UltronPilotPolicy.needsConfirm("observe", "tap", true))
    }

    @Test
    fun actionClassesStayConsistent() {
        assertTrue(UltronPilotPolicy.isReadOnly("vision_read"))
        assertTrue(UltronPilotPolicy.isReadOnly("status"))
        assertTrue(UltronPilotPolicy.isMutating("vision_tap"))
        assertTrue(UltronPilotPolicy.isMutating("scroll_find"))
        assertTrue(UltronPilotPolicy.isControl("mode"))
        assertFalse(UltronPilotPolicy.isMutating("audit"))
        assertFalse(UltronPilotPolicy.isReadOnly("tap"))
    }

    @Test
    fun parsesAllowlist() {
        assertEquals(emptyList<String>(), UltronPilotPolicy.parseAllowlist(null))
        assertEquals(emptyList<String>(), UltronPilotPolicy.parseAllowlist("  , ; \n"))
        assertEquals(
            listOf("com.whatsapp", "com.instagram.android", "com.google.*"),
            UltronPilotPolicy.parseAllowlist(" Com.WhatsApp , com.instagram.android; com.google.*\ncom.whatsapp")
        )
    }

    @Test
    fun packageAllowlistAndBlockedApps() {
        assertTrue(UltronPilotPolicy.packageAllowed("com.whatsapp", ""))
        assertTrue(UltronPilotPolicy.packageAllowed("com.whatsapp", null))
        assertFalse(UltronPilotPolicy.packageAllowed("com.whatsapp", "com.instagram.android"))
        assertTrue(UltronPilotPolicy.packageAllowed("com.whatsapp", "com.instagram.android, com.whatsapp"))
        assertTrue(UltronPilotPolicy.packageAllowed("com.google.android.youtube", "com.google.*"))
        assertTrue(UltronPilotPolicy.packageAllowed("com.whatsapp", "*"))
        assertTrue(UltronPilotPolicy.packageAllowed("", "com.whatsapp"))
        assertFalse("blocked bank app must never be allowed", UltronPilotPolicy.packageAllowed("com.paytm.merchant", "*"))
        assertFalse(UltronPilotPolicy.packageAllowed("com.phonepe.app", "com.phonepe.app"))
        assertFalse(UltronPilotPolicy.packageAllowed("com.google.android.apps.nbu.paisa.user", ""))
    }

    @Test
    fun maskTypedNeverLeaksText() {
        assertEquals("typed 0 chars", UltronPilotPolicy.maskTyped(null))
        assertEquals("typed 4 chars", UltronPilotPolicy.maskTyped("1234"))
        assertFalse(UltronPilotPolicy.maskTyped("secret-otp").contains("secret"))
    }
}
